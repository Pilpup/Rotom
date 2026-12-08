import asyncio
from datetime import date, datetime, timedelta, timezone
from unittest.mock import AsyncMock, patch

import pytest
from httpx import ASGITransport, AsyncClient
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.core.security import hash_password
from app.database import get_db
from app.main import app
from app.models.attendance import AttendanceRecord, AttendanceSession, Base, EmailOTP, LeaveApplication, User, UserProfilePhoto
from app.models.college import College
from app.services import book_lookup, email as email_service
from tests.test_backend import _register_battery_student, _register_test_teacher


def test_pooled_httpx_clients_handle_multiple_event_loops():
    async def grab_clients():
        return email_service._get_email_client(), book_lookup._get_lookup_client()

    e1, b1 = asyncio.run(grab_clients())
    e2, b2 = asyncio.run(grab_clients())
    assert e1 is not e2
    assert b1 is not b2
    assert not e1.is_closed
    assert not e2.is_closed
    assert not b1.is_closed
    assert not b2.is_closed


@pytest.mark.anyio
async def test_book_lookup_does_not_append_non_contributing_provider():
    gb_primary = {
        "title": "Clean Architecture",
        "author": "Robert C. Martin",
        "edition": "1st Edition",
        "category": "Computer Science",
        "overview": "Software structure and design.",
        "table_of_contents": None,
        "index": "Shelf CS-01",
        "source": "Google Books",
    }
    ol_secondary_placeholder = {
        "title": "Clean Architecture",
        "author": "Robert C. Martin",
        "edition": None,
        "category": "GENERAL",
        "overview": None,
        "table_of_contents": None,
        "index": "Main Hall",
        "source": "Open Library",
    }
    with (
        patch.object(book_lookup, "query_google_books", AsyncMock(return_value=gb_primary)),
        patch.object(book_lookup, "query_open_library", AsyncMock(return_value=ol_secondary_placeholder)),
        patch.object(book_lookup, "query_isbndb", AsyncMock(return_value=None)),
    ):
        res = await book_lookup.lookup_book_by_isbn("9780134494166")

    assert res is not None
    assert res.source == "Google Books"
    assert res.index == "Shelf CS-01"
    assert res.category == "Computer Science"


@pytest.mark.anyio
async def test_batch3_auth_leave_and_attendance_hardening(tmp_path):
    db_file = tmp_path / "batch3_hardening.db"
    engine = create_async_engine(
        f"sqlite+aiosqlite:///{db_file}",
        connect_args={"check_same_thread": False},
    )
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with factory() as session:
            yield session

    app.dependency_overrides[get_db] = override_get_db
    try:
        async with engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)

        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_teacher = await _register_test_teacher(client, factory, "Prof. Batch3", "teacher.b3@univ.edu")
            await _register_battery_student(client, factory)

            # Attach a UserProfilePhoto row so /auth/me exercises load_only cleanly.
            async with factory() as session:
                teacher = (
                    await session.execute(select(User).where(User.email == "teacher.b3@univ.edu"))
                ).scalars().first()
                student = (
                    await session.execute(select(User).where(User.role == "STUDENT"))
                ).scalars().first()
                college = (
                    await session.execute(select(College).where(College.id == teacher.college_id))
                ).scalars().first()
                assert college is not None
                assert student is not None
                college_code = college.code
                student_id = student.id
                student_sem = student.semester or 3

                session.add(
                    UserProfilePhoto(
                        user_id=teacher.id,
                        data=b"\xff\xd8\xff\xe0dummy",
                        mime="image/jpeg",
                        etag="etag123",
                        color_primary="#112233",
                        color_secondary="#445566",
                        color_tertiary="#778899",
                    )
                )

                hod = User(
                    email="hod.b3@univ.edu",
                    full_name="Dr. HOD Batch3",
                    role="HOD",
                    department=student.department,
                    hashed_password=hash_password("Pass1234!"),
                    college_id=college.id,
                    is_active=True,
                )
                admin = User(
                    email="admin.b3@univ.edu",
                    full_name="Admin Batch3",
                    role="ADMIN",
                    department=student.department,
                    hashed_password=hash_password("Pass1234!"),
                    college_id=college.id,
                    is_active=True,
                )
                inactive = User(
                    email="inactive.b3@univ.edu",
                    full_name="Inactive User",
                    role="STUDENT",
                    roll_number="2399",
                    department=student.department,
                    hashed_password=hash_password("Pass1234!"),
                    college_id=college.id,
                    is_active=False,
                )
                session.add_all([hod, admin, inactive])
                await session.flush()

                # Pre-reviewed leave application for HOD list reviewer_name check
                today = date.today()
                leave_app = LeaveApplication(
                    college_id=college.id,
                    term_id=college.active_term_id,
                    student_id=student.id,
                    department=student.department,
                    from_date=today,
                    to_date=today + timedelta(days=1),
                    reason="Medical rest",
                    status="APPROVED",
                    reviewed_by=hod.id,
                    reviewed_at=datetime.now(timezone.utc),
                )
                session.add(leave_app)

                now = datetime.now(timezone.utc)
                session.add(
                    EmailOTP(
                        college_id=college.id,
                        email="inactive.b3@univ.edu",
                        otp_code="112233",
                        purpose="LOGIN",
                        expires_at=now + timedelta(minutes=10),
                    )
                )
                session.add(
                    EmailOTP(
                        college_id=college.id,
                        email="hod.b3@univ.edu",
                        otp_code="654321",
                        purpose="LOGIN",
                        expires_at=now + timedelta(minutes=10),
                    )
                )
                await session.commit()
                hod_id = hod.id

            # 1. _to_user_response load_only via /auth/me
            me_resp = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {tok_teacher}"})
            assert me_resp.status_code == 200
            assert "etag123" in (me_resp.json().get("profile_photo_url") or "")

            # 2. Deactivated user rejected on /auth/login AND /auth/login/verify-otp
            inact_login = await client.post(
                "/api/v1/auth/login",
                json={"email": "inactive.b3@univ.edu", "password": "Pass1234!", "college_code": college_code},
            )
            assert inact_login.status_code == 403

            inact_verify = await client.post(
                "/api/v1/auth/login/verify-otp",
                json={"email": "inactive.b3@univ.edu", "otp_code": "112233", "college_code": college_code},
            )
            assert inact_verify.status_code == 403

            # 3. Atomic OTP attempts lockout: 5 wrong guesses -> 400 (4..0 remaining), 6th -> 429
            for idx in range(5):
                bad = await client.post(
                    "/api/v1/auth/login/verify-otp",
                    json={"email": "hod.b3@univ.edu", "otp_code": "000000", "college_code": college_code},
                )
                assert bad.status_code == 400
                assert f"({4 - idx} attempts remaining)" in bad.json()["detail"]

            locked = await client.post(
                "/api/v1/auth/login/verify-otp",
                json={"email": "hod.b3@univ.edu", "otp_code": "654321", "college_code": college_code},
            )
            assert locked.status_code == 429

            # 4. Issue valid OTP and log in as HOD & ADMIN via verify-otp
            hod_login = await client.post(
                "/api/v1/auth/login",
                json={"email": "hod.b3@univ.edu", "password": "Pass1234!", "college_code": college_code},
            )
            assert hod_login.status_code == 200
            admin_login = await client.post(
                "/api/v1/auth/login",
                json={"email": "admin.b3@univ.edu", "password": "Pass1234!", "college_code": college_code},
            )
            assert admin_login.status_code == 200

            async with factory() as session:
                hod_otp = (
                    await session.execute(
                        select(EmailOTP).where(EmailOTP.email == "hod.b3@univ.edu", EmailOTP.purpose == "LOGIN")
                    )
                ).scalars().first()
                admin_otp = (
                    await session.execute(
                        select(EmailOTP).where(EmailOTP.email == "admin.b3@univ.edu", EmailOTP.purpose == "LOGIN")
                    )
                ).scalars().first()
                hod_code = hod_otp.otp_code
                admin_code = admin_otp.otp_code

            tok_hod = (
                await client.post(
                    "/api/v1/auth/login/verify-otp",
                    json={"email": "hod.b3@univ.edu", "otp_code": hod_code, "college_code": college_code},
                )
            ).json()["access_token"]
            tok_admin = (
                await client.post(
                    "/api/v1/auth/login/verify-otp",
                    json={"email": "admin.b3@univ.edu", "otp_code": admin_code, "college_code": college_code},
                )
            ).json()["access_token"]

            # 5. HOD leave queue populates reviewer_name
            hod_leaves = await client.get(
                "/api/v1/leave/applications",
                headers={"Authorization": f"Bearer {tok_hod}"},
            )
            assert hod_leaves.status_code == 200
            items = hod_leaves.json()
            assert len(items) == 1
            assert items[0]["reviewer_name"] == "Dr. HOD Batch3"

            # 6. Multi-date manual session batch-fetches students & approved leaves
            d1 = date.today()
            d2 = d1 + timedelta(days=3)
            manual_resp = await client.post(
                "/api/v1/attendance/sessions/manual",
                headers={"Authorization": f"Bearer {tok_teacher}"},
                json={
                    "course_code": "CS301",
                    "course_name": "Operating Systems",
                    "course_semester": student_sem,
                    "session_dates": [d1.isoformat(), d2.isoformat()],
                    "present_student_ids": [],
                },
            )
            assert manual_resp.status_code == 201

            async with factory() as session:
                records = (
                    await session.execute(
                        select(AttendanceRecord)
                        .join(AttendanceSession, AttendanceRecord.session_id == AttendanceSession.id)
                        .where(AttendanceRecord.student_id == student_id)
                        .order_by(AttendanceSession.started_at.asc())
                    )
                ).scalars().all()
                assert len(records) == 2
                statuses = {r.status for r in records}
                assert statuses == {"LEAVE", "ABSENT"}
                target_record_id = records[-1].id

            # 7. ADMIN (as well as DEVELOPER) can override another teacher's attendance record
            override_resp = await client.patch(
                f"/api/v1/attendance/records/{target_record_id}/override",
                headers={"Authorization": f"Bearer {tok_admin}"},
                json={"status": "VERIFIED", "remarks": "Approved manual adjustment"},
            )
            assert override_resp.status_code == 200
            assert override_resp.json()["status"] == "VERIFIED"
    finally:
        app.dependency_overrides.pop(get_db, None)
        await engine.dispose()
