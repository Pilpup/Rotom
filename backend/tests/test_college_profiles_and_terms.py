import uuid
from datetime import date, datetime, timedelta, timezone

import pytest
from httpx import ASGITransport, AsyncClient
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.config import settings
from app.core.security import create_access_token
from app.database import get_db
from app.main import app
from app.models.attendance import Base, EmailOTP, User


async def _register_with_college(
    client: AsyncClient,
    db_fac: async_sessionmaker[AsyncSession],
    *,
    college_code: str,
    name: str,
    email: str,
    role: str,
    roll_number: str,
    department: str,
    program: str | None = None,
    semester: int | None = None,
    faculty_code: str | None = None,
) -> tuple[str, dict]:
    reg = await client.post(
        "/api/v1/auth/register",
        json={
            "college_code": college_code,
            "name": name,
            "email": email,
            "password": "Password123!",
            "role": role,
            "roll_number": roll_number,
            "department": department,
            "program": program,
            "semester": semester,
            "faculty_code": faculty_code,
        },
    )
    assert reg.status_code == 200, reg.text
    async with db_fac() as s:
        otp_row = (
            await s.execute(
                select(EmailOTP)
                .where(EmailOTP.email == email, EmailOTP.purpose == "REGISTER")
                .order_by(EmailOTP.created_at.desc())
            )
        ).scalars().first()
        assert otp_row is not None
        code = otp_row.otp_code

    ver = await client.post(
        "/api/v1/auth/register/verify-otp",
        json={"college_code": college_code, "email": email, "otp_code": code},
    )
    assert ver.status_code == 201, ver.text
    body = ver.json()
    return body["access_token"], body["user"]


@pytest.mark.anyio
async def test_multi_college_isolation_zero_conflicts_and_semester_lifecycle(tmp_path):
    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with db_fac() as s:
            yield s

    orig_admin_key = settings.ADMIN_API_KEY
    settings.ADMIN_API_KEY = "test-super-admin-key-123456"
    app.dependency_overrides[get_db] = override_get_db

    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            headers_admin = {"X-Admin-Key": settings.ADMIN_API_KEY}

            # Unauthenticated or wrong admin key rejected
            assert (await client.get("/api/v1/admin/colleges")).status_code == 403

            # Import two distinct college profiles with custom passcodes, programs & roll rules
            pack_a = {
                "college": {
                    "code": "ALPHA",
                    "name": "Alpha College of Tech",
                    "short_name": "Alpha",
                    "timezone": "Asia/Kolkata",
                    "faculty_passcode": "alpha-pass-99",
                    "initial_term_name": "Alpha Odd 2026",
                    "initial_term_code": "2026-ODD",
                    "academic_config": {
                        "programs": [
                            {
                                "name": "B.Tech",
                                "semester_count": 8,
                                "branches": [{"code": "CSE", "name": "Computer Science"}],
                            }
                        ],
                        "roll_number_rule": {
                            "regex": r"^A\d{4}$",
                            "example": "A0001",
                            "hint": "Starts with A + 4 digits",
                        },
                        "email_domains": [],
                        "class_types": ["Regular", "Extra"],
                        "batch_types": ["Lecture", "Lab"],
                    },
                },
                "courses": [
                    {
                        "course_code": "CS101",
                        "course_name": "Alpha Intro CS",
                        "program": "B.Tech",
                        "department": "CSE",
                        "semester": 1,
                    }
                ],
                "books": [
                    {
                        "title": "Alpha Handbook",
                        "author": "A. Author",
                        "isbn": "9780134494166",
                        "category": "CS",
                        "total_copies": 2,
                    }
                ],
            }
            pack_b = {
                "college": {
                    "code": "BETA",
                    "name": "Beta University",
                    "short_name": "Beta",
                    "timezone": "UTC",
                    "faculty_passcode": "beta-pass-88",
                    "initial_term_name": "Beta Fall 2026",
                    "initial_term_code": "2026-FALL",
                    "academic_config": {
                        "programs": [
                            {
                                "name": "B.Sc",
                                "semester_count": 6,
                                "branches": [],
                            }
                        ],
                        "roll_number_rule": {
                            "regex": r"^B\d{4}$",
                            "example": "B0001",
                            "hint": "Starts with B + 4 digits",
                        },
                        "email_domains": [],
                        "class_types": ["Regular"],
                        "batch_types": ["Lecture"],
                    },
                },
                "courses": [
                    {
                        "course_code": "CS101",
                        "course_name": "Beta Intro CS",
                        "program": "B.Sc",
                        "department": "B.Sc",
                        "semester": 1,
                    }
                ],
                "books": [
                    {
                        "title": "Beta Handbook",
                        "author": "B. Author",
                        "isbn": "9780134494166",
                        "category": "SCIENCE",
                        "total_copies": 3,
                    }
                ],
            }

            imp_a = await client.post("/api/v1/admin/colleges/import", headers=headers_admin, json=pack_a)
            assert imp_a.status_code == 200, imp_a.text
            assert imp_a.json()["courses_created"] == 1
            assert imp_a.json()["books_created"] == 1

            imp_b = await client.post("/api/v1/admin/colleges/import", headers=headers_admin, json=pack_b)
            assert imp_b.status_code == 200, imp_b.text
            assert imp_b.json()["courses_created"] == 1
            assert imp_b.json()["books_created"] == 1

            # Public college catalog lists both with ETag support
            pub = await client.get("/api/v1/colleges/public")
            assert pub.status_code == 200
            codes = {c["code"] for c in pub.json()}
            assert {"ALPHA", "BETA"}.issubset(codes)
            pub_304 = await client.get(
                "/api/v1/colleges/public",
                headers={"If-None-Match": pub.headers["etag"]},
            )
            assert pub_304.status_code == 304

            # Per-college faculty passcode isolation: ALPHA code rejected for BETA
            wrong_pass = await client.post(
                "/api/v1/auth/register",
                json={
                    "college_code": "BETA",
                    "name": "Wrong Pass Teacher",
                    "email": "wrong@test.edu",
                    "password": "Password123!",
                    "role": "TEACHER",
                    "roll_number": "EMP-1",
                    "department": "Faculty",
                    "faculty_code": "alpha-pass-99",
                },
            )
            assert wrong_pass.status_code == 403

            # Register same email & roll number in BOTH ALPHA and BETA -> zero conflict!
            tok_t_a, user_t_a = await _register_with_college(
                client,
                db_fac,
                college_code="ALPHA",
                name="Prof. Alpha",
                email="shared.teacher@school.edu",
                role="TEACHER",
                roll_number="EMP-100",
                department="CSE",
                faculty_code="alpha-pass-99",
            )
            tok_t_b, user_t_b = await _register_with_college(
                client,
                db_fac,
                college_code="BETA",
                name="Prof. Beta",
                email="shared.teacher@school.edu",
                role="TEACHER",
                roll_number="EMP-100",
                department="B.Sc",
                faculty_code="beta-pass-88",
            )
            assert user_t_a["college_code"] == "ALPHA"
            assert user_t_b["college_code"] == "BETA"

            tok_s_a, user_s_a = await _register_with_college(
                client,
                db_fac,
                college_code="ALPHA",
                name="Student Alpha",
                email="shared.student@school.edu",
                role="STUDENT",
                roll_number="R-100",
                department="CSE",
                program="B.Tech",
                semester=1,
            )
            tok_s_b, user_s_b = await _register_with_college(
                client,
                db_fac,
                college_code="BETA",
                name="Student Beta",
                email="shared.student@school.edu",
                role="STUDENT",
                roll_number="R-100",
                department="B.Sc",
                program="B.Sc",
                semester=1,
            )

            # Courses & Library strictly isolated per college (same course_code CS101, same ISBN)
            c_a = await client.get("/api/v1/attendance/courses", headers={"Authorization": f"Bearer {tok_t_a}"})
            c_b = await client.get("/api/v1/attendance/courses", headers={"Authorization": f"Bearer {tok_t_b}"})
            assert [c["course_name"] for c in c_a.json()] == ["Alpha Intro CS"]
            assert [c["course_name"] for c in c_b.json()] == ["Beta Intro CS"]

            b_a = await client.get("/api/v1/library/books", headers={"Authorization": f"Bearer {tok_s_a}"})
            b_b = await client.get("/api/v1/library/books", headers={"Authorization": f"Bearer {tok_s_b}"})
            assert [b["title"] for b in b_a.json()] == ["Alpha Handbook"]
            assert [b["title"] for b in b_b.json()] == ["Beta Handbook"]

            # Create attendance session in ALPHA & mark Student Alpha VERIFIED manually
            course_a_id = c_a.json()[0]["id"]
            sess_a = await client.post(
                "/api/v1/attendance/sessions/manual",
                headers={"Authorization": f"Bearer {tok_t_a}"},
                json={
                    "course_id": course_a_id,
                    "course_program": "B.Tech",
                    "course_semester": 1,
                    "present_student_ids": [user_s_a["id"]],
                },
            )
            assert sess_a.status_code == 201, sess_a.text
            sess_a_id = sess_a.json()["id"]

            # BETA user cannot view ALPHA session
            cross_sess = await client.get(
                f"/api/v1/attendance/sessions/{sess_a_id}",
                headers={"Authorization": f"Bearer {tok_t_b}"},
            )
            assert cross_sess.status_code in (403, 404)

            # Submit leave application in ALPHA
            today = date.today()
            lv_a = await client.post(
                "/api/v1/leave/applications",
                headers={"Authorization": f"Bearer {tok_s_a}"},
                json={
                    "from_date": (today + timedelta(days=1)).isoformat(),
                    "to_date": (today + timedelta(days=2)).isoformat(),
                    "reason": "Family event in Alpha",
                },
            )
            assert lv_a.status_code == 201, lv_a.text

            # ---- END SEMESTER for ALPHA only ----
            end_a = await client.post(
                "/api/v1/admin/colleges/ALPHA/semester/end",
                headers=headers_admin,
                json={"notes": "Alpha Term 1 completed", "write_archive_file": False},
            )
            assert end_a.status_code == 200, end_a.text
            ended_body = end_a.json()
            assert ended_body["semester_status"] == "PAUSED"
            term1_id = ended_body["ended_term"]["id"]
            assert ended_body["ended_term"]["status"] == "ARCHIVED"
            assert ended_body["ended_term"]["archive_summary"]["total_sessions"] == 1
            assert ended_body["ended_term"]["archive_summary"]["total_leave_applications"] == 1

            # During ALPHA pause: user profile reflects PAUSED
            me_paused = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {tok_s_a}"})
            assert me_paused.json()["semester_status"] == "PAUSED"
            assert me_paused.json()["active_term_id"] is None

            # While paused (before new semester starts), read views keep showing ended-semester data
            paused_hm = await client.get("/api/v1/attendance/student/heatmap", headers={"Authorization": f"Bearer {tok_s_a}"})
            assert paused_hm.status_code == 200
            assert paused_hm.json()["summary"]["total_sessions"] == 1
            paused_students = await client.get(
                "/api/v1/attendance/teacher/students?program=B.Tech&semester=1",
                headers={"Authorization": f"Bearer {tok_t_a}"},
            )
            assert paused_students.status_code == 200
            assert paused_students.json()[0]["total_sessions"] == 1
            paused_my_leaves = await client.get("/api/v1/leave/applications/mine", headers={"Authorization": f"Bearer {tok_s_a}"})
            assert paused_my_leaves.status_code == 200
            assert len(paused_my_leaves.json()) == 1
            paused_courses = await client.get("/api/v1/attendance/courses", headers={"Authorization": f"Bearer {tok_t_a}"})
            assert [c["course_name"] for c in paused_courses.json()] == ["Alpha Intro CS"]

            # Attendance & Leave writes PAUSE (409) in ALPHA
            paused_sess = await client.post(
                "/api/v1/attendance/sessions",
                headers={"Authorization": f"Bearer {tok_t_a}"},
                json={"course_code": "CS101", "session_token": "PAU1", "total_enrolled": 1},
            )
            assert paused_sess.status_code == 409
            paused_leave = await client.post(
                "/api/v1/leave/applications",
                headers={"Authorization": f"Bearer {tok_s_a}"},
                json={
                    "from_date": (today + timedelta(days=5)).isoformat(),
                    "to_date": (today + timedelta(days=5)).isoformat(),
                    "reason": "During break",
                },
            )
            assert paused_leave.status_code == 409

            # Library STAYS OPEN in ALPHA during pause!
            book_a_id = b_a.json()[0]["id"]
            res_during_pause = await client.post(
                f"/api/v1/library/books/{book_a_id}/reserve",
                headers={"Authorization": f"Bearer {tok_s_a}"},
            )
            assert res_during_pause.status_code == 200
            assert res_during_pause.json()["available_copies"] == 1

            # BETA college is completely unaffected!
            me_beta = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {tok_t_b}"})
            assert me_beta.json()["semester_status"] == "ACTIVE"
            sess_b = await client.post(
                "/api/v1/attendance/sessions",
                headers={"Authorization": f"Bearer {tok_t_b}"},
                json={
                    "course_id": c_b.json()[0]["id"],
                    "course_program": "B.Sc",
                    "course_semester": 1,
                    "session_token": "BET1",
                    "total_enrolled": 1,
                },
            )
            assert sess_b.status_code == 201

            # ---- START NEW SEMESTER for ALPHA with promote_students + carry_courses ----
            start_a = await client.post(
                "/api/v1/admin/colleges/ALPHA/semester/start",
                headers=headers_admin,
                json={
                    "name": "Alpha Even 2027",
                    "code": "2027-EVEN",
                    "promote_students": True,
                    "carry_courses": True,
                },
            )
            assert start_a.status_code == 200, start_a.text
            started_body = start_a.json()
            assert started_body["semester_status"] == "ACTIVE"
            assert started_body["students_promoted"] == 1
            assert started_body["courses_carried"] == 1

            # Fresh semester: old sessions & old leaves are NOT mixed into active endpoints!
            fresh_hist = await client.get("/api/v1/attendance/sessions/history", headers={"Authorization": f"Bearer {tok_t_a}"})
            assert fresh_hist.status_code == 200
            assert fresh_hist.json() == []
            fresh_leaves = await client.get("/api/v1/leave/applications/mine", headers={"Authorization": f"Bearer {tok_s_a}"})
            assert fresh_leaves.status_code == 200
            assert fresh_leaves.json() == []
            fresh_heatmap = await client.get("/api/v1/attendance/student/heatmap", headers={"Authorization": f"Bearer {tok_s_a}"})
            assert fresh_heatmap.json()["summary"]["total_sessions"] == 0
            fresh_students = await client.get(
                "/api/v1/attendance/teacher/students?program=B.Tech&semester=2",
                headers={"Authorization": f"Bearer {tok_t_a}"},
            )
            assert fresh_students.status_code == 200
            assert fresh_students.json()[0]["total_sessions"] == 0
            # Library persisted across semester rollover (still holds reserved book copy count 1)
            books_after = await client.get("/api/v1/library/books", headers={"Authorization": f"Bearer {tok_s_a}"})
            assert books_after.json()[0]["available_copies"] == 1

            # Past Semesters feature: list terms + read archive + export CSV
            terms_res = await client.get("/api/v1/terms", headers={"Authorization": f"Bearer {tok_s_a}"})
            assert terms_res.status_code == 200
            assert [t["code"] for t in terms_res.json()] == ["2027-EVEN", "2026-ODD"]

            arch_res = await client.get(f"/api/v1/terms/{term1_id}/archive", headers={"Authorization": f"Bearer {tok_s_a}"})
            assert arch_res.status_code == 200
            arch = arch_res.json()
            assert len(arch["sessions"]) == 1
            assert arch["sessions"][0]["student_status"] == "VERIFIED"
            assert len(arch["leaves"]) == 1
            assert arch["leaves"][0]["reason"] == "Family event in Alpha"

            arch_304 = await client.get(
                f"/api/v1/terms/{term1_id}/archive",
                headers={"Authorization": f"Bearer {tok_s_a}", "If-None-Match": arch_res.headers["etag"]},
            )
            assert arch_304.status_code == 304

            csv_res = await client.get(f"/api/v1/terms/{term1_id}/export?format=csv", headers={"Authorization": f"Bearer {tok_s_a}"})
            assert csv_res.status_code == 200
            assert "Alpha Intro CS" in csv_res.text
            assert "Family event in Alpha" in csv_res.text

            # Cross-college archive isolation: BETA user cannot view ALPHA's term archive
            cross_arch = await client.get(
                f"/api/v1/terms/{term1_id}/archive",
                headers={"Authorization": f"Bearer {tok_s_b}"},
            )
            assert cross_arch.status_code == 404
    finally:
        settings.ADMIN_API_KEY = orig_admin_key
        app.dependency_overrides.clear()
        await test_engine.dispose()
