# College Schemas

from __future__ import annotations

from datetime import datetime
from typing import Any, Optional
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field


# Branch Config
class BranchConfigSchema(BaseModel):
    code: str = Field(..., min_length=1, max_length=32)
    name: str = Field(..., min_length=1, max_length=120)


# Program Config
class ProgramConfigSchema(BaseModel):
    name: str = Field(..., min_length=1, max_length=50)
    semester_count: int = Field(default=8, ge=1, le=20)
    branches: list[BranchConfigSchema] = Field(default_factory=list)


# Roll Rule
class RollNumberRuleSchema(BaseModel):
    regex: Optional[str] = Field(default=None, max_length=256)
    example: Optional[str] = Field(default=None, max_length=64)
    hint: Optional[str] = Field(default=None, max_length=200)


# Academic Config
class CollegeAcademicConfigSchema(BaseModel):
    programs: list[ProgramConfigSchema] = Field(default_factory=list)
    roll_number_rule: Optional[RollNumberRuleSchema] = None
    email_domains: list[str] = Field(default_factory=list)
    class_types: list[str] = Field(default_factory=lambda: ["Regular", "Extra", "Adjustment"])
    batch_types: list[str] = Field(default_factory=lambda: ["Lecture", "Lab", "Tutorial"])


# Term Response
class AcademicTermResponse(BaseModel):
    id: UUID
    college_id: UUID
    term_number: int
    code: str
    name: str
    status: str
    started_at: datetime
    ended_at: Optional[datetime] = None
    archive_summary: Optional[dict[str, Any]] = None

    model_config = ConfigDict(from_attributes=True)


# College Public
class CollegePublicResponse(BaseModel):
    id: UUID
    code: str
    name: str
    short_name: Optional[str] = None
    timezone: str
    semester_status: str
    active_term: Optional[AcademicTermResponse] = None
    academic_config: dict[str, Any]


# College Admin
class CollegeAdminResponse(BaseModel):
    id: UUID
    code: str
    name: str
    short_name: Optional[str] = None
    timezone: str
    semester_status: str
    active_term_id: Optional[UUID] = None
    active_term: Optional[AcademicTermResponse] = None
    term_count: int = 0
    user_count: int = 0
    course_count: int = 0
    book_count: int = 0
    is_active: bool = True
    academic_config: dict[str, Any]
    created_at: datetime


# College Create
class CollegeCreateRequest(BaseModel):
    code: str = Field(..., min_length=2, max_length=32)
    name: str = Field(..., min_length=2, max_length=200)
    short_name: Optional[str] = Field(default=None, max_length=64)
    timezone: str = Field(default="Asia/Kolkata", max_length=64)
    faculty_passcode: Optional[str] = Field(default=None, min_length=4, max_length=128)
    academic_config: Optional[CollegeAcademicConfigSchema] = None
    initial_term_name: Optional[str] = Field(default="Semester 1", max_length=120)
    initial_term_code: Optional[str] = Field(default="TERM-1", max_length=40)
    start_paused: bool = False


# College Update
class CollegeUpdateRequest(BaseModel):
    name: Optional[str] = Field(default=None, min_length=2, max_length=200)
    short_name: Optional[str] = Field(default=None, max_length=64)
    timezone: Optional[str] = Field(default=None, max_length=64)
    faculty_passcode: Optional[str] = Field(default=None, min_length=4, max_length=128)
    academic_config: Optional[CollegeAcademicConfigSchema] = None
    is_active: Optional[bool] = None


# Import Topic
class ImportTopicSpec(BaseModel):
    topic_order: int = Field(..., ge=1)
    topic_name: str = Field(..., min_length=1)


# Import Unit
class ImportUnitSpec(BaseModel):
    unit_number: int = Field(..., ge=1)
    unit_title: str = Field(..., min_length=1, max_length=255)
    teaching_hours: Optional[int] = Field(default=None, ge=1, le=200)
    topics: list[ImportTopicSpec] = Field(default_factory=list)


# Import Course
class ImportCourseSpec(BaseModel):
    course_code: str = Field(..., min_length=2, max_length=30)
    course_name: str = Field(..., min_length=2, max_length=200)
    program: str = Field(default="B.Tech", max_length=50)
    department: str = Field(default="CSE", max_length=100)
    semester: int = Field(default=1, ge=1, le=20)
    category: Optional[str] = Field(default="DC", max_length=20)
    course_type: Optional[str] = Field(default="THEORY", max_length=20)
    credits: Optional[int] = Field(default=4, ge=0, le=30)
    periods_l: Optional[int] = Field(default=3, ge=0, le=30)
    periods_t: Optional[int] = Field(default=1, ge=0, le=30)
    periods_p: Optional[int] = Field(default=0, ge=0, le=30)
    teacher_email: Optional[str] = None
    units: list[ImportUnitSpec] = Field(default_factory=list)


# Import User
class ImportUserSpec(BaseModel):
    email: str = Field(..., min_length=3, max_length=255)
    name: str = Field(..., min_length=2, max_length=120)
    password: str = Field(default="Rotom@1234", min_length=6)
    role: str = Field(default="STUDENT")
    roll_number: Optional[str] = Field(default=None, max_length=50)
    department: Optional[str] = Field(default=None, max_length=100)
    program: Optional[str] = Field(default=None, max_length=50)
    semester: Optional[int] = Field(default=None, ge=1, le=20)
    section: Optional[str] = Field(default=None, max_length=10)


# Import Book
class ImportBookSpec(BaseModel):
    title: str = Field(..., min_length=1, max_length=255)
    author: str = Field(..., min_length=1, max_length=255)
    isbn: str = Field(..., min_length=3, max_length=32)
    category: str = Field(default="CS", max_length=50)
    total_copies: int = Field(default=1, ge=1)
    available_copies: Optional[int] = Field(default=None, ge=0)
    shelf_location: str = Field(default="Main Hall", max_length=100)
    edition: Optional[str] = Field(default=None, max_length=100)
    overview: Optional[str] = None
    table_of_contents: Optional[str] = None


# Import Pack
class CollegeImportPack(BaseModel):
    college: CollegeCreateRequest
    courses: list[ImportCourseSpec] = Field(default_factory=list)
    users: list[ImportUserSpec] = Field(default_factory=list)
    books: list[ImportBookSpec] = Field(default_factory=list)


# Import Result
class CollegeImportResult(BaseModel):
    college: CollegePublicResponse
    courses_created: int = 0
    courses_updated: int = 0
    users_created: int = 0
    users_updated: int = 0
    books_created: int = 0
    books_updated: int = 0


# End Semester
class EndSemesterRequest(BaseModel):
    notes: Optional[str] = Field(default=None, max_length=500)
    write_archive_file: bool = True


# End Response
class EndSemesterResponse(BaseModel):
    college_code: str
    semester_status: str
    ended_term: AcademicTermResponse
    archive_file: Optional[str] = None


# Start Semester
class StartSemesterRequest(BaseModel):
    name: str = Field(..., min_length=2, max_length=120)
    code: Optional[str] = Field(default=None, max_length=40)
    promote_students: bool = False
    carry_courses: bool = False


# Start Response
class StartSemesterResponse(BaseModel):
    college_code: str
    semester_status: str
    active_term: AcademicTermResponse
    students_promoted: int = 0
    courses_carried: int = 0


# Archived Course
class ArchivedCourseItem(BaseModel):
    id: UUID
    course_code: str
    course_name: str
    program: Optional[str] = None
    department: Optional[str] = None
    semester: Optional[int] = None


# Archived Session
class ArchivedSessionItem(BaseModel):
    id: UUID
    course_id: UUID
    course_code: Optional[str] = None
    course_name: Optional[str] = None
    teacher_name: Optional[str] = None
    eligibility_program: Optional[str] = None
    eligibility_department: Optional[str] = None
    eligibility_semester: Optional[int] = None
    class_type: Optional[str] = None
    batch_type: Optional[str] = None
    unit: Optional[str] = None
    topic_covered: Optional[str] = None
    status: str
    started_at: datetime
    ended_at: Optional[datetime] = None
    total_enrolled: int
    total_verified: int
    total_unverified: int
    student_status: Optional[str] = None


# Archived Leave
class ArchivedLeaveItem(BaseModel):
    id: UUID
    student_id: UUID
    student_name: Optional[str] = None
    roll_number: Optional[str] = None
    department: str
    from_date: str
    to_date: str
    reason: str
    status: str
    review_comment: Optional[str] = None
    created_at: datetime


# Term Archive
class TermArchiveResponse(BaseModel):
    college_code: str
    college_name: str
    term: AcademicTermResponse
    courses: list[ArchivedCourseItem] = Field(default_factory=list)
    sessions: list[ArchivedSessionItem] = Field(default_factory=list)
    leaves: list[ArchivedLeaveItem] = Field(default_factory=list)
