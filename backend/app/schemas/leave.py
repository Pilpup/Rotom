import base64
import binascii
import os
import re
from datetime import date, datetime
from typing import List, Literal, Optional
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, PrivateAttr, field_validator, model_validator

# Hard cap so a stray submit can't create a semester-long range by accident
MAX_LEAVE_SPAN_DAYS = 90

# Applicant remark limits (the form shows a live counter against these)
MIN_REASON_LENGTH = 3
MAX_REASON_LENGTH = 1000

# Strictly under 1 MB (< 1_000_000 bytes) so attachments never bloat Postgres.
MAX_LEAVE_ATTACHMENT_BYTES = 1_000_000

_EXT_FOR_MIME = {
    "application/pdf": "pdf",
    "image/jpeg": "jpg",
    "image/png": "png",
    "image/webp": "webp",
}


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


def _sanitize_attachment_filename(raw_name: Optional[str], mime: str) -> str:
    base = os.path.basename((raw_name or "").replace("\\", "/")).strip()
    cleaned = re.sub(r"[^A-Za-z0-9._-]", "_", base).strip("._")
    ext = _EXT_FOR_MIME[mime]
    if not cleaned:
        return f"attachment.{ext}"
    stem, _, _old_ext = cleaned.partition(".")
    safe_stem = (stem or "attachment")[:80]
    return f"{safe_stem}.{ext}"


# Student request to apply for leave: explicit selected dates (or legacy From/To range),
# written reason, and optional <1MB image/PDF attachment.
# `applicant_reason` is the v2 contract name; `reason` stays accepted for
# compatibility with older clients.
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

    # Strips surrounding whitespace from whichever reason field was used
    @field_validator("applicant_reason", "reason", mode="before")
    @classmethod
    def clean_reason(cls, v):
        if isinstance(v, str):
            return v.strip()
        return v

    # Dates & range must be well-formed, bounded, have a valid reason, and any
    # attachment must decode cleanly under 1 MB with verified image/PDF magic bytes.
    @model_validator(mode="after")
    def validate_request(self):
        # Effective reason: v2 field wins, legacy field is the fallback
        reason = self.applicant_reason or self.reason
        if not reason or len(reason) < MIN_REASON_LENGTH:
            raise ValueError(
                f"Reason must be at least {MIN_REASON_LENGTH} characters"
            )
        self.applicant_reason = reason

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


# HOD verdict on a pending application. Feedback is OPTIONAL when approving,
# MANDATORY when rejecting — the applicant must be able to read why.
class LeaveReviewRequest(BaseModel):
    decision: Literal["APPROVED", "REJECTED"]
    comment: Optional[str] = Field(default=None, max_length=500)

    # Strips surrounding whitespace from the optional review comment
    @field_validator("comment", mode="before")
    @classmethod
    def clean_comment(cls, v: Optional[str]) -> Optional[str]:
        if isinstance(v, str):
            stripped = v.strip()
            return stripped or None
        return v

    @model_validator(mode="after")
    def require_feedback_on_rejection(self):
        if self.decision == "REJECTED" and not self.comment:
            raise ValueError("Reviewer feedback is required when rejecting a leave request")
        return self


# One leave application as seen by students and the HOD.
# v2 contract names (user_id / applicant_reason / reviewer_feedback) are
# surfaced alongside the legacy keys for compatibility.
class LeaveApplicationResponse(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: UUID
    # v2 contract name — same value as student_id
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
    # v2 contract name — same value as reason
    applicant_reason: Optional[str] = None
    reason: str
    attachment_url: Optional[str] = None
    attachment_name: Optional[str] = None
    attachment_mime: Optional[str] = None
    attachment_size: Optional[int] = None
    status: str
    # v2 contract name — same value as review_comment
    reviewer_feedback: Optional[str] = None
    review_comment: Optional[str] = None
    reviewer_name: Optional[str] = None
    reviewed_at: Optional[datetime] = None
    created_at: Optional[datetime] = None
    # True only for the department HOD viewing the queue
    can_review: bool = False
