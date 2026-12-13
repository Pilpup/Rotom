# Auth Schemas

from typing import Any, Optional
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator


# Email Normalizer
def _normalize_email(val: Optional[str]) -> Optional[str]:
    if isinstance(val, str):
        return val.strip().lower()
    return val


# Roll Normalizer — converts blank strings to None so optional fields stay unset
def _normalize_roll_number(val: Optional[str]) -> Optional[str]:
    if isinstance(val, str):
        cleaned = val.strip().upper()
        return cleaned or None
    return val


# Register Request
class RegisterRequest(BaseModel):
    name: str = Field(..., min_length=2, max_length=120)
    email: str = Field(..., min_length=3, max_length=255)
    password: str = Field(..., min_length=6)
    college_code: Optional[str] = Field(None, max_length=32, description="Target college profile code (e.g. ITG)")
    role: Optional[str] = Field(None, description="STUDENT, TEACHER, or STAFF")
    roll_number: Optional[str] = Field(None, min_length=2, max_length=50)
    department: Optional[str] = Field(None, description="Academic department (e.g. CSE, CIVIL)")
    program: Optional[str] = Field(None, max_length=50, description="Academic program (e.g. B.Tech, BCA)")
    semester: Optional[int] = Field(None, ge=1, le=20)
    section: Optional[str] = Field(None, max_length=10)
    faculty_code: Optional[str] = Field(None, description="Faculty registration passcode")

    # Email Validator
    @field_validator("email", mode="before")
    @classmethod
    def clean_email(cls, v: str) -> str:
        return _normalize_email(v) or v

    # Roll Validator
    @field_validator("roll_number", mode="before")
    @classmethod
    def clean_roll_number(cls, v: Optional[str]) -> Optional[str]:
        return _normalize_roll_number(v)


# Registration Completion
class RegisterCompleteRequest(BaseModel):
    registration_token: str = Field(..., min_length=10)
    college_code: Optional[str] = Field(None, max_length=32)
    role: str = Field(default="STUDENT", description="STUDENT, TEACHER, or STAFF")
    roll_number: str = Field(..., min_length=2, max_length=50)
    department: str = Field(..., min_length=1, description="Academic department (e.g. CSE, CIVIL)")
    program: Optional[str] = Field(None, max_length=50, description="Academic program")
    semester: Optional[int] = Field(None, ge=1, le=20)
    section: Optional[str] = Field(None, max_length=10)
    faculty_code: Optional[str] = Field(None, description="Faculty registration passcode")

    # Roll Validator
    @field_validator("roll_number", mode="before")
    @classmethod
    def clean_roll_number(cls, v: str) -> str:
        normalized = _normalize_roll_number(v)
        return normalized if normalized is not None else v


# Login Request
class LoginRequest(BaseModel):
    email: str
    password: str
    college_code: Optional[str] = Field(None, max_length=32)

    # Email Validator
    @field_validator("email", mode="before")
    @classmethod
    def clean_email(cls, v: str) -> str:
        return _normalize_email(v) or v


# Profile Palette
class ProfilePalette(BaseModel):
    primary: str
    secondary: str
    tertiary: str


# User Response
class UserResponse(BaseModel):
    id: UUID
    name: str
    email: str
    role: str
    roll_number: Optional[str] = None
    department: Optional[str] = None
    program: Optional[str] = None
    semester: Optional[int] = None
    section: Optional[str] = None
    college_id: Optional[UUID] = None
    college_code: Optional[str] = None
    college_name: Optional[str] = None
    semester_status: Optional[str] = None
    active_term_id: Optional[UUID] = None
    active_term_name: Optional[str] = None
    college_config: Optional[dict[str, Any]] = None
    profile_photo_url: Optional[str] = None
    profile_palette: Optional[ProfilePalette] = None

    model_config = ConfigDict(from_attributes=True)


# Photo Upload
class ProfilePhotoUploadRequest(BaseModel):
    image_base64: str = Field(..., min_length=1, max_length=3_000_000)


# Token Response
class TokenResponse(BaseModel):
    access_token: str
    token_type: str = "bearer"
    user: UserResponse


# Registration OTP
class RegisterVerifyOtpResponse(BaseModel):
    access_token: Optional[str] = None
    token_type: str = "bearer"
    user: Optional[UserResponse] = None
    requires_profile_completion: bool = False
    registration_token: Optional[str] = None
    email: Optional[str] = None


# OTP Verify
class VerifyOtpRequest(BaseModel):
    email: str = Field(..., min_length=3, max_length=255)
    otp_code: str = Field(..., min_length=4, max_length=10)
    college_code: Optional[str] = Field(None, max_length=32)

    # Email Validator
    @field_validator("email", mode="before")
    @classmethod
    def clean_email(cls, v: str) -> str:
        return _normalize_email(v) or v

    # OTP Trimmer
    @field_validator("otp_code", mode="before")
    @classmethod
    def clean_otp(cls, v: str) -> str:
        if isinstance(v, str):
            return v.strip()
        return v


# OTP Resend
class ResendOtpRequest(BaseModel):
    email: str = Field(..., min_length=3, max_length=255)
    purpose: str = Field(default="LOGIN", description="LOGIN or REGISTER")
    college_code: Optional[str] = Field(None, max_length=32)

    # Email Validator
    @field_validator("email", mode="before")
    @classmethod
    def clean_email(cls, v: str) -> str:
        return _normalize_email(v) or v


# OTP Sent
class OtpSentResponse(BaseModel):
    message: str
    email: str
    expires_in_seconds: int = 600
    requires_otp: bool = True


# Login Response
class LoginResponse(BaseModel):
    requires_otp: bool = True
    message: str = "Verification code sent to your email"
    email: str
