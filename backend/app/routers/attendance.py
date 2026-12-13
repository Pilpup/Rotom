from __future__ import annotations

import asyncio
import base64
import hashlib
import hmac
import logging
import re
import secrets
import uuid
from collections import defaultdict
from datetime import date, datetime, timedelta, timezone, tzinfo
from typing import List, Optional, Union
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

logger = logging.getLogger("uvicorn.error")

from fastapi import APIRouter, Body, Depends, Header, HTTPException, Query, Request, status
from pydantic import BaseModel, Field, ValidationError
from app.config import settings
from app.core.http_cache import conditional_json_response
from sqlalchemy import delete, func, and_, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import load_only, selectinload
from sqlalchemy.orm.attributes import set_committed_value


def _is_session_stale(started_at: Optional[datetime], minutes: int) -> bool:
    if not started_at:
        return False
    now = datetime.now(timezone.utc)
    if started_at.tzinfo is None:
        started_at = started_at.replace(tzinfo=timezone.utc)
    return (now - started_at) > timedelta(minutes=minutes)

from app.core.academic import (
    derive_short_device_key,
    dept_key as _dept_key,
    program_key as _program_key,
)
from app.core.college import (
    college_timezone as _college_timezone,
    ensure_default_college_and_backfill,
    get_college_by_code_or_default,
    get_college_for_user,
    require_open_semester,
    resolve_college_display_term_id,
)
from app.core.security import (
    get_current_user,
    get_optional_user,
    is_test_environment,
    require_student,
    require_teacher,
)
from app.database import get_db
from app.services.rate_limiter import join_rate_limiter
from app.models.attendance import (
    AttendanceRecord,
    AttendanceSession,
    Course,
    CourseUnit,
    LeaveApplication,
    UnitTopic,
    User,
)
from app.models.college import College
from app.schemas.attendance import (
    AttendanceRecordResponse,
    AttendanceSessionDetailResponse,
    AttendanceSessionResponse,
    AttendanceSessionSummaryResponse,
    CourseCreateRequest,
    CourseResponse,
    CourseUnitCreate,
    CourseUnitResponse,
    ManualSessionCreateRequest,
    MeshAuditRunRequest,
    RecordOverrideRequest,
    RosterStudentItem,
    SessionCreateRequest,
    SessionFinalizeRequest,
    SessionJoinRequest,
    SessionJoinResponse,
    SubmitNeighborsRequest,
    UnitTopicCreate,
    UnitTopicResponse,
    FaceLabCheckRequest,
    FaceLabCheckResponse,
    EligibleSessionCountResponse,
    FaceLabCompareRequest,
    FaceLabCompareResponse,
    FacePrecheckRequest,
    FacePrecheckResponse,
    StudentHeatmapCourseDayItem,
    StudentHeatmapCourseItem,
    StudentHeatmapCourseView,
    StudentHeatmapDayItem,
    StudentHeatmapResponse,
    StudentHeatmapSessionItem,
    StudentHeatmapSummary,
    TeacherStudentSummaryItem,
)
from app.services.face_engine import FaceCheckResult, face_registry
from app.services import face_enrollment
from app.services.graph_engine import (
    AVAILABLE_GRAPH_ENGINES,
    get_configured_graph_engine_version,
    get_graph_engine_version,
    get_runtime_graph_engine_override,
    set_graph_engine_version,
)
from app.services.rate_limiter import face_lab_limiter, submit_rate_limiter
from app.services.session_audit import (
    FROZEN_SECURITY_STATUSES,
    RSSI_CUTOFF_DEFAULT,
    _recompute_session_counters,
    calibrate_course_rssi_cutoff,
    clamp_rssi_cutoff,
    lock_session as svc_lock_session,
    maybe_run_due_audit,
    maybe_run_due_lock,
    register_session_schedule,
    run_engine_audit as svc_run_engine_audit,
    unregister_session_schedule,
)

# --- H5: server-issued session salt helpers ---
# Canonical salt = high-entropy secret stored server-side (never on BLE wire).
# Wire salt = fixed 4-char token derived for the BLE beacon; deterministic so
# teacher (who receives canonical salt at create) and server compute the same
# value. Static per session today; epoch parameter reserved for rotation.
WIRE_SALT_EPOCH_SECONDS = 0  # 0 => static wire salt for session lifetime


def derive_wire_salt(canonical_salt: str, session_token: str, epoch: int = 0) -> str:
    if not canonical_salt:
        return ""
    msg = f"{session_token}:{epoch}".encode()
    return hmac.new(canonical_salt.encode(), msg, hashlib.sha256).hexdigest()[:4].upper()


def user_device_key(user: User) -> str:
    canonical = user.roll_number if getattr(user, "roll_number", None) else str(user.id)
    return derive_short_device_key(canonical)


def current_wire_epoch() -> int:
    # Rotation hook: when WIRE_SALT_EPOCH_SECONDS > 0, derive per epoch and
    # accept current + previous in valid_wire_salts during the grace window.
    return 0


def session_wire_salt(session_obj) -> str:
    token = getattr(session_obj, "session_token", "") or ""
    canonical = getattr(session_obj, "session_salt", "") or ""
    return derive_wire_salt(canonical, token, current_wire_epoch())


def valid_wire_salts(session_obj) -> list[str]:
    token = getattr(session_obj, "session_token", "") or ""
    canonical = getattr(session_obj, "session_salt", "") or ""
    if not canonical:
        return []
    epoch = current_wire_epoch()
    salts = [derive_wire_salt(canonical, token, epoch)]
    # Grace window: accept previous epoch during rotation handoff.
    if WIRE_SALT_EPOCH_SECONDS > 0 and epoch > 0:
        salts.append(derive_wire_salt(canonical, token, epoch - 1))
    # Test-only debug sessions: legacy fixed salt accepted for deterministic tests.
    if is_test_environment() and token.upper() in ("AUTO-101", "DEMO", "DEBUG-1"):
        salts.append("DEMO1")
    return salts


def _attach_wire_salt(session_obj):
    # Expose derived wire salt on the ORM object so SessionResponse
    # (from_attributes) can serialize it alongside the canonical salt.
    try:
        session_obj.session_wire_salt = session_wire_salt(session_obj)
    except Exception:
        session_obj.session_wire_salt = None
    return session_obj


router = APIRouter(prefix="/attendance", tags=["Attendance"])


def _session_matches_class(
    sess_prog: Optional[str],
    sess_dept: Optional[str],
    sess_sem: Optional[int],
    course_prog: Optional[str],
    course_dept: Optional[str],
    course_sem: Optional[int],
    filter_program: Optional[str],
    filter_department: Optional[str],
    filter_semester: Optional[int],
) -> bool:
    eff_prog = sess_prog or course_prog
    eff_dept = sess_dept or course_dept
    eff_sem = sess_sem if sess_sem is not None else course_sem
    if filter_program and _program_key(eff_prog) != _program_key(filter_program):
        return False
    if filter_department and eff_dept and _dept_key(eff_dept) != _dept_key(filter_department):
        return False
    if filter_department and not eff_dept:
        return False
    if filter_semester is not None and eff_sem != filter_semester:
        return False
    return True


# Returns None when `user` may submit to `session_obj`, else the human-readable
# rejection reason. Pure in-memory comparison on objects both callers already
# hold — the gate costs no extra queries at check-in time. Non-student roles
# (TEACHER/STAFF/DEVELOPER) bypass class binding by design.
def student_eligibility_detail(session_obj: AttendanceSession, user: User) -> Optional[str]:
    if session_obj.college_id is not None and user.college_id is not None and session_obj.college_id != user.college_id:
        return "This session belongs to another college"
    if (user.role or "").upper() != "STUDENT":
        return None
    if user.semester is None or not (user.program or "").strip():
        return "Attendance profile incomplete — update your program and semester before checking in"
    if session_obj.eligibility_semester is None or not (session_obj.eligibility_program or "").strip():
        return None  # unknown class identity (legacy rows) — nothing to bind to
    semester_ok = user.semester == session_obj.eligibility_semester
    program_ok = _program_key(user.program) == _program_key(session_obj.eligibility_program)
    if semester_ok and program_ok:
        return None
    return (
        f"This session is for {session_obj.eligibility_program} Semester {session_obj.eligibility_semester}"
        f" — your profile says Semester {user.semester}"
    )


async def _resolve_session(
    session_id: str,
    db: AsyncSession,
    *,
    include_records: bool = False,
    college_id: Optional[uuid.UUID] = None,
) -> Optional[AttendanceSession]:
    # Only attach selectinload when requested; relationship uses lazy="select"
    # so callers checking metadata/submitting never hydrate classmates' rows.
    # Allow debug sessions only during test execution
    if is_test_environment() and session_id.upper() in ("AUTO-101", "DEMO", "DEBUG-1"):
        debug_token = session_id.upper()
        debug_stmt = select(AttendanceSession).where(AttendanceSession.session_token == debug_token)
        if include_records:
            debug_stmt = debug_stmt.options(selectinload(AttendanceSession.records)).execution_options(populate_existing=True)
        debug_res = await db.execute(debug_stmt)
        debug_sess = debug_res.scalars().first()
        if not debug_sess:
            teacher, course = await _get_or_create_mock_context(db)
            started_at = datetime.now(timezone.utc)
            debug_sess = AttendanceSession(
                id=uuid.uuid4(),
                college_id=course.college_id if course else teacher.college_id,
                term_id=course.term_id if course else None,
                course_id=course.id,
                teacher_id=teacher.id,
                session_token=debug_token,
                session_salt="DEMO1",
                status="ACTIVE",
                started_at=started_at,
                game_starts_at=started_at + timedelta(seconds=10),
                game_ends_at=started_at + timedelta(seconds=32),
            )
            db.add(debug_sess)
            await db.commit()
            await db.refresh(debug_sess)
            set_committed_value(debug_sess, "records", [])
        else:
            debug_sess.status = "ACTIVE"
            if debug_sess.started_at is None:
                debug_sess.started_at = datetime.now(timezone.utc)
            if debug_sess.game_starts_at is None or debug_sess.game_ends_at is None:
                base = debug_sess.started_at
                if base.tzinfo is None:
                    base = base.replace(tzinfo=timezone.utc)
                debug_sess.game_starts_at = base + timedelta(seconds=10)
                debug_sess.game_ends_at = base + timedelta(seconds=32)
            debug_sess.session_salt = "DEMO1"
            debug_sess.started_at = datetime.now(timezone.utc)
            await db.commit()
            await db.refresh(debug_sess)
            if include_records:
                rec_res = await db.execute(select(AttendanceRecord).where(AttendanceRecord.session_id == debug_sess.id))
                set_committed_value(debug_sess, "records", list(rec_res.scalars().all()))
            else:
                set_committed_value(debug_sess, "records", [])
        return debug_sess

    # Query session by UUID or session token, preferring newest
    target_uuid = None
    try:
        target_uuid = uuid.UUID(session_id)
    except ValueError:
        pass

    if target_uuid:
        query = (
            select(AttendanceSession)
            .where(or_(AttendanceSession.id == target_uuid, AttendanceSession.session_token == session_id))
            .order_by(AttendanceSession.started_at.desc())
        )
    else:
        query = select(AttendanceSession).where(AttendanceSession.session_token == session_id)
        if college_id is not None:
            query = query.where(AttendanceSession.college_id == college_id)
        query = query.order_by(AttendanceSession.started_at.desc())
    if include_records:
        query = query.options(selectinload(AttendanceSession.records)).execution_options(populate_existing=True)
    result = await db.execute(query)
    return result.scalars().first()


# R4 (review §3.1): concurrent session creation pointing at the same course
# code raced the unique `courses.course_code` constraint and 500'd the
# legitimate second creator. Extracted as a helper so the adopt-the-winner
# race behavior is also unit-testable.
async def _resolve_or_create_course(
    db: AsyncSession,
    code_to_check: str,
    course_name: str,
    teacher_id: Optional[uuid.UUID],
    new_course_id: Optional[uuid.UUID] = None,
    college_id: Optional[uuid.UUID] = None,
    term_id: Optional[uuid.UUID] = None,
) -> Course:
    stmt = select(Course).where(func.upper(Course.course_code) == code_to_check)
    if college_id is not None:
        stmt = stmt.where(Course.college_id == college_id)
    if term_id is not None:
        stmt = stmt.where(Course.term_id == term_id)
    c_res = await db.execute(stmt)
    existing_c = c_res.scalars().first()
    if existing_c:
        return existing_c
    new_c = Course(
        id=new_course_id or uuid.uuid4(),
        college_id=college_id,
        term_id=term_id,
        course_code=code_to_check,
        course_name=course_name,
        teacher_id=teacher_id,
    )
    db.add(new_c)
    try:
        await db.commit()
    except IntegrityError:
        # The losing creator: someone committed the same code between our
        # SELECT and COMMIT. Adopt their row instead of failing.
        await db.rollback()
        re_stmt = select(Course).where(func.upper(Course.course_code) == code_to_check)
        if college_id is not None:
            re_stmt = re_stmt.where(Course.college_id == college_id)
        if term_id is not None:
            re_stmt = re_stmt.where(Course.term_id == term_id)
        re_res = await db.execute(re_stmt)
        winner = re_res.scalars().first()
        if winner is None:
            raise
        return winner
    await db.refresh(new_c)
    return new_c


# Ensure default teacher and course exist for development testing
async def _get_or_create_mock_context(db: AsyncSession):
    if not is_test_environment():
        return None, None
    default_college = await ensure_default_college_and_backfill(db)
    result = await db.execute(select(User).limit(1))
    teacher = result.scalars().first()
    if not teacher:
        teacher = User(
            id=uuid.uuid4(),
            college_id=default_college.id,
            email="teacher@university.edu",
            hashed_password="mock_hashed_pw",
            full_name="Prof. Alan Turing",
            role="TEACHER",
        )
        db.add(teacher)
        await db.commit()
        await db.refresh(teacher)

    c_result = await db.execute(select(Course).order_by(Course.course_code.asc()).limit(1))
    course = c_result.scalars().first()
    if not course:
        course = Course(
            id=uuid.uuid4(),
            college_id=default_college.id,
            term_id=default_college.active_term_id,
            course_code="CST-003",
            course_name="Data Structures and Algorithms",
            teacher_id=teacher.id,
        )
        db.add(course)
        await db.commit()
        await db.refresh(course)

    return teacher, course


_PACKED_COURSE_RE = re.compile(
    r"•\s*(Regular|Extra|Adjustment)\s+(Lecture|Lab|Tutorial)(?:\s*\(([^•)]+)(?:\s*•\s*([^)]+))?\))?",
    re.IGNORECASE,
)


def _clean_meta_text(value: Optional[str], max_len: Optional[int] = None) -> Optional[str]:
    text = (value or "").strip()
    if not text or text.upper() == "NONE":
        return None
    return text[:max_len] if max_len else text


def _parse_packed_course_name(
    raw_name: Optional[str],
) -> tuple[Optional[str], Optional[str], Optional[str], Optional[str]]:
    match = _PACKED_COURSE_RE.search(raw_name or "")
    if not match:
        return None, None, None, None
    cls_type = match.group(1).strip().title()
    batch_type = match.group(2).strip().title()
    unit_val = _clean_meta_text(match.group(3), 64)
    topic_val = _clean_meta_text(match.group(4))
    if unit_val and not re.match(r"^(Unit|Exp)\b", unit_val, re.IGNORECASE) and topic_val is None:
        topic_val = unit_val
        unit_val = None
    return cls_type, batch_type, unit_val, topic_val


def _hydrate_session_course_fields(
    session_obj: AttendanceSession,
    course_row: Optional[tuple] = None,
) -> None:
    code, cname, cprog, cdept, csem, ctype = (
        course_row if course_row else (None, None, None, None, None, None)
    )
    if code:
        session_obj.course_code = code
    if cname:
        session_obj.course_name = cname
        session_obj.subject_name = cname

    prog = (session_obj.eligibility_program or cprog or "").strip()
    session_obj.course_program = prog or None

    branch = (session_obj.eligibility_department or cdept or "").strip()
    session_obj.branch = branch or None

    sem_val = session_obj.eligibility_semester if session_obj.eligibility_semester is not None else csem
    session_obj.semester = f"Semester {sem_val}" if sem_val is not None else None

    if not getattr(session_obj, "class_type", None):
        session_obj.class_type = "Regular"
    if not getattr(session_obj, "batch_type", None):
        session_obj.batch_type = "Lab" if (ctype or "").upper() == "LAB" else "Lecture"


# Populate course code, name, and display academic metadata onto an attendance session
async def _populate_course_metadata(session_obj: AttendanceSession, db: AsyncSession) -> None:
    if not session_obj.course_id:
        _hydrate_session_course_fields(session_obj, None)
        return
    c_res = await db.execute(
        select(
            Course.course_code,
            Course.course_name,
            Course.program,
            Course.department,
            Course.semester,
            Course.course_type,
        ).where(Course.id == session_obj.course_id)
    )
    _hydrate_session_course_fields(session_obj, c_res.first())


# R11-B fix: the audit-and-finalize response is the teacher's LIVE post-class
# list (the app maps body.records straight onto finalizedRecords), but unlike
# the history/detail routes it returned raw AttendanceRecord rows — with no
# users join, so student_name/roll_number stayed NULL and the teacher screen
# degraded to "Student 20" fallback names. Same enrichment the other two read
# routes perform; records carry no persistent name column (name is never
# stored, always joined from users).
async def _populate_record_student_details(
    session_obj: AttendanceSession, db: AsyncSession
) -> None:
    if not session_obj.records:
        return
    student_ids = {r.student_id for r in session_obj.records if r.student_id}
    if not student_ids:
        return
    u_res = await db.execute(
        select(User.id, User.roll_number, User.full_name).where(User.id.in_(student_ids))
    )
    user_map = {uid: (roll, fname) for uid, roll, fname in u_res.all()}
    for r in session_obj.records:
        u_info = user_map.get(r.student_id) if r.student_id else None
        if u_info is not None:
            r.roll_number, r.student_name = u_info


# Record or update a proxy violation record for a device
# Record proxy violation handling concurrent write races
async def _record_proxy_violation(
    db: AsyncSession,
    session_id: uuid.UUID,
    device_id: str,
    status: str,
    verification_method: str,
    remarks: str,
    student_id: Optional[uuid.UUID] = None,
    reported_neighbors: Optional[List[str]] = None,
    game_score: Optional[int] = None,
) -> Optional[AttendanceRecord]:
    stmt = select(AttendanceRecord).where(
        AttendanceRecord.session_id == session_id,
        AttendanceRecord.ble_device_id == device_id,
    )
    res = await db.execute(stmt)
    rec = res.scalars().first()
    if rec:
        rec.status = status
        rec.verification_method = verification_method
        rec.remarks = remarks
        if game_score is not None:
            rec.game_score = game_score if rec.game_score is None else max(rec.game_score, game_score)
        if student_id and not rec.student_id:
            rec.student_id = student_id
        if reported_neighbors is not None:
            rec.reported_neighbors = reported_neighbors
        return rec

    rec = AttendanceRecord(
        id=uuid.uuid4(),
        session_id=session_id,
        student_id=student_id,
        ble_device_id=device_id,
        status=status,
        verification_method=verification_method,
        affinity_score=0.00,
        reported_neighbors=reported_neighbors or [],
        remarks=remarks,
        game_score=game_score,
        recorded_at=datetime.now(timezone.utc),
    )
    try:
        async with db.begin_nested():
            db.add(rec)
            await db.flush()
    except IntegrityError as exc:
        logger.warning(f"Concurrent proxy insert collision for {device_id}: {exc}")
        res = await db.execute(stmt)
        rec = res.scalars().first()
        if rec:
            rec.status = status
            rec.verification_method = verification_method
            rec.remarks = remarks
            if game_score is not None:
                rec.game_score = game_score if rec.game_score is None else max(rec.game_score, game_score)
    return rec


# Commit proxy violations safely with error logging
async def _commit_proxy_violation(db: AsyncSession) -> None:
    try:
        await db.commit()
    except IntegrityError as exc:
        await db.rollback()
        logger.warning(f"Concurrent proxy violation commit collision: {exc}")


# Serializes concurrent finalize calls (a teacher tap racing the auto-finalize timer):
# the second caller blocks on the session row until the first commits, then re-reads the
# committed status so a duplicate finalize exits idempotently instead of double-inserting.
# SQLite (test environment) ignores FOR UPDATE; PostgreSQL enforces it.
async def _lock_session_for_finalize(db: AsyncSession, session_obj: AttendanceSession) -> AttendanceSession:
    lock_res = await db.execute(
        select(AttendanceSession.id).where(AttendanceSession.id == session_obj.id).with_for_update()
    )
    lock_res.scalars().first()
    fresh_status = (
        await db.execute(select(AttendanceSession.status).where(AttendanceSession.id == session_obj.id))
    ).scalar_one()
    session_obj.status = fresh_status
    return _attach_wire_salt(session_obj)


# Course Endpoints
# List available courses
@router.get("/courses", response_model=List[CourseResponse])
async def list_courses(
    request: Request,
    semester: Optional[int] = None,
    department: Optional[str] = None,
    program: Optional[str] = None,
    term_id: Optional[uuid.UUID] = None,
    college_code: Optional[str] = None,
    db: AsyncSession = Depends(get_db),
    current_user: Optional[User] = Depends(get_optional_user),
):
    await _get_or_create_mock_context(db)

    if current_user is not None:
        college = await get_college_for_user(db, current_user)
    else:
        college = await get_college_by_code_or_default(db, college_code)

    target_term_id = await resolve_college_display_term_id(db, college, term_id)
    if target_term_id is None:
        return conditional_json_response(request, [], List[CourseResponse])

    query = (
        select(Course)
        .options(selectinload(Course.units).selectinload(CourseUnit.topics))
        .where(Course.college_id == college.id, Course.term_id == target_term_id)
    )
    if semester is not None:
        query = query.where(Course.semester == semester)
    if department is not None:
        query = query.where(Course.department.ilike(f"%{department.strip()}%"))
    if program is not None:
        query = query.where(Course.program.ilike(f"%{program.strip()}%"))
    result = await db.execute(query.order_by(Course.semester.asc(), Course.course_code.asc()))
    return conditional_json_response(
        request,
        list(result.scalars().all()),
        List[CourseResponse],
    )


# Register a new course
@router.post("/courses", response_model=CourseResponse, status_code=status.HTTP_201_CREATED)
async def create_course(
    payload: CourseCreateRequest,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    course = Course(
        id=uuid.uuid4(),
        college_id=college.id,
        term_id=college.active_term_id,
        course_code=payload.course_code.strip().upper(),
        course_name=payload.course_name.strip(),
        teacher_id=current_user.id,
        program=payload.program,
        department=payload.department,
        semester=payload.semester,
        category=payload.category,
        course_type=payload.course_type,
        credits=payload.credits,
        periods_l=payload.periods_l,
        periods_t=payload.periods_t,
        periods_p=payload.periods_p,
    )
    db.add(course)
    try:
        await db.commit()
    except IntegrityError:
        await db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="A course with this course_code already exists",
        )
    await db.refresh(course)
    set_committed_value(course, "units", [])
    return course


# Get full syllabus for a specific course
@router.get("/courses/{course_id}/syllabus", response_model=List[CourseUnitResponse])
async def get_course_syllabus(
    course_id: uuid.UUID,
    request: Request,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    college = await get_college_for_user(db, current_user)
    course_res = await db.execute(
        select(Course).where(Course.id == course_id, Course.college_id == college.id)
    )
    course = course_res.scalars().first()
    if not course:
        raise HTTPException(status_code=404, detail="Course not found")

    res = await db.execute(
        select(CourseUnit)
        .options(selectinload(CourseUnit.topics))
        .where(CourseUnit.course_id == course_id)
        .order_by(CourseUnit.unit_number.asc())
    )
    return conditional_json_response(
        request,
        list(res.scalars().all()),
        List[CourseUnitResponse],
    )


# Add a syllabus unit to a course
@router.post(
    "/courses/{course_id}/units",
    response_model=CourseUnitResponse,
    status_code=status.HTTP_201_CREATED,
)
async def add_course_unit(
    course_id: uuid.UUID,
    payload: CourseUnitCreate,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    course_res = await db.execute(
        select(Course).where(Course.id == course_id, Course.college_id == college.id)
    )
    course = course_res.scalars().first()
    if not course:
        raise HTTPException(status_code=404, detail="Course not found")
    if course.term_id != college.active_term_id:
        raise HTTPException(status_code=409, detail="Archived semester courses are read-only")
    if course.teacher_id != current_user.id and current_user.role != "ADMIN":
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You are not authorized to modify this course syllabus",
        )

    existing = await db.execute(
        select(CourseUnit).where(
            CourseUnit.course_id == course_id,
            CourseUnit.unit_number == payload.unit_number,
        )
    )
    if existing.scalars().first():
        raise HTTPException(
            status_code=400,
            detail=f"Unit {payload.unit_number} already exists for this course",
        )

    unit = CourseUnit(
        id=uuid.uuid4(),
        course_id=course_id,
        unit_number=payload.unit_number,
        unit_title=payload.unit_title.strip(),
        teaching_hours=payload.teaching_hours,
    )
    db.add(unit)
    await db.flush()

    if payload.topics:
        for t in payload.topics:
            topic = UnitTopic(
                id=uuid.uuid4(),
                unit_id=unit.id,
                topic_order=t.topic_order,
                topic_name=t.topic_name.strip(),
            )
            db.add(topic)

    await db.commit()
    reloaded = await db.execute(
        select(CourseUnit)
        .options(selectinload(CourseUnit.topics))
        .where(CourseUnit.id == unit.id)
    )
    return reloaded.scalars().first()


# Add a topic to an existing syllabus unit
@router.post(
    "/courses/{course_id}/units/{unit_id}/topics",
    response_model=UnitTopicResponse,
    status_code=status.HTTP_201_CREATED,
)
async def add_unit_topic(
    course_id: uuid.UUID,
    unit_id: uuid.UUID,
    payload: UnitTopicCreate,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    unit_res = await db.execute(
        select(CourseUnit).where(CourseUnit.id == unit_id, CourseUnit.course_id == course_id)
    )
    unit = unit_res.scalars().first()
    if not unit:
        raise HTTPException(status_code=404, detail="Unit not found for this course")

    course_res = await db.execute(
        select(Course).where(Course.id == course_id, Course.college_id == college.id)
    )
    course = course_res.scalars().first()
    if not course:
        raise HTTPException(status_code=404, detail="Course not found")
    if course.term_id != college.active_term_id:
        raise HTTPException(status_code=409, detail="Archived semester courses are read-only")
    if course.teacher_id != current_user.id and current_user.role != "ADMIN":
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You are not authorized to modify this course syllabus",
        )

    topic = UnitTopic(
        id=uuid.uuid4(),
        unit_id=unit_id,
        topic_order=payload.topic_order,
        topic_name=payload.topic_name.strip(),
    )
    db.add(topic)
    try:
        await db.commit()
        await db.refresh(topic)
    except IntegrityError:
        await db.rollback()
        raise HTTPException(
            status_code=400,
            detail=f"Topic with order {payload.topic_order} already exists in this unit",
        )
    return topic


# List all past attendance sessions for a specific course (header summaries only)
@router.get("/courses/{course_id}/sessions", response_model=List[AttendanceSessionSummaryResponse])
async def list_course_sessions(
    course_id: uuid.UUID,
    request: Request,
    limit: int = Query(50, ge=1, le=200),
    offset: int = Query(0, ge=0),
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    course_res = await db.execute(
        select(Course).where(Course.id == course_id, Course.college_id == college.id)
    )
    course = course_res.scalars().first()
    if not course:
        raise HTTPException(status_code=404, detail="Course not found")
    # Same owner-gate policy as every other session endpoint: owner OR
    # DEVELOPER/ADMIN (dev/support tooling must read course sessions).
    user_role = (current_user.role or "").upper()
    if course.teacher_id != current_user.id and user_role not in ("DEVELOPER", "ADMIN"):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You are not authorized to view sessions for this course",
        )

    result = await db.execute(
        select(AttendanceSession)
        .where(
            AttendanceSession.course_id == course_id,
            AttendanceSession.status.notin_(("CANCELLED", "EXPIRED")),
        )
        .order_by(AttendanceSession.started_at.desc())
        .offset(offset)
        .limit(limit)
    )
    sessions = list(result.scalars().all())
    course_row = (
        course.course_code,
        course.course_name,
        course.program,
        course.department,
        course.semester,
        course.course_type,
    )
    for s in sessions:
        _hydrate_session_course_fields(s, course_row)
    return conditional_json_response(
        request,
        sessions,
        List[AttendanceSessionSummaryResponse],
    )


# List past attendance sessions for authenticated instructor (summary headers only)
@router.get("/sessions/history", response_model=List[AttendanceSessionSummaryResponse])
async def list_teacher_sessions_history(
    request: Request,
    limit: int = Query(50, ge=1, le=200),
    offset: int = Query(0, ge=0),
    term_id: Optional[uuid.UUID] = Query(default=None),
    db: AsyncSession = Depends(get_db),
    current_user: Optional[User] = Depends(get_optional_user),
):
    if not current_user:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Authentication required")

    user_role = (current_user.role or "").upper()
    if user_role not in ("TEACHER", "HOD", "DEVELOPER", "STAFF", "FACULTY", "ADMIN"):
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Only instructors can view session history")

    college = await get_college_for_user(db, current_user)
    target_term_id = await resolve_college_display_term_id(db, college, term_id)
    if target_term_id is None:
        return conditional_json_response(request, [], List[AttendanceSessionSummaryResponse])

    session_term_filter = (
        or_(AttendanceSession.term_id == target_term_id, AttendanceSession.term_id.is_(None))
        if term_id is None
        else AttendanceSession.term_id == target_term_id
    )
    query = (
        select(AttendanceSession)
        .where(
            or_(AttendanceSession.college_id == college.id, AttendanceSession.college_id.is_(None)),
            session_term_filter,
            AttendanceSession.teacher_id == current_user.id,
            AttendanceSession.status.notin_(("CANCELLED", "EXPIRED")),
        )
        .order_by(AttendanceSession.started_at.desc())
        .offset(offset)
        .limit(limit)
    )

    result = await db.execute(query)
    sessions = list(result.scalars().all())

    # Fetch only course display columns needed for history filtering/cards; never load records/users.
    course_ids = {s.course_id for s in sessions if s.course_id}
    course_map: dict[uuid.UUID, tuple] = {}
    if course_ids:
        c_res = await db.execute(
            select(
                Course.id,
                Course.course_code,
                Course.course_name,
                Course.program,
                Course.department,
                Course.semester,
                Course.course_type,
            ).where(Course.id.in_(course_ids))
        )
        course_map = {
            cid: (code, cname, cprog, cdept, csem, ctype)
            for cid, code, cname, cprog, cdept, csem, ctype in c_res.all()
        }
    for s in sessions:
        _hydrate_session_course_fields(s, course_map.get(s.course_id))

    return conditional_json_response(
        request,
        sessions,
        List[AttendanceSessionSummaryResponse],
    )


async def _resolve_session_course_target(
    db: AsyncSession,
    course_id: Optional[str],
    course_code: Optional[str],
    course_name: Optional[str],
    teacher_id: uuid.UUID,
    college_id: Optional[uuid.UUID] = None,
    term_id: Optional[uuid.UUID] = None,
) -> tuple[uuid.UUID, Course]:
    target_uuid = None
    if course_id:
        try:
            target_uuid = uuid.UUID(course_id)
        except (ValueError, AttributeError):
            target_uuid = None

    if target_uuid:
        c_stmt = select(Course).where(Course.id == target_uuid)
        if college_id is not None:
            c_stmt = c_stmt.where(Course.college_id == college_id)
        course_res = await db.execute(c_stmt)
        course = course_res.scalars().first()
        if course:
            return course.id, course

    raw_code = course_code or (course_id if not target_uuid else None) or "CS101"
    code_to_check = raw_code.strip()[:30].upper()
    course_obj = await _resolve_or_create_course(
        db,
        code_to_check,
        course_name=(course_name or "General Lecture & Attendance")[:200],
        teacher_id=teacher_id,
        new_course_id=target_uuid,
        college_id=college_id,
        term_id=term_id,
    )
    return course_obj.id, course_obj


def _roll_sort_key(roll: Optional[str], name: str) -> tuple[int, int, str, str]:
    digits = "".join(ch for ch in (roll or "") if ch.isdigit())
    if digits:
        return (0, int(digits), (roll or "").upper(), name.lower())
    return (1, 0, (roll or "").upper(), name.lower())


async def _load_roster_with_leaves(
    db: AsyncSession,
    program: Optional[str],
    semester: Optional[int],
    now_utc: datetime,
    target_date: Optional[date] = None,
    college: Optional[College] = None,
) -> list[tuple[User, Optional[LeaveApplication]]]:
    prog = (program or "").strip()
    if semester is None or not prog:
        return []
    stu_stmt = select(User).where(
        User.semester == semester,
        User.is_active.is_(True),
        User.role == "STUDENT",
    )
    if college is not None:
        stu_stmt = stu_stmt.where(User.college_id == college.id)
    candidates = await db.execute(stu_stmt)
    prog_key = _program_key(prog)
    students = [u for u in candidates.scalars().all() if _program_key(u.program) == prog_key]
    if not students:
        return []

    student_ids = [u.id for u in students]
    if target_date is not None:
        coverage = [and_(LeaveApplication.from_date <= target_date, LeaveApplication.to_date >= target_date)]
    else:
        session_date = now_utc.date()
        local_date = now_utc.astimezone(_college_timezone(college)).date()
        coverage = [and_(LeaveApplication.from_date <= session_date, LeaveApplication.to_date >= session_date)]
        if local_date != session_date:
            coverage.append(and_(LeaveApplication.from_date <= local_date, LeaveApplication.to_date >= local_date))
    leave_filters = [
        LeaveApplication.student_id.in_(student_ids),
        LeaveApplication.status == "APPROVED",
        or_(*coverage),
    ]
    if college is not None:
        leave_filters.append(LeaveApplication.college_id == college.id)
        if college.active_term_id is not None:
            leave_filters.append(LeaveApplication.term_id == college.active_term_id)
    leave_res = await db.execute(
        select(LeaveApplication).where(*leave_filters).order_by(LeaveApplication.created_at)
    )
    leave_by_student: dict[uuid.UUID, LeaveApplication] = {}
    check_dates_iso = (
        {target_date.isoformat()}
        if target_date is not None
        else {session_date.isoformat(), local_date.isoformat()}
    )
    for lr in leave_res.scalars().all():
        if lr.selected_dates and not any(d in lr.selected_dates for d in check_dates_iso):
            continue
        leave_by_student[lr.student_id] = lr

    students.sort(key=lambda u: _roll_sort_key(u.roll_number, u.full_name))
    return [(u, leave_by_student.get(u.id)) for u in students]


def _format_leave_remarks(leave_row: LeaveApplication) -> str:
    if leave_row.selected_dates and len(leave_row.selected_dates) > 1:
        dates = leave_row.selected_dates
        if len(dates) <= 3:
            return f"Approved leave {', '.join(dates)}"
        return f"Approved leave ({len(dates)} days)"
    range_text = (
        f"{leave_row.from_date.isoformat()}"
        if leave_row.from_date == leave_row.to_date
        else f"{leave_row.from_date.isoformat()}..{leave_row.to_date.isoformat()}"
    )
    return f"Approved leave {range_text}"


@router.get("/roster", response_model=List[RosterStudentItem])
async def get_eligible_roster(
    request: Request,
    program: Optional[str] = Query(None, max_length=50),
    semester: Optional[int] = Query(None, ge=1, le=20),
    course_id: Optional[str] = Query(None, max_length=64),
    attendance_date: Optional[date] = Query(None),
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    if college.semester_status != "ACTIVE" or college.active_term_id is None:
        return conditional_json_response(request, [], List[RosterStudentItem])
    eff_program = program
    eff_semester = semester
    if course_id and (not eff_program or eff_semester is None):
        try:
            cid = uuid.UUID(course_id)
            c_res = await db.execute(
                select(Course).where(Course.id == cid, Course.college_id == college.id)
            )
            c_obj = c_res.scalars().first()
            if c_obj:
                if not eff_program:
                    eff_program = c_obj.program
                if eff_semester is None:
                    eff_semester = c_obj.semester
        except ValueError:
            pass

    roster = await _load_roster_with_leaves(
        db,
        eff_program,
        eff_semester,
        datetime.now(timezone.utc),
        target_date=attendance_date,
        college=college,
    )
    items: list[RosterStudentItem] = []
    for u, leave_row in roster:
        items.append(
            RosterStudentItem(
                student_id=u.id,
                name=u.full_name,
                roll_number=u.roll_number,
                ble_device_id=user_device_key(u),
                approved_leave=leave_row is not None,
                leave_remarks=_format_leave_remarks(leave_row) if leave_row is not None else None,
            )
        )
    return conditional_json_response(request, items, List[RosterStudentItem])


@router.post(
    "/sessions/manual",
    response_model=AttendanceSessionResponse,
    status_code=status.HTTP_201_CREATED,
)
async def create_manual_attendance_session(
    payload: ManualSessionCreateRequest,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    target_course_id, course_obj = await _resolve_session_course_target(
        db,
        payload.course_id,
        payload.course_code,
        payload.course_name,
        current_user.id,
        college_id=college.id,
        term_id=college.active_term_id,
    )
    eligibility_program = (payload.course_program or (course_obj.program if course_obj else None) or "").strip() or None
    eligibility_semester = payload.course_semester if payload.course_semester is not None else (course_obj.semester if course_obj else None)
    eligibility_department = course_obj.department if course_obj else None

    now_utc = datetime.now(timezone.utc)
    local_tz = _college_timezone(college)
    today_local = now_utc.astimezone(local_tz).date()
    if payload.session_dates:
        target_dates: list[Optional[date]] = sorted(set(payload.session_dates))
    elif payload.session_date is not None:
        target_dates = [payload.session_date]
    else:
        target_dates = [None]

    present_ids = set(payload.present_student_ids or [])
    parsed_cls, parsed_batch, parsed_unit, parsed_topic = _parse_packed_course_name(payload.course_name)
    session_class_type = _clean_meta_text(payload.class_type, 30) or parsed_cls
    session_batch_type = _clean_meta_text(payload.batch_type, 30) or parsed_batch
    session_unit = _clean_meta_text(payload.unit, 64) or parsed_unit
    session_topic_covered = _clean_meta_text(payload.topic_covered) or parsed_topic

    # Batch-fetch eligible students & approved leaves ONCE for all target_dates instead of N+1 queries.
    roster_students: list[User] = []
    leaves_by_student_id: dict[uuid.UUID, list[LeaveApplication]] = defaultdict(list)
    eff_prog = (eligibility_program or "").strip()
    if eff_prog and eligibility_semester is not None:
        stu_res = await db.execute(
            select(User).where(
                User.college_id == college.id,
                User.semester == eligibility_semester,
                User.is_active.is_(True),
                User.role == "STUDENT",
            )
        )
        prog_key = _program_key(eff_prog)
        roster_students = [u for u in stu_res.scalars().all() if _program_key(u.program) == prog_key]
        roster_students.sort(key=lambda u: _roll_sort_key(u.roll_number, u.full_name))
        if roster_students:
            student_ids = [u.id for u in roster_students]
            dated_targets = [d for d in target_dates if d is not None]
            if dated_targets:
                min_d, max_d = min(dated_targets), max(dated_targets)
                coverage = [and_(LeaveApplication.from_date <= max_d, LeaveApplication.to_date >= min_d)]
            else:
                utc_d = now_utc.date()
                loc_d = today_local
                min_d, max_d = min(utc_d, loc_d), max(utc_d, loc_d)
                coverage = [and_(LeaveApplication.from_date <= max_d, LeaveApplication.to_date >= min_d)]
            leave_filters = [
                LeaveApplication.student_id.in_(student_ids),
                LeaveApplication.college_id == college.id,
                LeaveApplication.status == "APPROVED",
                *coverage,
            ]
            if college.active_term_id is not None:
                leave_filters.append(LeaveApplication.term_id == college.active_term_id)
            leave_res = await db.execute(
                select(LeaveApplication).where(*leave_filters).order_by(LeaveApplication.created_at)
            )
            for lr in leave_res.scalars().all():
                leaves_by_student_id[lr.student_id].append(lr)

    last_session: Optional[AttendanceSession] = None
    last_records: list[AttendanceRecord] = []

    for target_date in target_dates:
        if target_date is not None and target_date != today_local:
            session_ts = datetime(target_date.year, target_date.month, target_date.day, 12, 0, 0, tzinfo=local_tz).astimezone(timezone.utc)
            check_dates = (target_date,)
        else:
            session_ts = now_utc
            check_dates = (now_utc.date(), today_local) if today_local != now_utc.date() else (now_utc.date(),)

        roster: list[tuple[User, Optional[LeaveApplication]]] = []
        for u in roster_students:
            matched_leave: Optional[LeaveApplication] = None
            for lr in leaves_by_student_id.get(u.id, ()):
                if lr.selected_dates:
                    if any(d.isoformat() in lr.selected_dates for d in check_dates):
                        matched_leave = lr
                elif any(lr.from_date <= d <= lr.to_date for d in check_dates):
                    matched_leave = lr
            roster.append((u, matched_leave))

        session = AttendanceSession(
            id=uuid.uuid4(),
            college_id=college.id,
            term_id=college.active_term_id,
            course_id=target_course_id,
            teacher_id=current_user.id,
            session_token=secrets.token_hex(2).upper(),
            session_salt=secrets.token_hex(16),
            eligibility_program=eligibility_program,
            eligibility_department=eligibility_department,
            eligibility_semester=eligibility_semester,
            class_type=session_class_type,
            batch_type=session_batch_type,
            unit=session_unit,
            topic_covered=session_topic_covered,
            status="COMPLETED",
            total_enrolled=len(roster),
            rssi_cutoff=RSSI_CUTOFF_DEFAULT,
            started_at=session_ts,
            ended_at=session_ts,
            audit_run_at=None,
        )
        db.add(session)
        await db.flush()

        created_records: list[AttendanceRecord] = []
        for u, leave_row in roster:
            is_present = u.id in present_ids
            if is_present:
                rec_status = "VERIFIED"
                rec_method = "MANUAL_OVERRIDE"
                rec_score = 1.0
                rec_remarks = "Marked present manually"
            elif leave_row is not None:
                rec_status = "LEAVE"
                rec_method = "APPROVED_LEAVE"
                rec_score = 0.0
                rec_remarks = _format_leave_remarks(leave_row)
            else:
                rec_status = "ABSENT"
                rec_method = "NONE"
                rec_score = 0.0
                rec_remarks = "Marked absent manually"

            rec = AttendanceRecord(
                id=uuid.uuid4(),
                session_id=session.id,
                student_id=u.id,
                ble_device_id=user_device_key(u),
                status=rec_status,
                verification_method=rec_method,
                affinity_score=rec_score,
                reported_neighbors=[],
                remarks=rec_remarks,
                recorded_at=session_ts,
            )
            db.add(rec)
            created_records.append(rec)

        await _recompute_session_counters(session, db)
        last_session = session
        last_records = created_records

    await db.commit()
    assert last_session is not None
    await db.refresh(last_session)
    set_committed_value(last_session, "records", last_records)
    await _populate_course_metadata(last_session, db)
    await _populate_record_student_details(last_session, db)
    _attach_wire_salt(last_session)
    return last_session


# Create an attendance session
@router.post(
    "/sessions",
    response_model=AttendanceSessionResponse,
    status_code=status.HTTP_201_CREATED,
)
async def create_attendance_session(
    payload: SessionCreateRequest,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    target_course_id, course_obj = await _resolve_session_course_target(
        db,
        payload.course_id,
        payload.course_code,
        payload.course_name,
        current_user.id,
        college_id=college.id,
        term_id=college.active_term_id,
    )

    eligibility_program = (payload.course_program or (course_obj.program if course_obj else None) or "").strip() or None
    eligibility_semester = payload.course_semester if payload.course_semester is not None else (course_obj.semester if course_obj else None)
    eligibility_department = course_obj.department if course_obj else None

    roster_enrolled = payload.total_enrolled
    roster_matched_roll_count = 0
    if (not roster_enrolled) and eligibility_semester is not None and (eligibility_program or "").strip():
        candidates = await db.execute(
            select(User.roll_number, User.program).where(
                User.college_id == college.id,
                User.semester == eligibility_semester,
                User.is_active.is_(True),
                User.role == "STUDENT",
            )
        )
        elig_prog_key = _program_key(eligibility_program)
        matched_rows = [
            roll for roll, prog in candidates.all()
            if _program_key(prog) == elig_prog_key
        ]
        roster_enrolled = len(matched_rows)
        roster_matched_roll_count = sum(1 for roll in matched_rows if roll)

    # Expire previous active sessions for this course created by current teacher
    active_check = await db.execute(
        select(AttendanceSession).where(
            AttendanceSession.college_id == college.id,
            AttendanceSession.course_id == target_course_id,
            AttendanceSession.teacher_id == current_user.id,
            AttendanceSession.status == "ACTIVE",
        )
    )
    existing_active = active_check.scalars().all()
    now_utc = datetime.now(timezone.utc)
    for stale in existing_active:
        is_stale = _is_session_stale(stale.started_at, minutes=2)
        stale.status = "EXPIRED" if is_stale else "CANCELLED"
        stale.ended_at = now_utc
    if existing_active:
        await db.commit()

    token_conflict_res = await db.execute(
        select(AttendanceSession).where(
            AttendanceSession.college_id == college.id,
            AttendanceSession.session_token == payload.session_token,
            AttendanceSession.status == "ACTIVE",
        )
    )
    if token_conflict_res.scalars().first():
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"Session ID '{payload.session_token}' is already in use by an active session — pick a new session ID",
        )

    # Dynamic RSSI calibration from completed/overridden sessions for this course.
    session_rssi_cutoff = RSSI_CUTOFF_DEFAULT
    if course_obj is not None:
        session_rssi_cutoff = await calibrate_course_rssi_cutoff(course_obj, db)

    # Save new active attendance session (with eligibility snapshot for the
    # student class-binding gate). H5: server generates canonical salt;
    # client-supplied value is ignored. Wire salt is derived for the beacon.
    parsed_cls, parsed_batch, parsed_unit, parsed_topic = _parse_packed_course_name(payload.course_name)
    session_class_type = _clean_meta_text(payload.class_type, 30) or parsed_cls
    session_batch_type = _clean_meta_text(payload.batch_type, 30) or parsed_batch
    session_unit = _clean_meta_text(payload.unit, 64) or parsed_unit
    session_topic_covered = _clean_meta_text(payload.topic_covered) or parsed_topic

    canonical_salt = secrets.token_hex(16)
    started_at = datetime.now(timezone.utc)
    session = AttendanceSession(
        id=uuid.uuid4(),
        college_id=college.id,
        term_id=college.active_term_id,
        course_id=target_course_id,
        teacher_id=current_user.id,
        session_token=payload.session_token,
        session_salt=canonical_salt,
        eligibility_program=eligibility_program,
        eligibility_department=eligibility_department,
        eligibility_semester=eligibility_semester,
        class_type=session_class_type,
        batch_type=session_batch_type,
        unit=session_unit,
        topic_covered=session_topic_covered,
        status="ACTIVE",
        total_enrolled=roster_enrolled,
        rssi_cutoff=session_rssi_cutoff,
        started_at=started_at,
        game_starts_at=started_at + timedelta(seconds=10),
        game_ends_at=started_at + timedelta(seconds=32),
    )
    db.add(session)
    try:
        await db.commit()
    except IntegrityError:
        # R-concurrency: a concurrent create committed the same ACTIVE token
        # between our pre-insert SELECT and this commit — the partial unique
        # index rejected us. Re-check to confirm the collision (any other
        # IntegrityError re-raises): same 409 the pre-insert check produces.
        await db.rollback()
        conflict_res = await db.execute(
            select(AttendanceSession).where(
                AttendanceSession.college_id == college.id,
                AttendanceSession.session_token == payload.session_token,
                AttendanceSession.status == "ACTIVE",
            )
        )
        if conflict_res.scalars().first():
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"Session ID '{payload.session_token}' is already in use by an active session — pick a new session ID",
            )
        raise
    await db.refresh(session)
    set_committed_value(session, "records", [])

    await _populate_course_metadata(session, db)

    # Register event-driven audit/lock schedule (no DB polling).
    try:
        await register_session_schedule(str(session.id), session.started_at, session.game_ends_at)
    except Exception:
        logger.warning("Failed to register audit schedule for session %s", session.id)

    # M9 (audit): never log gate material — token/salt in container logs
    # defeats the BLE-range assumption (anyone with log access gets the gate).
    logger.info(f"[Session Created] ID: {session.id}, Course: {session.course_code}")
    # Roster diagnostic: the enrolled count is DERIVED from the eligibility
    # snapshot (semester + program) over active STUDENT accounts — the teacher
    # app sends no roster. Only the COUNT is logged: individual roll numbers
    # are PII and were sitting in Render's retained logs for no runtime
    # benefit.
    if roster_matched_roll_count:
        logger.info(
            "[Roster] Derived total_enrolled=%d for program=%r semester=%r (%d matched active STUDENT accounts)",
            roster_enrolled, eligibility_program, eligibility_semester,
            roster_matched_roll_count,
        )
    _attach_wire_salt(session)
    return session


# Pre-latch room check: counts currently ACTIVE non-stale sessions the student is eligible for.
# Placed before /sessions/{session_id} routes so FastAPI matches the literal path first.
@router.get("/sessions/active-eligible", response_model=EligibleSessionCountResponse)
async def get_active_eligible_session_count(
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    college = await get_college_for_user(db, current_user)
    res = await db.execute(
        select(AttendanceSession).where(
            AttendanceSession.college_id == college.id,
            AttendanceSession.status == "ACTIVE",
        )
    )
    eligible = sum(
        1
        for sess in res.scalars().all()
        if not _is_session_stale(sess.started_at, minutes=5)
        and student_eligibility_detail(sess, current_user) is None
    )
    return EligibleSessionCountResponse(eligible_count=eligible)


# Student join preflight (latch-time): eligibility + salt + authoritative schedule
@router.post("/sessions/{session_id}/join", response_model=SessionJoinResponse)
async def join_attendance_session(
    session_id: str,
    payload: SessionJoinRequest,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    server_time = datetime.now(timezone.utc)
    session_obj = await _resolve_session(session_id, db, college_id=college.id)
    if not session_obj:
        raise HTTPException(status_code=404, detail="Attendance session not found")
    if session_obj.college_id is not None and session_obj.college_id != college.id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You don't belong to this class session")
    if session_obj.status == "CANCELLED":
        raise HTTPException(status_code=400, detail="Attendance session has been cancelled")
    if session_obj.status in ("COMPLETED", "EXPIRED"):
        raise HTTPException(status_code=410, detail="Attendance session is no longer active")
    if session_obj.status != "ACTIVE":
        raise HTTPException(status_code=400, detail="Attendance session is not active")
    if _is_session_stale(session_obj.started_at, minutes=5):
        raise HTTPException(status_code=400, detail="Attendance session has expired")
    if session_obj.game_starts_at is None or session_obj.game_ends_at is None:
        raise HTTPException(status_code=400, detail="Session uses old timing — restart class")

    # Brute-force budget (per account): the wire salt gate is only 16 bits, so
    # an unthrottled /join would let an off-site student discover the in-room
    # salt by enumeration and then check in remotely.
    if not await join_rate_limiter.check(f"{session_obj.id}:{current_user.id}"):
        raise HTTPException(status_code=429, detail="Too many join attempts — wait a moment")

    provided_salt = (payload.session_salt or "").strip().upper()
    expected_salts = valid_wire_salts(session_obj)
    salt_ok = bool(provided_salt) and any(secrets.compare_digest(provided_salt, w) for w in expected_salts)
    if not salt_ok:
        logger.warning("[Join Gate] Session %s: salt mismatch for user %s", session_obj.id, current_user.id)
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="In-room beacon verification failed")

    eligibility_detail = student_eligibility_detail(session_obj, current_user)
    if eligibility_detail:
        logger.warning("[Join Gate] Session %s: ineligible user %s — %s", session_obj.id, current_user.id, eligibility_detail)
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You don't belong to this class session")

    return SessionJoinResponse(
        game_starts_at=session_obj.game_starts_at,
        game_ends_at=session_obj.game_ends_at,
        server_time=server_time,
        rssi_cutoff=clamp_rssi_cutoff(getattr(session_obj, "rssi_cutoff", None)),
    )


# Cancel an attendance session
@router.post("/sessions/{session_id}/cancel", response_model=AttendanceSessionResponse)
async def cancel_attendance_session(
    session_id: uuid.UUID,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    result = await db.execute(
        select(AttendanceSession).where(
            AttendanceSession.id == session_id,
            AttendanceSession.college_id == college.id,
        )
    )
    session_obj = result.scalars().first()
    if not session_obj:
        raise HTTPException(status_code=404, detail="Attendance session not found")
    if session_obj.teacher_id != current_user.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You can only cancel your own attendance sessions",
        )

    # Serialize against concurrent finalize calls: a cancel racing an in-flight finalize must
    # observe the committed result instead of flipping a just-finalized session to CANCELLED
    session_obj = await _lock_session_for_finalize(db, session_obj)
    if session_obj.status == "COMPLETED":
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Cannot cancel an attendance session that has already been finalized/completed",
        )
    # Build cancelled response snapshot before removing the session and child rows from DB
    await _populate_course_metadata(session_obj, db)
    session_obj.status = "CANCELLED"
    session_obj.ended_at = datetime.now(timezone.utc)
    set_committed_value(session_obj, "records", [])
    response_payload = AttendanceSessionResponse.model_validate(_attach_wire_salt(session_obj))

    # Permanently delete cancelled session along with any records from DB
    await db.execute(
        delete(AttendanceRecord).where(AttendanceRecord.session_id == session_obj.id)
    )
    await db.execute(
        delete(AttendanceSession).where(AttendanceSession.id == session_obj.id)
    )
    await db.commit()

    # Discard volatile in-RAM state so a cancelled session leaves nothing behind
    face_registry.clear_session(str(session_id))
    await unregister_session_schedule(str(session_id))

    logger.info(f"[Session Cancelled & Deleted] Session: {session_id}")
    return response_payload


# Finalize attendance session (idempotent wrapper; engine runs server-side at t=37.5/lock)
@router.post(
    "/sessions/{session_id}/finalize",
    response_model=AttendanceSessionResponse,
)
async def finalize_attendance_session(
    session_id: str,
    payload: SessionFinalizeRequest,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    session_obj = await _resolve_session(session_id, db, college_id=college.id)
    if not session_obj:
        raise HTTPException(status_code=404, detail="Attendance session not found")
    if session_obj.college_id is not None and session_obj.college_id != college.id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Session belongs to another college")
    if session_obj.term_id is not None and college.active_term_id is not None and session_obj.term_id != college.active_term_id:
        raise HTTPException(status_code=409, detail="Archived semester sessions cannot be modified")
    user_role = (current_user.role or "").upper()
    if session_obj.teacher_id != current_user.id and user_role not in ("DEVELOPER", "ADMIN"):
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You can only finalize your own attendance sessions")
    if session_obj.status == "CANCELLED":
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Cannot finalize a cancelled session")

    # Compatibility: ingest client-provided records before server audit/lock.
    if payload and getattr(payload, "records", None):
        existing_res = await db.execute(
            select(AttendanceRecord).where(AttendanceRecord.session_id == session_obj.id)
        )
        existing_recs = list(existing_res.scalars().all())
        by_device = {r.ble_device_id.upper(): r for r in existing_recs if r.ble_device_id}
        by_student = {r.student_id: r for r in existing_recs if r.student_id}

        for item in payload.records:
            device_id = (item.ble_device_id or "").strip().upper()
            if not device_id:
                continue
            rec = by_device.get(device_id)
            if rec is None and item.student_id:
                rec = by_student.get(item.student_id)
            record_status = getattr(item, "status", None) or "UNVERIFIED"
            if record_status == "VERIFIED_PRESENT":
                record_status = "VERIFIED"
            if rec is None:
                rec = AttendanceRecord(
                    id=uuid.uuid4(), session_id=session_obj.id, student_id=item.student_id,
                    ble_device_id=device_id, status=record_status,
                    verification_method=getattr(item, "verification_method", "NONE") or "NONE",
                    affinity_score=float(getattr(item, "affinity_score", 0.0) or 0.0),
                    bridge_device_id=(item.bridge_device_id.upper() if getattr(item, "bridge_device_id", None) else None),
                    reported_neighbors=getattr(item, "reported_neighbors", None) or [],
                    remarks=getattr(item, "remarks", None),
                    game_score=getattr(item, "game_score", None),
                    recorded_at=datetime.now(timezone.utc),
                )
                db.add(rec)
                by_device[device_id] = rec
                if item.student_id:
                    by_student[item.student_id] = rec
            else:
                if rec.status not in FROZEN_SECURITY_STATUSES:
                    rec.status = record_status
                    rec.verification_method = getattr(item, "verification_method", rec.verification_method) or rec.verification_method
                    rec.affinity_score = float(getattr(item, "affinity_score", rec.affinity_score) or 0.0)
                    if getattr(item, "remarks", None) is not None:
                        rec.remarks = item.remarks
                    if getattr(item, "reported_neighbors", None) is not None:
                        rec.reported_neighbors = item.reported_neighbors
                    if getattr(item, "game_score", None) is not None:
                        gs = item.game_score
                        rec.game_score = gs if rec.game_score is None else max(rec.game_score, gs)
                if item.student_id and not rec.student_id:
                    rec.student_id = item.student_id
                    by_student[item.student_id] = rec
        try:
            await db.commit()
        except Exception:
            await db.rollback()

    try:
        await svc_run_engine_audit(session_obj.id, db)
        await svc_lock_session(session_obj.id, db)
    except HTTPException:
        raise
    except Exception as e:
        logger.warning("Finalize wrapper failed for session %s: %s", session_id, e)
        raise HTTPException(status_code=500, detail="Failed to finalize session")

    session_obj = await _resolve_session(session_id, db)
    if not session_obj:
        raise HTTPException(status_code=404, detail="Attendance session not found")
    final_recs = await db.execute(select(AttendanceRecord).where(AttendanceRecord.session_id == session_obj.id))
    set_committed_value(session_obj, "records", list(final_recs.scalars().all()))
    await _populate_course_metadata(session_obj, db)
    await _populate_record_student_details(session_obj, db)
    await unregister_session_schedule(str(session_obj.id))
    return _attach_wire_salt(session_obj)


async def _validate_student_session_submission(
    session_id: str,
    session_salt: Optional[str],
    normalized_neighbors: list[str],
    db: AsyncSession,
    current_user: User,
) -> tuple[uuid.UUID, str, str, str, Optional[datetime], Optional[datetime], uuid.UUID, Optional[str]]:
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    session_obj = await _resolve_session(session_id, db, college_id=college.id)
    if not session_obj:
        raise HTTPException(status_code=404, detail="Attendance session not found")
    if session_obj.college_id is not None and session_obj.college_id != college.id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You don't belong to this class session")
    if session_obj.status == "CANCELLED":
        raise HTTPException(status_code=400, detail="Attendance session has been cancelled")
    if session_obj.status not in ("ACTIVE", "COMPLETED"):
        raise HTTPException(status_code=400, detail="Attendance session is not active")
    if session_obj.status == "ACTIVE" and _is_session_stale(session_obj.started_at, minutes=5):
        session_obj.status = "EXPIRED"
        session_obj.ended_at = datetime.now(timezone.utc)
        await db.commit()
        face_registry.clear_session(str(session_obj.id))
        await unregister_session_schedule(str(session_obj.id))
        raise HTTPException(status_code=400, detail="Attendance session has expired")

    # Hard cutover: legacy sessions without schedule cannot use new pipeline.
    if session_obj.game_starts_at is None or session_obj.game_ends_at is None:
        raise HTTPException(status_code=400, detail="Session uses old timing — restart class")

    # Lock window: started_at + 40s. After lock, reject.
    started = session_obj.started_at
    if started and started.tzinfo is None:
        started = started.replace(tzinfo=timezone.utc)
    if started and (datetime.now(timezone.utc) - started).total_seconds() >= 40 and session_obj.status == "COMPLETED":
        raise HTTPException(status_code=400, detail="Session finalized")

    user_id = current_user.id
    user_roll = current_user.roll_number
    user_role = (current_user.role or "").upper()
    session_uuid = session_obj.id
    session_status = session_obj.status
    session_started_at = started
    session_audit_run_at = session_obj.audit_run_at
    eligibility_detail = student_eligibility_detail(session_obj, current_user)
    student_key = user_device_key(current_user)

    if eligibility_detail:
        await _record_proxy_violation(
            db=db, session_id=session_uuid, device_id=student_key,
            status="SPOOFER_REJECTED", verification_method="ELIGIBILITY_REJECTED",
            remarks=eligibility_detail, student_id=user_id,
            reported_neighbors=normalized_neighbors,
        )
        await _commit_proxy_violation(db)
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=eligibility_detail)

    if not await submit_rate_limiter.check(str(session_uuid), str(user_id)):
        raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail="Too many check-in submissions for this session; resubmit shortly")

    provided_salt = (session_salt or "").strip().upper()
    expected_salts = valid_wire_salts(session_obj)
    salt_ok = bool(provided_salt) and any(secrets.compare_digest(provided_salt, w) for w in expected_salts)
    if not salt_ok:
        await _record_proxy_violation(
            db=db, session_id=session_uuid, device_id=student_key,
            status="SPOOFER_REJECTED", verification_method="SALT_REJECTED",
            remarks="Remote check-in blocked: in-room beacon salt mismatch",
            student_id=user_id, reported_neighbors=normalized_neighbors,
        )
        await _commit_proxy_violation(db)
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Nice try lil bro")

    return (
        session_uuid,
        session_status,
        student_key,
        user_role,
        session_started_at,
        session_audit_run_at,
        user_id,
        user_roll,
    )


async def _evaluate_face_submission(
    *,
    db: AsyncSession,
    session_uuid: uuid.UUID,
    student_key: str,
    raw_roll: str,
    user_id: uuid.UUID,
    raw_face_bytes: Optional[bytes],
    primary_b64: Optional[str],
    backup_b64: Optional[str],
    cluster_peers: set[str],
    normalized_neighbors: list[str],
    precheck_only: bool,
) -> tuple[Optional[FaceCheckResult], bool]:
    # Precheck fast path during final /submit-neighbors: Frame 1 already verified at R3 timeout.
    if not precheck_only:
        precheck = face_registry.get_precheck(str(session_uuid), student_key)
        if precheck and precheck.get("passed"):
            dup_res = await asyncio.to_thread(
                face_registry.recheck_cluster_for_precheck,
                str(session_uuid),
                student_key,
                cluster_peers,
            )
            if dup_res is not None and dup_res.is_duplicate:
                await _record_proxy_violation(
                    db=db, session_id=session_uuid, device_id=student_key,
                    status="DUPLICATE_FACE_PROXY", verification_method="FACE_BIOMETRIC_MATCH",
                    remarks=dup_res.remarks, student_id=user_id,
                    reported_neighbors=normalized_neighbors,
                )
                await _commit_proxy_violation(db)
                raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=f"Biometric proxy rejected: {dup_res.remarks}")
            return (
                FaceCheckResult(
                    is_duplicate=False,
                    has_human_face=True,
                    similarity_score=precheck["similarity_score"],
                    remarks=f"{precheck['remarks']} [precheck]",
                    passed=True,
                ),
                False,
            )

    if raw_face_bytes is None and not primary_b64 and not backup_b64:
        return None, False

    # Single FaceEnrollment load per check-in + strict pre-inference release
    # of the DB pool connection so queued inference never holds asyncpg slots.
    enrollment_row = await face_enrollment.load_enrollment(db, user_id)
    enrollment_profile = face_enrollment.snapshot_verification_profile(
        enrollment_row,
        expected_dim=face_registry.engine.embed_dim,
    )
    await db.commit()

    async def _extract_capture_input(raw_bytes_arg, b64_arg):
        clean = (b64_arg or "").strip()
        if "," in clean:
            clean = clean.split(",", 1)[1].strip()
        try:
            img_bytes = raw_bytes_arg if raw_bytes_arg is not None else base64.b64decode(clean)
        except Exception as decode_err:
            return None, False, None, f"Failed to decode face image: {decode_err}", {}
        cap = await asyncio.to_thread(face_registry.engine.extract_capture, img_bytes)
        return img_bytes, cap.has_face, cap.embedding, cap.remark, cap.metadata()

    backup_evaluated = False
    if raw_face_bytes is not None or primary_b64:
        decode_bytes, has_face, live_embedding, face_remark, capture_meta = await _extract_capture_input(
            raw_face_bytes, primary_b64
        )
    else:
        backup_evaluated = True
        decode_bytes, has_face, live_embedding, face_remark, capture_meta = await _extract_capture_input(
            None, backup_b64
        )

    # Lazy rescue for NO_FACE_DETECTED: only decode backup if primary failed face detection
    if not precheck_only and (not has_face or live_embedding is None) and backup_b64 and not backup_evaluated:
        backup_evaluated = True
        b_bytes, b_has_face, b_emb, b_remark, b_meta = await _extract_capture_input(None, backup_b64)
        if b_has_face and b_emb is not None:
            decode_bytes, has_face, live_embedding, face_remark, capture_meta = (
                b_bytes, b_has_face, b_emb, b_remark, b_meta
            )

    if not has_face or live_embedding is None:
        if precheck_only:
            msg = face_remark or "No human face detected"
            face_registry.record_precheck(
                str(session_uuid), student_key,
                passed=False, is_duplicate=False, similarity_score=0.0, remarks=msg,
            )
            return FaceCheckResult(is_duplicate=False, has_human_face=False, remarks=msg, passed=False), True
        await _record_proxy_violation(
            db=db, session_id=session_uuid, device_id=student_key,
            status="NO_FACE_DETECTED", verification_method="FACE_BIOMETRIC_FAILED",
            remarks=face_remark or "REJECTED: No human face detected", student_id=user_id,
            reported_neighbors=normalized_neighbors,
        )
        await _commit_proxy_violation(db)
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=f"Biometric proxy rejected: {face_remark}")

    if enrollment_profile is not None:
        # Closed-set 1:1 path runs strictly on snapshotted vectors (no extra DB query).
        ref_vecs, student_threshold, centroid_vec = enrollment_profile
        matched, best_sim, student_threshold = face_enrollment.verify_1to1_vectors(
            ref_vecs, student_threshold, live_embedding, centroid=centroid_vec
        )
        used_backup_rescue = False
        if not precheck_only and not matched and backup_b64 and not backup_evaluated:
            backup_evaluated = True
            b_bytes, b_has_face, b_emb, _, b_meta = await _extract_capture_input(None, backup_b64)
            if b_has_face and b_emb is not None:
                b_matched, b_sim, _ = face_enrollment.verify_1to1_vectors(
                    ref_vecs, student_threshold, b_emb, centroid=centroid_vec
                )
                if b_matched or b_sim > best_sim:
                    matched = b_matched
                    best_sim = b_sim
                    live_embedding = b_emb
                    capture_meta = b_meta
                    decode_bytes = b_bytes
                    used_backup_rescue = b_matched
        if matched:
            adapt_gate = face_enrollment.adaptation_gate(
                student_threshold,
                vec_dim=face_registry.engine.embed_dim,
            )
            if best_sim >= adapt_gate:
                await face_enrollment.harvest(
                    db, user_id, live_embedding, meta=capture_meta, row=enrollment_row
                )
                if precheck_only:
                    await db.commit()
            rescue_note = " via backup frame" if used_backup_rescue else ""
            remark = f"1:1 FACE VERIFIED{rescue_note} against enrolled reference (similarity: {best_sim:.3f}, gate: {student_threshold:.3f})"
            if precheck_only:
                face_registry.record_precheck(
                    str(session_uuid), student_key,
                    passed=True, is_duplicate=False, similarity_score=best_sim, remarks=remark,
                )
            return FaceCheckResult(
                is_duplicate=False,
                has_human_face=True,
                similarity_score=best_sim,
                remarks=remark,
                passed=True,
            ), True

        m_blur = float(capture_meta.get("blur", 0.0) or 0.0)
        m_yaw = float(capture_meta.get("yaw", 0.0) or 0.0)
        m_exp = float(capture_meta.get("exposure", 0.0) or 0.0)
        m_rescued = bool(capture_meta.get("was_rescued", False))
        diag = (
            f"sim {best_sim:.3f}, gate {student_threshold:.3f} | "
            f"{face_registry.engine.head}/{face_registry.engine.embed_dim}d "
            f"blur={m_blur:.0f} yaw={m_yaw:.2f} exp={m_exp:.0f} rescued={m_rescued}"
        )
        if precheck_only:
            face_registry.record_precheck(
                str(session_uuid), student_key,
                passed=False, is_duplicate=False, similarity_score=best_sim, remarks=diag,
            )
            return FaceCheckResult(
                is_duplicate=False,
                has_human_face=True,
                similarity_score=best_sim,
                remarks=diag,
                passed=False,
            ), True

        logger.warning("[Face1to1Mismatch] session=%s student=%s %s", session_uuid, user_id, diag)
        face_registry.record_mismatch(
            session_id=str(session_uuid),
            student_key=student_key,
            roll_number=raw_roll,
            raw_bytes=decode_bytes,
            similarity_score=best_sim,
            threshold=student_threshold,
            remarks=diag,
        )
        await _record_proxy_violation(
            db=db, session_id=session_uuid, device_id=student_key,
            status="IDENTITY_MISMATCH_REVIEW", verification_method="FACE_1TO1_MISMATCH",
            remarks=f"1:1 face mismatch vs enrolled reference ({diag}) — held for teacher review",
            student_id=user_id, reported_neighbors=normalized_neighbors,
        )
        await _commit_proxy_violation(db)
        return FaceCheckResult(
            is_duplicate=False,
            has_human_face=True,
            similarity_score=best_sim,
            remarks=f"1:1 IDENTITY MISMATCH vs enrolled reference ({diag}) — held for teacher review",
            passed=False,
        ), True

    # Unenrolled path: during R3 precheck pass cluster_peers=set() so distant threshold (0.68) applies.
    reg_result = await asyncio.to_thread(
        face_registry.register_and_check,
        session_id=str(session_uuid),
        student_key=student_key,
        roll_number=raw_roll,
        face_base64=primary_b64,
        face_bytes=decode_bytes,
        cluster_peers=set() if precheck_only else cluster_peers,
        embedding=live_embedding,
    )
    if reg_result.is_duplicate:
        if precheck_only:
            face_registry.record_precheck(
                str(session_uuid), student_key,
                passed=False, is_duplicate=True,
                similarity_score=reg_result.similarity_score, remarks=reg_result.remarks,
            )
            reg_result.passed = False
            return reg_result, True
        await _record_proxy_violation(
            db=db, session_id=session_uuid, device_id=student_key,
            status="DUPLICATE_FACE_PROXY", verification_method="FACE_BIOMETRIC_MATCH",
            remarks=reg_result.remarks, student_id=user_id,
            reported_neighbors=normalized_neighbors,
        )
        await _commit_proxy_violation(db)
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=f"Biometric proxy rejected: {reg_result.remarks}")

    if reg_result.embedding is not None:
        await face_enrollment.harvest(
            db, user_id, reg_result.embedding, meta=capture_meta, row=enrollment_row
        )
        if precheck_only:
            await db.commit()
    reg_result.passed = True
    if precheck_only:
        face_registry.record_precheck(
            str(session_uuid), student_key,
            passed=True, is_duplicate=False,
            similarity_score=reg_result.similarity_score, remarks=reg_result.remarks,
        )
    return reg_result, True


# R3 early face pre-verification: checks Frame 1 mid-game and caches result for /submit-neighbors.
@router.post(
    "/sessions/{session_id}/submit-face",
    response_model=FacePrecheckResponse,
    status_code=status.HTTP_200_OK,
)
async def submit_early_face_precheck(
    session_id: str,
    request: Request,
    payload: Union[FacePrecheckRequest, bytes] = Body(...),
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    raw_face_bytes = None
    primary_b64 = None
    session_salt = None
    if isinstance(payload, bytes):
        raw_face_bytes = payload
        session_salt = request.headers.get("x-session-salt")
    else:
        session_salt = payload.session_salt
        primary_b64 = payload.face_image_base64

    (
        session_uuid,
        session_status,
        student_key,
        _,
        _,
        session_audit_run_at,
        user_id,
        user_roll,
    ) = await _validate_student_session_submission(
        session_id=session_id,
        session_salt=session_salt,
        normalized_neighbors=[],
        db=db,
        current_user=current_user,
    )
    if session_status == "COMPLETED" or session_audit_run_at is not None:
        return FacePrecheckResponse(face_verified=False, reason="Session already finalizing")

    raw_roll = user_roll or student_key
    face_check_result, _ = await _evaluate_face_submission(
        db=db,
        session_uuid=session_uuid,
        student_key=student_key,
        raw_roll=raw_roll,
        user_id=user_id,
        raw_face_bytes=raw_face_bytes,
        primary_b64=primary_b64,
        backup_b64=None,
        cluster_peers=set(),
        normalized_neighbors=[],
        precheck_only=True,
    )
    if face_check_result is None:
        return FacePrecheckResponse(face_verified=False, reason="No face payload provided")
    return FacePrecheckResponse(
        face_verified=bool(face_check_result.passed),
        is_duplicate=bool(face_check_result.is_duplicate),
        reason=None if face_check_result.passed else face_check_result.remarks,
    )


# Submit student proximity neighbor list, wire-salt proof, and face capture
@router.post(
    "/sessions/{session_id}/submit-neighbors",
    status_code=status.HTTP_200_OK,
)
async def submit_student_neighbors(
    session_id: str,
    request: Request,
    payload: Union[SubmitNeighborsRequest, bytes] = Body(...),
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    raw_face_bytes = None
    if isinstance(payload, bytes):
        raw_face_bytes = payload
        session_salt = request.headers.get("x-session-salt")
        neighbors_raw = request.headers.get("x-neighbors", "")
        neighbors = [n.strip() for n in neighbors_raw.split(",") if n.strip()] if neighbors_raw else []
        close_raw = request.headers.get("x-close-neighbors", "")
        close_neighbors = [n.strip() for n in close_raw.split(",") if n.strip()] if close_raw else []
        game_score = None
        game_score_hdr = request.headers.get("x-game-score") or request.headers.get("x-chimp-score")
        if game_score_hdr:
            try:
                game_score = int(game_score_hdr.strip())
            except ValueError:
                raise HTTPException(
                    status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
                    detail="Invalid x-game-score header: expected integer",
                )
            # Keep raw-header score clamping consistent with existing contract (0..26)
            game_score = max(0, min(26, game_score))
        try:
            payload = SubmitNeighborsRequest(
                neighbors=neighbors,
                close_neighbors=close_neighbors,
                session_salt=session_salt,
                face_image_base64=None,
                game_score=game_score,
            )
        except ValidationError as exc:
            raise HTTPException(
                status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
                detail=exc.errors(),
            )

    def _norm_list(items: list[str] | None) -> list[str]:
        if not items:
            return []
        out = []
        seen = set()
        for n in items:
            k = str(n).strip().upper()
            k = k[-6:] if len(k) >= 6 else k
            if k and k not in seen:
                seen.add(k)
                out.append(k)
        return out

    normalized_neighbors = _norm_list(payload.neighbors)
    normalized_close = _norm_list(payload.close_neighbors)

    (
        session_uuid,
        session_status,
        student_key,
        user_role,
        session_started_at,
        session_audit_run_at,
        user_id,
        user_roll,
    ) = await _validate_student_session_submission(
        session_id=session_id,
        session_salt=payload.session_salt,
        normalized_neighbors=normalized_neighbors,
        db=db,
        current_user=current_user,
    )

    # Score: stored on upload; engine stamps UNVERIFIED below gate (no 403 here).
    challenge_score = payload.game_score

    raw_roll = user_roll or student_key
    cluster_peers = set(normalized_close)
    cluster_peers.update(normalized_neighbors)

    face_check_result, ran_inference = await _evaluate_face_submission(
        db=db,
        session_uuid=session_uuid,
        student_key=student_key,
        raw_roll=raw_roll,
        user_id=user_id,
        raw_face_bytes=raw_face_bytes,
        primary_b64=payload.face_image_base64,
        backup_b64=payload.face_image_backup_base64,
        cluster_peers=cluster_peers,
        normalized_neighbors=normalized_neighbors,
        precheck_only=False,
    )

    if ran_inference:
        # Re-read live session state after off-thread ML inference so audit/lock/cancel
        # commits during inference are never overwritten or orphaned.
        live_sess = (
            await db.execute(select(AttendanceSession).where(AttendanceSession.id == session_uuid))
        ).scalars().first()
        if not live_sess or live_sess.status in ("CANCELLED", "EXPIRED"):
            raise HTTPException(status_code=400, detail="Attendance session is no longer active")
        live_started = live_sess.started_at
        if live_started and live_started.tzinfo is None:
            live_started = live_started.replace(tzinfo=timezone.utc)
        if live_sess.status == "COMPLETED" and live_started and (datetime.now(timezone.utc) - live_started).total_seconds() >= 40:
            raise HTTPException(status_code=400, detail="Session finalized")
        session_status = live_sess.status
        session_started_at = live_started
        session_audit_run_at = live_sess.audit_run_at

    # Upsert by (session_id, ble_device_id); fallback on (session_id, student_id).
    rec_res = await db.execute(select(AttendanceRecord).where(
        AttendanceRecord.session_id == session_uuid,
        AttendanceRecord.ble_device_id == student_key,
    ))
    rec = rec_res.scalars().first()
    if rec is None:
        rec_res2 = await db.execute(select(AttendanceRecord).where(
            AttendanceRecord.session_id == session_uuid,
            AttendanceRecord.student_id == user_id,
        ))
        rec = rec_res2.scalars().first()

    now_utc = datetime.now(timezone.utc)
    if rec is None:
        rec = AttendanceRecord(
            id=uuid.uuid4(), session_id=session_uuid, student_id=user_id,
            ble_device_id=student_key, status="UNVERIFIED", verification_method="AWAITING_AUDIT",
            affinity_score=0.00, reported_neighbors=normalized_neighbors,
            remarks="Check-in received; awaiting audit", game_score=challenge_score,
            recorded_at=now_utc,
        )
        db.add(rec)
    else:
        if rec.status not in FROZEN_SECURITY_STATUSES:
            rec.reported_neighbors = normalized_neighbors
            rec.remarks = "Check-in received; awaiting audit"
            if session_audit_run_at is None:
                rec.status = "UNVERIFIED"
                rec.verification_method = "AWAITING_AUDIT"
                rec.affinity_score = 0.00
        if challenge_score is not None:
            rec.game_score = challenge_score if rec.game_score is None else max(rec.game_score, challenge_score)
        if not rec.student_id:
            rec.student_id = user_id
        rec.recorded_at = now_utc

    try:
        await db.flush()
    except IntegrityError:
        await db.rollback()
        rec_res = await db.execute(select(AttendanceRecord).where(
            AttendanceRecord.session_id == session_uuid,
            AttendanceRecord.ble_device_id == student_key,
        ))
        rec = rec_res.scalars().first()
        if rec:
            if rec.status not in FROZEN_SECURITY_STATUSES and session_audit_run_at is None:
                rec.reported_neighbors = normalized_neighbors
                rec.status = "UNVERIFIED"
                rec.verification_method = "AWAITING_AUDIT"
                rec.affinity_score = 0.00
            if challenge_score is not None:
                rec.game_score = challenge_score if rec.game_score is None else max(rec.game_score, challenge_score)

    # Straggler O(1) path: audit already ran.
    if session_audit_run_at is not None and session_status == "ACTIVE":
        if session_started_at and (datetime.now(timezone.utc) - session_started_at).total_seconds() >= 40:
            await db.commit()
            raise HTTPException(status_code=400, detail="Session finalized")
        # Strict reciprocated edge with already-VERIFIED, non-frozen rows.
        is_student_caller = user_role == "STUDENT"
        verified_partners = []
        verified_room_count = 0
        if is_student_caller and normalized_neighbors and rec and rec.status not in FROZEN_SECURITY_STATUSES:
            verified_room_count = int((await db.execute(
                select(func.count()).select_from(AttendanceRecord).where(
                    AttendanceRecord.session_id == session_uuid,
                    AttendanceRecord.status.in_(["VERIFIED", "VERIFIED_PRESENT"]),
                )
            )).scalar_one() or 0)
            p_res = await db.execute(select(AttendanceRecord).where(
                AttendanceRecord.session_id == session_uuid,
                AttendanceRecord.ble_device_id.in_(normalized_neighbors),
                AttendanceRecord.status.in_(["VERIFIED", "VERIFIED_PRESENT"]),
            ))
            for partner in p_res.scalars().all():
                if partner.status in FROZEN_SECURITY_STATUSES:
                    continue
                partner_neighbors = {str(n).strip().upper()[-6:] if len(str(n).strip()) >= 6 else str(n).strip().upper() for n in (partner.reported_neighbors or [])}
                if student_key.upper() in partner_neighbors:
                    verified_partners.append(partner.ble_device_id)
        if rec and rec.status not in FROZEN_SECURITY_STATUSES and rec.status not in ("VERIFIED", "VERIFIED_PRESENT"):
            if not is_student_caller:
                rec.status = "UNVERIFIED"
                rec.verification_method = "NON_STUDENT_DIAGNOSTIC"
                rec.affinity_score = 0.00
                rec.remarks = "Diagnostic non-student submission excluded from attendance"
            else:
                score_ok = (rec.game_score is not None and rec.game_score >= 15)
                min_straggler_partners = 2 if verified_room_count >= 3 else 1
                if len(verified_partners) >= min_straggler_partners and score_ok:
                    rec.status = "VERIFIED"
                    rec.verification_method = "STRAGGLER_MUTUAL"
                    rec.affinity_score = 1.00
                    rec.remarks = f"Late check-in verified via mutual desk neighbor [{', '.join(verified_partners)}]"
                else:
                    rec.status = "UNVERIFIED"
                    rec.verification_method = "STRAGGLER"
                    rec.affinity_score = 0.00
                    if not score_ok:
                        rec.remarks = f"Late check-in: challenge score {rec.game_score if rec.game_score is not None else 'missing'} < 15 - Teacher check"
                    elif verified_partners:
                        rec.remarks = "Late check-in: mutual evidence insufficient - Teacher check"
                    else:
                        rec.remarks = "Late check-in without reciprocal verified neighbor - Teacher check"
        await db.flush()

    try:
        await db.commit()
    except IntegrityError:
        await db.rollback()

    # Recompute session counters only once the post-game audit has run.
    if session_audit_run_at is not None:
        try:
            sess_for_counters = await _resolve_session(session_id, db, include_records=False)
            if sess_for_counters is not None:
                await _recompute_session_counters(sess_for_counters, db)
                await db.commit()
        except Exception:
            await db.rollback()

    logger.info("[Check-In] Student: %s neighbors=%d session=%s", student_key, len(normalized_neighbors), session_uuid)
    return {
        "status": "success",
        "student": student_key,
        "recorded_neighbors": normalized_neighbors,
        "face_verified": (
            (
                face_check_result.passed
                if face_check_result.passed is not None
                else (face_check_result.has_human_face and not face_check_result.is_duplicate)
            )
            if face_check_result else None
        ),
        "face_diagnostic": face_check_result.remarks if face_check_result else None,
    }

# Execute social-graph audit and finalize session (idempotent wrapper)
@router.post(
    "/sessions/{session_id}/audit-and-finalize",
    response_model=AttendanceSessionResponse,
)
async def audit_and_finalize_session(
    session_id: str,
    payload: MeshAuditRunRequest,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    session_obj = await _resolve_session(session_id, db, college_id=college.id)
    if not session_obj:
        raise HTTPException(status_code=404, detail="Attendance session not found")
    if session_obj.college_id is not None and session_obj.college_id != college.id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Session belongs to another college")
    user_role = (current_user.role or "").upper()
    if session_obj.teacher_id != current_user.id and user_role not in ("DEVELOPER", "ADMIN"):
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You can only finalize your own attendance sessions")
    if session_obj.status == "CANCELLED":
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Cannot finalize a cancelled session")

    try:
        await svc_run_engine_audit(session_obj.id, db)
        await svc_lock_session(session_obj.id, db)
    except HTTPException:
        raise
    except Exception as e:
        logger.warning("Audit-finalize wrapper failed for session %s: %s", session_id, e)
        raise HTTPException(status_code=500, detail="Failed to audit/finalize session")

    session_obj = await _resolve_session(session_id, db)
    if not session_obj:
        raise HTTPException(status_code=404, detail="Attendance session not found")
    final_recs = await db.execute(select(AttendanceRecord).where(AttendanceRecord.session_id == session_obj.id))
    set_committed_value(session_obj, "records", list(final_recs.scalars().all()))
    await _populate_course_metadata(session_obj, db)
    await _populate_record_student_details(session_obj, db)
    await unregister_session_schedule(str(session_obj.id))
    return _attach_wire_salt(session_obj)

# Student attendance heatmap (F2): 3-state model + timezone bucketing + per-course views.
_HEATMAP_PRESENT_STATUSES = {"VERIFIED", "VERIFIED_PRESENT", "PRESENT"}
_HEATMAP_TZ_ALIASES = {
    "asia/calcutta": "Asia/Kolkata",
    "ist": "Asia/Kolkata",
    "utc": "UTC",
}
_HEATMAP_FIXED_OFFSET_RE = re.compile(r"^(?:GMT|UTC)?([+-])(\d{1,2})(?::?(\d{2}))?$", re.IGNORECASE)
_IST_FIXED_TZ = timezone(timedelta(hours=5, minutes=30))


def _format_utc_offset_label(offset_minutes: int) -> str:
    sign = "+" if offset_minutes >= 0 else "-"
    total = abs(offset_minutes)
    return f"UTC{sign}{total // 60:02d}:{total % 60:02d}"


def _resolve_student_timezone(
    tz: Optional[str],
    tz_offset_minutes: Optional[int],
    default_tz_name: str = "Asia/Kolkata",
) -> tuple[tzinfo, str]:
    raw = (tz or "").strip()
    if not raw:
        if tz_offset_minutes is not None:
            return timezone(timedelta(minutes=tz_offset_minutes)), _format_utc_offset_label(tz_offset_minutes)
        fallback = (default_tz_name or "Asia/Kolkata").strip() or "Asia/Kolkata"
        try:
            return ZoneInfo(fallback), fallback
        except ZoneInfoNotFoundError:
            return _IST_FIXED_TZ, "Asia/Kolkata"

    canonical = _HEATMAP_TZ_ALIASES.get(raw.lower(), raw)
    try:
        return ZoneInfo(canonical), canonical
    except ZoneInfoNotFoundError:
        pass

    if canonical == "Asia/Kolkata":
        return _IST_FIXED_TZ, "Asia/Kolkata"

    match = _HEATMAP_FIXED_OFFSET_RE.match(canonical)
    if match:
        sign = -1 if match.group(1) == "-" else 1
        hours = int(match.group(2))
        mins = int(match.group(3) or "0")
        if hours <= 14 and mins < 60:
            total_mins = sign * (hours * 60 + mins)
            if -720 <= total_mins <= 840:
                return timezone(timedelta(minutes=total_mins)), canonical

    if tz_offset_minutes is not None:
        return timezone(timedelta(minutes=tz_offset_minutes)), _format_utc_offset_label(tz_offset_minutes)

    raise HTTPException(
        status_code=status.HTTP_400_BAD_REQUEST,
        detail=f"Invalid timezone: {tz}",
    )


def _normalize_heatmap_status(raw_status: Optional[str]) -> str:
    normalized = (raw_status or "").strip().upper()
    if normalized in _HEATMAP_PRESENT_STATUSES:
        return "PRESENT"
    if normalized == "LEAVE":
        return "LEAVE"
    return "ABSENT"


def _compute_heatmap_level(present_count: int, absent_count: int) -> int:
    if present_count <= 0:
        return 0
    accountable = present_count + absent_count
    if accountable <= 0:
        return 0
    ratio = present_count / accountable
    if ratio <= 0.34:
        return 1
    if ratio <= 0.67:
        return 2
    if ratio < 1.0 or present_count < 3:
        return 3
    return 4


def _clean_heatmap_subject_name(raw_course_name: Optional[str], course_code: Optional[str]) -> Optional[str]:
    raw = (raw_course_name or "").strip()
    if not raw:
        return course_code
    if "•" in raw:
        prefix = raw.split("•", 1)[0].strip()
        lowered = prefix.lower()
        if prefix and not lowered.startswith(("regular", "extra", "adjustment", "lecture", "lab", "tutorial")):
            return prefix
    if raw.lower().startswith(("regular", "extra", "adjustment")):
        return course_code
    return raw


def _aggregate_heatmap_bucket(
    sessions_by_date: dict[str, list[StudentHeatmapSessionItem]],
) -> tuple[StudentHeatmapSummary, list[StudentHeatmapDayItem]]:
    sorted_dates = sorted(sessions_by_date.keys())
    present_total = 0
    absent_total = 0
    leave_total = 0
    running_streak = 0
    longest_streak = 0
    day_items: list[StudentHeatmapDayItem] = []

    for date_str in sorted_dates:
        sessions = sorted(sessions_by_date[date_str], key=lambda item: item.started_at)
        p = sum(1 for item in sessions if item.status == "PRESENT")
        a = sum(1 for item in sessions if item.status == "ABSENT")
        l = sum(1 for item in sessions if item.status == "LEAVE")
        present_total += p
        absent_total += a
        leave_total += l

        if p + a > 0:
            if p > 0 and a == 0:
                running_streak += 1
                if running_streak > longest_streak:
                    longest_streak = running_streak
            else:
                running_streak = 0

        day_items.append(
            StudentHeatmapDayItem(
                date=date_str,
                present_count=p,
                absent_count=a,
                leave_count=l,
                total_sessions_count=len(sessions),
                level=_compute_heatmap_level(p, a),
                sessions=sessions,
            )
        )

    total_sessions = present_total + absent_total + leave_total
    countable = present_total + absent_total
    pct = round((present_total * 100.0) / countable, 1) if countable > 0 else None
    summary = StudentHeatmapSummary(
        total_sessions=total_sessions,
        present_count=present_total,
        absent_count=absent_total,
        leave_count=leave_total,
        attendance_percentage=pct,
        current_streak_days=running_streak,
        longest_streak_days=longest_streak,
    )
    return summary, day_items


async def _build_student_heatmap_for_user(
    db: AsyncSession,
    student: User,
    days: int = 180,
    tz: Optional[str] = None,
    tz_offset_minutes: Optional[int] = None,
    *,
    teacher_id: Optional[uuid.UUID] = None,
    filter_program: Optional[str] = None,
    filter_department: Optional[str] = None,
    filter_semester: Optional[int] = None,
    college_id: Optional[uuid.UUID] = None,
    term_id: Optional[uuid.UUID] = None,
    default_tz_name: str = "Asia/Kolkata",
) -> StudentHeatmapResponse:
    target_tz, tz_label = _resolve_student_timezone(tz, tz_offset_minutes, default_tz_name=default_tz_name)
    now_utc = datetime.now(timezone.utc)
    local_today = now_utc.astimezone(target_tz).date()
    start_local = local_today - timedelta(days=days - 1)

    utc_window_start = datetime(
        start_local.year, start_local.month, start_local.day, 0, 0, tzinfo=target_tz
    ).astimezone(timezone.utc) - timedelta(days=1)
    utc_window_end = datetime(
        local_today.year, local_today.month, local_today.day, 23, 59, 59, tzinfo=target_tz
    ).astimezone(timezone.utc) + timedelta(days=1)

    base_columns = (
        AttendanceRecord.session_id,
        AttendanceRecord.student_id,
        AttendanceRecord.status,
        AttendanceSession.started_at,
        AttendanceSession.course_id,
        AttendanceSession.class_type,
        AttendanceSession.batch_type,
        AttendanceSession.unit,
        AttendanceSession.topic_covered,
        AttendanceSession.eligibility_program,
        AttendanceSession.eligibility_department,
        AttendanceSession.eligibility_semester,
        Course.course_code,
        Course.course_name,
        Course.course_type,
        Course.program,
        Course.department,
        Course.semester,
    )

    session_filters = [
        AttendanceSession.status == "COMPLETED",
        AttendanceSession.started_at >= utc_window_start,
        AttendanceSession.started_at <= utc_window_end,
    ]
    if college_id is not None:
        session_filters.append(AttendanceSession.college_id == college_id)
    if term_id is not None:
        session_filters.append(AttendanceSession.term_id == term_id)
    if teacher_id is not None:
        session_filters.append(AttendanceSession.teacher_id == teacher_id)

    # Separate indexed queries instead of OR across student_id/ble_device_id so each
    # uses its dedicated B-tree index cleanly. Bound student_id rows always take precedence.
    bound_res = await db.execute(
        select(*base_columns)
        .join(AttendanceSession, AttendanceRecord.session_id == AttendanceSession.id)
        .outerjoin(Course, AttendanceSession.course_id == Course.id)
        .where(
            AttendanceRecord.student_id == student.id,
            *session_filters,
        )
        .order_by(AttendanceSession.started_at.asc())
    )
    bound_rows = bound_res.all()

    own_key = user_device_key(student)
    key_variants = list({own_key, own_key.lower()})
    unbound_res = await db.execute(
        select(*base_columns)
        .join(AttendanceSession, AttendanceRecord.session_id == AttendanceSession.id)
        .outerjoin(Course, AttendanceSession.course_id == Course.id)
        .where(
            AttendanceRecord.student_id.is_(None),
            AttendanceRecord.ble_device_id.in_(key_variants),
            *session_filters,
        )
        .order_by(AttendanceSession.started_at.asc())
    )
    unbound_rows = unbound_res.all()

    seen_session_ids: set[uuid.UUID] = set()
    all_sessions_by_date: dict[str, list[StudentHeatmapSessionItem]] = defaultdict(list)
    by_course_sessions: dict[str, dict[str, list[StudentHeatmapSessionItem]]] = defaultdict(
        lambda: defaultdict(list)
    )
    course_names: dict[str, str] = {}

    for row in (*bound_rows, *unbound_rows):
        (
            session_id,
            row_student_id,
            raw_status,
            started_at,
            course_id,
            sess_class_type,
            sess_batch_type,
            sess_unit,
            sess_topic,
            sess_elig_prog,
            sess_elig_dept,
            sess_elig_sem,
            course_code,
            course_name,
            course_type,
            course_prog,
            course_dept,
            course_sem,
        ) = row

        if row_student_id is not None and row_student_id != student.id:
            continue
        if session_id in seen_session_ids:
            continue
        if not _session_matches_class(
            sess_elig_prog, sess_elig_dept, sess_elig_sem,
            course_prog, course_dept, course_sem,
            filter_program, filter_department, filter_semester,
        ):
            continue
        seen_session_ids.add(session_id)

        if started_at is None:
            continue
        started_utc = started_at if started_at.tzinfo is not None else started_at.replace(tzinfo=timezone.utc)
        local_date = started_utc.astimezone(target_tz).date()
        if local_date < start_local or local_date > local_today:
            continue

        parsed_cls, parsed_batch, parsed_unit, parsed_topic = _parse_packed_course_name(course_name)
        resolved_class_type = _clean_meta_text(sess_class_type, 30) or parsed_cls or "Regular"
        resolved_batch_type = (
            _clean_meta_text(sess_batch_type, 30)
            or parsed_batch
            or ("Lab" if (course_type or "").upper() == "LAB" else "Lecture")
        )
        resolved_unit = _clean_meta_text(sess_unit, 64) or parsed_unit
        resolved_topic = _clean_meta_text(sess_topic) or parsed_topic
        resolved_subject = _clean_heatmap_subject_name(course_name, course_code)

        item = StudentHeatmapSessionItem(
            session_id=session_id,
            course_id=course_id,
            course_code=course_code,
            course_name=course_name,
            subject_name=resolved_subject,
            class_type=resolved_class_type,
            batch_type=resolved_batch_type,
            unit=resolved_unit,
            topic_covered=resolved_topic,
            started_at=started_utc,
            status=_normalize_heatmap_status(raw_status),
        )
        date_str = local_date.isoformat()
        all_sessions_by_date[date_str].append(item)

        if course_code:
            by_course_sessions[course_code][date_str].append(item)
            course_names.setdefault(course_code, resolved_subject or course_code)

    overall_summary, overall_days = _aggregate_heatmap_bucket(all_sessions_by_date)
    course_items = [
        StudentHeatmapCourseItem(course_code=code, course_name=course_names[code])
        for code in sorted(course_names.keys())
    ]
    course_views: dict[str, StudentHeatmapCourseView] = {}
    for code, date_buckets in by_course_sessions.items():
        c_summary, c_days = _aggregate_heatmap_bucket(date_buckets)
        course_views[code] = StudentHeatmapCourseView(
            summary=c_summary,
            days=[
                StudentHeatmapCourseDayItem(
                    date=d.date,
                    present_count=d.present_count,
                    absent_count=d.absent_count,
                    leave_count=d.leave_count,
                    total_sessions_count=d.total_sessions_count,
                    level=d.level,
                )
                for d in c_days
            ],
        )

    return StudentHeatmapResponse(
        start_date=start_local.isoformat(),
        end_date=local_today.isoformat(),
        timezone=tz_label,
        summary=overall_summary,
        courses=course_items,
        days=overall_days,
        course_views=course_views,
    )


@router.get("/student/heatmap", response_model=StudentHeatmapResponse)
async def get_student_attendance_heatmap(
    request: Request,
    days: int = Query(default=180, ge=7, le=366),
    tz: Optional[str] = Query(default=None, max_length=64),
    tz_offset_minutes: Optional[int] = Query(default=None, ge=-720, le=840),
    term_id: Optional[uuid.UUID] = Query(default=None),
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_student),
):
    college = await get_college_for_user(db, current_user)
    target_term_id = await resolve_college_display_term_id(db, college, term_id)
    if target_term_id is None:
        target_tz, tz_label = _resolve_student_timezone(
            tz, tz_offset_minutes, default_tz_name=college.timezone or "Asia/Kolkata"
        )
        local_today = datetime.now(timezone.utc).astimezone(target_tz).date()
        start_local = local_today - timedelta(days=days - 1)
        empty = StudentHeatmapResponse(
            start_date=start_local.isoformat(),
            end_date=local_today.isoformat(),
            timezone=tz_label,
            summary=StudentHeatmapSummary(
                total_sessions=0,
                present_count=0,
                absent_count=0,
                leave_count=0,
                attendance_percentage=None,
                current_streak_days=0,
                longest_streak_days=0,
            ),
            courses=[],
            days=[],
            course_views={},
        )
        return conditional_json_response(request, empty, StudentHeatmapResponse)

    heatmap = await _build_student_heatmap_for_user(
        db=db,
        student=current_user,
        days=days,
        tz=tz,
        tz_offset_minutes=tz_offset_minutes,
        college_id=college.id,
        term_id=target_term_id,
        default_tz_name=college.timezone or "Asia/Kolkata",
    )
    return conditional_json_response(request, heatmap, StudentHeatmapResponse)


@router.get("/teacher/students", response_model=List[TeacherStudentSummaryItem])
async def get_teacher_class_students(
    request: Request,
    program: str = Query(..., min_length=1, max_length=50),
    semester: int = Query(..., ge=1, le=20),
    department: Optional[str] = Query(None, max_length=120),
    course_id: Optional[str] = Query(None, max_length=64),
    term_id: Optional[uuid.UUID] = Query(default=None),
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    target_term_id = await resolve_college_display_term_id(db, college, term_id)

    prog_key = _program_key(program)
    dept_key = _dept_key(department) if (department or "").strip() else ""

    cand_res = await db.execute(
        select(User).where(
            User.college_id == college.id,
            User.semester == semester,
            User.is_active.is_(True),
            User.role == "STUDENT",
        )
    )
    students = []
    for u in cand_res.scalars().all():
        if _program_key(u.program) != prog_key:
            continue
        if dept_key and (u.department or "").strip() and _dept_key(u.department) != dept_key:
            continue
        students.append(u)

    if not students:
        return conditional_json_response(request, [], List[TeacherStudentSummaryItem])

    students.sort(key=lambda u: _roll_sort_key(u.roll_number, u.full_name))

    target_course_uuid: Optional[uuid.UUID] = None
    if course_id:
        try:
            target_course_uuid = uuid.UUID(course_id)
        except ValueError:
            target_course_uuid = None

    matching_session_ids: list[uuid.UUID] = []
    if target_term_id is not None:
        sess_stmt = (
            select(
                AttendanceSession.id,
                AttendanceSession.eligibility_program,
                AttendanceSession.eligibility_department,
                AttendanceSession.eligibility_semester,
                Course.program,
                Course.department,
                Course.semester,
            )
            .outerjoin(Course, AttendanceSession.course_id == Course.id)
            .where(
                AttendanceSession.college_id == college.id,
                AttendanceSession.term_id == target_term_id,
                AttendanceSession.teacher_id == current_user.id,
                AttendanceSession.status == "COMPLETED",
            )
        )
        if target_course_uuid is not None:
            sess_stmt = sess_stmt.where(AttendanceSession.course_id == target_course_uuid)

        sess_rows = (await db.execute(sess_stmt)).all()
        matching_session_ids = [
            sid
            for sid, s_prog, s_dept, s_sem, c_prog, c_dept, c_sem in sess_rows
            if _session_matches_class(
                s_prog, s_dept, s_sem, c_prog, c_dept, c_sem,
                program, department, semester,
            )
        ]

    counts_by_student: dict[uuid.UUID, list[int]] = {u.id: [0, 0, 0] for u in students}
    if matching_session_ids:
        key_to_student_id = {user_device_key(u).upper(): u.id for u in students}
        rec_rows = (
            await db.execute(
                select(
                    AttendanceRecord.session_id,
                    AttendanceRecord.student_id,
                    AttendanceRecord.ble_device_id,
                    AttendanceRecord.status,
                ).where(AttendanceRecord.session_id.in_(matching_session_ids))
            )
        ).all()
        seen_per_student: dict[uuid.UUID, set[uuid.UUID]] = defaultdict(set)
        for sid, rec_uid, dev_id, raw_status in rec_rows:
            target_uid = rec_uid if rec_uid in counts_by_student else key_to_student_id.get((dev_id or "").upper())
            if target_uid is None or sid in seen_per_student[target_uid]:
                continue
            seen_per_student[target_uid].add(sid)
            norm = _normalize_heatmap_status(raw_status)
            bucket = counts_by_student[target_uid]
            if norm == "PRESENT":
                bucket[0] += 1
            elif norm == "LEAVE":
                bucket[2] += 1
            else:
                bucket[1] += 1

    out: list[TeacherStudentSummaryItem] = []
    for u in students:
        p, a, l = counts_by_student[u.id]
        countable = p + a
        pct = round((p * 100.0) / countable, 1) if countable > 0 else None
        out.append(
            TeacherStudentSummaryItem(
                student_id=u.id,
                name=u.full_name,
                roll_number=u.roll_number,
                ble_device_id=user_device_key(u),
                program=u.program,
                department=u.department,
                semester=u.semester,
                total_sessions=p + a + l,
                present_count=p,
                absent_count=a,
                leave_count=l,
                attendance_percentage=pct,
            )
        )
    return conditional_json_response(request, out, List[TeacherStudentSummaryItem])


@router.get("/teacher/students/{student_id}/heatmap", response_model=StudentHeatmapResponse)
async def get_teacher_student_heatmap(
    student_id: uuid.UUID,
    request: Request,
    program: Optional[str] = Query(default=None, max_length=50),
    department: Optional[str] = Query(default=None, max_length=120),
    semester: Optional[int] = Query(default=None, ge=1, le=20),
    days: int = Query(default=180, ge=7, le=366),
    tz: Optional[str] = Query(default=None, max_length=64),
    tz_offset_minutes: Optional[int] = Query(default=None, ge=-720, le=840),
    term_id: Optional[uuid.UUID] = Query(default=None),
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    student_res = await db.execute(
        select(User).where(
            User.id == student_id,
            User.college_id == college.id,
            User.is_active.is_(True),
            User.role == "STUDENT",
        )
    )
    student = student_res.scalars().first()
    if not student:
        raise HTTPException(status_code=404, detail="Student not found")

    target_term_id = await resolve_college_display_term_id(db, college, term_id)
    if target_term_id is None:
        target_tz, tz_label = _resolve_student_timezone(
            tz, tz_offset_minutes, default_tz_name=college.timezone or "Asia/Kolkata"
        )
        local_today = datetime.now(timezone.utc).astimezone(target_tz).date()
        start_local = local_today - timedelta(days=days - 1)
        empty = StudentHeatmapResponse(
            start_date=start_local.isoformat(),
            end_date=local_today.isoformat(),
            timezone=tz_label,
            summary=StudentHeatmapSummary(
                total_sessions=0,
                present_count=0,
                absent_count=0,
                leave_count=0,
                attendance_percentage=None,
                current_streak_days=0,
                longest_streak_days=0,
            ),
            courses=[],
            days=[],
            course_views={},
        )
        return conditional_json_response(request, empty, StudentHeatmapResponse)

    heatmap = await _build_student_heatmap_for_user(
        db=db,
        student=student,
        days=days,
        tz=tz,
        tz_offset_minutes=tz_offset_minutes,
        teacher_id=current_user.id,
        filter_program=program,
        filter_department=department,
        filter_semester=semester,
        college_id=college.id,
        term_id=target_term_id,
        default_tz_name=college.timezone or "Asia/Kolkata",
    )
    return conditional_json_response(request, heatmap, StudentHeatmapResponse)


# Retrieve detailed session information (display columns only; omits reported_neighbors)
@router.get("/sessions/{session_id}", response_model=AttendanceSessionDetailResponse)
async def get_session_details(
    session_id: str,
    request: Request,
    db: AsyncSession = Depends(get_db),
    current_user: Optional[User] = Depends(get_optional_user),
):
    # Require authentication in production
    if not current_user and not is_test_environment():
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Authentication required")

    user_college = await get_college_for_user(db, current_user) if current_user else None
    session_obj = await _resolve_session(
        session_id,
        db,
        include_records=False,
        college_id=user_college.id if user_college else None,
    )
    if not session_obj:
        raise HTTPException(status_code=404, detail="Attendance session not found")
    if user_college is not None and session_obj.college_id is not None and session_obj.college_id != user_college.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You are not authorized to view this attendance session",
        )

    # Ownership gate for non-students: TEACHER/STAFF/FACULTY/HOD callers may
    # only read their own sessions (privileged auditors excepted). Without
    # this, any authenticated instructor could read the full roster — names,
    # roll numbers, statuses — of every other teacher's session.
    user_role = (current_user.role or "").upper() if current_user else ""
    if user_role not in ("STUDENT", ""):
        if session_obj.teacher_id != current_user.id and user_role not in ("DEVELOPER", "ADMIN"):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="You are not authorized to view this attendance session",
            )

    # Lazy trigger (Render/Neon safe): roster fetch / student poll may be the only wakeup.
    try:
        if await maybe_run_due_audit(session_obj, db):
            await db.refresh(session_obj)
        if await maybe_run_due_lock(session_obj, db):
            await db.refresh(session_obj)
    except Exception as e:
        logger.warning("Lazy audit/lock trigger failed for session %s: %s", session_id, e)

    rec_load = load_only(
        AttendanceRecord.id,
        AttendanceRecord.session_id,
        AttendanceRecord.student_id,
        AttendanceRecord.ble_device_id,
        AttendanceRecord.status,
        AttendanceRecord.verification_method,
        AttendanceRecord.affinity_score,
        AttendanceRecord.bridge_device_id,
        AttendanceRecord.remarks,
        AttendanceRecord.game_score,
        AttendanceRecord.recorded_at,
    )
    if user_role == "STUDENT" and current_user is not None:
        own_key = user_device_key(current_user)
        own_res = await db.execute(
            select(AttendanceRecord)
            .options(rec_load)
            .where(
                AttendanceRecord.session_id == session_obj.id,
                or_(
                    AttendanceRecord.student_id == current_user.id,
                    func.upper(AttendanceRecord.ble_device_id) == own_key,
                ),
            )
        )
        set_committed_value(session_obj, "records", list(own_res.scalars().all()))
    else:
        all_recs = await db.execute(
            select(AttendanceRecord)
            .options(rec_load)
            .where(AttendanceRecord.session_id == session_obj.id)
        )
        set_committed_value(session_obj, "records", list(all_recs.scalars().all()))

    await _populate_course_metadata(session_obj, db)
    await _populate_record_student_details(session_obj, db)

    _attach_wire_salt(session_obj)
    # H5 gate material must not travel to student clients: the wire salt's
    # purpose is proving physical presence via the teacher's BLE beacon. The
    # student app derives the salt from the beacon packet only — it never
    # reads this route for it — so blanking both salts here raises the cost
    # of remote check-ins without breaking any client flow. (The gate remains
    # weak against two in-room colluders sharing the salt out-of-band.)
    user_role = (current_user.role or "").upper() if current_user else ""
    if user_role in ("STUDENT", ""):
        session_obj.session_salt = None
        session_obj.session_wire_salt = None
    return conditional_json_response(
        request,
        session_obj,
        AttendanceSessionDetailResponse,
        cacheable=(session_obj.status == "COMPLETED"),
    )


# Return duplicate face pairs flagged during instructor session
@router.get("/sessions/{session_id}/flagged-faces")
async def get_flagged_faces(
    session_id: str,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    session_obj = await _resolve_session(session_id, db, college_id=college.id)
    if not session_obj:
        raise HTTPException(status_code=404, detail="Attendance session not found")
    if session_obj.college_id is not None and session_obj.college_id != college.id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Session belongs to another college")

    # Owner gate (review §1.3.1): flagged pairs carry students' face crops —
    # only the session's own teacher (or a privileged auditor) may view them.
    user_role = (current_user.role or "").upper()
    if session_obj.teacher_id != current_user.id and user_role not in ("DEVELOPER", "ADMIN"):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You can only view flagged faces for your own attendance sessions",
        )

    flagged = face_registry.get_flagged_pairs(str(session_obj.id))
    mismatches = face_registry.get_flagged_mismatches(str(session_obj.id))
    return {
        "session_id": str(session_obj.id),
        "count": len(flagged) + len(mismatches),
        "flagged_pairs": flagged,
        "flagged_mismatches": mismatches,
    }


# Override attendance record status manually
@router.patch("/records/{record_id}/override", response_model=AttendanceRecordResponse)
async def override_attendance_record(
    record_id: uuid.UUID,
    payload: RecordOverrideRequest,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    result = await db.execute(
        select(AttendanceRecord, AttendanceSession)
        .join(AttendanceSession, AttendanceRecord.session_id == AttendanceSession.id)
        .where(
            AttendanceRecord.id == record_id,
            AttendanceSession.college_id == college.id,
        )
    )
    row = result.first()
    if not row:
        raise HTTPException(status_code=404, detail="Attendance record not found")

    record_obj, session_obj = row
    if session_obj.term_id is not None and college.active_term_id is not None and session_obj.term_id != college.active_term_id:
        raise HTTPException(status_code=409, detail="Archived semester records cannot be overridden")
    user_role = (current_user.role or "").upper()
    if session_obj.teacher_id != current_user.id and user_role not in ("DEVELOPER", "ADMIN"):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You are not authorized to override records for this session",
        )

    if record_obj.pre_override_method is None:
        record_obj.pre_override_status = record_obj.status
        record_obj.pre_override_method = record_obj.verification_method
    record_obj.status = payload.status
    record_obj.verification_method = "MANUAL_OVERRIDE"
    if payload.remarks:
        record_obj.remarks = payload.remarks

    # Deliberate chimp-gate exemption: the instructor's manual verdict is the
    # trusted authority, so an override may set VERIFIED without a
    # passing game_score (the schema whitelist at RecordOverrideRequest bounds
    # what can be stamped). Counters are recomputed from durable rows (the
    # helper flushes) so the dashboard reflects the override immediately.
    # Self-heal poisoned or drifted templates when an instructor manually verifies
    # an IDENTITY_MISMATCH_REVIEW student in person: clearing the stored refs puts
    # the student back onto open-set duplicate-checked re-enrollment without ever
    # ingesting a potentially suspect/low-quality flagged photo vector.
    if (
        record_obj.pre_override_status == "IDENTITY_MISMATCH_REVIEW"
        and payload.status == "VERIFIED"
        and record_obj.student_id is not None
    ):
        if await face_enrollment.reset_enrollment(db, record_obj.student_id):
            logger.info(
                "[FaceEnrollment] Reset poisoned/stale enrollment for student=%s after instructor verified record=%s",
                record_obj.student_id,
                record_obj.id,
            )

    await _recompute_session_counters(session_obj, db)
    await db.commit()
    await db.refresh(record_obj)
    return record_obj


# Explicitly reset a student's passive face enrollment so clean check-ins rebuild it
@router.post("/students/{student_id}/face-enrollment/reset")
async def reset_student_face_enrollment(
    student_id: uuid.UUID,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    college = await get_college_for_user(db, current_user)
    target = (
        await db.execute(select(User).where(User.id == student_id))
    ).scalars().first()
    if target is None:
        raise HTTPException(status_code=404, detail="Student not found")
    if target.college_id is not None and target.college_id != college.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Student belongs to another college",
        )
    cleared = await face_enrollment.reset_enrollment(db, student_id)
    await db.commit()
    if cleared:
        logger.info(
            "[FaceEnrollment] Manual enrollment reset for student=%s by user=%s",
            student_id,
            current_user.id,
        )
    return {
        "status": "reset" if cleared else "none",
        "student_id": str(student_id),
        "cleared": cleared,
    }


# Verify human face presence in diagnostic image
@router.post("/lab/face-check", response_model=FaceLabCheckResponse)
async def lab_face_check(
    payload: FaceLabCheckRequest,
    current_user: User = Depends(require_teacher),
):
    # Per-teacher budget: decode + cv2 inference is the heaviest CPU work in
    # the app; the gate keeps a misbehaving client from pinning the worker.
    if not await face_lab_limiter.check(str(current_user.id)):
        raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail="Too many face lab requests; slow down")
    if len(payload.face_image_base64) > 5 * 1024 * 1024:
        raise HTTPException(status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE, detail="Image payload too large")
    try:
        clean_b64 = payload.face_image_base64
        if "," in clean_b64:
            clean_b64 = clean_b64.split(",", 1)[1]
        raw_bytes = base64.b64decode(clean_b64)
        has_face, _, remarks = await asyncio.to_thread(
            face_registry.engine.extract_face_and_embedding,
            raw_bytes
        )
        return FaceLabCheckResponse(has_face=has_face, remarks=remarks)
    except Exception as e:
        # R5 (review §5 honesty): failures are server errors, not a pretend
        # 200 carrying an error string in remarks.
        logger.error(f"[Face Lab] face-check failed: {e}")
        raise HTTPException(status_code=status.HTTP_500_INTERNAL_SERVER_ERROR, detail="Face processing failed")


# Compare two diagnostic face images
@router.post("/lab/face-compare", response_model=FaceLabCompareResponse)
async def lab_face_compare(
    payload: FaceLabCompareRequest,
    current_user: User = Depends(require_teacher),
):
    if not await face_lab_limiter.check(str(current_user.id)):
        raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail="Too many face lab requests; slow down")
    if len(payload.image_a_base64) > 5 * 1024 * 1024 or len(payload.image_b_base64) > 5 * 1024 * 1024:
        raise HTTPException(status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE, detail="Image payload too large")
    try:
        clean_a = payload.image_a_base64.split(",", 1)[1] if "," in payload.image_a_base64 else payload.image_a_base64
        clean_b = payload.image_b_base64.split(",", 1)[1] if "," in payload.image_b_base64 else payload.image_b_base64
        bytes_a = base64.b64decode(clean_a)
        bytes_b = base64.b64decode(clean_b)

        has_face_a, has_face_b, similarity, is_duplicate, remarks = await asyncio.to_thread(
            face_registry.engine.compare_two_images,
            bytes_a,
            bytes_b
        )
        return FaceLabCompareResponse(
            has_face_a=has_face_a,
            has_face_b=has_face_b,
            similarity_score=similarity,
            is_duplicate=is_duplicate,
            remarks=remarks
        )
    except Exception as e:
        # R5 (review §5 honesty): failures are server errors, not a pretend
        # 200 carrying an error string in remarks.
        logger.error(f"[Face Lab] compare failed: {e}")
        raise HTTPException(status_code=status.HTTP_500_INTERNAL_SERVER_ERROR, detail="Image comparison failed")


class GraphEngineSwitchRequest(BaseModel):
    version: Optional[str] = Field(
        default=None,
        description="Graph engine version: '4.2', '3.1', or 'default'/null to revert to env config",
    )


def _authorize_graph_engine_control(
    current_user: Optional[User],
    x_admin_key: Optional[str],
) -> None:
    configured_key = (settings.ADMIN_API_KEY or "").strip()
    if configured_key and x_admin_key and secrets.compare_digest(x_admin_key, configured_key):
        return
    if current_user is not None and (current_user.role or "").upper() in (
        "TEACHER",
        "HOD",
        "DEVELOPER",
        "ADMIN",
    ):
        return
    if current_user is None:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Authentication or valid X-Admin-Key required",
        )
    raise HTTPException(
        status_code=status.HTTP_403_FORBIDDEN,
        detail="Only instructor/developer/admin roles may inspect or switch the graph engine",
    )


def _graph_engine_status_payload() -> dict:
    return {
        "active_version": get_graph_engine_version(),
        "configured_version": get_configured_graph_engine_version(),
        "runtime_override": get_runtime_graph_engine_override(),
        "available_versions": list(AVAILABLE_GRAPH_ENGINES),
    }


@router.get("/graph-engine")
async def get_active_graph_engine(
    current_user: Optional[User] = Depends(get_optional_user),
    x_admin_key: Optional[str] = Header(default=None, alias="X-Admin-Key"),
):
    _authorize_graph_engine_control(current_user, x_admin_key)
    return _graph_engine_status_payload()


@router.put("/graph-engine")
async def switch_active_graph_engine(
    payload: GraphEngineSwitchRequest,
    current_user: Optional[User] = Depends(get_optional_user),
    x_admin_key: Optional[str] = Header(default=None, alias="X-Admin-Key"),
):
    """Hot-switch graph engine between '3.1' and '4.2' (single-worker backend-only toggle)."""
    _authorize_graph_engine_control(current_user, x_admin_key)
    try:
        active = set_graph_engine_version(payload.version)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc))
    actor = current_user.email if current_user is not None else "X-Admin-Key"
    logger.warning("[Graph Engine] Switched active mesh engine to v%s (by %s)", active, actor)
    return _graph_engine_status_payload()

