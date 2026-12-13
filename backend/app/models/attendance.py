# Attendance Models

from datetime import date, datetime, timezone
from typing import Optional
import uuid

from sqlalchemy import (
    Boolean,
    CheckConstraint,
    Date,
    DateTime,
    Float,
    ForeignKey,
    Index,
    Integer,
    JSON,
    LargeBinary,
    Numeric,
    String,
    Text,
    UniqueConstraint,
    text,
)
from sqlalchemy.dialects.postgresql import JSONB, UUID
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column, relationship


# Declarative Base
class Base(DeclarativeBase):
    pass


# User Model
class User(Base):
    __tablename__ = "users"

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid.uuid4)
    college_id: Mapped[Optional[uuid.UUID]] = mapped_column(
        UUID(as_uuid=True), ForeignKey("colleges.id"), nullable=True, index=True
    )
    email: Mapped[str] = mapped_column(String(255), nullable=False, index=True)
    hashed_password: Mapped[str] = mapped_column(String(255), nullable=False)
    full_name: Mapped[str] = mapped_column(String(120), nullable=False)
    roll_number: Mapped[Optional[str]] = mapped_column(String(50), nullable=True, index=True)
    role: Mapped[str] = mapped_column(String(50), default="STUDENT")
    department: Mapped[Optional[str]] = mapped_column(String(100), nullable=True)
    program: Mapped[Optional[str]] = mapped_column(String(50), nullable=True)
    semester: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    section: Mapped[Optional[str]] = mapped_column(String(10), nullable=True)
    is_active: Mapped[bool] = mapped_column(Boolean, default=True)
    # Logout Revocation — incremented on logout to invalidate prior JWTs
    token_version: Mapped[int] = mapped_column(Integer, default=0, nullable=False, server_default="0")
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )

    __table_args__ = (
        UniqueConstraint("college_id", "email", name="uq_users_college_email"),
        UniqueConstraint("college_id", "roll_number", name="uq_users_college_roll"),
    )


# Profile Photo — stored separately so image bytes stay off User queries
class UserProfilePhoto(Base):
    __tablename__ = "user_profile_photos"

    user_id: Mapped[uuid.UUID] = mapped_column(
        UUID(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), primary_key=True
    )
    data: Mapped[bytes] = mapped_column(LargeBinary, nullable=False)
    mime: Mapped[str] = mapped_column(String(32), nullable=False, default="image/jpeg")
    # Content Hash — cache-busting ETag prefix
    etag: Mapped[str] = mapped_column(String(32), nullable=False)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )
    # Quantized Palette — three #RRGGBB colors extracted at upload time
    color_primary: Mapped[str] = mapped_column(String(7), nullable=False)
    color_secondary: Mapped[str] = mapped_column(String(7), nullable=False)
    color_tertiary: Mapped[str] = mapped_column(String(7), nullable=False)


# Course Model
class Course(Base):
    __tablename__ = "courses"

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid.uuid4)
    college_id: Mapped[Optional[uuid.UUID]] = mapped_column(
        UUID(as_uuid=True), ForeignKey("colleges.id"), nullable=True, index=True
    )
    term_id: Mapped[Optional[uuid.UUID]] = mapped_column(
        UUID(as_uuid=True), ForeignKey("academic_terms.id"), nullable=True, index=True
    )
    course_code: Mapped[str] = mapped_column(String(30), nullable=False)
    course_name: Mapped[str] = mapped_column(String(200), nullable=False)
    teacher_id: Mapped[Optional[uuid.UUID]] = mapped_column(UUID(as_uuid=True), ForeignKey("users.id"), nullable=True)
    program: Mapped[Optional[str]] = mapped_column(String(50), default="B.Tech", nullable=True)
    department: Mapped[Optional[str]] = mapped_column(String(100), default="Computer Science & Engineering", nullable=True)
    semester: Mapped[Optional[int]] = mapped_column(Integer, default=1, nullable=True)
    category: Mapped[Optional[str]] = mapped_column(String(20), default="DC", nullable=True)
    course_type: Mapped[Optional[str]] = mapped_column(String(20), default="THEORY", nullable=True)
    credits: Mapped[Optional[int]] = mapped_column(Integer, default=4, nullable=True)
    periods_l: Mapped[Optional[int]] = mapped_column(Integer, default=3, nullable=True)
    periods_t: Mapped[Optional[int]] = mapped_column(Integer, default=1, nullable=True)
    periods_p: Mapped[Optional[int]] = mapped_column(Integer, default=0, nullable=True)
    # RSSI Cutoff — per-course BLE threshold updated by calibration
    rssi_cutoff: Mapped[int] = mapped_column(Integer, default=-86, nullable=False, server_default="-86")
    rssi_calibrated_session_id: Mapped[Optional[uuid.UUID]] = mapped_column(UUID(as_uuid=True), nullable=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )

    __table_args__ = (
        UniqueConstraint("college_id", "term_id", "course_code", name="uq_courses_college_term_code"),
        Index("ix_courses_dept_sem", "department", "semester"),
        Index("ix_courses_college_term", "college_id", "term_id"),
    )

    units: Mapped[list["CourseUnit"]] = relationship(
        back_populates="course", cascade="all, delete-orphan", lazy="select"
    )


# Course Unit
class CourseUnit(Base):
    __tablename__ = "course_units"

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid.uuid4)
    course_id: Mapped[uuid.UUID] = mapped_column(
        UUID(as_uuid=True), ForeignKey("courses.id", ondelete="CASCADE"), index=True, nullable=False
    )
    unit_number: Mapped[int] = mapped_column(Integer, nullable=False)
    unit_title: Mapped[str] = mapped_column(String(255), nullable=False)
    teaching_hours: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )

    __table_args__ = (
        UniqueConstraint("course_id", "unit_number", name="uq_course_unit"),
    )

    course: Mapped["Course"] = relationship(back_populates="units")
    topics: Mapped[list["UnitTopic"]] = relationship(
        back_populates="unit", cascade="all, delete-orphan", lazy="select"
    )


# Unit Topic
class UnitTopic(Base):
    __tablename__ = "unit_topics"

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid.uuid4)
    unit_id: Mapped[uuid.UUID] = mapped_column(
        UUID(as_uuid=True), ForeignKey("course_units.id", ondelete="CASCADE"), index=True, nullable=False
    )
    topic_order: Mapped[int] = mapped_column(Integer, nullable=False)
    topic_name: Mapped[str] = mapped_column(String, nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )

    __table_args__ = (
        UniqueConstraint("unit_id", "topic_order", name="uq_unit_topic"),
    )

    unit: Mapped["CourseUnit"] = relationship(back_populates="topics")


# Attendance Session
class AttendanceSession(Base):
    __tablename__ = "attendance_sessions"

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid.uuid4)
    college_id: Mapped[Optional[uuid.UUID]] = mapped_column(
        UUID(as_uuid=True), ForeignKey("colleges.id"), nullable=True, index=True
    )
    term_id: Mapped[Optional[uuid.UUID]] = mapped_column(
        UUID(as_uuid=True), ForeignKey("academic_terms.id"), nullable=True, index=True
    )
    course_id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), ForeignKey("courses.id"))
    teacher_id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), ForeignKey("users.id"))
    session_token: Mapped[str] = mapped_column(String(32), nullable=False, index=True)
    # Session Salt — server secret used to derive BLE beacon salts
    session_salt: Mapped[Optional[str]] = mapped_column(String(64), nullable=True)
    # Eligibility Snapshot — captured at creation so later profile edits do not alter history
    eligibility_program: Mapped[Optional[str]] = mapped_column(String(50), nullable=True)
    eligibility_department: Mapped[Optional[str]] = mapped_column(String(100), nullable=True)
    eligibility_semester: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    class_type: Mapped[Optional[str]] = mapped_column(String(30), nullable=True)
    batch_type: Mapped[Optional[str]] = mapped_column(String(30), nullable=True)
    unit: Mapped[Optional[str]] = mapped_column(String(64), nullable=True)
    topic_covered: Mapped[Optional[str]] = mapped_column(Text, nullable=True)
    status: Mapped[str] = mapped_column(String(50), default="ACTIVE")
    started_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )
    ended_at: Mapped[Optional[datetime]] = mapped_column(DateTime(timezone=True), nullable=True)
    game_starts_at: Mapped[Optional[datetime]] = mapped_column(DateTime(timezone=True), nullable=True)
    game_ends_at: Mapped[Optional[datetime]] = mapped_column(DateTime(timezone=True), nullable=True)
    audit_run_at: Mapped[Optional[datetime]] = mapped_column(DateTime(timezone=True), nullable=True)
    total_enrolled: Mapped[int] = mapped_column(default=0)
    total_verified: Mapped[int] = mapped_column(default=0)
    total_unverified: Mapped[int] = mapped_column(default=0)
    rssi_cutoff: Mapped[int] = mapped_column(Integer, default=-86, nullable=False, server_default="-86")

    # Session Indexes — enforces unique active token per college
    __table_args__ = (
        Index("ix_attendance_sessions_teacher_started", "teacher_id", "started_at"),
        Index("ix_attendance_sessions_course_started", "course_id", "started_at"),
        Index("ix_sessions_college_term_started", "college_id", "term_id", "started_at"),
        Index(
            "uq_active_session_token",
            "college_id",
            "session_token",
            unique=True,
            sqlite_where=text("status = 'ACTIVE'"),
            postgresql_where=text("status = 'ACTIVE'"),
        ),
    )

    records: Mapped[list["AttendanceRecord"]] = relationship(
        back_populates="session", cascade="all, delete-orphan", lazy="select"
    )


# Attendance Record
class AttendanceRecord(Base):
    __tablename__ = "attendance_records"

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid.uuid4)
    session_id: Mapped[uuid.UUID] = mapped_column(
        UUID(as_uuid=True), ForeignKey("attendance_sessions.id", ondelete="CASCADE")
    )
    student_id: Mapped[Optional[uuid.UUID]] = mapped_column(
        UUID(as_uuid=True), ForeignKey("users.id"), nullable=True
    )
    ble_device_id: Mapped[str] = mapped_column(String(50), nullable=False, index=True)
    status: Mapped[str] = mapped_column(String(50), default="ABSENT")
    verification_method: Mapped[str] = mapped_column(String(50), default="NONE")
    pre_override_status: Mapped[Optional[str]] = mapped_column(String(50), nullable=True)
    pre_override_method: Mapped[Optional[str]] = mapped_column(String(50), nullable=True)
    affinity_score: Mapped[float] = mapped_column(Numeric(3, 2), default=0.00)
    bridge_device_id: Mapped[Optional[str]] = mapped_column(String(50), nullable=True)
    reported_neighbors: Mapped[list] = mapped_column(
        JSON().with_variant(JSONB, "postgresql"), default=list
    )
    remarks: Mapped[Optional[str]] = mapped_column(String, nullable=True)
    game_score: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    recorded_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )

    __table_args__ = (
        Index("ix_attendance_records_session_status", "session_id", "status"),
        Index("ix_attendance_records_session_student", "session_id", "student_id"),
        Index("ix_attendance_records_student_id", "student_id"),
        UniqueConstraint("session_id", "ble_device_id", name="unique_session_ble_device"),
        UniqueConstraint("session_id", "student_id", name="unique_session_student"),
    )

    session: Mapped["AttendanceSession"] = relationship(back_populates="records")


# Face Enrollment
class FaceEnrollment(Base):
    __tablename__ = "face_enrollments"

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid.uuid4)
    student_id: Mapped[uuid.UUID] = mapped_column(
        UUID(as_uuid=True), ForeignKey("users.id"), nullable=False, unique=True
    )
    embeddings: Mapped[Optional[list]] = mapped_column(
        JSON().with_variant(JSONB, "postgresql"), nullable=True
    )
    centroid: Mapped[Optional[list]] = mapped_column(
        JSON().with_variant(JSONB, "postgresql"), nullable=True
    )
    # Centroid Candidate — stages one daily update for next-day promotion
    centroid_day: Mapped[Optional[str]] = mapped_column(String(10), nullable=True)
    pending_vec: Mapped[Optional[list]] = mapped_column(
        JSON().with_variant(JSONB, "postgresql"), nullable=True
    )
    pending_quality: Mapped[Optional[float]] = mapped_column(Float, nullable=True)
    ref_count: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    ref_days: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    distinct_days: Mapped[Optional[list]] = mapped_column(
        JSON().with_variant(JSONB, "postgresql"), nullable=True
    )
    consent_at: Mapped[Optional[datetime]] = mapped_column(DateTime(timezone=True), nullable=True)
    expires_at: Mapped[Optional[datetime]] = mapped_column(DateTime(timezone=True), index=True, nullable=True)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc),
        onupdate=lambda: datetime.now(timezone.utc),
    )
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )


# Email OTP
class EmailOTP(Base):
    __tablename__ = "email_otps"

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid.uuid4)
    college_id: Mapped[Optional[uuid.UUID]] = mapped_column(
        UUID(as_uuid=True), ForeignKey("colleges.id"), nullable=True, index=True
    )
    email: Mapped[str] = mapped_column(String(255), index=True, nullable=False)
    otp_code: Mapped[str] = mapped_column(String(10), nullable=False)
    purpose: Mapped[str] = mapped_column(String(30), nullable=False)
    temp_payload: Mapped[Optional[dict]] = mapped_column(
        JSON().with_variant(JSONB, "postgresql"), nullable=True
    )
    attempts: Mapped[int] = mapped_column(Integer, default=0)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True, nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )


# Leave Application
class LeaveApplication(Base):
    __tablename__ = "leave_applications"

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid.uuid4)
    college_id: Mapped[Optional[uuid.UUID]] = mapped_column(
        UUID(as_uuid=True), ForeignKey("colleges.id"), nullable=True, index=True
    )
    term_id: Mapped[Optional[uuid.UUID]] = mapped_column(
        UUID(as_uuid=True), ForeignKey("academic_terms.id"), nullable=True, index=True
    )
    student_id: Mapped[uuid.UUID] = mapped_column(
        UUID(as_uuid=True), ForeignKey("users.id"), nullable=False
    )
    # Department Snapshot — uppercased at submission for consistent HOD filtering
    department: Mapped[str] = mapped_column(String(100), nullable=False)
    from_date: Mapped[date] = mapped_column(Date, nullable=False)
    to_date: Mapped[date] = mapped_column(Date, nullable=False)
    selected_dates: Mapped[Optional[list[str]]] = mapped_column(
        JSON().with_variant(JSONB, "postgresql"), nullable=True
    )
    reason: Mapped[str] = mapped_column(Text, nullable=False)
    attachment_name: Mapped[Optional[str]] = mapped_column(String(255), nullable=True)
    attachment_mime: Mapped[Optional[str]] = mapped_column(String(64), nullable=True)
    attachment_size: Mapped[Optional[int]] = mapped_column(Integer, nullable=True)
    status: Mapped[str] = mapped_column(String(20), default="PENDING", nullable=False)
    reviewed_by: Mapped[Optional[uuid.UUID]] = mapped_column(
        UUID(as_uuid=True), ForeignKey("users.id"), nullable=True
    )
    reviewed_at: Mapped[Optional[datetime]] = mapped_column(DateTime(timezone=True), nullable=True)
    review_comment: Mapped[Optional[str]] = mapped_column(String(500), nullable=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )

    __table_args__ = (
        Index("ix_leave_apps_dept_status", "department", "status"),
        Index("ix_leave_apps_student_created", "student_id", "created_at"),
        Index("ix_leave_college_term_status", "college_id", "term_id", "status"),
        CheckConstraint("to_date >= from_date", name="ck_leave_apps_dates"),
        CheckConstraint(
            "status IN ('PENDING', 'APPROVED', 'REJECTED')",
            name="ck_leave_apps_status",
        ),
    )


# Leave Attachment — stored separately so binary payloads stay off list queries
class LeaveApplicationAttachment(Base):
    __tablename__ = "leave_application_attachments"

    application_id: Mapped[uuid.UUID] = mapped_column(
        UUID(as_uuid=True),
        ForeignKey("leave_applications.id", ondelete="CASCADE"),
        primary_key=True,
    )
    filename: Mapped[str] = mapped_column(String(255), nullable=False)
    mime: Mapped[str] = mapped_column(String(64), nullable=False)
    size_bytes: Mapped[int] = mapped_column(Integer, nullable=False)
    data: Mapped[bytes] = mapped_column(LargeBinary, nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc)
    )
