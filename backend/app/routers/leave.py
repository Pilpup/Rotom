from __future__ import annotations

import uuid
from datetime import date, datetime, timedelta, timezone
from typing import List, Optional

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from app.core.college import (
    get_college_for_user,
    require_open_semester,
    resolve_college_display_term_id,
)
from app.core.http_cache import conditional_json_response
from sqlalchemy import delete, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.academic import (
    department_aliases as _department_aliases,
    normalize_department_upper as _normalize_department,
)
from app.core.security import get_current_user, require_student, require_teacher
from app.database import get_db
from app.models.attendance import LeaveApplication, LeaveApplicationAttachment, User
from app.models.college import AcademicTerm
from app.schemas.leave import (
    LeaveApplicationResponse,
    LeaveCreateRequest,
    LeaveReviewRequest,
)

router = APIRouter(prefix="/leave", tags=["Leave"])


def _effective_leave_date_set(
    from_date: date,
    to_date: date,
    selected_dates: Optional[list[str]] = None,
) -> set[date]:
    if selected_dates:
        parsed: set[date] = set()
        for raw in selected_dates:
            try:
                parsed.add(date.fromisoformat(str(raw)))
            except ValueError:
                pass
        if parsed:
            return parsed
    span = (to_date - from_date).days
    return {from_date + timedelta(days=offset) for offset in range(max(0, span) + 1)}


# Serializes a LeaveApplication row. The v2 contract names (user_id /
# applicant_reason / reviewer_feedback) mirror the legacy columns for
# compatibility.
def _serialize_application(
    app_obj: LeaveApplication,
    student: Optional[User],
    can_review: bool,
    reviewer: Optional[User] = None,
) -> dict:
    has_attachment = bool(app_obj.attachment_name and app_obj.attachment_mime)
    return {
        "id": str(app_obj.id),
        "user_id": str(app_obj.student_id),
        "student_id": str(app_obj.student_id),
        "student_name": student.full_name if student else None,
        "student_roll": student.roll_number if student else None,
        "student_semester": student.semester if student else None,
        "student_program": student.program if student else None,
        "department": app_obj.department,
        "from_date": app_obj.from_date.isoformat(),
        "to_date": app_obj.to_date.isoformat(),
        "selected_dates": app_obj.selected_dates,
        "applicant_reason": app_obj.reason,
        "reason": app_obj.reason,
        "attachment_url": (
            f"api/v1/leave/applications/{app_obj.id}/attachment" if has_attachment else None
        ),
        "attachment_name": app_obj.attachment_name,
        "attachment_mime": app_obj.attachment_mime,
        "attachment_size": app_obj.attachment_size,
        "status": app_obj.status,
        "reviewer_feedback": app_obj.review_comment,
        "review_comment": app_obj.review_comment,
        "reviewer_name": reviewer.full_name if reviewer else None,
        "reviewed_at": app_obj.reviewed_at.isoformat() if app_obj.reviewed_at else None,
        "created_at": app_obj.created_at.isoformat() if app_obj.created_at else None,
        "can_review": can_review,
    }


async def _get_user(db: AsyncSession, user_id) -> Optional[User]:
    return (
        await db.execute(select(User).where(User.id == user_id))
    ).scalars().first()


# Student submits a leave application: routed by their account's department.
# The range itself IS the duration (whole calendar days, inclusive).
#
# Overlap prevention: a new request may not intersect [from, to] of one of the
# student's own PENDING or APPROVED requests.
@router.post("/applications", response_model=LeaveApplicationResponse, status_code=201)
async def submit_leave_application(
    payload: LeaveCreateRequest,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_student),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)

    department = _normalize_department(current_user.department)
    if not department:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Your account has no department set — ask an ADMIN to set it before applying for leave",
        )

    requested_dates = (
        set(payload.selected_dates)
        if payload.selected_dates
        else _effective_leave_date_set(payload.from_date, payload.to_date)
    )
    overlapping = await db.execute(
        select(LeaveApplication).where(
            LeaveApplication.college_id == college.id,
            LeaveApplication.term_id == college.active_term_id,
            LeaveApplication.student_id == current_user.id,
            LeaveApplication.status.in_(["PENDING", "APPROVED"]),
            LeaveApplication.from_date <= payload.to_date,
            LeaveApplication.to_date >= payload.from_date,
        )
    )
    clash = next(
        (
            existing
            for existing in overlapping.scalars().all()
            if _effective_leave_date_set(
                existing.from_date, existing.to_date, existing.selected_dates
            )
            & requested_dates
        ),
        None,
    )
    if clash:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=(
                "You already have a {status} leave overlapping these dates".format(
                    status=clash.status.lower(),
                )
            ),
        )

    attachment_bytes = payload._attachment_bytes
    attachment_mime = payload._canonical_mime
    attachment_name = payload._safe_filename
    serialized_dates = (
        [d.isoformat() for d in payload.selected_dates]
        if payload.selected_dates
        else None
    )

    application = LeaveApplication(
        college_id=college.id,
        term_id=college.active_term_id,
        student_id=current_user.id,
        department=department,
        from_date=payload.from_date,
        to_date=payload.to_date,
        selected_dates=serialized_dates,
        reason=payload.applicant_reason or payload.reason or "",
        attachment_name=attachment_name,
        attachment_mime=attachment_mime,
        attachment_size=len(attachment_bytes) if attachment_bytes is not None else None,
    )
    db.add(application)
    await db.flush()
    if attachment_bytes is not None and attachment_mime and attachment_name:
        db.add(
            LeaveApplicationAttachment(
                application_id=application.id,
                filename=attachment_name,
                mime=attachment_mime,
                size_bytes=len(attachment_bytes),
                data=attachment_bytes,
            )
        )
    await db.commit()
    await db.refresh(application)
    return _serialize_application(application, current_user, can_review=False)


# Student's own applications, newest first (submission history + verdicts).
# The reviewer joins in so the tracker can show WHO decided.
@router.get("/applications/mine", response_model=List[LeaveApplicationResponse])
async def list_my_leave_applications(
    request: Request,
    term_id: Optional[uuid.UUID] = Query(default=None),
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_student),
):
    college = await get_college_for_user(db, current_user)
    target_term_id = await resolve_college_display_term_id(db, college, term_id)
    if target_term_id is None:
        return conditional_json_response(request, [], List[LeaveApplicationResponse])

    res = await db.execute(
        select(LeaveApplication)
        .where(
            LeaveApplication.college_id == college.id,
            LeaveApplication.term_id == target_term_id,
            LeaveApplication.student_id == current_user.id,
        )
        .order_by(LeaveApplication.created_at.desc())
        .limit(200)
    )
    applications = res.scalars().all()

    # One batched lookup for every reviewer involved (avoids N+1)
    reviewer_ids = {a.reviewed_by for a in applications if a.reviewed_by}
    reviewers: dict = {}
    if reviewer_ids:
        res_reviewers = await db.execute(select(User).where(User.id.in_(reviewer_ids)))
        reviewers = {u.id: u for u in res_reviewers.scalars().all()}

    payload = [
        _serialize_application(
            app_obj,
            current_user,
            can_review=False,
            reviewer=reviewers.get(app_obj.reviewed_by),
        )
        for app_obj in applications
    ]
    return conditional_json_response(request, payload, List[LeaveApplicationResponse])


# Department queue for the HOD (and DEVELOPER acting as HOD). All leave
# applications are reviewed by the department HOD (not by regular teachers).
@router.get("/applications", response_model=List[LeaveApplicationResponse])
async def list_department_leave_applications(
    request: Request,
    term_id: Optional[uuid.UUID] = Query(default=None),
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    user_role = (current_user.role or "").upper()
    if user_role not in ("HOD", "DEVELOPER"):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Only the HOD can view leave applications",
        )
    college = await get_college_for_user(db, current_user)
    target_term_id = await resolve_college_display_term_id(db, college, term_id)
    if target_term_id is None:
        return conditional_json_response(request, [], List[LeaveApplicationResponse])

    department = _normalize_department(current_user.department)
    if not department and user_role != "DEVELOPER":
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Set your department to view leave applications",
        )
    query = (
        select(LeaveApplication, User)
        .join(User, User.id == LeaveApplication.student_id)
        .where(
            LeaveApplication.college_id == college.id,
            LeaveApplication.term_id == target_term_id,
        )
        .order_by(LeaveApplication.created_at.desc())
        .limit(200)
    )
    # DEVELOPER acting as HOD or an HOD promoted from Teacher signup (default
    # placeholder "FACULTY" when no branch was chosen) sees all submitted requests;
    # real department HODs see matching canonical aliases.
    if user_role != "DEVELOPER" and department != "FACULTY":
        query = query.where(LeaveApplication.department.in_(_department_aliases(department)))

    res = await db.execute(query)
    rows = res.all()
    reviewer_ids = {app_obj.reviewed_by for app_obj, _ in rows if app_obj.reviewed_by}
    reviewers: dict = {}
    if reviewer_ids:
        res_reviewers = await db.execute(select(User).where(User.id.in_(reviewer_ids)))
        reviewers = {u.id: u for u in res_reviewers.scalars().all()}
    payload = [
        _serialize_application(
            app_obj,
            student,
            can_review=True,
            reviewer=reviewers.get(app_obj.reviewed_by),
        )
        for app_obj, student in rows
    ]
    return conditional_json_response(request, payload, List[LeaveApplicationResponse])


# Student withdrawal / cleanup: allowed for pending, approved, or rejected requests
# belonging to the student. Deleted rows are removed from the database entirely.
@router.post(
    "/applications/{application_id}/cancel",
    status_code=status.HTTP_204_NO_CONTENT,
)
async def cancel_leave_application(
    application_id: uuid.UUID,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_student),
):
    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    app_obj = (
        await db.execute(
            select(LeaveApplication).where(
                LeaveApplication.id == application_id,
                LeaveApplication.college_id == college.id,
            )
        )
    ).scalars().first()
    if not app_obj:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Leave application not found",
        )
    if app_obj.term_id != college.active_term_id:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Archived semester leave applications cannot be cancelled",
        )
    if app_obj.student_id != current_user.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You can only cancel your own leave applications",
        )

    await db.execute(
        delete(LeaveApplicationAttachment).where(
            LeaveApplicationAttachment.application_id == application_id
        )
    )
    delete_result = await db.execute(
        delete(LeaveApplication).where(
            LeaveApplication.id == application_id,
            LeaveApplication.student_id == current_user.id,
        )
    )
    if delete_result.rowcount == 0:
        await db.rollback()
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Leave application not found",
        )
    await db.commit()
    return None


# HOD verdict. ONLY role='HOD' can approve/reject; the application must belong
# to the HOD's own department and still be PENDING. Feedback is optional on
# APPROVED and mandatory on REJECTED (enforced in LeaveReviewRequest).
@router.post(
    "/applications/{application_id}/review",
    response_model=LeaveApplicationResponse,
)
async def review_leave_application(
    application_id: uuid.UUID,
    payload: LeaveReviewRequest,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(require_teacher),
):
    user_role = (current_user.role or "").upper()
    if user_role not in ("HOD", "DEVELOPER"):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Only the HOD can approve or reject leave applications",
        )
    hod_department = _normalize_department(current_user.department)
    if not hod_department and user_role != "DEVELOPER":
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Set your department to review leave applications",
        )

    college = await get_college_for_user(db, current_user)
    require_open_semester(college)
    app_obj = (
        await db.execute(
            select(LeaveApplication).where(
                LeaveApplication.id == application_id,
                LeaveApplication.college_id == college.id,
            )
        )
    ).scalars().first()
    if not app_obj:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Leave application not found",
        )
    if app_obj.term_id != college.active_term_id:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Archived semester leave applications cannot be reviewed",
        )
    if (
        user_role != "DEVELOPER"
        and hod_department != "FACULTY"
        and _normalize_department(app_obj.department) not in _department_aliases(hod_department)
    ):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="This application belongs to another department",
        )
    if app_obj.status != "PENDING":
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"Application already {app_obj.status}",
        )

    # Atomic PENDING→verdict transition: rowcount==0 ⇒ someone else decided first.
    verdict_result = await db.execute(
        update(LeaveApplication)
        .where(LeaveApplication.id == application_id, LeaveApplication.status == "PENDING")
        .values(
            status=payload.decision,
            reviewed_by=current_user.id,
            reviewed_at=datetime.now(timezone.utc),
            review_comment=payload.comment,
        )
    )
    if verdict_result.rowcount == 0:
        await db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Application already decided by another reviewer",
        )
    await db.commit()
    await db.refresh(app_obj)

    student = await _get_user(db, app_obj.student_id)
    return _serialize_application(app_obj, student, can_review=True, reviewer=current_user)


# Authenticated download for a leave proof attachment: restricted to the owning
# student or the department HOD (or DEVELOPER acting in that college).
@router.get("/applications/{application_id}/attachment")
async def get_leave_attachment(
    application_id: uuid.UUID,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    college = await get_college_for_user(db, current_user)
    app_obj = (
        await db.execute(
            select(LeaveApplication).where(
                LeaveApplication.id == application_id,
                LeaveApplication.college_id == college.id,
            )
        )
    ).scalars().first()
    if not app_obj:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Leave application not found",
        )

    user_role = (current_user.role or "").upper()
    is_owner = app_obj.student_id == current_user.id
    if not is_owner:
        if user_role not in ("HOD", "DEVELOPER"):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Only the applicant or department HOD can view this attachment",
            )
        hod_department = _normalize_department(current_user.department)
        if not hod_department and user_role != "DEVELOPER":
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Set your department to view leave attachments",
            )
        if (
            user_role != "DEVELOPER"
            and hod_department != "FACULTY"
            and _normalize_department(app_obj.department) not in _department_aliases(hod_department)
        ):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="This application belongs to another department",
            )

    attachment = (
        await db.execute(
            select(LeaveApplicationAttachment).where(
                LeaveApplicationAttachment.application_id == application_id
            )
        )
    ).scalars().first()
    if attachment is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="No attachment found for this leave application",
        )

    safe_name = attachment.filename.replace('"', "")
    return Response(
        content=attachment.data,
        media_type=attachment.mime,
        headers={
            "Cache-Control": "private, max-age=31536000, immutable",
            "X-Content-Type-Options": "nosniff",
            "Content-Disposition": f'inline; filename="{safe_name}"',
        },
    )

