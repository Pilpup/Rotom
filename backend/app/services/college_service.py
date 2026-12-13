# College Service

from __future__ import annotations

import csv
import io
import re
import uuid
from datetime import datetime, timezone
from pathlib import Path
from typing import Optional

from fastapi import HTTPException
from sqlalchemy import func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.academic import dept_key, normalize_department_upper
from app.core.college import (
    compute_term_archive_summary,
    default_academic_config_copy,
    normalize_college_code,
)
from app.core.security import hash_password
from app.models.attendance import (
    AttendanceRecord,
    AttendanceSession,
    Course,
    CourseUnit,
    LeaveApplication,
    UnitTopic,
    User,
)
from app.models.college import AcademicTerm, College
from app.models.library import Book
from app.schemas.college import (
    AcademicTermResponse,
    ArchivedCourseItem,
    ArchivedLeaveItem,
    ArchivedSessionItem,
    CollegeAdminResponse,
    CollegeCreateRequest,
    CollegeImportPack,
    CollegeImportResult,
    CollegePublicResponse,
    CollegeUpdateRequest,
    EndSemesterResponse,
    StartSemesterRequest,
    StartSemesterResponse,
    TermArchiveResponse,
)

ARCHIVES_ROOT = Path(__file__).resolve().parents[2] / "archives"


# Term Code
def _clean_term_code(raw: Optional[str], fallback_num: int) -> str:
    if not raw:
        return f"TERM-{fallback_num}"
    cleaned = re.sub(r"[^A-Za-z0-9_-]", "-", raw.strip().upper()).strip("-")
    return (cleaned or f"TERM-{fallback_num}")[:40]


# Config Normalization
def _normalize_config(config_obj) -> dict:
    if config_obj is None:
        return default_academic_config_copy()
    if hasattr(config_obj, "model_dump"):
        return config_obj.model_dump()
    return dict(config_obj)


# Public Response
async def to_public_college_response(db: AsyncSession, college: College) -> CollegePublicResponse:
    active_term = None
    if college.active_term_id is not None:
        active_term = (
            await db.execute(select(AcademicTerm).where(AcademicTerm.id == college.active_term_id))
        ).scalars().first()
    return CollegePublicResponse(
        id=college.id,
        code=college.code,
        name=college.name,
        short_name=college.short_name,
        timezone=college.timezone,
        semester_status=college.semester_status,
        active_term=AcademicTermResponse.model_validate(active_term) if active_term else None,
        academic_config=college.academic_config or default_academic_config_copy(),
    )


# Admin Response
async def to_admin_college_response(db: AsyncSession, college: College) -> CollegeAdminResponse:
    active_term = None
    if college.active_term_id is not None:
        active_term = (
            await db.execute(select(AcademicTerm).where(AcademicTerm.id == college.active_term_id))
        ).scalars().first()
    term_count = int(
        (await db.execute(select(func.count()).select_from(AcademicTerm).where(AcademicTerm.college_id == college.id))).scalar_one()
        or 0
    )
    user_count = int(
        (await db.execute(select(func.count()).select_from(User).where(User.college_id == college.id))).scalar_one()
        or 0
    )
    course_count = 0
    if college.active_term_id is not None:
        course_count = int(
            (
                await db.execute(
                    select(func.count()).select_from(Course).where(
                        Course.college_id == college.id,
                        Course.term_id == college.active_term_id,
                    )
                )
            ).scalar_one()
            or 0
        )
    book_count = int(
        (await db.execute(select(func.count()).select_from(Book).where(Book.college_id == college.id))).scalar_one()
        or 0
    )
    return CollegeAdminResponse(
        id=college.id,
        code=college.code,
        name=college.name,
        short_name=college.short_name,
        timezone=college.timezone,
        semester_status=college.semester_status,
        active_term_id=college.active_term_id,
        active_term=AcademicTermResponse.model_validate(active_term) if active_term else None,
        term_count=term_count,
        user_count=user_count,
        course_count=course_count,
        book_count=book_count,
        is_active=college.is_active,
        academic_config=college.academic_config or default_academic_config_copy(),
        created_at=college.created_at,
    )


# Create College
async def create_college(db: AsyncSession, payload: CollegeCreateRequest) -> College:
    code = normalize_college_code(payload.code)
    if not code or len(code) < 2:
        raise HTTPException(status_code=400, detail="College code must contain at least 2 letters/digits")

    existing = (await db.execute(select(College).where(College.code == code))).scalars().first()
    if existing:
        raise HTTPException(status_code=409, detail=f"College '{code}' already exists")

    college = College(
        id=uuid.uuid4(),
        code=code,
        name=payload.name.strip(),
        short_name=(payload.short_name or code).strip(),
        timezone=(payload.timezone or "Asia/Kolkata").strip(),
        faculty_passcode_hash=hash_password(payload.faculty_passcode) if payload.faculty_passcode else None,
        academic_config=_normalize_config(payload.academic_config),
        semester_status="PAUSED" if payload.start_paused else "ACTIVE",
        is_active=True,
    )
    db.add(college)
    await db.flush()

    if not payload.start_paused:
        term = AcademicTerm(
            id=uuid.uuid4(),
            college_id=college.id,
            term_number=1,
            code=_clean_term_code(payload.initial_term_code, 1),
            name=(payload.initial_term_name or "Semester 1").strip(),
            status="ACTIVE",
            started_at=datetime.now(timezone.utc),
        )
        db.add(term)
        await db.flush()
        college.active_term_id = term.id

    await db.commit()
    await db.refresh(college)
    return college


# Update College
async def update_college(db: AsyncSession, code: str, payload: CollegeUpdateRequest) -> College:
    norm_code = normalize_college_code(code)
    college = (await db.execute(select(College).where(College.code == norm_code))).scalars().first()
    if not college:
        raise HTTPException(status_code=404, detail=f"College '{norm_code}' not found")

    if payload.name is not None:
        college.name = payload.name.strip()
    if payload.short_name is not None:
        college.short_name = payload.short_name.strip()
    if payload.timezone is not None:
        college.timezone = payload.timezone.strip()
    if payload.faculty_passcode is not None:
        college.faculty_passcode_hash = hash_password(payload.faculty_passcode)
    if payload.academic_config is not None:
        college.academic_config = _normalize_config(payload.academic_config)
    if payload.is_active is not None:
        college.is_active = payload.is_active
    college.updated_at = datetime.now(timezone.utc)

    await db.commit()
    await db.refresh(college)
    return college


# Pack Import
async def import_college_pack(db: AsyncSession, pack: CollegeImportPack) -> CollegeImportResult:
    # College Upsert
    code = normalize_college_code(pack.college.code)
    if not code or len(code) < 2:
        raise HTTPException(status_code=400, detail="College code must contain at least 2 letters/digits")

    college = (await db.execute(select(College).where(College.code == code))).scalars().first()
    if college is None:
        college = await create_college(db, pack.college)
    else:
        await update_college(
            db,
            code,
            CollegeUpdateRequest(
                name=pack.college.name,
                short_name=pack.college.short_name,
                timezone=pack.college.timezone,
                faculty_passcode=pack.college.faculty_passcode,
                academic_config=pack.college.academic_config,
            ),
        )
        await db.refresh(college)

    # User Upsert
    users_created = 0
    users_updated = 0
    email_to_user: dict[str, User] = {}
    existing_users = (
        await db.execute(select(User).where(User.college_id == college.id))
    ).scalars().all()
    for u in existing_users:
        email_to_user[u.email.lower()] = u

    for u_spec in pack.users:
        norm_email = u_spec.email.strip().lower()
        norm_roll = u_spec.roll_number.strip().upper() if u_spec.roll_number else None
        norm_role = (u_spec.role or "STUDENT").strip().upper()
        existing_u = email_to_user.get(norm_email)
        if existing_u is None:
            new_u = User(
                id=uuid.uuid4(),
                college_id=college.id,
                email=norm_email,
                hashed_password=hash_password(u_spec.password),
                full_name=u_spec.name.strip(),
                roll_number=norm_roll,
                role=norm_role,
                department=u_spec.department,
                program=u_spec.program,
                semester=u_spec.semester,
                section=u_spec.section,
                is_active=True,
            )
            db.add(new_u)
            await db.flush()
            email_to_user[norm_email] = new_u
            users_created += 1
        else:
            existing_u.full_name = u_spec.name.strip()
            existing_u.role = norm_role
            if norm_roll is not None:
                existing_u.roll_number = norm_roll
            if u_spec.department is not None:
                existing_u.department = u_spec.department
            if u_spec.program is not None:
                existing_u.program = u_spec.program
            if u_spec.semester is not None:
                existing_u.semester = u_spec.semester
            if u_spec.section is not None:
                existing_u.section = u_spec.section
            users_updated += 1

    # Course Upsert — requires an active term so imported courses bind to a semester
    courses_created = 0
    courses_updated = 0
    if pack.courses:
        if college.active_term_id is None:
            raise HTTPException(
                status_code=409,
                detail="Cannot import courses while semester is paused — start a semester first.",
            )
        target_term_id = college.active_term_id
        for c_spec in pack.courses:
            c_code = c_spec.course_code.strip().upper()
            teacher_id = None
            if c_spec.teacher_email:
                t_user = email_to_user.get(c_spec.teacher_email.strip().lower())
                if t_user:
                    teacher_id = t_user.id

            course = (
                await db.execute(
                    select(Course).where(
                        Course.college_id == college.id,
                        Course.term_id == target_term_id,
                        Course.course_code == c_code,
                    )
                )
            ).scalars().first()
            if course is None:
                course = Course(
                    id=uuid.uuid4(),
                    college_id=college.id,
                    term_id=target_term_id,
                    course_code=c_code,
                    course_name=c_spec.course_name.strip(),
                    teacher_id=teacher_id,
                    program=c_spec.program,
                    department=c_spec.department,
                    semester=c_spec.semester,
                    category=c_spec.category,
                    course_type=c_spec.course_type,
                    credits=c_spec.credits,
                    periods_l=c_spec.periods_l,
                    periods_t=c_spec.periods_t,
                    periods_p=c_spec.periods_p,
                )
                db.add(course)
                await db.flush()
                courses_created += 1
            else:
                course.course_name = c_spec.course_name.strip()
                course.program = c_spec.program
                course.department = c_spec.department
                course.semester = c_spec.semester
                if teacher_id is not None:
                    course.teacher_id = teacher_id
                course.category = c_spec.category
                course.course_type = c_spec.course_type
                course.credits = c_spec.credits
                course.periods_l = c_spec.periods_l
                course.periods_t = c_spec.periods_t
                course.periods_p = c_spec.periods_p
                courses_updated += 1

            for u_spec in c_spec.units:
                unit = (
                    await db.execute(
                        select(CourseUnit).where(
                            CourseUnit.course_id == course.id,
                            CourseUnit.unit_number == u_spec.unit_number,
                        )
                    )
                ).scalars().first()
                if unit is None:
                    unit = CourseUnit(
                        id=uuid.uuid4(),
                        course_id=course.id,
                        unit_number=u_spec.unit_number,
                        unit_title=u_spec.unit_title.strip(),
                        teaching_hours=u_spec.teaching_hours,
                    )
                    db.add(unit)
                    await db.flush()
                else:
                    unit.unit_title = u_spec.unit_title.strip()
                    unit.teaching_hours = u_spec.teaching_hours

                for t_spec in u_spec.topics:
                    topic = (
                        await db.execute(
                            select(UnitTopic).where(
                                UnitTopic.unit_id == unit.id,
                                UnitTopic.topic_order == t_spec.topic_order,
                            )
                        )
                    ).scalars().first()
                    if topic is None:
                        db.add(
                            UnitTopic(
                                id=uuid.uuid4(),
                                unit_id=unit.id,
                                topic_order=t_spec.topic_order,
                                topic_name=t_spec.topic_name.strip(),
                            )
                        )
                    else:
                        topic.topic_name = t_spec.topic_name.strip()

    # Book Upsert
    books_created = 0
    books_updated = 0
    for b_spec in pack.books:
        isbn_clean = b_spec.isbn.strip().replace("-", "").upper()
        book = (
            await db.execute(
                select(Book).where(Book.college_id == college.id, Book.isbn == isbn_clean)
            )
        ).scalars().first()
        avail = b_spec.available_copies if b_spec.available_copies is not None else b_spec.total_copies
        avail = max(0, min(avail, b_spec.total_copies))
        if book is None:
            db.add(
                Book(
                    id=uuid.uuid4(),
                    college_id=college.id,
                    title=b_spec.title.strip(),
                    author=b_spec.author.strip(),
                    isbn=isbn_clean,
                    category=b_spec.category.strip().upper(),
                    total_copies=b_spec.total_copies,
                    available_copies=avail,
                    shelf_location=b_spec.shelf_location.strip(),
                    edition=b_spec.edition,
                    overview=b_spec.overview,
                    table_of_contents=b_spec.table_of_contents,
                )
            )
            books_created += 1
        else:
            book.title = b_spec.title.strip()
            book.author = b_spec.author.strip()
            book.category = b_spec.category.strip().upper()
            book.total_copies = b_spec.total_copies
            book.available_copies = avail
            book.shelf_location = b_spec.shelf_location.strip()
            book.edition = b_spec.edition
            book.overview = b_spec.overview
            book.table_of_contents = b_spec.table_of_contents
            books_updated += 1

    await db.commit()
    await db.refresh(college)
    return CollegeImportResult(
        college=await to_public_college_response(db, college),
        courses_created=courses_created,
        courses_updated=courses_updated,
        users_created=users_created,
        users_updated=users_updated,
        books_created=books_created,
        books_updated=books_updated,
    )


# Pack Export
async def export_college_pack(db: AsyncSession, college_code: str) -> dict:
    # College Lookup
    norm_code = normalize_college_code(college_code)
    college = (await db.execute(select(College).where(College.code == norm_code))).scalars().first()
    if not college:
        raise HTTPException(status_code=404, detail=f"College '{norm_code}' not found")

    active_term = None
    if college.active_term_id:
        active_term = (
            await db.execute(select(AcademicTerm).where(AcademicTerm.id == college.active_term_id))
        ).scalars().first()

    # Course Export
    courses_payload = []
    if active_term:
        courses = (
            await db.execute(
                select(Course).where(Course.college_id == college.id, Course.term_id == active_term.id)
            )
        ).scalars().all()
        teacher_ids = {c.teacher_id for c in courses if c.teacher_id}
        teacher_email_by_id: dict[uuid.UUID, str] = {}
        if teacher_ids:
            teachers = (await db.execute(select(User).where(User.id.in_(teacher_ids)))).scalars().all()
            teacher_email_by_id = {t.id: t.email for t in teachers}

        for c in courses:
            units = (
                await db.execute(
                    select(CourseUnit).where(CourseUnit.course_id == c.id).order_by(CourseUnit.unit_number)
                )
            ).scalars().all()
            unit_list = []
            for u in units:
                topics = (
                    await db.execute(
                        select(UnitTopic).where(UnitTopic.unit_id == u.id).order_by(UnitTopic.topic_order)
                    )
                ).scalars().all()
                unit_list.append(
                    {
                        "unit_number": u.unit_number,
                        "unit_title": u.unit_title,
                        "teaching_hours": u.teaching_hours,
                        "topics": [
                            {"topic_order": t.topic_order, "topic_name": t.topic_name} for t in topics
                        ],
                    }
                )
            courses_payload.append(
                {
                    "course_code": c.course_code,
                    "course_name": c.course_name,
                    "program": c.program,
                    "department": c.department,
                    "semester": c.semester,
                    "category": c.category,
                    "course_type": c.course_type,
                    "credits": c.credits,
                    "periods_l": c.periods_l,
                    "periods_t": c.periods_t,
                    "periods_p": c.periods_p,
                    "teacher_email": teacher_email_by_id.get(c.teacher_id) if c.teacher_id else None,
                    "units": unit_list,
                }
            )

    # Book Export
    books = (await db.execute(select(Book).where(Book.college_id == college.id))).scalars().all()
    books_payload = [
        {
            "title": b.title,
            "author": b.author,
            "isbn": b.isbn,
            "category": b.category,
            "total_copies": b.total_copies,
            "available_copies": b.available_copies,
            "shelf_location": b.shelf_location,
            "edition": b.edition,
            "overview": b.overview,
            "table_of_contents": b.table_of_contents,
        }
        for b in books
    ]

    return {
        "college": {
            "code": college.code,
            "name": college.name,
            "short_name": college.short_name,
            "timezone": college.timezone,
            "academic_config": college.academic_config,
            "initial_term_name": active_term.name if active_term else "Semester 1",
            "initial_term_code": active_term.code if active_term else "TERM-1",
            "start_paused": college.semester_status == "PAUSED",
        },
        "courses": courses_payload,
        "users": [],
        "books": books_payload,
    }


# End Semester
async def end_college_semester(
    db: AsyncSession,
    college_code: str,
    *,
    notes: Optional[str] = None,
    write_archive_file: bool = True,
) -> EndSemesterResponse:
    norm_code = normalize_college_code(college_code)
    college = (await db.execute(select(College).where(College.code == norm_code))).scalars().first()
    if not college:
        raise HTTPException(status_code=404, detail=f"College '{norm_code}' not found")
    if college.semester_status != "ACTIVE" or college.active_term_id is None:
        raise HTTPException(
            status_code=409,
            detail=f"College '{college.code}' semester is already paused.",
        )

    term = (
        await db.execute(select(AcademicTerm).where(AcademicTerm.id == college.active_term_id))
    ).scalars().first()
    if not term:
        raise HTTPException(status_code=404, detail="Active term not found")

    now = datetime.now(timezone.utc)
    # Session Closeout
    await db.execute(
        update(AttendanceSession)
        .where(
            AttendanceSession.college_id == college.id,
            AttendanceSession.term_id == term.id,
            AttendanceSession.status == "ACTIVE",
        )
        .values(status="COMPLETED", ended_at=now, audit_run_at=now)
    )
    await db.flush()

    # Term Archive
    summary = await compute_term_archive_summary(db, college.id, term.id)
    if notes:
        summary["notes"] = notes.strip()

    term.status = "ARCHIVED"
    term.ended_at = now
    term.archive_summary = summary

    college.semester_status = "PAUSED"
    college.active_term_id = None
    college.updated_at = now

    await db.commit()
    await db.refresh(term)
    await db.refresh(college)

    # Archive File
    archive_file_rel: Optional[str] = None
    if write_archive_file:
        bundle = await build_term_archive_payload(db, college, term, viewer_user=None)
        target_dir = ARCHIVES_ROOT / college.code
        target_dir.mkdir(parents=True, exist_ok=True)
        target_path = target_dir / f"{term.code}.json"
        target_path.write_text(bundle.model_dump_json(indent=2), encoding="utf-8")
        archive_file_rel = str(target_path.relative_to(ARCHIVES_ROOT.parent))

    return EndSemesterResponse(
        college_code=college.code,
        semester_status=college.semester_status,
        ended_term=AcademicTermResponse.model_validate(term),
        archive_file=archive_file_rel,
    )


# Program Max Semester
def _program_max_semester(college: College, program_name: Optional[str]) -> int:
    cfg = college.academic_config or {}
    programs = cfg.get("programs") or []
    if program_name:
        needle = program_name.strip().lower().replace("-", "").replace(".", "").replace(" ", "")
        for p in programs:
            p_norm = (p.get("name") or "").strip().lower().replace("-", "").replace(".", "").replace(" ", "")
            if p_norm == needle and isinstance(p.get("semester_count"), int):
                return int(p["semester_count"])
    counts = [int(p["semester_count"]) for p in programs if isinstance(p.get("semester_count"), int)]
    return max(counts) if counts else 8


# Start Semester
async def start_college_semester(
    db: AsyncSession,
    college_code: str,
    payload: StartSemesterRequest,
) -> StartSemesterResponse:
    norm_code = normalize_college_code(college_code)
    college = (await db.execute(select(College).where(College.code == norm_code))).scalars().first()
    if not college:
        raise HTTPException(status_code=404, detail=f"College '{norm_code}' not found")
    if college.semester_status == "ACTIVE" and college.active_term_id is not None:
        raise HTTPException(
            status_code=409,
            detail=f"College '{college.code}' already has an active semester. End the current semester first.",
        )

    max_num = int(
        (
            await db.execute(
                select(func.coalesce(func.max(AcademicTerm.term_number), 0)).where(
                    AcademicTerm.college_id == college.id
                )
            )
        ).scalar_one()
        or 0
    )
    next_num = max_num + 1
    term_code = _clean_term_code(payload.code, next_num)

    # Duplicate Check
    dup_code = (
        await db.execute(
            select(AcademicTerm).where(
                AcademicTerm.college_id == college.id,
                AcademicTerm.code == term_code,
            )
        )
    ).scalars().first()
    if dup_code:
        raise HTTPException(status_code=409, detail=f"Term code '{term_code}' already exists for '{college.code}'")

    # Term Activation
    now = datetime.now(timezone.utc)
    new_term = AcademicTerm(
        id=uuid.uuid4(),
        college_id=college.id,
        term_number=next_num,
        code=term_code,
        name=payload.name.strip(),
        status="ACTIVE",
        started_at=now,
    )
    db.add(new_term)
    await db.flush()

    college.semester_status = "ACTIVE"
    college.active_term_id = new_term.id
    college.updated_at = now

    # Student Promotion
    students_promoted = 0
    if payload.promote_students:
        students = (
            await db.execute(
                select(User).where(
                    User.college_id == college.id,
                    User.role == "STUDENT",
                    User.is_active == True,
                )
            )
        ).scalars().all()
        for stu in students:
            if stu.semester is None:
                continue
            max_sem = _program_max_semester(college, stu.program)
            if stu.semester < max_sem:
                stu.semester = stu.semester + 1
                students_promoted += 1

    # Course Carryover
    courses_carried = 0
    if payload.carry_courses:
        prev_term = (
            await db.execute(
                select(AcademicTerm)
                .where(
                    AcademicTerm.college_id == college.id,
                    AcademicTerm.term_number < next_num,
                )
                .order_by(AcademicTerm.term_number.desc())
                .limit(1)
            )
        ).scalars().first()
        if prev_term:
            prev_courses = (
                await db.execute(
                    select(Course).where(
                        Course.college_id == college.id,
                        Course.term_id == prev_term.id,
                    )
                )
            ).scalars().all()
            for old_c in prev_courses:
                new_c = Course(
                    id=uuid.uuid4(),
                    college_id=college.id,
                    term_id=new_term.id,
                    course_code=old_c.course_code,
                    course_name=old_c.course_name,
                    teacher_id=old_c.teacher_id,
                    program=old_c.program,
                    department=old_c.department,
                    semester=old_c.semester,
                    category=old_c.category,
                    course_type=old_c.course_type,
                    credits=old_c.credits,
                    periods_l=old_c.periods_l,
                    periods_t=old_c.periods_t,
                    periods_p=old_c.periods_p,
                    rssi_cutoff=old_c.rssi_cutoff,
                )
                db.add(new_c)
                await db.flush()
                old_units = (
                    await db.execute(select(CourseUnit).where(CourseUnit.course_id == old_c.id))
                ).scalars().all()
                for old_u in old_units:
                    new_u = CourseUnit(
                        id=uuid.uuid4(),
                        course_id=new_c.id,
                        unit_number=old_u.unit_number,
                        unit_title=old_u.unit_title,
                        teaching_hours=old_u.teaching_hours,
                    )
                    db.add(new_u)
                    await db.flush()
                    old_topics = (
                        await db.execute(select(UnitTopic).where(UnitTopic.unit_id == old_u.id))
                    ).scalars().all()
                    for old_t in old_topics:
                        db.add(
                            UnitTopic(
                                id=uuid.uuid4(),
                                unit_id=new_u.id,
                                topic_order=old_t.topic_order,
                                topic_name=old_t.topic_name,
                            )
                        )
                courses_carried += 1

    await db.commit()
    await db.refresh(new_term)

    return StartSemesterResponse(
        college_code=college.code,
        semester_status=college.semester_status,
        active_term=AcademicTermResponse.model_validate(new_term),
        students_promoted=students_promoted,
        courses_carried=courses_carried,
    )


# Archive Payload
async def build_term_archive_payload(
    db: AsyncSession,
    college: College,
    term: AcademicTerm,
    viewer_user: Optional[User] = None,
) -> TermArchiveResponse:
    # Course Scope
    courses = (
        await db.execute(
            select(Course)
            .where(Course.college_id == college.id, Course.term_id == term.id)
            .order_by(Course.semester.asc(), Course.course_code.asc())
        )
    ).scalars().all()
    course_by_id = {c.id: c for c in courses}

    session_stmt = (
        select(AttendanceSession)
        .where(AttendanceSession.college_id == college.id, AttendanceSession.term_id == term.id)
        .order_by(AttendanceSession.started_at.desc())
    )
    role = (viewer_user.role if viewer_user else "DEVELOPER").upper()
    if viewer_user and role == "TEACHER":
        session_stmt = session_stmt.where(AttendanceSession.teacher_id == viewer_user.id)

    sessions = (await db.execute(session_stmt)).scalars().all()
    teacher_ids = {s.teacher_id for s in sessions}
    teacher_map: dict[uuid.UUID, User] = {}
    if teacher_ids:
        teachers = (await db.execute(select(User).where(User.id.in_(teacher_ids)))).scalars().all()
        teacher_map = {t.id: t for t in teachers}

    student_status_by_session: dict[uuid.UUID, str] = {}
    if viewer_user and role == "STUDENT":
        if sessions:
            stu_records = (
                await db.execute(
                    select(AttendanceRecord).where(
                        AttendanceRecord.student_id == viewer_user.id,
                        AttendanceRecord.session_id.in_([s.id for s in sessions]),
                    )
                )
            ).scalars().all()
            # Session Eligibility — matches records or eligible semester and department
            student_status_by_session = {r.session_id: r.status for r in stu_records}
        stu_dept_norm = dept_key(viewer_user.department)
        filtered_sessions = []
        for s in sessions:
            if s.id in student_status_by_session:
                filtered_sessions.append(s)
            elif viewer_user.semester and s.eligibility_semester == viewer_user.semester:
                if not s.eligibility_department or not stu_dept_norm or dept_key(
                    s.eligibility_department
                ) == stu_dept_norm:
                    filtered_sessions.append(s)
        sessions = filtered_sessions

    session_items = [
        ArchivedSessionItem(
            id=s.id,
            course_id=s.course_id,
            course_code=course_by_id[s.course_id].course_code if s.course_id in course_by_id else None,
            course_name=course_by_id[s.course_id].course_name if s.course_id in course_by_id else None,
            teacher_name=teacher_map[s.teacher_id].full_name if s.teacher_id in teacher_map else None,
            eligibility_program=s.eligibility_program,
            eligibility_department=s.eligibility_department,
            eligibility_semester=s.eligibility_semester,
            class_type=s.class_type,
            batch_type=s.batch_type,
            unit=s.unit,
            topic_covered=s.topic_covered,
            status=s.status,
            started_at=s.started_at,
            ended_at=s.ended_at,
            total_enrolled=s.total_enrolled,
            total_verified=s.total_verified,
            total_unverified=s.total_unverified,
            student_status=student_status_by_session.get(s.id),
        )
        for s in sessions
    ]

    # Leave Scope — restricts leaves by role and HOD department
    leave_stmt = (
        select(LeaveApplication)
        .where(LeaveApplication.college_id == college.id, LeaveApplication.term_id == term.id)
        .order_by(LeaveApplication.created_at.desc())
    )
    if viewer_user and role in ("STUDENT", "TEACHER", "STAFF"):
        leave_stmt = leave_stmt.where(LeaveApplication.student_id == viewer_user.id)

    leaves = (await db.execute(leave_stmt)).scalars().all()
    if (
        viewer_user
        and role == "HOD"
        and viewer_user.department
        and normalize_department_upper(viewer_user.department) != "FACULTY"
    ):
        hod_dept_key = dept_key(viewer_user.department)
        leaves = [lv for lv in leaves if dept_key(lv.department) == hod_dept_key]

    leave_student_ids = {lv.student_id for lv in leaves}
    stu_map: dict[uuid.UUID, User] = {}
    if leave_student_ids:
        stu_rows = (await db.execute(select(User).where(User.id.in_(leave_student_ids)))).scalars().all()
        stu_map = {u.id: u for u in stu_rows}

    leave_items = [
        ArchivedLeaveItem(
            id=lv.id,
            student_id=lv.student_id,
            student_name=stu_map[lv.student_id].full_name if lv.student_id in stu_map else None,
            roll_number=stu_map[lv.student_id].roll_number if lv.student_id in stu_map else None,
            department=lv.department,
            from_date=lv.from_date.isoformat(),
            to_date=lv.to_date.isoformat(),
            reason=lv.reason,
            status=lv.status,
            review_comment=lv.review_comment,
            created_at=lv.created_at,
        )
        for lv in leaves
    ]

    term_out = AcademicTermResponse.model_validate(term)
    if term_out.archive_summary is None:
        term_out.archive_summary = await compute_term_archive_summary(db, college.id, term.id)

    return TermArchiveResponse(
        college_code=college.code,
        college_name=college.name,
        term=term_out,
        courses=[
            ArchivedCourseItem(
                id=c.id,
                course_code=c.course_code,
                course_name=c.course_name,
                program=c.program,
                department=c.department,
                semester=c.semester,
            )
            for c in courses
        ],
        sessions=session_items,
        leaves=leave_items,
    )


# CSV Export
async def build_term_csv_export(
    db: AsyncSession,
    college: College,
    term: AcademicTerm,
    viewer_user: Optional[User] = None,
) -> str:
    archive = await build_term_archive_payload(db, college, term, viewer_user=viewer_user)
    buf = io.StringIO()
    writer = csv.writer(buf)
    writer.writerow(["College", archive.college_code, archive.college_name])
    writer.writerow(["Semester", archive.term.code, archive.term.name, archive.term.status])
    writer.writerow([])
    writer.writerow(["ATTENDANCE SESSIONS"])
    writer.writerow(
        [
            "Session ID",
            "Course Code",
            "Course Name",
            "Teacher",
            "Program",
            "Department",
            "Semester",
            "Class Type",
            "Started At",
            "Status",
            "Verified",
            "Total Enrolled",
            "My Status",
        ]
    )
    for s in archive.sessions:
        writer.writerow(
            [
                str(s.id),
                s.course_code or "",
                s.course_name or "",
                s.teacher_name or "",
                s.eligibility_program or "",
                s.eligibility_department or "",
                s.eligibility_semester or "",
                s.class_type or "",
                s.started_at.isoformat(),
                s.status,
                s.total_verified,
                s.total_enrolled,
                s.student_status or "",
            ]
        )
    writer.writerow([])
    writer.writerow(["LEAVE APPLICATIONS"])
    writer.writerow(["Leave ID", "Student Name", "Roll Number", "Department", "From Date", "To Date", "Status", "Reason"])
    for lv in archive.leaves:
        writer.writerow(
            [
                str(lv.id),
                lv.student_name or "",
                lv.roll_number or "",
                lv.department,
                lv.from_date,
                lv.to_date,
                lv.status,
                lv.reason,
            ]
        )
    return buf.getvalue()
