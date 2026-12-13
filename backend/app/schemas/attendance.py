from datetime import date, datetime
from typing import Annotated, Literal, Optional
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, StringConstraints, field_validator

# Graph engine v3.1: clients report FULL visible-peer lists (up to the
# engine's FULL_LIST_CAP = 64); the direct threshold scales with reported
# list size, so truncating the list breaks the mesh math. The cap bounds
# the persisted neighbor JSON and audit node degree only.
MAX_NEIGHBORS = 64
# Peer IDs are roll numbers or device keys — well under 50 chars.
NeighborId = Annotated[str, StringConstraints(min_length=1, max_length=50)]


# Unit topic schemas
class UnitTopicCreate(BaseModel):
    topic_order: int = Field(..., ge=1, description="Order index of the topic within the unit")
    topic_name: str = Field(..., min_length=1, description="Detailed topic description / experiment title")


class UnitTopicResponse(BaseModel):
    id: UUID
    unit_id: UUID
    topic_order: int
    topic_name: str
    created_at: datetime

    model_config = ConfigDict(from_attributes=True)


# Course unit schemas
class CourseUnitCreate(BaseModel):
    unit_number: int = Field(..., ge=1, description="Unit number (1, 2, 3, etc.)")
    unit_title: str = Field(..., min_length=1, max_length=255, description="Title of the unit")
    teaching_hours: Optional[int] = Field(None, ge=0, description="Allocated lecture/lab hours")
    topics: Optional[list[UnitTopicCreate]] = Field(default_factory=list, description="Initial list of topics")


class CourseUnitResponse(BaseModel):
    id: UUID
    course_id: UUID
    unit_number: int
    unit_title: str
    teaching_hours: Optional[int] = None
    created_at: datetime
    topics: list[UnitTopicResponse] = Field(default_factory=list)

    model_config = ConfigDict(from_attributes=True)


# Course creation payload
class CourseCreateRequest(BaseModel):
    course_code: str = Field(..., min_length=2, max_length=30, description="e.g. CST 301")
    course_name: str = Field(..., min_length=2, max_length=200, description="e.g. Cryptography & Network Security")
    program: Optional[str] = Field("B.Tech", max_length=50, description="Academic program e.g. B.Tech")
    department: Optional[str] = Field("Computer Science & Engineering", description="Department name")
    semester: Optional[int] = Field(1, ge=1, le=20, description="Semester number")
    category: Optional[str] = Field("DC", description="DC, DLC, DE, OE, MC, etc.")
    course_type: Optional[str] = Field("THEORY", description="THEORY, LAB, PROJECT, AUDIT")
    credits: Optional[int] = Field(4, ge=0, le=30, description="Course credits")
    periods_l: Optional[int] = Field(3, ge=0, description="Lecture hours/week")
    periods_t: Optional[int] = Field(1, ge=0, description="Tutorial hours/week")
    periods_p: Optional[int] = Field(0, ge=0, description="Practical hours/week")


# Public course response
class CourseResponse(BaseModel):
    id: UUID
    course_code: str
    course_name: str
    teacher_id: Optional[UUID] = None
    program: Optional[str] = "B.Tech"
    department: Optional[str] = "Computer Science & Engineering"
    semester: Optional[int] = 1
    category: Optional[str] = "DC"
    course_type: Optional[str] = "THEORY"
    credits: Optional[int] = 4
    periods_l: Optional[int] = 3
    periods_t: Optional[int] = 1
    periods_p: Optional[int] = 0
    rssi_cutoff: int = -86
    created_at: Optional[datetime] = None
    units: list[CourseUnitResponse] = Field(default_factory=list)

    model_config = ConfigDict(from_attributes=True)


# BLE discovery audit record for a single student node
class BLEAuditRecordItem(BaseModel):
    ble_device_id: str = Field(
        ..., min_length=1, max_length=50, description="BLE ID or Roll Number (e.g. 'A4B1' or '22BCSE104')"
    )
    student_id: Optional[UUID] = Field(None, description="Linked user UUID (optional, set after JWT)")
    status: str = Field(
        ..., description="Two-flag era: VERIFIED | UNVERIFIED (graph engine v3.1); "
        "legacy VERIFIED_PRESENT | SPOOFER_REJECTED | ISOLATED_FLAGGED | FLAGGED_WITNESSED | ABSENT "
        "accepted from old clients and normalized on ingest"
    )
    verification_method: str = Field(
        default="NONE", description="DIRECT_MUTUAL | TRIADIC_CLOSURE | MANUAL_OVERRIDE | NONE"
    )
    affinity_score: float = Field(
        default=0.0, ge=0.0, le=1.0,
        description="1.00 = Direct Mutual, 0.50 = Triadic Bridge, 0.00 = Rogue/Absent"
    )
    bridge_device_id: Optional[str] = Field(
        None, min_length=1, max_length=50,
        description="Bridge node ID for TRIADIC_CLOSURE verifications"
    )
    reported_neighbors: list[str] = Field(
        default_factory=list, description="Top-3 observed peer IDs from BLE discovery"
    )
    remarks: Optional[str] = Field(None, description="Human-readable audit note")
    game_score: Optional[int] = Field(
        None, ge=0, le=26,
        description="Chimp cognitive challenge score (0-26, client-attested; engine stamps UNVERIFIED below gate)"
    )
    roll_number: Optional[str] = None
    student_name: Optional[str] = None


# Persisted attendance record response including session metadata
class AttendanceRecordResponse(BLEAuditRecordItem):
    id: UUID
    session_id: UUID
    recorded_at: datetime

    model_config = ConfigDict(from_attributes=True)


# Slim attendance record for UI inspection routes (omits bloated 64-entry reported_neighbors).
class AttendanceRecordDisplayResponse(BaseModel):
    id: UUID
    session_id: UUID
    student_id: Optional[UUID] = None
    ble_device_id: str
    status: str
    verification_method: str
    affinity_score: float = 0.0
    bridge_device_id: Optional[str] = None
    remarks: Optional[str] = None
    game_score: Optional[int] = None
    roll_number: Optional[str] = None
    student_name: Optional[str] = None
    recorded_at: datetime

    model_config = ConfigDict(from_attributes=True)


# Canonical status enums for request validation (docs of record: BLEAuditRecordItem / RecordOverrideRequest docstrings).
# Two-flag era (graph engine v3.1): verification statuses are VERIFIED and
# UNVERIFIED only. Legacy vocabulary (VERIFIED_PRESENT / NEEDS_REVIEW /
# ISOLATED_FLAGGED / FLAGGED_WITNESSED / SPOOFER_REJECTED) is still ACCEPTED
# from old clients and normalized to the two flags below, so pre-migration
# APKs keep working against this backend. ABSENT and LEAVE are attendance
# states, not verification flags - they stay.
_ALLOWED_OVERRIDE_STATUSES = {"VERIFIED", "UNVERIFIED", "ABSENT", "LEAVE"}
_ALLOWED_FINALIZE_STATUSES = {"VERIFIED", "UNVERIFIED", "ABSENT"}
# Legacy -> two-flag mapping applied by the validators below.
_LEGACY_STATUS_MAP = {
    "VERIFIED_PRESENT": "VERIFIED",
    "NEEDS_REVIEW": "UNVERIFIED",
    "ISOLATED_FLAGGED": "UNVERIFIED",
    "FLAGGED_WITNESSED": "UNVERIFIED",
    "SPOOFER_REJECTED": "UNVERIFIED",
}


# Manual attendance status override request by instructor
class RecordOverrideRequest(BaseModel):
    status: str = Field(
        default="VERIFIED",
        description="New attendance status: VERIFIED | UNVERIFIED | ABSENT | LEAVE "
                    "(legacy VERIFIED_PRESENT / ISOLATED_FLAGGED accepted and normalized)",
    )
    remarks: Optional[str] = Field(
        default="Manual override by instructor",
        description="Reason for manual override",
    )

    @field_validator("status", mode="before")
    def normalize_status(cls, v):
        # Strict whitelist: an unknown status on the override route would write
        # an unclassifiable row the teacher dashboard cannot render.
        normalized = str(v if v is not None else "").strip().upper()
        normalized = _LEGACY_STATUS_MAP.get(normalized, normalized)
        if normalized not in _ALLOWED_OVERRIDE_STATUSES:
            raise ValueError("status must be one of: VERIFIED | UNVERIFIED | ABSENT | LEAVE")
        return normalized


# Session creation request payload
class SessionCreateRequest(BaseModel):
    course_id: Optional[str] = Field(
        None, description="Course UUID or synthetic code. Leave null to use the default demo course"
    )
    course_code: Optional[str] = Field(None, max_length=50)
    course_name: Optional[str] = Field(None, max_length=200)
    session_token: str = Field(..., max_length=32, description="Ephemeral token for this class")
    # H5: server-generated; client-supplied value is ignored.
    session_salt: Optional[str] = Field(
        default=None,
        max_length=64,
        description="Ignored on create (server generates the canonical salt).",
    )
    total_enrolled: int = Field(default=0, ge=0)
    # Teacher-declared class identity for the eligibility gate. Preferred over
    # the course-row snapshot so a freshly auto-created course cannot bind the
    # session to the wrong semester.
    course_program: Optional[str] = Field(None, max_length=50)
    course_semester: Optional[int] = Field(None, ge=1, le=20)
    class_type: Optional[str] = Field(None, max_length=30)
    batch_type: Optional[str] = Field(None, max_length=30)
    unit: Optional[str] = Field(None, max_length=64)
    topic_covered: Optional[str] = Field(None, max_length=500)


class RosterStudentItem(BaseModel):
    student_id: UUID
    name: str
    roll_number: Optional[str] = None
    ble_device_id: str
    approved_leave: bool = False
    leave_remarks: Optional[str] = None


class ManualSessionCreateRequest(BaseModel):
    course_id: Optional[str] = Field(None, max_length=64)
    course_code: Optional[str] = Field(None, max_length=50)
    course_name: Optional[str] = Field(None, max_length=200)
    course_program: Optional[str] = Field(None, max_length=50)
    course_semester: Optional[int] = Field(None, ge=1, le=20)
    class_type: Optional[str] = Field(None, max_length=30)
    batch_type: Optional[str] = Field(None, max_length=30)
    unit: Optional[str] = Field(None, max_length=64)
    topic_covered: Optional[str] = Field(None, max_length=500)
    # BOOKMARK(timetable): once the timetable table is added, look up exact
    # scheduled slot time on each session date instead of noon IST.
    session_date: Optional[date] = Field(None, description="Target date (YYYY-MM-DD) for manual attendance")
    session_dates: Optional[list[date]] = Field(None, description="Multiple target dates (YYYY-MM-DD) for manual batch entry")
    present_student_ids: list[UUID] = Field(default_factory=list)


# Session finalization request containing complete mesh audit records
class SessionFinalizeRequest(BaseModel):
    records: list[BLEAuditRecordItem] = Field(
        ..., description="Full mesh audit results from performMeshAudit() on the teacher's phone"
    )

    @field_validator("records", mode="before")
    def validate_record_statuses(cls, records):
        # Strict whitelist on the OVERWRITE route so the teacher's finalize
        # payload can never stamp an unclassifiable status onto records.
        # (Kept off BLEAuditRecordItem: it is the from_attributes base of
        # AttendanceSessionResponse and would 500 sessions containing
        # violation rows produced by other defense layers.)
        # Two-flag era: legacy statuses from pre-v3.1 teacher phones are
        # normalized to VERIFIED/UNVERIFIED on ingest.
        if not isinstance(records, list):
            return records
        cleaned: list = []
        for item in records:
            if isinstance(item, dict) and "status" in item:
                normalized = str(item.get("status") or "").strip().upper()
                normalized = _LEGACY_STATUS_MAP.get(normalized, normalized)
                if normalized not in _ALLOWED_FINALIZE_STATUSES:
                    raise ValueError("record status must be one of: VERIFIED | UNVERIFIED | ABSENT")
                item = {**item, "status": normalized}
            cleaned.append(item)
        return cleaned


# Teacher trigger payload to run server-side mesh audit
class MeshAuditRunRequest(BaseModel):
    pass


# Student check-in payload with BLE neighbors, biometric and telemetry proofs
class SubmitNeighborsRequest(BaseModel):
    neighbors: list[NeighborId] = Field(
        ...,
        max_length=MAX_NEIGHBORS,
        description="Top-3 discovered peer IDs or roll numbers (median RSSI >= -86 dBm)",
    )
    close_neighbors: Optional[list[NeighborId]] = Field(
        default=None,
        max_length=MAX_NEIGHBORS,
        description="Peers detected in close proximity cluster (RSSI >= -65 dBm)",
    )
    session_salt: Optional[str] = Field(
        default=None,
        description="Salt captured from the teacher's in-room beacon; submissions without the matching salt are rejected"
    )
    face_image_base64: Optional[str] = Field(
        default=None,
        description="Base64-encoded cropped front-camera face image captured during check-in"
    )
    face_image_backup_base64: Optional[str] = Field(
        default=None,
        description="Optional temporally diverse backup face image lazily evaluated only if primary fails detection or 1:1 match"
    )
    challenge_report: Optional[dict] = Field(
        default=None,
        description="Client-computed challenge report (e.g. chimp_score). Used for challenge integrity checks."
    )
    game_score: Optional[int] = Field(
        default=None,
        ge=0,
        le=26,
        description="Chimp memory challenge score (0-26). Stored on upload; engine stamps UNVERIFIED when below gate.",
    )

    # Strips whitespace from session salt
    @field_validator("session_salt", mode="before")
    @classmethod
    def clean_salt(cls, v: Optional[str]) -> Optional[str]:
        if isinstance(v, str):
            return v.strip()
        return v


# Active or completed attendance session response with audit totals
class AttendanceSessionResponse(BaseModel):
    id: UUID
    course_id: UUID
    teacher_id: UUID
    session_token: str
    # H5: canonical salt (server-generated, high entropy) — teacher keeps it
    # to derive/refresh wire tokens. Wire token = current BLE beacon salt.
    session_salt: Optional[str] = None
    session_wire_salt: Optional[str] = None
    status: str
    started_at: datetime
    ended_at: Optional[datetime] = None
    # 60s timeline: server-owned schedule anchors (null for legacy sessions).
    game_starts_at: Optional[datetime] = None
    game_ends_at: Optional[datetime] = None
    total_enrolled: int
    total_verified: int
    total_unverified: int
    rssi_cutoff: int = -86
    records: Optional[list[AttendanceRecordResponse]] = None
    course_code: Optional[str] = None
    course_name: Optional[str] = None
    subject_name: Optional[str] = None
    course_program: Optional[str] = None
    branch: Optional[str] = None
    semester: Optional[str] = None
    class_type: Optional[str] = None
    batch_type: Optional[str] = None
    unit: Optional[str] = None
    topic_covered: Optional[str] = None
    eligibility_program: Optional[str] = None
    eligibility_department: Optional[str] = None
    eligibility_semester: Optional[int] = None

    model_config = ConfigDict(from_attributes=True)


# Lightweight session header for history & course session listings (no records, no salts).
class AttendanceSessionSummaryResponse(BaseModel):
    id: UUID
    course_id: UUID
    teacher_id: UUID
    session_token: str
    status: str
    started_at: datetime
    ended_at: Optional[datetime] = None
    total_enrolled: int
    total_verified: int
    total_unverified: int
    rssi_cutoff: int = -86
    course_code: Optional[str] = None
    course_name: Optional[str] = None
    subject_name: Optional[str] = None
    course_program: Optional[str] = None
    branch: Optional[str] = None
    semester: Optional[str] = None
    class_type: Optional[str] = None
    batch_type: Optional[str] = None
    unit: Optional[str] = None
    topic_covered: Optional[str] = None
    eligibility_program: Optional[str] = None
    eligibility_department: Optional[str] = None
    eligibility_semester: Optional[int] = None

    model_config = ConfigDict(from_attributes=True)


# Session detail payload for on-tap inspection & student status polling (no reported_neighbors).
class AttendanceSessionDetailResponse(BaseModel):
    id: UUID
    course_id: UUID
    teacher_id: UUID
    session_token: str
    session_salt: Optional[str] = None
    session_wire_salt: Optional[str] = None
    status: str
    started_at: datetime
    ended_at: Optional[datetime] = None
    game_starts_at: Optional[datetime] = None
    game_ends_at: Optional[datetime] = None
    total_enrolled: int
    total_verified: int
    total_unverified: int
    rssi_cutoff: int = -86
    records: Optional[list[AttendanceRecordDisplayResponse]] = None
    course_code: Optional[str] = None
    course_name: Optional[str] = None
    subject_name: Optional[str] = None
    course_program: Optional[str] = None
    branch: Optional[str] = None
    semester: Optional[str] = None
    class_type: Optional[str] = None
    batch_type: Optional[str] = None
    unit: Optional[str] = None
    topic_covered: Optional[str] = None
    eligibility_program: Optional[str] = None
    eligibility_department: Optional[str] = None
    eligibility_semester: Optional[int] = None

    model_config = ConfigDict(from_attributes=True)


# Student latch preflight: proves in-room beacon possession + enrollment before radio/game.
class SessionJoinRequest(BaseModel):
    session_salt: str = Field(
        ..., min_length=1, max_length=64,
        description="Wire salt captured from the in-room beacon",
    )

    @field_validator("session_salt", mode="before")
    @classmethod
    def clean_join_salt(cls, v: Optional[str]) -> Optional[str]:
        if isinstance(v, str):
            return v.strip().upper()
        return v


class SessionJoinResponse(BaseModel):
    game_starts_at: datetime
    game_ends_at: datetime
    server_time: datetime = Field(
        ..., description="Server UTC time at response; client computes offset = server_time - local_now"
    )
    rssi_cutoff: int = Field(
        default=-86,
        ge=-88,
        le=-84,
        description="Dynamic receiver RSSI floor in dBm for this classroom session (-88 to -84)",
    )


class EligibleSessionCountResponse(BaseModel):
    eligible_count: int = 0


class FacePrecheckRequest(BaseModel):
    session_salt: Optional[str] = Field(
        default=None, max_length=64,
        description="Wire salt captured from the in-room beacon",
    )
    face_image_base64: Optional[str] = Field(default=None, max_length=2_000_000)

    @field_validator("session_salt", mode="before")
    @classmethod
    def clean_precheck_salt(cls, v: Optional[str]) -> Optional[str]:
        if isinstance(v, str):
            return v.strip().upper()
        return v


class FacePrecheckResponse(BaseModel):
    face_verified: bool
    is_duplicate: bool = False
    reason: Optional[str] = None


# Developer lab test request for face detection validation
class FaceLabCheckRequest(BaseModel):
    face_image_base64: str


# Developer lab test response for face detection verification
class FaceLabCheckResponse(BaseModel):
    has_face: bool
    remarks: str


# Developer lab test request comparing two facial images
class FaceLabCompareRequest(BaseModel):
    image_a_base64: str
    image_b_base64: str


# Developer lab test response with facial similarity metrics
class FaceLabCompareResponse(BaseModel):
    has_face_a: bool
    has_face_b: bool
    similarity_score: float
    is_duplicate: bool
    remarks: str


class StudentHeatmapSessionItem(BaseModel):
    session_id: UUID
    course_id: Optional[UUID] = None
    course_code: Optional[str] = None
    course_name: Optional[str] = None
    subject_name: Optional[str] = None
    class_type: str = "Regular"
    batch_type: str = "Lecture"
    unit: Optional[str] = None
    topic_covered: Optional[str] = None
    started_at: datetime
    status: Literal["PRESENT", "ABSENT", "LEAVE"]


class StudentHeatmapDayItem(BaseModel):
    date: str
    present_count: int
    absent_count: int
    leave_count: int
    total_sessions_count: int
    level: int
    sessions: list[StudentHeatmapSessionItem] = Field(default_factory=list)


class StudentHeatmapCourseDayItem(BaseModel):
    date: str
    present_count: int
    absent_count: int
    leave_count: int
    total_sessions_count: int
    level: int


class StudentHeatmapCourseItem(BaseModel):
    course_code: str
    course_name: str


class StudentHeatmapSummary(BaseModel):
    total_sessions: int
    present_count: int
    absent_count: int
    leave_count: int
    attendance_percentage: Optional[float] = None
    current_streak_days: int
    longest_streak_days: int


class StudentHeatmapCourseView(BaseModel):
    summary: StudentHeatmapSummary
    days: list[StudentHeatmapCourseDayItem] = Field(default_factory=list)


class StudentHeatmapResponse(BaseModel):
    start_date: str
    end_date: str
    timezone: str
    summary: StudentHeatmapSummary
    courses: list[StudentHeatmapCourseItem] = Field(default_factory=list)
    days: list[StudentHeatmapDayItem] = Field(default_factory=list)
    course_views: dict[str, StudentHeatmapCourseView] = Field(default_factory=dict)


class TeacherStudentSummaryItem(BaseModel):
    student_id: UUID
    name: str
    roll_number: Optional[str] = None
    ble_device_id: str
    program: Optional[str] = None
    department: Optional[str] = None
    semester: Optional[int] = None
    total_sessions: int = 0
    present_count: int = 0
    absent_count: int = 0
    leave_count: int = 0
    attendance_percentage: Optional[float] = None
