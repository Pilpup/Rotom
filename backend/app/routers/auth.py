import asyncio
import re
import secrets
import uuid
from datetime import datetime, timedelta, timezone
from typing import Optional
import jwt
from fastapi import APIRouter, BackgroundTasks, Depends, HTTPException, Request, Response, status
from sqlalchemy import delete, or_, select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import load_only

from app.config import settings
from app.core.http_cache import etag_matches
from app.core.college import (
    get_college_by_code_or_default,
    get_college_for_user,
    normalize_college_code,
)
from app.core.security import (
    DUMMY_BCRYPT_HASH,
    create_access_token,
    get_current_user,
    hash_password,
    limiter_ip,
    verify_password,
)
from app.database import get_db
from app.models.attendance import EmailOTP, User, UserProfilePhoto
from app.models.college import AcademicTerm, College
from app.schemas.auth import (
    LoginRequest,
    LoginResponse,
    OtpSentResponse,
    ProfilePhotoUploadRequest,
    ProfilePalette,
    RegisterCompleteRequest,
    RegisterRequest,
    RegisterVerifyOtpResponse,
    ResendOtpRequest,
    TokenResponse,
    UserResponse,
    VerifyOtpRequest,
)
from app.services.email import dispatch_otp_email, generate_otp
from app.services.profile_photo import ProfilePhotoError, process_profile_photo
from app.services.rate_limiter import (
    login_email_limiter,
    login_ip_limiter,
    otp_resend_email_limiter,
    otp_resend_ip_limiter,
    profile_photo_limiter,
    register_email_limiter,
    register_ip_limiter,
)

router = APIRouter(prefix="/auth", tags=["Auth"])


# Ensure datetime is timezone-aware UTC
def ensure_utc(dt: datetime) -> datetime:
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt


async def _increment_otp_attempts_atomic(db: AsyncSession, otp_id: uuid.UUID) -> int:
    """Atomically increment EmailOTP.attempts in SQL so concurrent wrong guesses cannot bypass the limit."""
    res = await db.execute(
        update(EmailOTP)
        .where(EmailOTP.id == otp_id)
        .values(attempts=EmailOTP.attempts + 1)
        .returning(EmailOTP.attempts)
    )
    new_attempts = res.scalar_one_or_none()
    await db.commit()
    return int(new_attempts if new_attempts is not None else 5)


async def _verify_otp_code_or_raise(db: AsyncSession, otp_record: EmailOTP, submitted_code: str) -> None:
    """Validate OTP attempt count and submitted code, atomically recording failures."""
    if otp_record.attempts >= 5:
        await db.delete(otp_record)
        await db.commit()
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="Too many incorrect attempts. Please request a new code.",
        )

    # Constant-time byte comparison avoids TypeError on non-ASCII user input.
    if not secrets.compare_digest(otp_record.otp_code.encode(), submitted_code.strip().encode()):
        new_attempts = await _increment_otp_attempts_atomic(db, otp_record.id)
        if new_attempts > 5:
            await db.execute(delete(EmailOTP).where(EmailOTP.id == otp_record.id))
            await db.commit()
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail="Too many incorrect attempts. Please request a new code.",
            )
        remaining = max(0, 5 - new_attempts)
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Incorrect verification code ({remaining} attempts remaining).",
        )


# Convert User model instance to UserResponse schema. The photo row is a
# separate small table, so this costs one indexed lookup only when a user
# payload is actually built (login / register / me / photo mutation).
async def _to_user_response(user: User, db: AsyncSession) -> UserResponse:
    photo = (
        await db.execute(
            select(UserProfilePhoto)
            .options(
                load_only(
                    UserProfilePhoto.etag,
                    UserProfilePhoto.color_primary,
                    UserProfilePhoto.color_secondary,
                    UserProfilePhoto.color_tertiary,
                )
            )
            .where(UserProfilePhoto.user_id == user.id)
        )
    ).scalars().first()
    college = await get_college_for_user(db, user)
    active_term = None
    if college and college.active_term_id is not None:
        active_term = (
            await db.execute(select(AcademicTerm).where(AcademicTerm.id == college.active_term_id))
        ).scalars().first()
    return UserResponse(
        id=user.id,
        name=user.full_name,
        email=user.email,
        role=user.role,
        roll_number=user.roll_number,
        department=user.department,
        program=user.program,
        semester=user.semester,
        section=user.section,
        college_id=college.id if college else user.college_id,
        college_code=college.code if college else None,
        college_name=college.name if college else None,
        semester_status=college.semester_status if college else None,
        active_term_id=active_term.id if active_term else None,
        active_term_name=active_term.name if active_term else None,
        college_config=college.academic_config if college else None,
        profile_photo_url=(
            f"api/v1/auth/me/profile-photo?v={photo.etag}" if photo else None
        ),
        profile_palette=(
            ProfilePalette(
                primary=photo.color_primary,
                secondary=photo.color_secondary,
                tertiary=photo.color_tertiary,
            )
            if photo
            else None
        ),
    )


async def _validate_role_and_passcode(
    raw_role: Optional[str],
    faculty_code: Optional[str],
    college: Optional[College] = None,
) -> str:
    normalized_role = (raw_role or "STUDENT").strip().upper()
    if normalized_role not in ["STUDENT", "TEACHER", "STAFF"]:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Role must be STUDENT, TEACHER, or STAFF",
        )
    if normalized_role in ["TEACHER", "STAFF"]:
        passcode_ok = False
        if college and college.faculty_passcode_hash:
            passcode_ok = await asyncio.to_thread(
                verify_password, faculty_code or "", college.faculty_passcode_hash
            )
        else:
            passcode_ok = secrets.compare_digest(faculty_code or "", settings.FACULTY_SIGNUP_SECRET)
        if not passcode_ok:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Invalid faculty or staff registration passcode",
            )
    return normalized_role


async def _issue_token_for_user(user: User, db: AsyncSession) -> TokenResponse:
    college = await get_college_for_user(db, user)
    token_data = {
        "sub": str(user.id),
        "name": user.full_name,
        "role": user.role,
        "roll_number": user.roll_number,
        "cid": str(college.id if college else user.college_id or ""),
        "tv": user.token_version or 0,
    }
    token = create_access_token(data=token_data)
    return TokenResponse(
        access_token=token,
        token_type="bearer",
        user=await _to_user_response(user, db),
    )


async def _finalize_user_creation(
    *,
    db: AsyncSession,
    college: College,
    email: str,
    hashed_password: str,
    name: str,
    role: str,
    roll_number: str,
    department: str,
    program: Optional[str],
    semester: Optional[int],
    section: Optional[str],
    consume_record: EmailOTP,
) -> TokenResponse:
    new_user = User(
        id=uuid.uuid4(),
        college_id=college.id,
        email=email,
        hashed_password=hashed_password,
        full_name=name,
        roll_number=roll_number,
        role=role,
        department=department,
        program=program,
        semester=semester,
        section=section,
    )
    db.add(new_user)
    await db.delete(consume_record)
    try:
        await db.commit()
    except IntegrityError:
        await db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="User with this email or roll number is already registered",
        )
    await db.refresh(new_user)
    return await _issue_token_for_user(new_user, db)


# Initiate registration and send email OTP
@router.post(
    "/register",
    response_model=OtpSentResponse,
    status_code=status.HTTP_200_OK,
)
async def register_send_otp(
    payload: RegisterRequest,
    background_tasks: BackgroundTasks,
    request: Request,
    db: AsyncSession = Depends(get_db),
):
    # Registration budgets: the endpoint is unauthenticated and dispatches a
    # real email on every call, so without this it is a free inbox-bombing and
    # Brevo-plan-burn vector. Per-mailbox cap bounds flooding of one victim;
    # per-IP is a generous onboarding floor (whole classroom behind one NAT).
    # IP is checked FIRST: a pass on the email limiter records a stamp, so
    # checking the abundant per-day IP budget first keeps a denied request
    # from consuming a scarce per-mailbox slot.
    email = payload.email.strip().lower()
    college = await get_college_by_code_or_default(db, payload.college_code)
    client_ip = limiter_ip(request)
    if not await register_ip_limiter.check(client_ip) or not await register_email_limiter.check(
        f"{college.code}:{email}"
    ):
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="Too many registration attempts. Please try again later.",
        )

    is_complete_payload = any(
        val is not None and (not isinstance(val, str) or val.strip() != "")
        for val in (payload.role, payload.roll_number, payload.department)
    )
    normalized_role: Optional[str] = None
    if is_complete_payload:
        if not payload.roll_number or not payload.department or not payload.department.strip():
            raise HTTPException(
                status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
                detail="Roll number and department are required when completing registration upfront",
            )
        normalized_role = await _validate_role_and_passcode(payload.role, payload.faculty_code, college)

    # Reject common email typo domains
    if "@mgail.com" in email or "@gamil.com" in email:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Did you mean @gmail.com? Please check your email address spelling.",
        )

    allowed_domains = [
        str(d).strip().lower()
        for d in ((college.academic_config or {}).get("email_domains") or [])
        if str(d).strip()
    ]
    if allowed_domains:
        domain_part = email.split("@", 1)[-1] if "@" in email else ""
        if domain_part not in allowed_domains:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Please use an email ending with: {', '.join('@' + d for d in allowed_domains)}",
            )

    # Check if email (or roll number for single-shot payloads) is already registered in this college
    dup_stmt = select(User).where(User.college_id == college.id, User.email == email)
    if is_complete_payload and payload.roll_number:
        dup_stmt = select(User).where(
            User.college_id == college.id,
            or_(User.email == email, User.roll_number == payload.roll_number),
        )
    existing = await db.execute(dup_stmt)
    if existing.scalars().first():
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="User with this email or roll number already registered"
            if is_complete_payload
            else "An account with this email is already registered",
        )

    # Cooldown between registration codes for one mailbox + college
    recent = await db.execute(
        select(EmailOTP)
        .where(
            EmailOTP.college_id == college.id,
            EmailOTP.email == email,
            EmailOTP.purpose == "REGISTER",
        )
        .order_by(EmailOTP.created_at.desc())
    )
    last_otp = recent.scalars().first()
    if last_otp:
        elapsed = (datetime.now(timezone.utc) - ensure_utc(last_otp.created_at)).total_seconds()
        if elapsed < 45:
            wait_time = int(45 - elapsed)
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail=f"Please wait {wait_time}s before requesting a new code.",
            )

    # Generate 6-digit OTP and expiration
    otp_code = generate_otp()
    expires_at = datetime.now(timezone.utc) + timedelta(minutes=settings.OTP_EXPIRE_MINUTES)

    # Package temporary registration details
    temp_data = {
        "name": payload.name.strip(),
        "email": email,
        "college_id": str(college.id),
        "college_code": college.code,
        "hashed_password": await asyncio.to_thread(hash_password, payload.password),
    }
    if is_complete_payload:
        temp_data.update(
            {
                "roll_number": payload.roll_number.strip(),
                "role": normalized_role,
                "department": payload.department.strip(),
                "program": payload.program.strip() if payload.program else None,
                "semester": payload.semester,
                "section": payload.section.strip() if payload.section else None,
            }
        )

    # Delete prior registration OTPs for this email & college
    await db.execute(
        delete(EmailOTP).where(
            EmailOTP.college_id == college.id,
            EmailOTP.email == email,
            EmailOTP.purpose == "REGISTER",
        )
    )

    # Save new OTP with registration payload
    new_otp = EmailOTP(
        id=uuid.uuid4(),
        college_id=college.id,
        email=email,
        otp_code=otp_code,
        purpose="REGISTER",
        temp_payload=temp_data,
        attempts=0,
        expires_at=expires_at,
    )
    db.add(new_otp)
    await db.commit()

    # Dispatch verification email in background
    background_tasks.add_task(dispatch_otp_email, email, otp_code, purpose="REGISTER")

    return OtpSentResponse(
        message=f"Verification code sent to {payload.email}",
        email=email,
        expires_in_seconds=settings.OTP_EXPIRE_MINUTES * 60,
        requires_otp=True,
    )


# Verify registration OTP: either completes account creation (legacy full payload)
# or issues a short-lived completion token for Step 2 profile selection.
@router.post(
    "/register/verify-otp",
    response_model=RegisterVerifyOtpResponse,
    status_code=status.HTTP_201_CREATED,
)
async def register_verify_otp(
    payload: VerifyOtpRequest,
    response: Response,
    db: AsyncSession = Depends(get_db),
):
    email = payload.email.strip().lower()
    now = datetime.now(timezone.utc)
    college = await get_college_by_code_or_default(db, payload.college_code)

    # Find latest registration OTP record for this college (or legacy NULL college_id rows)
    result = await db.execute(
        select(EmailOTP)
        .where(
            or_(EmailOTP.college_id == college.id, EmailOTP.college_id.is_(None)),
            EmailOTP.email == email,
            EmailOTP.purpose == "REGISTER",
        )
        .order_by(EmailOTP.created_at.desc())
    )
    otp_record = result.scalars().first()

    # Validate OTP record and expiration
    if not otp_record or now > ensure_utc(otp_record.expires_at):
        if otp_record:
            await db.delete(otp_record)
            await db.commit()
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Verification code is invalid or has expired. Please request a new code.",
        )

    await _verify_otp_code_or_raise(db, otp_record, payload.otp_code)

    data = otp_record.temp_payload or {}
    reg_email = (data.get("email", email) or "").strip().lower()
    reg_roll = data.get("roll_number")

    # R4 (review §3.1): guard against concurrent registrations before finishing.
    dup_query = select(User).where(User.college_id == college.id, User.email == reg_email)
    if reg_roll:
        dup_query = select(User).where(
            User.college_id == college.id,
            or_(User.email == reg_email, User.roll_number == reg_roll),
        )
    if (await db.execute(dup_query)).scalars().first():
        await db.delete(otp_record)
        await db.commit()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="User with this email or roll number is already registered",
        )

    if reg_roll and data.get("role"):
        token_resp = await _finalize_user_creation(
            db=db,
            college=college,
            email=reg_email,
            hashed_password=data["hashed_password"],
            name=data["name"],
            role=data.get("role", "STUDENT"),
            roll_number=reg_roll,
            department=data.get("department"),
            program=data.get("program"),
            semester=data.get("semester"),
            section=data.get("section"),
            consume_record=otp_record,
        )
        response.status_code = status.HTTP_201_CREATED
        return RegisterVerifyOtpResponse(
            access_token=token_resp.access_token,
            token_type=token_resp.token_type,
            user=token_resp.user,
            requires_profile_completion=False,
            email=reg_email,
        )

    # Two-phase registration: OTP is verified, hand back a short-lived completion token
    # backed by a dedicated EmailOTP row so hashed_password never leaves the server.
    await db.delete(otp_record)
    await db.execute(
        delete(EmailOTP).where(
            EmailOTP.college_id == college.id,
            EmailOTP.email == reg_email,
            EmailOTP.purpose == "REGISTER_COMPLETE",
        )
    )
    completion_id = uuid.uuid4()
    completion_record = EmailOTP(
        id=completion_id,
        college_id=college.id,
        email=reg_email,
        otp_code="VERIFIED",
        purpose="REGISTER_COMPLETE",
        temp_payload=data,
        attempts=0,
        expires_at=now + timedelta(minutes=30),
    )
    db.add(completion_record)
    await db.commit()

    registration_token = create_access_token(
        data={
            "purpose": "REGISTER_COMPLETE",
            "email": reg_email,
            "cid": str(college.id),
            "jti": str(completion_id),
        },
        expires_delta=timedelta(minutes=30),
    )
    response.status_code = status.HTTP_200_OK
    return RegisterVerifyOtpResponse(
        requires_profile_completion=True,
        registration_token=registration_token,
        email=reg_email,
    )


# Phase 2 registration: attach role + academic/staff details and create the user account.
@router.post(
    "/register/complete",
    response_model=TokenResponse,
    status_code=status.HTTP_201_CREATED,
)
async def register_complete(
    payload: RegisterCompleteRequest,
    db: AsyncSession = Depends(get_db),
):
    try:
        claims = jwt.decode(
            payload.registration_token,
            settings.JWT_SECRET_KEY,
            algorithms=[settings.JWT_ALGORITHM],
        )
    except jwt.ExpiredSignatureError:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Registration session expired. Please verify your email again.",
        )
    except jwt.InvalidTokenError:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid registration session.",
        )

    if claims.get("purpose") != "REGISTER_COMPLETE":
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid registration token purpose.",
        )

    try:
        completion_id = uuid.UUID(claims.get("jti", ""))
    except ValueError:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid registration token.",
        )
    reg_email = (claims.get("email") or "").strip().lower()
    if not reg_email:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid registration token.",
        )

    completion_record = (
        await db.execute(
            select(EmailOTP).where(
                EmailOTP.id == completion_id,
                EmailOTP.email == reg_email,
                EmailOTP.purpose == "REGISTER_COMPLETE",
            )
        )
    ).scalars().first()
    now = datetime.now(timezone.utc)
    if not completion_record or now > ensure_utc(completion_record.expires_at):
        if completion_record:
            await db.delete(completion_record)
            await db.commit()
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Registration session expired. Please verify your email again.",
        )

    college = None
    if payload.college_code:
        college = await get_college_by_code_or_default(db, payload.college_code)
    elif completion_record.college_id:
        college = (
            await db.execute(select(College).where(College.id == completion_record.college_id))
        ).scalars().first()
    if college is None:
        college = await get_college_by_code_or_default(db, None)

    normalized_role = await _validate_role_and_passcode(payload.role, payload.faculty_code, college)

    if normalized_role == "STUDENT":
        roll_rule = (college.academic_config or {}).get("roll_number_rule") or {}
        if roll_rule.get("strict") and roll_rule.get("regex"):
            if not re.match(str(roll_rule["regex"]), payload.roll_number.strip(), re.IGNORECASE):
                hint = roll_rule.get("hint") or "Invalid roll number format for this college"
                raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=hint)

    # Check duplicates within the selected college cleanly
    if (
        await db.execute(select(User).where(User.college_id == college.id, User.email == reg_email))
    ).scalars().first():
        await db.delete(completion_record)
        await db.commit()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="An account with this email is already registered",
        )
    if (
        await db.execute(
            select(User).where(User.college_id == college.id, User.roll_number == payload.roll_number)
        )
    ).scalars().first():
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="This roll or ID number is already registered",
        )

    data = completion_record.temp_payload or {}
    return await _finalize_user_creation(
        db=db,
        college=college,
        email=reg_email,
        hashed_password=data["hashed_password"],
        name=data["name"],
        role=normalized_role,
        roll_number=payload.roll_number.strip(),
        department=payload.department.strip(),
        program=payload.program.strip() if payload.program else None,
        semester=payload.semester,
        section=payload.section.strip() if payload.section else None,
        consume_record=completion_record,
    )


# Verify password and send two-factor OTP
@router.post("/login", response_model=LoginResponse)
async def login(
    request: Request,
    payload: LoginRequest,
    background_tasks: BackgroundTasks,
    db: AsyncSession = Depends(get_db),
):
    email = payload.email.strip().lower()

    # Two-layer rate limit (review §1.2.1). Per-account: throttles online
    # password guessing of a single mailbox; attempts count regardless of
    # success — that is the point. Per-gateway floor: calibrated far above a
    # whole classroom logging in through one shared NAT address, so genuine
    # students never trip it (budget rationale in services/rate_limiter.py).
    # IP keyed on CF-Connecting-IP (edge-controlled; XFF is spoofable — see
    # limiter_ip). Attempts count regardless of success — that is the point.
    client_ip = limiter_ip(request)
    rate_key = f"{normalize_college_code(payload.college_code) or 'DEFAULT'}:{email}"
    if not await login_email_limiter.check(rate_key) or not await login_ip_limiter.check(client_ip):
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="Too many login attempts. Please try again shortly.",
        )

    college: Optional[College] = None
    if payload.college_code:
        college = await get_college_by_code_or_default(db, payload.college_code)
        result = await db.execute(
            select(User).where(User.college_id == college.id, User.email == email)
        )
        user = result.scalars().first()
    else:
        matches = (await db.execute(select(User).where(User.email == email))).scalars().all()
        if len(matches) > 1:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="This email belongs to multiple colleges. Please select your college.",
            )
        user = matches[0] if matches else None
        if user:
            college = await get_college_for_user(db, user)

    pw_hash = user.hashed_password if user else DUMMY_BCRYPT_HASH
    password_ok = await asyncio.to_thread(verify_password, payload.password, pw_hash)
    if not user or not password_ok:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid email or password",
        )
    if not user.is_active:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Account has been deactivated",
        )

    # Generate 2FA OTP code and expiration
    otp_code = generate_otp()
    expires_at = datetime.now(timezone.utc) + timedelta(minutes=settings.OTP_EXPIRE_MINUTES)
    otp_college_id = college.id if college else user.college_id

    # Delete prior login OTPs in bulk
    await db.execute(
        delete(EmailOTP).where(
            EmailOTP.college_id == otp_college_id,
            EmailOTP.email == email,
            EmailOTP.purpose == "LOGIN",
        )
    )

    # Save new login OTP record
    new_otp = EmailOTP(
        id=uuid.uuid4(),
        college_id=otp_college_id,
        email=email,
        otp_code=otp_code,
        purpose="LOGIN",
        attempts=0,
        expires_at=expires_at,
    )
    db.add(new_otp)
    await db.commit()

    # Dispatch 2FA email in background
    background_tasks.add_task(dispatch_otp_email, email, otp_code, purpose="LOGIN")

    return LoginResponse(
        requires_otp=True,
        message=f"Two-factor verification code sent to {email}",
        email=email,
    )


# Verify two-factor login OTP and issue token
@router.post("/login/verify-otp", response_model=TokenResponse)
async def login_verify_otp(
    payload: VerifyOtpRequest,
    db: AsyncSession = Depends(get_db),
):
    email = payload.email.strip().lower()
    now = datetime.now(timezone.utc)
    college: Optional[College] = None
    if payload.college_code:
        college = await get_college_by_code_or_default(db, payload.college_code)

    # Find latest login OTP record
    otp_stmt = select(EmailOTP).where(EmailOTP.email == email, EmailOTP.purpose == "LOGIN")
    if college is not None:
        otp_stmt = otp_stmt.where(EmailOTP.college_id == college.id)
    result = await db.execute(otp_stmt.order_by(EmailOTP.created_at.desc()))
    otp_record = result.scalars().first()

    # Validate OTP record and expiration
    if not otp_record or now > ensure_utc(otp_record.expires_at):
        if otp_record:
            await db.delete(otp_record)
            await db.commit()
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Verification code is invalid or has expired. Please request a new code.",
        )

    await _verify_otp_code_or_raise(db, otp_record, payload.otp_code)

    otp_college_id = otp_record.college_id or (college.id if college else None)
    # Atomically consume verified OTP record so concurrent replays fail
    consumed_id = (
        await db.execute(
            delete(EmailOTP)
            .where(EmailOTP.id == otp_record.id, EmailOTP.attempts < 5)
            .returning(EmailOTP.id)
        )
    ).scalar_one_or_none()
    await db.commit()
    if consumed_id is None:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Verification code is invalid or has expired. Please request a new code.",
        )

    # Look up authenticated user scoped cleanly by college
    u_stmt = select(User).where(User.email == email)
    if otp_college_id is not None:
        u_stmt = u_stmt.where(User.college_id == otp_college_id)
    u_res = await db.execute(u_stmt)
    user = u_res.scalars().first()
    if not user:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="User not found")
    if not user.is_active:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Account has been deactivated",
        )

    return await _issue_token_for_user(user, db)


# Resend OTP with cooldown check
@router.post("/otp/resend", response_model=OtpSentResponse)
async def resend_otp(
    request: Request,
    payload: ResendOtpRequest,
    background_tasks: BackgroundTasks,
    db: AsyncSession = Depends(get_db),
):
    email = payload.email.strip().lower()
    purpose = payload.purpose.strip().upper()
    now = datetime.now(timezone.utc)

    # M1 (security audit): purpose is client-supplied — an arbitrary string
    # would open a fresh (email, purpose) row, bypassing the 45s cooldown and
    # dispatching free SMTP to any address. Only the two real purposes may pass.
    if purpose not in ("REGISTER", "LOGIN"):
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail="Invalid OTP purpose.",
        )

    # M1 (audit): the endpoint is unauthenticated, so budgets live here —
    # per-mailbox cap (inbox bombing / Brevo plan burning on one victim) and a
    # generous per-IP floor calibrated like login's: a shared campus NAT must
    # survive a burst of legitimate resends, so the IP layer only stops
    # distributed spraying. Rejected 429 attempts do not consume budget.
    college = await get_college_by_code_or_default(db, payload.college_code) if payload.college_code else None
    client_ip = limiter_ip(request)
    rate_key = f"{college.code if college else 'DEFAULT'}:{email}"
    if not await otp_resend_email_limiter.check(rate_key) or not await otp_resend_ip_limiter.check(client_ip):
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="Too many code requests. Please try again later.",
        )

    # Check recent OTP to enforce 45s cooldown
    recent_stmt = select(EmailOTP).where(EmailOTP.email == email, EmailOTP.purpose == purpose)
    if college is not None:
        recent_stmt = recent_stmt.where(EmailOTP.college_id == college.id)
    recent = await db.execute(recent_stmt.order_by(EmailOTP.created_at.desc()))
    last_otp = recent.scalars().first()
    if last_otp:
        elapsed = (now - ensure_utc(last_otp.created_at)).total_seconds()
        if elapsed < 45:
            wait_time = int(45 - elapsed)
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail=f"Please wait {wait_time}s before requesting a new code.",
            )

    # Generate new OTP code
    otp_code = generate_otp()
    expires_at = now + timedelta(minutes=settings.OTP_EXPIRE_MINUTES)

    # Update existing OTP record or create new one
    if last_otp:
        last_otp.otp_code = otp_code
        # M1: do NOT zero attempts here — the 5-wrong-tries budget must survive
        # resends, otherwise an attacker refreshes it every 45s cooldown tick.
        # A user who mistyped still gets a fresh correct code with the
        # remaining budget until expiry.
        last_otp.expires_at = expires_at
        last_otp.created_at = now
    else:
        new_otp = EmailOTP(
            id=uuid.uuid4(),
            college_id=college.id if college else None,
            email=email,
            otp_code=otp_code,
            purpose=purpose,
            attempts=0,
            expires_at=expires_at,
        )
        db.add(new_otp)

    await db.commit()

    # Dispatch email in background
    background_tasks.add_task(dispatch_otp_email, email, otp_code, purpose=purpose)

    return OtpSentResponse(
        message=f"New verification code sent to {email}",
        email=email,
        expires_in_seconds=settings.OTP_EXPIRE_MINUTES * 60,
        requires_otp=True,
    )


# Retrieve profile of current authenticated user
@router.get("/me", response_model=UserResponse)
async def get_my_profile(
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    return await _to_user_response(current_user, db)


# Replace the owner's avatar. The original bytes are never persisted: only a
# tiny processed 1:1 JPEG and its palette live in the DB.
@router.put("/me/profile-photo", response_model=UserResponse)
async def put_my_profile_photo(
    payload: ProfilePhotoUploadRequest,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    if not await profile_photo_limiter.check(str(current_user.id)):
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="Too many profile photo changes this hour. Please try again later.",
        )
    try:
        processed = await asyncio.to_thread(process_profile_photo, payload.image_base64)
    except ProfilePhotoError as exc:
        raise HTTPException(status_code=exc.status_code, detail=exc.detail)

    photo = (
        await db.execute(
            select(UserProfilePhoto).where(UserProfilePhoto.user_id == current_user.id)
        )
    ).scalars().first()
    if photo is None:
        photo = UserProfilePhoto(user_id=current_user.id)
        db.add(photo)
    photo.data = processed.data
    photo.mime = processed.mime
    photo.etag = processed.etag
    photo.color_primary = processed.color_primary
    photo.color_secondary = processed.color_secondary
    photo.color_tertiary = processed.color_tertiary
    photo.updated_at = datetime.now(timezone.utc)
    await db.commit()
    return await _to_user_response(current_user, db)


# Owner-only fetch. There is deliberately no /users/{id}/profile-photo route:
# avatars are private to the account owner, so no cross-user ID path exists.
@router.get("/me/profile-photo")
async def get_my_profile_photo(
    request: Request,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    photo = (
        await db.execute(
            select(UserProfilePhoto).where(UserProfilePhoto.user_id == current_user.id)
        )
    ).scalars().first()
    if photo is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="No profile photo set")
    etag = f'"{photo.etag}"'
    headers = {
        "Cache-Control": "private, max-age=31536000, immutable",
        "ETag": etag,
        "X-Content-Type-Options": "nosniff",
        "Content-Disposition": "inline",
    }
    if etag_matches(request.headers.get("if-none-match"), etag):
        return Response(status_code=304, headers=headers)
    return Response(
        content=photo.data,
        media_type=photo.mime,
        headers=headers,
    )


@router.delete("/me/profile-photo", response_model=UserResponse)
async def delete_my_profile_photo(
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    await db.execute(
        delete(UserProfilePhoto).where(UserProfilePhoto.user_id == current_user.id)
    )
    await db.commit()
    return await _to_user_response(current_user, db)


# R7: server-side logout. Bumps the account's token_version so EVERY token
# ever issued for this user — including the caller's — is rejected from the
# next request on. The next successful login issues a token at the new
# version, so logout never locks the account out. (Client-side token deletion
# alone left "logged out" tokens valid until expiry; a stolen device copy of
# the token keeps a live session today.)
@router.post("/logout")
async def logout(
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
):
    current_user.token_version = (current_user.token_version or 0) + 1
    await db.commit()
    return {"status": "logged_out"}

