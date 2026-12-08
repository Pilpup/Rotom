from app.models.attendance import AttendanceRecord, AttendanceSession, Base, Course, EmailOTP, LeaveApplication, User
from app.models.college import AcademicTerm, College
from app.models.library import Book, BookReservation

# Central database models export
__all__ = [
    "AcademicTerm",
    "AttendanceRecord",
    "AttendanceSession",
    "Base",
    "Book",
    "BookReservation",
    "College",
    "Course",
    "EmailOTP",
    "LeaveApplication",
    "User",
]
