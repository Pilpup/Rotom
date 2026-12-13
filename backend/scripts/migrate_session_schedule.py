#!/usr/bin/env python3
# Schedule Migration

import argparse
import os
import sys

# DDL Statements — IF NOT EXISTS keeps re-runs idempotent
STATEMENTS = (
    "ALTER TABLE attendance_sessions ADD COLUMN IF NOT EXISTS game_starts_at TIMESTAMPTZ",
    "ALTER TABLE attendance_sessions ADD COLUMN IF NOT EXISTS game_ends_at   TIMESTAMPTZ",
    "ALTER TABLE attendance_sessions ADD COLUMN IF NOT EXISTS audit_run_at   TIMESTAMPTZ",
)


# Migration Runner
def main() -> int:
    ap = argparse.ArgumentParser(description="Add schedule columns to attendance_sessions")
    ap.add_argument("--dry-run", action="store_true", help="print statements without writing")
    args = ap.parse_args()

    if args.dry_run:
        print("dry run - statements:")
        for s in STATEMENTS:
            print(" ", s + ";")
        return 0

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
    with engine.begin() as conn:
        for s in STATEMENTS:
            conn.execute(text(s))

    print("migration complete: game_starts_at, game_ends_at, audit_run_at added (if missing)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
