# Attendance Schemas

from datetime import date, datetime
from typing import Annotated, Literal, Optional
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, StringConstraints, field_validator

# Neighbor Limits
MAX_NEIGHBORS = 64
NeighborId = Annotated[str, StringConstraints(min_length=1, max_length=50)]


# Topic Create
class UnitTopicCreate(BaseModel):
    topic_order: int = Field(..., ge=1, description="Order index of the topic within the unit")
    topic_name: str = Field(..., min_length=1, description="Detailed topic description / experiment title")


# Topic Response
class UnitTopicResponse(BaseModel):
    id: UUID
    unit_id: UUID
    topic_order: int
    topic_name: str
    created_at: datetime

    model_config = ConfigDict(from_attributes=True)


# Unit Create
class CourseUnitCreate(BaseModel):
    unit_number: int = Field(..., ge=1, description="Unit number (1, 2, 3, etc.)")
    unit_title: str = Field(..., min_length=1, max_length=255, description="Title of the unit")
    teaching_hours: Optional[int] = Field(None, ge=0, description="Allocated lecture/lab hours")
    topics: Optional[list[UnitTopicCreate]] = Field(default_factory=list, description="Initial list of topics")


# Unit Response
class CourseUnitResponse(BaseModel):
    id: UUID
    course_id: UUID
    unit_number: int
    unit_title: str
    teaching_hours: Optional[int] = None
    created_at: datetime
    topics: list[UnitTopicResponse] = Field(default_factory=list)

    model_config = ConfigDict(from_attributes=True)


# Course Create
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


# Course Response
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


# Audit Record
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


# Record Response
class AttendanceRecordResponse(BLEAuditRecordItem):
    id: UUID
    session_id: UUID
    recorded_at: datetime

    model_config = ConfigDict(from_attributes=True)


# Record Display — omits neighbor lists to keep session detail payloads small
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


# Status Normalization — maps legacy client statuses and separates override vs finalize states
_ALLOWED_OVERRIDE_STATUSES = {"VERIFIED", "UNVERIFIED", "ABSENT", "LEAVE"}
_ALLOWED_FINALIZE_STATUSES = {"VERIFIED", "UNVERIFIED", "ABSENT"}
_LEGACY_STATUS_MAP = {
    "VERIFIED_PRESENT": "VERIFIED",
    "NEEDS_REVIEW": "UNVERIFIED",
    "ISOLATED_FLAGGED": "UNVERIFIED",
    "FLAGGED_WITNESSED": "UNVERIFIED",
    "SPOOFER_REJECTED": "UNVERIFIED",
}


# Record Override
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

    # Status Validator
    @field_validator("status", mode="before")
    def normalize_status(cls, v):
        normalized = str(v if v is not None else "").strip().upper()
        normalized = _LEGACY_STATUS_MAP.get(normalized, normalized)
        if normalized not in _ALLOWED_OVERRIDE_STATUSES:
            raise ValueError("status must be one of: VERIFIED | UNVERIFIED | ABSENT | LEAVE")
        return normalized


# Session Create
class SessionCreateRequest(BaseModel):
    course_id: Optional[str] = Field(
        None, description="Course UUID or synthetic code. Leave null to use the default demo course"
    )
    course_code: Optional[str] = Field(None, max_length=50)
    course_name: Optional[str] = Field(None, max_length=200)
    session_token: str = Field(..., max_length=32, description="Ephemeral token for this class")
    session_salt: Optional[str] = Field(
        default=None,
        max_length=64,
        description="Ignored on create (server generates the canonical salt).",
    )
    total_enrolled: int = Field(default=0, ge=0)
    course_program: Optional[str] = Field(None, max_length=50)
    course_semester: Optional[int] = Field(None, ge=1, le=20)
    class_type: Optional[str] = Field(None, max_length=30)
    batch_type: Optional[str] = Field(None, max_length=30)
    unit: Optional[str] = Field(None, max_length=64)
    topic_covered: Optional[str] = Field(None, max_length=500)


# Roster Student
class RosterStudentItem(BaseModel):
    student_id: UUID
    name: str
    roll_number: Optional[str] = None
    ble_device_id: str
    approved_leave: bool = False
    leave_remarks: Optional[str] = None


# Manual Session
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
    session_date: Optional[date] = Field(None, description="Target date (YYYY-MM-DD) for manual attendance")
    session_dates: Optional[list[date]] = Field(None, description="Multiple target dates (YYYY-MM-DD) for manual batch entry")
    present_student_ids: list[UUID] = Field(default_factory=list)


# Session Finalize
class SessionFinalizeRequest(BaseModel):
    records: list[BLEAuditRecordItem] = Field(
        ..., description="Full mesh audit results from performMeshAudit() on the teacher's phone"
    )

    # Status Validator
    @field_validator("records", mode="before")
    def validate_record_statuses(cls, records):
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


# Audit Trigger
class MeshAuditRunRequest(BaseModel):
    pass


# Neighbor Submit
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

    # Salt Trimmer
    @field_validator("session_salt", mode="before")
    @classmethod
    def clean_salt(cls, v: Optional[str]) -> Optional[str]:
        if isinstance(v, str):
            return v.strip()
        return v


# Session Response
class AttendanceSessionResponse(BaseModel):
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


# Session Summary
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


# Session Detail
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


# Session Join
class SessionJoinRequest(BaseModel):
    session_salt: str = Field(
        ..., min_length=1, max_length=64,
        description="Wire salt captured from the in-room beacon",
    )

    # Salt Normalizer
    @field_validator("session_salt", mode="before")
    @classmethod
    def clean_join_salt(cls, v: Optional[str]) -> Optional[str]:
        if isinstance(v, str):
            return v.strip().upper()
        return v


# Join Response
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


# Eligible Count
class EligibleSessionCountResponse(BaseModel):
    eligible_count: int = 0


# Face Precheck
class FacePrecheckRequest(BaseModel):
    session_salt: Optional[str] = Field(
        default=None, max_length=64,
        description="Wire salt captured from the in-room beacon",
    )
    face_image_base64: Optional[str] = Field(default=None, max_length=2_000_000)

    # Salt Normalizer
    @field_validator("session_salt", mode="before")
    @classmethod
    def clean_precheck_salt(cls, v: Optional[str]) -> Optional[str]:
        if isinstance(v, str):
            return v.strip().upper()
        return v


# Precheck Response
class FacePrecheckResponse(BaseModel):
    face_verified: bool
    is_duplicate: bool = False
    reason: Optional[str] = None


# Face Check
class FaceLabCheckRequest(BaseModel):
    face_image_base64: str


# Check Response
class FaceLabCheckResponse(BaseModel):
    has_face: bool
    remarks: str


# Face Compare
class FaceLabCompareRequest(BaseModel):
    image_a_base64: str
    image_b_base64: str


# Compare Response
class FaceLabCompareResponse(BaseModel):
    has_face_a: bool
    has_face_b: bool
    similarity_score: float
    is_duplicate: bool
    remarks: str


# Heatmap Session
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


# Heatmap Day
class StudentHeatmapDayItem(BaseModel):
    date: str
    present_count: int
    absent_count: int
    leave_count: int
    total_sessions_count: int
    level: int
    sessions: list[StudentHeatmapSessionItem] = Field(default_factory=list)


# Course Day
class StudentHeatmapCourseDayItem(BaseModel):
    date: str
    present_count: int
    absent_count: int
    leave_count: int
    total_sessions_count: int
    level: int


# Heatmap Course
class StudentHeatmapCourseItem(BaseModel):
    course_code: str
    course_name: str


# Heatmap Summary
class StudentHeatmapSummary(BaseModel):
    total_sessions: int
    present_count: int
    absent_count: int
    leave_count: int
    attendance_percentage: Optional[float] = None
    current_streak_days: int
    longest_streak_days: int


# Course View
class StudentHeatmapCourseView(BaseModel):
    summary: StudentHeatmapSummary
    days: list[StudentHeatmapCourseDayItem] = Field(default_factory=list)


# Heatmap Response
class StudentHeatmapResponse(BaseModel):
    start_date: str
    end_date: str
    timezone: str
    summary: StudentHeatmapSummary
    courses: list[StudentHeatmapCourseItem] = Field(default_factory=list)
    days: list[StudentHeatmapDayItem] = Field(default_factory=list)
    course_views: dict[str, StudentHeatmapCourseView] = Field(default_factory=dict)


# Student Summary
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
