# Leave Schemas

import base64
import binascii
import os
import re
from datetime import date, datetime
from typing import List, Literal, Optional
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, PrivateAttr, field_validator, model_validator

# Leave Limits
MAX_LEAVE_SPAN_DAYS = 90
MIN_REASON_LENGTH = 3
MAX_REASON_LENGTH = 1000
MAX_LEAVE_ATTACHMENT_BYTES = 1_000_000

_EXT_FOR_MIME = {
    "application/pdf": "pdf",
    "image/jpeg": "jpg",
    "image/png": "png",
    "image/webp": "webp",
}


# Magic Sniffing — validates file type from header bytes instead of trusting client MIME
def _sniff_attachment_mime(raw: bytes) -> Optional[str]:
    if raw.startswith(b"%PDF-"):
        return "application/pdf"
    if raw.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    if raw.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if len(raw) >= 12 and raw[:4] == b"RIFF" and raw[8:12] == b"WEBP":
        return "image/webp"
    return None


# Filename Sanitizer — strips path segments and forces extension matching sniffed MIME
def _sanitize_attachment_filename(raw_name: Optional[str], mime: str) -> str:
    base = os.path.basename((raw_name or "").replace("\\", "/")).strip()
    cleaned = re.sub(r"[^A-Za-z0-9._-]", "_", base).strip("._")
    ext = _EXT_FOR_MIME[mime]
    if not cleaned:
        return f"attachment.{ext}"
    stem = cleaned.partition(".")[0]
    safe_stem = (stem or "attachment")[:80]
    return f"{safe_stem}.{ext}"


# Leave Create
class LeaveCreateRequest(BaseModel):
    from_date: Optional[date] = None
    to_date: Optional[date] = None
    selected_dates: Optional[List[date]] = Field(default=None, max_length=MAX_LEAVE_SPAN_DAYS + 1)
    applicant_reason: Optional[str] = Field(default=None, max_length=MAX_REASON_LENGTH)
    reason: Optional[str] = Field(default=None, max_length=MAX_REASON_LENGTH)
    attachment_name: Optional[str] = Field(default=None, max_length=255)
    attachment_mime: Optional[str] = Field(default=None, max_length=64)
    attachment_base64: Optional[str] = Field(default=None, max_length=1_500_000)

    _attachment_bytes: Optional[bytes] = PrivateAttr(default=None)
    _canonical_mime: Optional[str] = PrivateAttr(default=None)
    _safe_filename: Optional[str] = PrivateAttr(default=None)

    # Reason Trimmer
    @field_validator("applicant_reason", "reason", mode="before")
    @classmethod
    def clean_reason(cls, v):
        if isinstance(v, str):
            return v.strip()
        return v

    # Request Validator
    @model_validator(mode="after")
    def validate_request(self):
        # Reason Check
        reason = self.applicant_reason or self.reason
        if not reason or len(reason) < MIN_REASON_LENGTH:
            raise ValueError(
                f"Reason must be at least {MIN_REASON_LENGTH} characters"
            )
        self.applicant_reason = reason

        # Date Bounds
        if self.selected_dates:
            unique_dates = sorted(set(self.selected_dates))
            self.selected_dates = unique_dates
            self.from_date = unique_dates[0]
            self.to_date = unique_dates[-1]
        elif self.from_date is not None and self.to_date is not None:
            if self.to_date < self.from_date:
                raise ValueError("to_date must be on or after from_date")
        else:
            raise ValueError("Select at least one leave date")

        span_days = (self.to_date - self.from_date).days
        if span_days > MAX_LEAVE_SPAN_DAYS:
            raise ValueError(f"Leave span cannot exceed {MAX_LEAVE_SPAN_DAYS} days")

        # Attachment Decode — enforces size cap and magic-byte verification before storage
        if self.attachment_base64 is not None and self.attachment_base64.strip():
            payload_str = self.attachment_base64.strip()
            if payload_str.startswith("data:") and "," in payload_str:
                payload_str = payload_str.split(",", 1)[1]
            try:
                raw_bytes = base64.b64decode(payload_str, validate=True)
            except (binascii.Error, ValueError):
                raise ValueError("Attachment is not valid base64 data")
            if not raw_bytes:
                raise ValueError("Attachment is empty")
            if len(raw_bytes) >= MAX_LEAVE_ATTACHMENT_BYTES:
                raise ValueError("Attachment must be smaller than 1 MB")
            detected_mime = _sniff_attachment_mime(raw_bytes)
            if detected_mime is None:
                raise ValueError("Only PNG, JPEG, WebP images and PDF files are supported")
            self._attachment_bytes = raw_bytes
            self._canonical_mime = detected_mime
            self._safe_filename = _sanitize_attachment_filename(self.attachment_name, detected_mime)
        return self


# Leave Review
class LeaveReviewRequest(BaseModel):
    decision: Literal["APPROVED", "REJECTED"]
    comment: Optional[str] = Field(default=None, max_length=500)

    # Comment Normalizer
    @field_validator("comment", mode="before")
    @classmethod
    def clean_comment(cls, v: Optional[str]) -> Optional[str]:
        if isinstance(v, str):
            stripped = v.strip()
            return stripped or None
        return v

    # Rejection Guard — ensures students receive feedback when leave is denied
    @model_validator(mode="after")
    def require_feedback_on_rejection(self):
        if self.decision == "REJECTED" and not self.comment:
            raise ValueError("Reviewer feedback is required when rejecting a leave request")
        return self


# Leave Response
class LeaveApplicationResponse(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: UUID
    user_id: Optional[UUID] = None
    student_id: UUID
    student_name: Optional[str] = None
    student_roll: Optional[str] = None
    student_semester: Optional[int] = None
    student_program: Optional[str] = None
    department: str
    from_date: date
    to_date: date
    selected_dates: Optional[List[str]] = None
    applicant_reason: Optional[str] = None
    reason: str
    attachment_url: Optional[str] = None
    attachment_name: Optional[str] = None
    attachment_mime: Optional[str] = None
    attachment_size: Optional[int] = None
    status: str
    reviewer_feedback: Optional[str] = None
    review_comment: Optional[str] = None
    reviewer_name: Optional[str] = None
    reviewed_at: Optional[datetime] = None
    created_at: Optional[datetime] = None
    can_review: bool = False
