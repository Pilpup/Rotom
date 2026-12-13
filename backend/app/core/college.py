# College Helpers

from __future__ import annotations

import copy
from datetime import datetime, timezone
import re
from typing import Optional
import uuid
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from fastapi import HTTPException, status
from sqlalchemy import func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.attendance import AttendanceRecord, AttendanceSession, Course, EmailOTP, LeaveApplication, User
from app.models.college import AcademicTerm, College
from app.models.library import Book, BookReservation

# Default Tenant
DEFAULT_COLLEGE_CODE = "ITG"
DEFAULT_COLLEGE_NAME = "Institute of Technology Gopeshwar"
DEFAULT_COLLEGE_SHORT_NAME = "ITG"
DEFAULT_COLLEGE_TIMEZONE = "Asia/Kolkata"

DEFAULT_ACADEMIC_CONFIG: dict = {
    "programs": [
        {
            "name": "B.Tech",
            "semester_count": 8,
            "branches": [
                {"code": "CSE", "name": "Computer Science & Engineering"},
                {"code": "ECE", "name": "Electronics & Communication"},
                {"code": "ME", "name": "Mechanical Engineering"},
                {"code": "CE", "name": "Civil Engineering"},
                {"code": "EE", "name": "Electrical Engineering"},
                {"code": "IT", "name": "Information Technology"},
            ],
        },
        {
            "name": "BCA",
            "semester_count": 6,
            "branches": [],
        },
    ],
    "roll_number_rule": {
        "regex": r"^\d{2}13401010\d{2}$",
        "example": "251340101019",
        "hint": "12-digit college roll number (YY13401010RR)",
    },
    "email_domains": [],
    "class_types": ["Regular", "Extra", "Adjustment"],
    "batch_types": ["Lecture", "Lab", "Tutorial"],
}


# Code Normalization
def normalize_college_code(raw: Optional[str]) -> Optional[str]:
    if not raw:
        return None
    cleaned = re.sub(r"[^A-Za-z0-9_-]", "", raw.strip().upper())
    return cleaned or None


# Config Copy — deep-copies defaults so college edits never mutate module constants
def default_academic_config_copy() -> dict:
    return copy.deepcopy(DEFAULT_ACADEMIC_CONFIG)


# College Timezone — falls back to default timezone when stored IANA name is invalid
def college_timezone(college: Optional[College]) -> ZoneInfo:
    tz_name = (college.timezone if college and college.timezone else DEFAULT_COLLEGE_TIMEZONE).strip()
    try:
        return ZoneInfo(tz_name)
    except ZoneInfoNotFoundError:
        return ZoneInfo(DEFAULT_COLLEGE_TIMEZONE)


# Semester Guard — blocks writes with 409 when semester is paused or has no active term
def require_open_semester(college: College) -> None:
    if college.semester_status != "ACTIVE" or college.active_term_id is None:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail={
                "code": "SEMESTER_PAUSED",
                "message": "Semester has ended — attendance and leave submissions are paused until a new semester starts.",
            },
        )


# Term Resolution — validates requested term ownership before falling back to active or latest term
async def resolve_college_display_term_id(
    db: AsyncSession,
    college: College,
    requested_term_id: Optional[uuid.UUID] = None,
) -> Optional[uuid.UUID]:
    if requested_term_id is not None:
        term_ok = (
            await db.execute(
                select(AcademicTerm.id).where(
                    AcademicTerm.id == requested_term_id,
                    AcademicTerm.college_id == college.id,
                )
            )
        ).scalars().first()
        if not term_ok:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Semester not found for your college",
            )
        return requested_term_id
    if college.active_term_id is not None:
        return college.active_term_id
    return (
        await db.execute(
            select(AcademicTerm.id)
            .where(AcademicTerm.college_id == college.id)
            .order_by(AcademicTerm.term_number.desc())
            .limit(1)
        )
    ).scalars().first()


# Tenant Backfill — initializes default college and term and backfills NULL tenant columns
async def ensure_default_college_and_backfill(db: AsyncSession) -> College:
    # Default College
    existing_college = (
        await db.execute(select(College).where(College.code == DEFAULT_COLLEGE_CODE))
    ).scalars().first()
    if existing_college is None:
        any_college = (await db.execute(select(College).limit(1))).scalars().first()
        if any_college is None:
            existing_college = College(
                id=uuid.uuid4(),
                code=DEFAULT_COLLEGE_CODE,
                name=DEFAULT_COLLEGE_NAME,
                short_name=DEFAULT_COLLEGE_SHORT_NAME,
                timezone=DEFAULT_COLLEGE_TIMEZONE,
                academic_config=default_academic_config_copy(),
                semester_status="ACTIVE",
                is_active=True,
            )
            db.add(existing_college)
            await db.flush()
        else:
            existing_college = any_college

    # Active Term
    term_id: Optional[uuid.UUID] = existing_college.active_term_id
    if existing_college.semester_status == "ACTIVE":
        active_term = None
        if term_id is not None:
            active_term = (
                await db.execute(select(AcademicTerm).where(AcademicTerm.id == term_id))
            ).scalars().first()
        if active_term is None:
            active_term = (
                await db.execute(
                    select(AcademicTerm).where(
                        AcademicTerm.college_id == existing_college.id,
                        AcademicTerm.status == "ACTIVE",
                    )
                )
            ).scalars().first()
        if active_term is None:
            max_num = (
                await db.execute(
                    select(func.coalesce(func.max(AcademicTerm.term_number), 0)).where(
                        AcademicTerm.college_id == existing_college.id
                    )
                )
            ).scalar_one()
            next_num = int(max_num) + 1
            active_term = AcademicTerm(
                id=uuid.uuid4(),
                college_id=existing_college.id,
                term_number=next_num,
                code=f"TERM-{next_num}",
                name="Current Semester" if next_num == 1 else f"Semester Cycle {next_num}",
                status="ACTIVE",
                started_at=datetime.now(timezone.utc),
            )
            db.add(active_term)
            await db.flush()
        existing_college.active_term_id = active_term.id
        term_id = active_term.id

    # Non-Term Backfill
    for model in (User, Book, BookReservation, EmailOTP):
        await db.execute(
            update(model).where(model.college_id.is_(None)).values(college_id=existing_college.id)
        )

    # Term Backfill
    fallback_term_id = term_id
    if fallback_term_id is None:
        latest_term = (
            await db.execute(
                select(AcademicTerm)
                .where(AcademicTerm.college_id == existing_college.id)
                .order_by(AcademicTerm.term_number.desc())
                .limit(1)
            )
        ).scalars().first()
        fallback_term_id = latest_term.id if latest_term else None

    for term_model in (Course, AttendanceSession, LeaveApplication):
        await db.execute(
            update(term_model)
            .where(term_model.college_id.is_(None))
            .values(college_id=existing_college.id)
        )
        if fallback_term_id is not None:
            await db.execute(
                update(term_model)
                .where(
                    term_model.college_id == existing_college.id,
                    term_model.term_id.is_(None),
                )
                .values(term_id=fallback_term_id)
            )

    await db.commit()
    await db.refresh(existing_college)
    return existing_college


# College Lookup — falls back to default, earliest active, or newly created college when code is omitted
async def get_college_by_code_or_default(
    db: AsyncSession, college_code: Optional[str] = None
) -> College:
    normalized = normalize_college_code(college_code)
    if normalized:
        college = (
            await db.execute(
                select(College).where(College.code == normalized, College.is_active == True)
            )
        ).scalars().first()
        if not college:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"College profile '{normalized}' not found",
            )
        return college

    default_college = (
        await db.execute(
            select(College).where(College.code == DEFAULT_COLLEGE_CODE, College.is_active == True)
        )
    ).scalars().first()
    if default_college:
        return default_college

    first_college = (
        await db.execute(select(College).where(College.is_active == True).order_by(College.created_at.asc()).limit(1))
    ).scalars().first()
    if first_college:
        return first_college

    return await ensure_default_college_and_backfill(db)


# User College
async def get_college_for_user(db: AsyncSession, user: User) -> College:
    if user.college_id is not None:
        college = (
            await db.execute(select(College).where(College.id == user.college_id))
        ).scalars().first()
        if college:
            return college
    return await get_college_by_code_or_default(db, None)


# Archive Summary
async def compute_term_archive_summary(
    db: AsyncSession, college_id: uuid.UUID, term_id: uuid.UUID
) -> dict:
    # Course Count
    total_courses = int(
        (
            await db.execute(
                select(func.count())
                .select_from(Course)
                .where(Course.college_id == college_id, Course.term_id == term_id)
            )
        ).scalar_one()
        or 0
    )

    # Session Metrics
    sessions = (
        await db.execute(
            select(AttendanceSession).where(
                AttendanceSession.college_id == college_id,
                AttendanceSession.term_id == term_id,
            )
        )
    ).scalars().all()
    total_sessions = len(sessions)
    completed_sessions = sum(1 for s in sessions if s.status == "COMPLETED")
    session_ids = [s.id for s in sessions]

    total_records = 0
    verified_records = 0
    if session_ids:
        records = (
            await db.execute(
                select(AttendanceRecord.status).where(AttendanceRecord.session_id.in_(session_ids))
            )
        ).all()
        total_records = len(records)
        verified_records = sum(1 for (st,) in records if st in ("VERIFIED", "PRESENT", "MANUAL"))

    avg_pct = round((verified_records / total_records) * 100.0, 2) if total_records else 0.0

    # Leave Metrics
    leaves = (
        await db.execute(
            select(LeaveApplication.status).where(
                LeaveApplication.college_id == college_id,
                LeaveApplication.term_id == term_id,
            )
        )
    ).all()
    approved_leaves = sum(1 for (st,) in leaves if st == "APPROVED")
    rejected_leaves = sum(1 for (st,) in leaves if st == "REJECTED")
    pending_leaves = sum(1 for (st,) in leaves if st == "PENDING")

    return {
        "total_courses": total_courses,
        "total_sessions": total_sessions,
        "completed_sessions": completed_sessions,
        "total_attendance_records": total_records,
        "verified_attendance_records": verified_records,
        "average_attendance_pct": avg_pct,
        "total_leave_applications": len(leaves),
        "approved_leaves": approved_leaves,
        "rejected_leaves": rejected_leaves,
        "pending_leaves": pending_leaves,
    }
