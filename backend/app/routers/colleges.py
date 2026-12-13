# Colleges Router

import secrets
from typing import Optional
from uuid import UUID

from fastapi import APIRouter, Depends, Header, HTTPException, Query, Request, Response, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import settings
from app.core.college import get_college_for_user, normalize_college_code
from app.core.http_cache import conditional_json_response
from app.core.security import get_current_user
from app.database import get_db
from app.models.attendance import User
from app.models.college import AcademicTerm, College
from app.schemas.college import (
    AcademicTermResponse,
    CollegeAdminResponse,
    CollegeCreateRequest,
    CollegeImportPack,
    CollegeImportResult,
    CollegePublicResponse,
    CollegeUpdateRequest,
    EndSemesterRequest,
    EndSemesterResponse,
    StartSemesterRequest,
    StartSemesterResponse,
    TermArchiveResponse,
)
from app.services.college_service import (
    build_term_archive_payload,
    build_term_csv_export,
    create_college,
    end_college_semester,
    export_college_pack,
    import_college_pack,
    start_college_semester,
    to_admin_college_response,
    to_public_college_response,
    update_college,
)

router = APIRouter(tags=["Colleges & Terms"])


# Admin Key — constant-time header check; returns 503 when ADMIN_API_KEY is unset
def _require_admin_key(x_admin_key: Optional[str] = Header(default=None, alias="X-Admin-Key")) -> None:
    configured = (settings.ADMIN_API_KEY or "").strip()
    if not configured:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Admin API is disabled because ADMIN_API_KEY is not configured. Use the CLI script or set ADMIN_API_KEY.",
        )
    if not secrets.compare_digest(x_admin_key or "", configured):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Invalid admin key",
        )


# Public Colleges
@router.get("/colleges/public")
async def list_public_colleges(
    request: Request,
    db: AsyncSession = Depends(get_db),
):
    colleges = (
        await db.execute(select(College).where(College.is_active == True).order_by(College.name.asc()))
    ).scalars().all()
    payload = [await to_public_college_response(db, c) for c in colleges]
    return conditional_json_response(
        request,
        payload,
        list[CollegePublicResponse],
        vary_auth=False,
    )


# My College
@router.get("/colleges/me")
async def get_my_college_profile(
    request: Request,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    college = await get_college_for_user(db, current_user)
    payload = await to_public_college_response(db, college)
    return conditional_json_response(request, payload, CollegePublicResponse)


# College Terms
@router.get("/terms")
async def list_college_terms(
    request: Request,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    college = await get_college_for_user(db, current_user)
    terms = (
        await db.execute(
            select(AcademicTerm)
            .where(AcademicTerm.college_id == college.id)
            .order_by(AcademicTerm.term_number.desc())
        )
    ).scalars().all()
    return conditional_json_response(request, terms, list[AcademicTermResponse])


# Term Archive
@router.get("/terms/{term_id}/archive")
async def get_term_archive(
    term_id: UUID,
    request: Request,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    college = await get_college_for_user(db, current_user)
    term = (
        await db.execute(
            select(AcademicTerm).where(
                AcademicTerm.id == term_id,
                AcademicTerm.college_id == college.id,
            )
        )
    ).scalars().first()
    if not term:
        raise HTTPException(status_code=404, detail="Semester archive not found for your college")

    payload = await build_term_archive_payload(db, college, term, viewer_user=current_user)
    return conditional_json_response(request, payload, TermArchiveResponse)


# Term Export
@router.get("/terms/{term_id}/export")
async def export_term_archive(
    term_id: UUID,
    format: str = Query(default="csv", pattern="^(csv|json)$"),
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    college = await get_college_for_user(db, current_user)
    term = (
        await db.execute(
            select(AcademicTerm).where(
                AcademicTerm.id == term_id,
                AcademicTerm.college_id == college.id,
            )
        )
    ).scalars().first()
    if not term:
        raise HTTPException(status_code=404, detail="Semester archive not found for your college")

    filename = f"{college.code}_{term.code}.{format}"
    if format == "json":
        bundle = await build_term_archive_payload(db, college, term, viewer_user=current_user)
        return Response(
            content=bundle.model_dump_json(indent=2),
            media_type="application/json",
            headers={"Content-Disposition": f'attachment; filename="{filename}"'},
        )

    csv_text = await build_term_csv_export(db, college, term, viewer_user=current_user)
    return Response(
        content=csv_text,
        media_type="text/csv; charset=utf-8",
        headers={"Content-Disposition": f'attachment; filename="{filename}"'},
    )


# Admin List
@router.get("/admin/colleges", response_model=list[CollegeAdminResponse])
async def admin_list_colleges(
    _: None = Depends(_require_admin_key),
    db: AsyncSession = Depends(get_db),
):
    colleges = (await db.execute(select(College).order_by(College.created_at.asc()))).scalars().all()
    return [await to_admin_college_response(db, c) for c in colleges]


# Admin Create
@router.post("/admin/colleges", response_model=CollegePublicResponse, status_code=201)
async def admin_create_college(
    payload: CollegeCreateRequest,
    _: None = Depends(_require_admin_key),
    db: AsyncSession = Depends(get_db),
):
    college = await create_college(db, payload)
    return await to_public_college_response(db, college)


# Admin Update
@router.patch("/admin/colleges/{code}", response_model=CollegePublicResponse)
async def admin_update_college(
    code: str,
    payload: CollegeUpdateRequest,
    _: None = Depends(_require_admin_key),
    db: AsyncSession = Depends(get_db),
):
    college = await update_college(db, code, payload)
    return await to_public_college_response(db, college)


# Admin Import
@router.post("/admin/colleges/import", response_model=CollegeImportResult)
async def admin_import_college_pack(
    pack: CollegeImportPack,
    _: None = Depends(_require_admin_key),
    db: AsyncSession = Depends(get_db),
):
    return await import_college_pack(db, pack)


# Admin Export
@router.get("/admin/colleges/{code}/export")
async def admin_export_college_pack(
    code: str,
    _: None = Depends(_require_admin_key),
    db: AsyncSession = Depends(get_db),
):
    norm_code = normalize_college_code(code) or code
    return await export_college_pack(db, norm_code)


# End Semester
@router.post("/admin/colleges/{code}/semester/end", response_model=EndSemesterResponse)
async def admin_end_semester(
    code: str,
    payload: EndSemesterRequest = EndSemesterRequest(),
    _: None = Depends(_require_admin_key),
    db: AsyncSession = Depends(get_db),
):
    return await end_college_semester(
        db,
        code,
        notes=payload.notes,
        write_archive_file=payload.write_archive_file,
    )


# Start Semester
@router.post("/admin/colleges/{code}/semester/start", response_model=StartSemesterResponse)
async def admin_start_semester(
    code: str,
    payload: StartSemesterRequest,
    _: None = Depends(_require_admin_key),
    db: AsyncSession = Depends(get_db),
):
    return await start_college_semester(db, code, payload)
