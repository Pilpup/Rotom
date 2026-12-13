from __future__ import annotations

import asyncio
import logging
import uuid
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Optional

from sqlalchemy import and_, case, func, or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.academic import (
    derive_short_device_key as derive_short_device_key_local,
    program_key as _program_key,
)
from app.models.attendance import AttendanceRecord, AttendanceSession, Course, LeaveApplication, User
from app.services.face_engine import face_registry
from app.services.graph_engine import audit_classroom_mesh, get_graph_engine_version

logger = logging.getLogger(__name__)

# Bounded dynamic RSSI calibration corridor [-88, -84] dBm around -86 dBm default.
RSSI_CUTOFF_DEFAULT = -86
RSSI_CUTOFF_MIN = -88
RSSI_CUTOFF_MAX = -84
_GRAPH_ONLY_METHODS = {"NONE", "BELOW_THRESHOLD", "MESH_UNANCHORED", "AMBIGUOUS_ANCHOR"}


def clamp_rssi_cutoff(value: Optional[int]) -> int:
    if value is None:
        return RSSI_CUTOFF_DEFAULT
    return max(RSSI_CUTOFF_MIN, min(RSSI_CUTOFF_MAX, int(value)))


def compute_next_rssi_cutoff(
    current_cutoff: Optional[int],
    session_summaries: list[tuple[int, int, int]],
) -> int:
    """Adjust course RSSI threshold by at most +-1 dBm within [-88, -84].

    session_summaries is ordered newest-first as:
      (submitted_count, graph_false_negative_overrides, false_positive_overrides)
    """
    cur = clamp_rssi_cutoff(current_cutoff)
    if not session_summaries:
        return cur
    submitted, graph_fn, fp_unmarks = session_summaries[0]
    if submitted < 3:
        return cur
    if fp_unmarks >= 1:
        return clamp_rssi_cutoff(cur + 1)
    fn_trigger = max(1, (submitted * 5 + 99) // 100)
    if graph_fn >= fn_trigger:
        return clamp_rssi_cutoff(cur - 1)
    # Self-heal back toward RSSI_CUTOFF_DEFAULT after 3 clean zero-override classes.
    if (
        cur < RSSI_CUTOFF_DEFAULT
        and len(session_summaries) >= 3
        and all(s >= 3 and gfn == 0 and fp == 0 for s, gfn, fp in session_summaries[:3])
    ):
        return min(RSSI_CUTOFF_DEFAULT, cur + 1)
    return cur


async def calibrate_course_rssi_cutoff(course_obj: Course, db: AsyncSession) -> int:
    cur = clamp_rssi_cutoff(getattr(course_obj, "rssi_cutoff", None))
    sess_res = await db.execute(
        select(AttendanceSession.id)
        .where(
            AttendanceSession.course_id == course_obj.id,
            AttendanceSession.audit_run_at.is_not(None),
        )
        .order_by(AttendanceSession.started_at.desc())
        .limit(5)
    )
    session_ids = list(sess_res.scalars().all())
    if not session_ids:
        return cur

    # Batched column-only lookup across recent audited sessions (1 query instead of N).
    rec_res = await db.execute(
        select(
            AttendanceRecord.session_id,
            AttendanceRecord.status,
            AttendanceRecord.verification_method,
            AttendanceRecord.pre_override_status,
            AttendanceRecord.pre_override_method,
        ).where(AttendanceRecord.session_id.in_(session_ids))
    )
    rows_by_sid: dict[uuid.UUID, list[tuple]] = {sid: [] for sid in session_ids}
    for row in rec_res.all():
        rows_by_sid[row[0]].append(row)

    summaries: list[tuple[int, int, int]] = []
    newest_eligible_id: Optional[uuid.UUID] = None
    for sid in session_ids:
        recs = rows_by_sid.get(sid, [])
        submitted_count = sum(1 for _, st, _, _, _ in recs if st not in ("ABSENT", "LEAVE"))
        if submitted_count < 3:
            continue
        if newest_eligible_id is None:
            newest_eligible_id = sid
        graph_fn = sum(
            1
            for _, st, vm, pre_st, pre_m in recs
            if vm == "MANUAL_OVERRIDE"
            and pre_st == "UNVERIFIED"
            and (pre_m or "") in _GRAPH_ONLY_METHODS
            and st in ("VERIFIED", "VERIFIED_PRESENT")
        )
        fp_unmarks = sum(
            1
            for _, st, vm, pre_st, _ in recs
            if vm == "MANUAL_OVERRIDE"
            and (pre_st or "") in ("VERIFIED", "VERIFIED_PRESENT")
            and st in ("UNVERIFIED", "ABSENT")
        )
        summaries.append((submitted_count, graph_fn, fp_unmarks))
        if len(summaries) >= 3:
            break

    if newest_eligible_id is None or course_obj.rssi_calibrated_session_id == newest_eligible_id:
        return cur

    updated = compute_next_rssi_cutoff(cur, summaries)
    course_obj.rssi_cutoff = updated
    course_obj.rssi_calibrated_session_id = newest_eligible_id
    return updated

# In-memory scheduler registry: session_id -> (audit_due_at, lock_due_at)
# Event-driven only; no periodic DB polling. Rebuilt once at startup.
_schedule: dict[str, tuple[Optional[datetime], datetime]] = {}
_schedule_lock = asyncio.Lock()
_schedule_event = asyncio.Event()

# Per-session audit/lock serialization in-process.
_audit_locks: dict[str, asyncio.Lock] = {}
_audit_locks_guard = asyncio.Lock()

# Frozen security verdicts written out-of-band; audit and check-in writers must not overwrite them.
FROZEN_SECURITY_STATUSES = frozenset({
    "DUPLICATE_FACE_PROXY",
    "CO_LOCATED_SAME_DESK_PROXY",
    "DIVIDED_ATTENTION_PROXY",
    "COGNITIVE_CHALLENGE_FAILED",
    "NO_FACE_DETECTED",
    "SPOOFER_REJECTED",
    "ELIGIBILITY_REJECTED",
    # F1 1:1 face mismatch is remark-grade: held for the teacher's finalize
    # review, never auto-cleared or auto-rejected by the audit engine.
    "IDENTITY_MISMATCH_REVIEW",
})
_FROZEN_STATUSES = FROZEN_SECURITY_STATUSES


def _utcnow() -> datetime:
    return datetime.now(timezone.utc)


def _aware(dt: Optional[datetime]) -> Optional[datetime]:
    if dt is None:
        return None
    return dt if dt.tzinfo else dt.replace(tzinfo=timezone.utc)


async def _get_audit_lock(session_id: str) -> asyncio.Lock:
    async with _audit_locks_guard:
        lock = _audit_locks.get(session_id)
        if lock is None:
            lock = asyncio.Lock()
            _audit_locks[session_id] = lock
        return lock


async def _cleanup_audit_lock_if_idle(session_id: str, lock: asyncio.Lock) -> None:
    async with _audit_locks_guard:
        if _audit_locks.get(session_id) is lock and not lock.locked():
            _audit_locks.pop(session_id, None)


async def register_session_schedule(session_id: str, started_at: datetime, game_ends_at: Optional[datetime]) -> None:
    started = _aware(started_at) or _utcnow()
    lock_due = started + timedelta(seconds=40)
    audit_due = (_aware(game_ends_at) + timedelta(seconds=5, microseconds=500000)) if game_ends_at else (_aware(started_at) + timedelta(seconds=37, microseconds=500000) if started_at else lock_due)
    async with _schedule_lock:
        _schedule[session_id] = (audit_due, lock_due)
        _schedule_event.set()


async def unregister_session_schedule(session_id: str) -> None:
    async with _schedule_lock:
        _schedule.pop(session_id, None)
        _schedule_event.set()


async def rebuild_schedule_from_db(db: AsyncSession) -> None:
    rows = await db.execute(
        select(
            AttendanceSession.id,
            AttendanceSession.started_at,
            AttendanceSession.game_ends_at,
            AttendanceSession.audit_run_at,
        ).where(
            AttendanceSession.status == "ACTIVE",
            AttendanceSession.started_at.is_not(None),
        )
    )
    async with _schedule_lock:
        _schedule.clear()
        for sid, raw_started, raw_ge, raw_audit_run_at in rows.all():
            started = _aware(raw_started) or _utcnow()
            lock_due = started + timedelta(seconds=40)
            if raw_audit_run_at is not None:
                audit_due = None
            else:
                ge = _aware(raw_ge)
                audit_due = (ge + timedelta(seconds=5, microseconds=500000)) if ge else (started + timedelta(seconds=37, microseconds=500000))
            _schedule[str(sid)] = (audit_due, lock_due)
        _schedule_event.set()


def _next_wake(now: datetime) -> Optional[datetime]:
    if not _schedule:
        return None
    soonest = None
    for audit_due, lock_due in _schedule.values():
        due = min(audit_due, lock_due) if audit_due is not None else lock_due
        soonest = due if soonest is None else min(soonest, due)
    return soonest


async def _recompute_session_counters(session_obj: AttendanceSession, db: AsyncSession) -> None:
    await db.flush()
    counts_res = await db.execute(
        select(
            func.coalesce(
                func.sum(
                    case(
                        (AttendanceRecord.status.in_(["VERIFIED", "VERIFIED_PRESENT"]), 1),
                        else_=0,
                    )
                ),
                0,
            ),
            func.coalesce(
                func.sum(
                    case(
                        (AttendanceRecord.status.not_in(["VERIFIED", "VERIFIED_PRESENT", "LEAVE"]), 1),
                        else_=0,
                    )
                ),
                0,
            ),
        ).where(AttendanceRecord.session_id == session_obj.id)
    )
    verified_count, unverified_count = counts_res.one()
    session_obj.total_verified = int(verified_count or 0)
    session_obj.total_unverified = int(unverified_count or 0)


@dataclass(frozen=True)
class _EligibleStudent:
    id: uuid.UUID
    roll_number: str


async def _load_eligible_roster(session_obj: AttendanceSession, db: AsyncSession) -> list[_EligibleStudent]:
    semester = session_obj.eligibility_semester
    program = (session_obj.eligibility_program or "").strip()
    if semester is None or not program:
        return []
    stmt = select(User.id, User.roll_number, User.program).where(
        User.semester == semester,
        User.is_active.is_(True),
        User.role == "STUDENT",
    )
    if session_obj.college_id is not None:
        stmt = stmt.where(User.college_id == session_obj.college_id)
    candidates = await db.execute(stmt)
    prog_key = _program_key(program)
    return [
        _EligibleStudent(id=uid, roll_number=roll)
        for uid, roll, prog in candidates.all()
        if roll and _program_key(prog) == prog_key
    ]


async def _apply_leave_overlay(
    session_obj: AttendanceSession,
    db: AsyncSession,
    roster: Optional[list] = None,
    existing_records: Optional[list[AttendanceRecord]] = None,
) -> int:
    started = _aware(session_obj.started_at)
    if started is None:
        return 0
    session_date = started.date()
    session_date_ist = (started + timedelta(hours=5, minutes=30)).date()

    if roster is None:
        roster = await _load_eligible_roster(session_obj, db)
    if not roster:
        return 0
    roster_ids = [u.id for u in roster]
    coverage = [and_(LeaveApplication.from_date <= session_date, LeaveApplication.to_date >= session_date)]
    if session_date_ist != session_date:
        coverage.append(and_(LeaveApplication.from_date <= session_date_ist, LeaveApplication.to_date >= session_date_ist))
    leave_filters = [
        LeaveApplication.student_id.in_(roster_ids),
        LeaveApplication.status == "APPROVED",
        or_(*coverage),
    ]
    if session_obj.college_id is not None:
        leave_filters.append(LeaveApplication.college_id == session_obj.college_id)
    if session_obj.term_id is not None:
        leave_filters.append(LeaveApplication.term_id == session_obj.term_id)
    leave_res = await db.execute(
        select(LeaveApplication).where(*leave_filters).order_by(LeaveApplication.created_at)
    )
    leave_by_student: dict[uuid.UUID, LeaveApplication] = {}
    session_dates_iso = {session_date.isoformat(), session_date_ist.isoformat()}
    for lr in leave_res.scalars().all():
        if lr.selected_dates and not any(d in lr.selected_dates for d in session_dates_iso):
            continue
        leave_by_student[lr.student_id] = lr
    if not leave_by_student:
        return 0

    if existing_records is None:
        rec_res = await db.execute(select(AttendanceRecord).where(AttendanceRecord.session_id == session_obj.id))
        recs = list(rec_res.scalars().all())
    else:
        recs = existing_records
    by_student = {r.student_id: r for r in recs if r.student_id}
    by_device = {r.ble_device_id.upper(): r for r in recs}
    created = 0
    for student in roster:
        leave_row = leave_by_student.get(student.id)
        if not leave_row:
            continue
        if leave_row.selected_dates and len(leave_row.selected_dates) == 1:
            range_text = leave_row.selected_dates[0]
        elif leave_row.selected_dates:
            range_text = ", ".join(leave_row.selected_dates[:3]) if len(leave_row.selected_dates) <= 3 else f"{len(leave_row.selected_dates)} days"
        else:
            range_text = (
                leave_row.from_date.isoformat()
                if leave_row.from_date == leave_row.to_date
                else f"{leave_row.from_date.isoformat()}..{leave_row.to_date.isoformat()}"
            )
        dev_key = derive_short_device_key_local(student.roll_number)
        rec = by_student.get(student.id) or by_device.get(dev_key)
        if rec is None:
            rec = AttendanceRecord(
                id=uuid.uuid4(), session_id=session_obj.id, student_id=student.id,
                ble_device_id=dev_key,
                status="LEAVE", verification_method="LEAVE_APPROVAL", affinity_score=0.00,
                reported_neighbors=[], remarks=f"Approved leave {range_text}", recorded_at=_utcnow(),
            )
            db.add(rec)
            recs.append(rec)
            by_student[student.id] = rec
            by_device[dev_key] = rec
            created += 1
        elif rec.status == "ABSENT":
            rec.status = "LEAVE"
            rec.verification_method = "LEAVE_APPROVAL"
            rec.remarks = f"Approved leave {range_text}"
    if created:
        await db.flush()
    return created


async def _absent_backfill(
    session_obj: AttendanceSession,
    db: AsyncSession,
    roster: Optional[list] = None,
    existing_records: Optional[list[AttendanceRecord]] = None,
) -> int:
    if roster is None:
        roster = await _load_eligible_roster(session_obj, db)
    if not roster:
        return 0
    if existing_records is None:
        rec_res = await db.execute(select(AttendanceRecord).where(AttendanceRecord.session_id == session_obj.id))
        existing = list(rec_res.scalars().all())
    else:
        existing = existing_records
    by_student = {r.student_id for r in existing if r.student_id}
    by_device = {r.ble_device_id.upper() for r in existing}
    created = 0
    for u in roster:
        key = derive_short_device_key_local(u.roll_number)
        if u.id in by_student or key in by_device:
            continue
        rec = AttendanceRecord(
            id=uuid.uuid4(), session_id=session_obj.id, student_id=u.id, ble_device_id=key,
            status="ABSENT", verification_method="NONE", affinity_score=0.00,
            reported_neighbors=[], remarks="No check-in received", recorded_at=_utcnow(),
        )
        db.add(rec)
        existing.append(rec)
        by_student.add(u.id)
        by_device.add(key)
        created += 1
    if created:
        await db.flush()
    return created


async def _bind_unbound_records(
    session_obj: AttendanceSession,
    db: AsyncSession,
    roster: Optional[list] = None,
    existing_records: Optional[list[AttendanceRecord]] = None,
) -> int:
    if roster is None:
        roster = await _load_eligible_roster(session_obj, db)
    key_to_student = {
        derive_short_device_key_local(u.roll_number): u.id
        for u in roster
        if u.roll_number
    }
    if not key_to_student:
        return 0
    if existing_records is None:
        rec_res = await db.execute(select(AttendanceRecord).where(
            AttendanceRecord.session_id == session_obj.id, AttendanceRecord.student_id.is_(None)
        ))
        unbound_recs = rec_res.scalars().all()
    else:
        unbound_recs = [r for r in existing_records if r.student_id is None]
    bound = 0
    for rec in unbound_recs:
        uid = key_to_student.get(rec.ble_device_id.upper())
        if uid:
            rec.student_id = uid
            bound += 1
    return bound


async def run_engine_audit(session_id: uuid.UUID | str, db: AsyncSession) -> bool:
    """Run mesh audit once on committed records. Returns True if audit committed this call."""
    sid = str(session_id)
    sid_uuid = session_id if isinstance(session_id, uuid.UUID) else uuid.UUID(sid)
    lock = await _get_audit_lock(sid)
    async with lock:
        sess_res = await db.execute(
            select(AttendanceSession)
            .where(AttendanceSession.id == sid_uuid)
            .with_for_update()
        )
        session_obj = sess_res.scalars().first()
        if not session_obj:
            return False
        if session_obj.audit_run_at is not None:
            return False
        if session_obj.status in ("CANCELLED", "EXPIRED"):
            return False

        rec_res = await db.execute(select(AttendanceRecord).where(AttendanceRecord.session_id == session_obj.id))
        records = list(rec_res.scalars().all())
        by_device = {r.ble_device_id.upper(): r for r in records}

        student_ids = {r.student_id for r in records if r.student_id}
        role_by_id: dict[uuid.UUID, str] = {}
        if student_ids:
            role_res = await db.execute(select(User.id, User.role).where(User.id.in_(student_ids)))
            role_by_id = {uid: (role or "").upper() for uid, role in role_res.all()}

        # Build reports only from eligible student rows that passed the cognitive challenge.
        # Excluding non-student callers (TEACHER/DEVELOPER/STAFF) and score < 15 / missing
        # scores pre-graph prevents diagnostic/unplayed phones from corroborating peers or
        # inflating submission counts toward oversubscription.
        combined_reports: dict[str, list[str]] = {}
        pre_failed_challenge: list[AttendanceRecord] = []
        non_student_records: list[AttendanceRecord] = []
        for r in records:
            if r.status in _FROZEN_STATUSES:
                continue
            if r.student_id and role_by_id.get(r.student_id, "STUDENT") != "STUDENT":
                non_student_records.append(r)
                continue
            if r.status not in ("ABSENT", "LEAVE") and r.reported_neighbors is not None:
                if r.game_score is None or r.game_score < 15:
                    pre_failed_challenge.append(r)
                    continue
                combined_reports[r.ble_device_id.upper()] = [str(n).strip().upper() for n in r.reported_neighbors]

        engine_ver = get_graph_engine_version()
        audit_results = audit_classroom_mesh(
            combined_reports,
            total_enrolled=session_obj.total_enrolled or 0,
            engine_version=engine_ver,
        ) if combined_reports else []

        # Flag faces that registry marked as duplicate pairs (post-mesh so innocent
        # classmates who sat near a compromised/first-submitter key stay VERIFIED).
        try:
            flagged_pairs = face_registry.get_flagged_pairs(sid)
            flagged_keys = set()
            for p in flagged_pairs:
                # face_engine writes student_a_key/student_b_key; accept legacy
                # student_key/matched_with shapes for in-memory pairs created
                # by older builds.
                a = p.get("student_a_key") or p.get("student_key")
                b = p.get("student_b_key") or p.get("matched_with")
                if a:
                    flagged_keys.add(str(a).upper())
                if b:
                    flagged_keys.add(str(b).upper())
        except Exception:
            flagged_keys = set()

        result_by_device = {item["ble_device_id"].upper(): item for item in audit_results}
        non_student_devs: set[str] = set()
        for rec in non_student_records:
            non_student_devs.add(rec.ble_device_id.upper())
            rec.status = "UNVERIFIED"
            rec.verification_method = "NON_STUDENT_DIAGNOSTIC"
            rec.affinity_score = 0.0
            rec.remarks = "Diagnostic non-student submission excluded from attendance"
        for rec in pre_failed_challenge:
            score = rec.game_score
            rec.status = "COGNITIVE_CHALLENGE_FAILED"
            rec.verification_method = "COGNITIVE_CHALLENGE"
            rec.affinity_score = 0.0
            rec.remarks = f"Chimp challenge failed: score {score if score is not None else 'missing'} < 15"

        for dev, item in result_by_device.items():
            if dev in flagged_keys and item.get("status") == "VERIFIED":
                item["status"] = "UNVERIFIED"
                item["verification_method"] = "FACE_BIOMETRIC_MATCH"
                item["remarks"] = "Duplicate face biometric flagged - Teacher check"

        roster = await _load_eligible_roster(session_obj, db)
        roster_by_key = {
            derive_short_device_key_local(u.roll_number): u
            for u in roster
            if u.roll_number
        }
        witness_created = False
        for dev, item in result_by_device.items():
            if dev in non_student_devs:
                continue
            rec = by_device.get(dev)
            if rec is None:
                # Persist offline PEER_WITNESS only for enrolled roster members so
                # dropped uploads still surface for teacher review without ghost rows.
                roster_user = (
                    roster_by_key.get(dev)
                    if item.get("verification_method") == "PEER_WITNESS"
                    else None
                )
                if roster_user is None:
                    continue
                bridge = item.get("bridge_device_id")
                rec = AttendanceRecord(
                    id=uuid.uuid4(),
                    session_id=session_obj.id,
                    student_id=roster_user.id,
                    ble_device_id=dev,
                    status=item["status"],
                    verification_method="PEER_WITNESS",
                    affinity_score=float(item.get("affinity_score", 0.0) or 0.0),
                    bridge_device_id=str(bridge).upper() if bridge else None,
                    reported_neighbors=item.get("reported_neighbors") or [],
                    remarks=item.get("remarks"),
                    recorded_at=_utcnow(),
                )
                db.add(rec)
                records.append(rec)
                by_device[dev] = rec
                witness_created = True
                continue
            if rec.status in _FROZEN_STATUSES:
                continue
            rec.status = item["status"]
            rec.verification_method = item.get("verification_method", "NONE")
            rec.affinity_score = float(item.get("affinity_score", 0.0) or 0.0)
            rec.remarks = item.get("remarks")
            rec.reported_neighbors = item.get("reported_neighbors") or rec.reported_neighbors or []
            bridge = item.get("bridge_device_id")
            if bridge:
                rec.bridge_device_id = str(bridge).upper()

        if witness_created:
            await db.flush()
        await _absent_backfill(session_obj, db, roster=roster, existing_records=records)
        await _bind_unbound_records(session_obj, db, roster=roster, existing_records=records)
        await _apply_leave_overlay(session_obj, db, roster=roster, existing_records=records)
        await _recompute_session_counters(session_obj, db)

        # Stamp audit_run_at in the SAME transaction as verdicts.
        session_obj.audit_run_at = _utcnow()
        await db.commit()
        async with _schedule_lock:
            entry = _schedule.get(sid)
            if entry is not None:
                _schedule[sid] = (None, entry[1])
        logger.info("[Audit Run] Session %s audited (%d verdict rows, engine=v%s)", sid, len(result_by_device), engine_ver)
        return True


async def lock_session(session_id: uuid.UUID | str, db: AsyncSession) -> bool:
    sid = str(session_id)
    sid_uuid = session_id if isinstance(session_id, uuid.UUID) else uuid.UUID(sid)
    # Ensure audit exists before locking.
    sess_res = await db.execute(
        select(AttendanceSession).where(AttendanceSession.id == sid_uuid)
    )
    session_obj = sess_res.scalars().first()
    if not session_obj:
        return False
    if session_obj.status == "COMPLETED":
        return False
    if session_obj.status in ("CANCELLED", "EXPIRED"):
        return False
    if session_obj.audit_run_at is None:
        await run_engine_audit(session_id, db)

    lock = await _get_audit_lock(sid)
    locked_completed = False
    async with lock:
        sess_res = await db.execute(
            select(AttendanceSession)
            .where(AttendanceSession.id == session_obj.id)
            .with_for_update()
        )
        session_obj = sess_res.scalars().first()
        # Re-check under the row lock: CANCELLED/EXPIRED may have landed
        # between the unlocked read above and this re-select.
        if not session_obj or session_obj.status in ("COMPLETED", "CANCELLED", "EXPIRED"):
            locked_completed = True
        else:
            await _recompute_session_counters(session_obj, db)
            session_obj.status = "COMPLETED"
            session_obj.ended_at = _utcnow()
            await db.commit()
            try:
                face_registry.clear_session_embeddings(sid)
            except Exception:
                pass
            await unregister_session_schedule(sid)
            logger.info("[Session Locked] Session %s completed", sid)
            locked_completed = True
    if locked_completed:
        await _cleanup_audit_lock_if_idle(sid, lock)
    return locked_completed and bool(session_obj and session_obj.status == "COMPLETED")


async def maybe_run_due_audit(session_obj: AttendanceSession, db: AsyncSession) -> bool:
    if session_obj.status not in ("ACTIVE",):
        return False
    if session_obj.audit_run_at is not None:
        return False
    ge = _aware(session_obj.game_ends_at)
    if ge is None:
        # Legacy session: no schedule
        return False
    if _utcnow() >= ge + timedelta(seconds=5, microseconds=500000):
        return await run_engine_audit(session_obj.id, db)
    return False


async def maybe_run_due_lock(session_obj: AttendanceSession, db: AsyncSession) -> bool:
    if session_obj.status != "ACTIVE":
        return False
    started = _aware(session_obj.started_at)
    if started is None:
        return False
    if _utcnow() >= started + timedelta(seconds=40):
        return await lock_session(session_obj.id, db)
    return False


async def audit_scheduler_worker(session_factory) -> None:
    try:
        while True:
            now = _utcnow()
            async with _schedule_lock:
                due_sids = [
                    sid for sid, (audit_due, lock_due) in list(_schedule.items())
                    if (audit_due is not None and now >= audit_due) or now >= lock_due
                ]
            for sid in due_sids:
                try:
                    async with session_factory() as db:
                        sres = await db.execute(
                            select(AttendanceSession).where(AttendanceSession.id == uuid.UUID(sid))
                        )
                        sobj = sres.scalars().first()
                        if sobj:
                            if sobj.audit_run_at is not None:
                                async with _schedule_lock:
                                    entry = _schedule.get(sid)
                                    if entry is not None and entry[0] is not None:
                                        _schedule[sid] = (None, entry[1])
                            elif await maybe_run_due_audit(sobj, db):
                                await db.refresh(sobj)
                            await maybe_run_due_lock(sobj, db)
                            if sobj.status in ("COMPLETED", "CANCELLED", "EXPIRED"):
                                await unregister_session_schedule(sid)
                        else:
                            await unregister_session_schedule(sid)
                except Exception as e:
                    logger.warning("[Scheduler] tick failed for %s: %s", sid, e)

            async with _schedule_lock:
                _schedule_event.clear()
                now = _utcnow()
                has_immediate = any(
                    (audit_due is not None and now >= audit_due) or now >= lock_due
                    for audit_due, lock_due in _schedule.values()
                )
                wake = None if has_immediate else _next_wake(now)
            if has_immediate:
                continue
            timeout_sec = 300.0 if wake is None else min(300.0, max(0.05, (wake - _utcnow()).total_seconds()))
            try:
                await asyncio.wait_for(_schedule_event.wait(), timeout=timeout_sec)
            except asyncio.TimeoutError:
                pass
    except asyncio.CancelledError:
        return
