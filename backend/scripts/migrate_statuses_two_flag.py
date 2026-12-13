#!/usr/bin/env python3
# Status Migration — collapses legacy attendance statuses into VERIFIED and UNVERIFIED

import argparse
import os
import sys
from collections import Counter

# Status Mapping
LEGACY_TO_VERIFIED = ("VERIFIED_PRESENT",)
LEGACY_TO_UNVERIFIED = (
    "NEEDS_REVIEW",
    "ISOLATED_FLAGGED",
    "FLAGGED_WITNESSED",
    "SPOOFER_REJECTED",
)


# Migration Runner
def main() -> int:
    ap = argparse.ArgumentParser(description="Migrate legacy attendance statuses to two-flag taxonomy")
    ap.add_argument("--dry-run", action="store_true",
                    help="count affected rows without writing")
    args = ap.parse_args()

    url = os.environ.get("DATABASE_URL")
    if not url:
        print("DATABASE_URL not set", file=sys.stderr)
        return 2

    try:
        from sqlalchemy import create_engine, text
    except ImportError:
        print("sqlalchemy not installed in this environment", file=sys.stderr)
        return 2

    engine = create_engine(url)

    counts: Counter = Counter()
    affected_sessions: set[str] = set()

    # Status Backfill — single transaction keeps records and session counters consistent
    with engine.begin() as conn:
        for legacy in LEGACY_TO_VERIFIED:
            n = conn.execute(
                text("SELECT count(*) FROM attendance_records WHERE status = :s"),
                {"s": legacy},
            ).scalar()
            counts[legacy] = n
        for legacy in LEGACY_TO_UNVERIFIED:
            n = conn.execute(
                text("SELECT count(*) FROM attendance_records WHERE status = :s"),
                {"s": legacy},
            ).scalar()
            counts[legacy] = n

        total = sum(counts.values())
        print("rows to migrate:", dict(counts), f"(total {total})")
        if total == 0:
            print("nothing to do - DB already on two flags")
            return 0
        if args.dry_run:
            print("dry run - no writes")
            return 0

        for legacy in LEGACY_TO_VERIFIED:
            sess = conn.execute(
                text(
                    "UPDATE attendance_records SET status = 'VERIFIED' "
                    "WHERE status = :s RETURNING session_id"
                ),
                {"s": legacy},
            ).scalars().all()
            affected_sessions.update(str(s) for s in sess)
        for legacy in LEGACY_TO_UNVERIFIED:
            sess = conn.execute(
                text(
                    "UPDATE attendance_records SET status = 'UNVERIFIED' "
                    "WHERE status = :s RETURNING session_id"
                ),
                {"s": legacy},
            ).scalars().all()
            affected_sessions.update(str(s) for s in sess)

        # Counter Recomputation
        for sid in sorted(affected_sessions):
            conn.execute(
                text(
                    "UPDATE attendance_sessions SET "
                    "total_verified = ("
                    "  SELECT count(*) FROM attendance_records "
                    "  WHERE session_id = :sid AND status = 'VERIFIED'), "
                    "total_unverified = ("
                    "  SELECT count(*) FROM attendance_records "
                    "  WHERE session_id = :sid "
                    "  AND status NOT IN ('VERIFIED', 'LEAVE')) "
                    "WHERE id = :sid"
                ),
                {"sid": sid},
            )

    print(f"migrated rows across {len(affected_sessions)} sessions; "
          "counters recomputed")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
