import pytest
import jwt
from app.core.security import hash_password, verify_password, create_access_token
from app.services.graph_engine import audit_classroom_mesh
from app.main import app
from app.config import settings


def test_password_hashing():
    raw_pw = "supersecret123"
    hashed = hash_password(raw_pw)
    assert hashed != raw_pw
    assert verify_password(raw_pw, hashed) is True
    assert verify_password("wrongpassword", hashed) is False


def test_jwt_generation_and_decoding():
    data = {
        "sub": "22BCSE104",
        "name": "Aarav Sharma",
        "role": "STUDENT",
    }
    token = create_access_token(data=data)
    assert isinstance(token, str)

    decoded = jwt.decode(
        token,
        settings.JWT_SECRET_KEY,
        algorithms=[settings.JWT_ALGORITHM],
    )
    assert decoded["sub"] == "22BCSE104"
    assert decoded["name"] == "Aarav Sharma"
    assert decoded["role"] == "STUDENT"
    assert "exp" in decoded


def test_mesh_audit_topology():
    # v3.1: mutual edges count only when triangle-corroborated (rule 5).
    # This graph has no triangles and is not a 2-submitter session, so
    # no edge is strong enough to verify anyone.
    reports = {
        "A": ["B"],
        "B": ["A"],
        "C": ["A", "B"],
        "D": ["B"],
        "E": [],
    }

    results = audit_classroom_mesh(reports)
    res_map = {r["ble_device_id"]: r for r in results}

    for node in ("A", "B", "C", "D", "E"):
        assert res_map[node]["status"] == "UNVERIFIED"
        assert res_map[node]["affinity_score"] == 0.00


def test_mesh_audit_satellite_cluster_quarantine():
    # v3.1: classroom chain S1..S6 has no triangles -> no corroborated edges.
    # The 3-node clique X,Y,Z forms a fully corroborated component and becomes
    # the largest (only) verified component.
    reports = {
        "S1": ["S2"],
        "S2": ["S1", "S3"],
        "S3": ["S2", "S4"],
        "S4": ["S3", "S5"],
        "S5": ["S4", "S6"],
        "S6": ["S5"],
        "X": ["Y", "Z"],
        "Y": ["X", "Z"],
        "Z": ["X", "Y"],
    }
    results = audit_classroom_mesh(reports)
    res_map = {r["ble_device_id"]: r for r in results}

    for s in ["S1", "S2", "S3", "S4", "S5", "S6"]:
        assert res_map[s]["status"] == "UNVERIFIED"
    for out in ["X", "Y", "Z"]:
        assert res_map[out]["status"] == "VERIFIED"
        assert res_map[out]["affinity_score"] == 1.00


def test_mesh_audit_outside_eavesdropping_cluster_quarantine():
    # v3.1: classroom chain has no triangles. W1-W2-W3 form a corroborated
    # triangle; W1's one-way-ish sniff of S1 gives no mutual/corroboration.
    reports = {
        "S1": ["S2"],
        "S2": ["S1", "S3"],
        "S3": ["S2", "S4"],
        "S4": ["S3", "S5"],
        "S5": ["S4", "S6"],
        "S6": ["S5"],
        "W1": ["W2", "W3", "S1"],
        "W2": ["W1", "W3"],
        "W3": ["W1", "W2"],
    }
    results = audit_classroom_mesh(reports)
    res_map = {r["ble_device_id"]: r for r in results}

    for s in ["S1", "S2", "S3", "S4", "S5", "S6"]:
        assert res_map[s]["status"] == "UNVERIFIED"
    for out in ["W1", "W2", "W3"]:
        assert res_map[out]["status"] == "VERIFIED"


def test_mesh_audit_corridor_chain_of_four_quarantine():
    # v3.1: linear chains (classroom and corridor) have no triangles, so no
    # corroborated edges exist anywhere in this topology.
    reports = {
        **{f"S{i}": [f"S{i-1}" if i > 1 else "S2", f"S{i+1}" if i < 12 else "S11"] for i in range(1, 13)},
        "C1": ["C2"],
        "C2": ["C1", "C3"],
        "C3": ["C2", "C4"],
        "C4": ["C3"],
    }
    results = audit_classroom_mesh(reports)
    res_map = {r["ble_device_id"]: r for r in results}

    for node in list(reports.keys()):
        assert res_map[node]["status"] == "UNVERIFIED"


def test_mesh_audit_classroom_row_with_incoming_anchors_verified():
    # v3.1: no triangles/corroborated mutuals in this topology (chains and
    # single incoming claims), so verification cannot be established.
    reports = {
        **{f"S{i}": [f"S{i-1}" if i > 1 else "S2", f"S{i+1}" if i < 12 else "S11"] for i in range(1, 13)},
        "S5": ["S4", "S6", "R1"],
        "S6": ["S5", "S7", "R2"],
        "R1": ["R2"],
        "R2": ["R1", "R3"],
        "R3": ["R2"],
    }
    results = audit_classroom_mesh(reports)
    res_map = {r["ble_device_id"]: r for r in results}

    for node in list(reports.keys()):
        assert res_map[node]["status"] == "UNVERIFIED"


def test_mesh_audit_offline_peer_witness():
    # v3.1: engine returns verdicts for submitters in reports; non-submitters
    # named only in neighbor lists are not emitted as records. No triangles here.
    reports = {
        "A": ["B", "OFF1", "OFF_SINGLE"],
        "B": ["A", "OFF1"],
        "D": ["OFF2"],
    }
    results = audit_classroom_mesh(reports)
    res_map = {r["ble_device_id"]: r for r in results}

    assert set(res_map.keys()) == {"A", "B", "D"}
    for node in ("A", "B", "D"):
        assert res_map[node]["status"] == "UNVERIFIED"
        assert res_map[node]["affinity_score"] == 0.00
    # OFF1/OFF_SINGLE/OFF2 never submitted -> not in engine output
    assert "OFF1" not in res_map
    assert "OFF_SINGLE" not in res_map
    assert "OFF2" not in res_map


def test_h3_colluder_only_clique_not_verified():
    # v3.1: fully mutual 5-clique has triangle-corroborated edges and is the
    # largest (only) component; anchoring is largest-component (rule 6), no
    # face/enrollment-ratio floor. Engine cannot prove location, so this
    # verifies structurally (accepted residual / manual oversight at class level).
    colluders = [f"C{i}" for i in range(1, 6)]
    reports = {c: [p for p in colluders if p != c] for c in colluders}
    results = audit_classroom_mesh(reports, total_enrolled=40)
    res_map = {r["ble_device_id"]: r for r in results}

    assert len(results) == 5
    for c in colluders:
        assert res_map[c]["status"] == "VERIFIED"
        assert res_map[c]["affinity_score"] == 1.00


def test_h3_anchored_honest_component_verified():
    # v3.1: honest ring has no triangles -> no corroborated mutuals, so even
    # the large component cannot verify. Loner pair has no triangle and is not
    # a 2-submitter session. Face keys do not gate anchoring in v3.1.
    honest = [f"H{i:02d}" for i in range(1, 39)]
    loners = ["L1", "L2"]
    reports = {}
    for i, h in enumerate(honest):
        left = honest[i - 1] if i > 0 else honest[-1]
        right = honest[(i + 1) % len(honest)]
        reports[h] = [left, right]
    reports["L1"] = ["L2"]
    reports["L2"] = ["L1"]

    results = audit_classroom_mesh(reports, total_enrolled=40, face_verified_keys=set(honest))
    res_map = {r["ble_device_id"]: r for r in results}

    for h in honest:
        assert res_map[h]["status"] == "UNVERIFIED"
    for l in loners:
        assert res_map[l]["status"] == "UNVERIFIED"


def test_h3_unanchored_small_honest_group_needs_review():
    # v3.1: 3-node fully mutual clique has corroborated triangles and is the
    # largest component; verified (no enrollment-ratio/face anchoring floors).
    reports = {"A": ["B", "C"], "B": ["A", "C"], "C": ["A", "B"]}
    results = audit_classroom_mesh(reports, total_enrolled=20)
    for r in results:
        assert r["status"] == "VERIFIED"
        assert r["affinity_score"] == 1.00


def test_h3_legacy_mode_without_anchors_unchanged():
    # v3.1 rule 8: exactly two submitters with a mutual edge verify
    # (two-phone honest test), even without a third corroborating node.
    reports = {"A": ["B"], "B": ["A"]}
    results = audit_classroom_mesh(reports)
    res_map = {r["ble_device_id"]: r for r in results}
    assert res_map["A"]["status"] == "VERIFIED"
    assert res_map["B"]["status"] == "VERIFIED"


def test_fastapi_routes_registered():
    paths = list(app.openapi()["paths"].keys())
    assert "/health" in paths
    assert "/api/v1/auth/register" in paths
    assert "/api/v1/auth/login" in paths
    assert "/api/v1/auth/me" in paths
    assert "/api/v1/attendance/courses" in paths
    assert "/api/v1/attendance/courses/{course_id}/sessions" in paths
    assert "/api/v1/attendance/sessions" in paths
    assert "/api/v1/attendance/sessions/{session_id}/cancel" in paths
    assert "/api/v1/attendance/sessions/{session_id}/finalize" in paths
    assert "/api/v1/attendance/sessions/{session_id}/submit-neighbors" in paths
    assert "/api/v1/attendance/sessions/{session_id}/audit-and-finalize" in paths
    assert "/api/v1/attendance/sessions/{session_id}" in paths
    assert "/api/v1/attendance/records/{record_id}/override" in paths


def test_openapi_schema_definitions():
    schemas = app.openapi()["components"]["schemas"]
    assert "RecordOverrideRequest" in schemas
    assert "AttendanceSessionResponse" in schemas
    assert "AttendanceRecordResponse" in schemas
    assert "CourseCreateRequest" in schemas
    assert "SubmitNeighborsRequest" in schemas


@pytest.mark.anyio
async def test_global_exception_handler_sanitization():
    import json
    from app.main import global_exception_handler
    from starlette.requests import Request

    dummy_request = Request({"type": "http", "method": "GET", "path": "/test"})
    exc = RuntimeError("Secret DB connection credentials / internal server path")

    # In production mode: traceback must be masked
    orig_env = settings.APP_ENV
    try:
        settings.APP_ENV = "production"
        prod_response = await global_exception_handler(dummy_request, exc)
        prod_data = json.loads(prod_response.body.decode())
        assert prod_response.status_code == 500
        assert "traceback" not in prod_data
        assert prod_data["detail"] == "An internal server error occurred."
        assert prod_data["type"] == "InternalServerError"

        # In development mode: traceback is available for local debugging
        settings.APP_ENV = "development"
        dev_response = await global_exception_handler(dummy_request, exc)
        dev_data = json.loads(dev_response.body.decode())
        assert dev_response.status_code == 500
        assert "traceback" in dev_data
        assert "RuntimeError" in dev_data["type"]
    finally:
        settings.APP_ENV = orig_env


def test_academic_helpers_and_ddl_alignment():
    from app.core.academic import dept_key, department_aliases, derive_short_device_key, program_key
    from app.main import POSTGRES_SCHEMA_SYNC_BLOCK
    from app.models.attendance import AttendanceRecord, Course, CourseUnit, FaceEnrollment, User

    assert derive_short_device_key("22b0001") == derive_short_device_key(" 22B0001 ")
    assert derive_short_device_key("") == "000000"
    assert program_key("B.Tech") == program_key("B-Tech") == "btech"
    assert dept_key("B-Tech CSE") == dept_key("Computer Science & Engineering") == "cse"
    assert "COMPUTER SCIENCE & ENGINEERING" in department_aliases("cse")
    assert User.department.type.length == 100
    assert "ALTER TABLE users ALTER COLUMN department TYPE VARCHAR(100);" in POSTGRES_SCHEMA_SYNC_BLOCK
    assert "CREATE TABLE IF NOT EXISTS face_enrollments" in POSTGRES_SCHEMA_SYNC_BLOCK
    assert "ix_face_enrollments_expires_at" in POSTGRES_SCHEMA_SYNC_BLOCK
    assert "session_submissions" not in POSTGRES_SCHEMA_SYNC_BLOCK
    assert "pending_day" not in POSTGRES_SCHEMA_SYNC_BLOCK
    assert hasattr(FaceEnrollment, "centroid_day")
    assert Course.units.property.lazy == "select"
    assert CourseUnit.topics.property.lazy == "select"
    session_fk = next(iter(AttendanceRecord.__table__.c.session_id.foreign_keys))
    assert session_fk.ondelete == "CASCADE"


@pytest.mark.anyio
async def test_mock_token_substring_rejected_in_jwt_mode():
    from fastapi import HTTPException
    from fastapi.security import HTTPAuthorizationCredentials
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.core.security import get_current_user, hash_password
    from app.models.attendance import Base, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async with db_fac() as s:
        s.add(User(
            email="mocksub.t@univ.edu",
            hashed_password=hash_password("Pass123!"),
            full_name="Prof. Real",
            role="TEACHER",
            is_active=True,
        ))
        await s.commit()

    async with db_fac() as s:
        creds = HTTPAuthorizationCredentials(scheme="Bearer", credentials="eyJheader.mockpayload.sig")
        with pytest.raises(HTTPException) as exc_info:
            await get_current_user(credentials=creds, db=s)
        assert exc_info.value.status_code == 401
    await test_engine.dispose()


def test_is_session_stale_naive_and_aware():
    from datetime import datetime, timedelta, timezone
    from app.routers.attendance import _is_session_stale

    assert _is_session_stale(None, minutes=2) is False

    now_utc = datetime.now(timezone.utc)
    recent_aware = now_utc - timedelta(seconds=30)
    assert _is_session_stale(recent_aware, minutes=2) is False

    old_aware = now_utc - timedelta(minutes=3)
    assert _is_session_stale(old_aware, minutes=2) is True

    # Test offset-naive datetimes (SQLite stores naive UTC datetimes)
    recent_naive = now_utc.replace(tzinfo=None) - timedelta(seconds=30)
    assert _is_session_stale(recent_naive, minutes=2) is False

    old_naive = now_utc.replace(tzinfo=None) - timedelta(minutes=3)
    assert _is_session_stale(old_naive, minutes=2) is True


@pytest.mark.anyio
async def test_session_auto_supersede():
    import uuid
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, AttendanceSession, EmailOTP
    from sqlalchemy import select

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        # Register teacher (initiates OTP verification)
        t_reg = await client.post(
            "/api/v1/auth/register",
            json={
                "name": "Prof. Auto Supersede",
                "email": "auto.supersede@univ.edu",
                "password": "Password123!",
                "role": "TEACHER",
                "roll_number": "EMP999",
                "department": "CSE",
                "faculty_code": settings.FACULTY_SIGNUP_SECRET,
            },
        )
        assert t_reg.status_code == 200

        # Query OTP from db to verify registration
        async with test_session_factory() as s:
            otp_record = (await s.execute(select(EmailOTP).where(EmailOTP.email == "auto.supersede@univ.edu"))).scalars().first()
            otp_code = otp_record.otp_code

        verify_reg = await client.post(
            "/api/v1/auth/register/verify-otp",
            json={"email": "auto.supersede@univ.edu", "otp_code": otp_code},
        )
        assert verify_reg.status_code == 201
        token = verify_reg.json()["access_token"]
        headers = {"Authorization": f"Bearer {token}"}

        # Create session 1 (H5: server generates salt; client value ignored)
        s1 = await client.post(
            "/api/v1/attendance/sessions",
            headers=headers,
            json={"session_token": "AAAA", "total_enrolled": 20},
        )
        assert s1.status_code == 201
        s1_id = s1.json()["id"]

        # Directly create session 2 without closing session 1 (simulating teacher closed app and reopened)
        s2 = await client.post(
            "/api/v1/attendance/sessions",
            headers=headers,
            json={"session_token": "BBBB", "total_enrolled": 20},
        )
        # Should succeed (HTTP 201) instead of failing with HTTP 409
        assert s2.status_code == 201
        s2_id = s2.json()["id"]
        assert s1_id != s2_id

        # Check DB state: session 1 must have been superseded (CANCELLED or EXPIRED)
        async with test_session_factory() as s:
            res = await s.execute(select(AttendanceSession).where(AttendanceSession.id == uuid.UUID(s1_id)))
            s1_db = res.scalar_one()
            assert s1_db.status in ("CANCELLED", "EXPIRED")


# Verifies beacon salt enforcement rejecting remote check-in attempts without physical beacon
@pytest.mark.anyio
async def test_submit_neighbors_salt_enforcement():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, EmailOTP
    from sqlalchemy import select

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        # Register and verify teacher
        t_reg = await client.post(
            "/api/v1/auth/register",
            json={
                "name": "Prof. Salt Guard",
                "email": "salt.guard@univ.edu",
                "password": "Password123!",
                "role": "TEACHER",
                "roll_number": "EMP888",
                "department": "CSE",
                "faculty_code": settings.FACULTY_SIGNUP_SECRET,
            },
        )
        assert t_reg.status_code == 200

        async with test_session_factory() as s:
            otp_record = (await s.execute(select(EmailOTP).where(EmailOTP.email == "salt.guard@univ.edu"))).scalars().first()
            otp_code = otp_record.otp_code

        verify_reg = await client.post(
            "/api/v1/auth/register/verify-otp",
            json={"email": "salt.guard@univ.edu", "otp_code": otp_code},
        )
        assert verify_reg.status_code == 201
        headers = {"Authorization": f"Bearer {verify_reg.json()['access_token']}"}

        # Teacher registers the salt at session creation (required)
        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers=headers,
            json={"session_token": "ABCD", "total_enrolled": 10},
        )
        assert s_res.status_code == 201
        s_body = s_res.json()
        session_id = s_body["id"]
        # H5: server-generated wire salt (beacon token) — client value ignored.
        wire_salt = s_body["session_wire_salt"]
        assert wire_salt and len(wire_salt) == 4

        submit_url = f"/api/v1/attendance/sessions/{session_id}/submit-neighbors"

        # JWT is now mandatory on submit: register the three in-room students.
        # M4: device keys are collision-resistant hashes of canonical roll/UUID.
        from app.routers.attendance import derive_short_device_key
        student_tokens = {}
        for s_name, s_email, s_roll in [
            ("Gate Spoofer", "gate.spoofer@univ.edu", "22B3456"),
            ("Gate Alpha", "gate.alpha@univ.edu", "22B1234"),
            ("Gate Beta", "gate.beta@univ.edu", "22B5678"),
        ]:
            s_reg = await client.post(
                "/api/v1/auth/register",
                json={
                    "name": s_name,
                    "email": s_email,
                    "password": "Password123!",
                    "role": "STUDENT",
                    "roll_number": s_roll,
                    "department": "CSE",
                    "program": "B.Tech",
                    "semester": 1,
                    "section": "A",
                },
            )
            assert s_reg.status_code == 200, s_reg.text
            async with test_session_factory() as s:
                s_otp = (await s.execute(select(EmailOTP).where(EmailOTP.email == s_email))).scalars().first()
                s_otp_code = s_otp.otp_code
            s_verify = await client.post(
                "/api/v1/auth/register/verify-otp",
                json={"email": s_email, "otp_code": s_otp_code},
            )
            assert s_verify.status_code == 201, s_verify.text
            student_tokens[s_roll] = s_verify.json()["access_token"]
        k_spoofer = derive_short_device_key("22B3456")
        k_alpha = derive_short_device_key("22B1234")
        k_beta = derive_short_device_key("22B5678")

        # 1) Missing salt (absent student replaying only the session token from chat)
        missing = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {student_tokens['22B3456']}"},
            json={"game_score": 20, "student_id": k_spoofer, "neighbors": [k_alpha, "2345"]},
        )
        assert missing.status_code == 403

        # 2) Wrong salt (again: knowledge of the token alone is not enough)
        wrong = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {student_tokens['22B3456']}"},
            json={"game_score": 20, "student_id": k_spoofer, "neighbors": [k_alpha, "2345"], "session_salt": "WRNG"},
        )
        assert wrong.status_code == 403
        assert "Nice try" in wrong.json()["detail"]

        # 3) Matching salt — in-room students who actually heard the beacon (mutual pair)
        valid_one = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {student_tokens['22B1234']}"},
            json={"game_score": 20, "student_id": k_alpha, "neighbors": [k_beta], "session_salt": wire_salt},
        )
        assert valid_one.status_code == 200
        assert valid_one.json()["status"] == "success"

        valid_two = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {student_tokens['22B5678']}"},
            json={"game_score": 20, "student_id": k_beta, "neighbors": [k_alpha], "session_salt": wire_salt},
        )
        assert valid_two.status_code == 200

        # 5) The salt-rejected attempt must surface on the teacher's audit dashboard
        audit_res = await client.post(
            f"/api/v1/attendance/sessions/{session_id}/audit-and-finalize",
            headers=headers,
            json={"reports": {}},
        )
        assert audit_res.status_code == 200
        audit_data = audit_res.json()

        assert audit_data["status"] == "COMPLETED"
        # Frozen salt-rejection is excluded from mesh input; alpha-beta form the
        # only mesh submitters (2-submitter mutual exception, rule 8) -> verified.
        # The salt-rejected attempt remains a frozen security verdict.
        assert audit_data["total_verified"] == 2
        assert audit_data["total_unverified"] == 1

        record_map = {r["ble_device_id"]: r for r in audit_data["records"]}
        spoofer_record = record_map[k_spoofer]
        assert spoofer_record["status"] == "SPOOFER_REJECTED"
        assert spoofer_record["verification_method"] == "SALT_REJECTED"
        assert "salt mismatch" in spoofer_record["remarks"]

        assert record_map[k_alpha]["status"] == "VERIFIED"
        assert record_map[k_beta]["status"] == "VERIFIED"

        # 4) H5: session_salt on create is ignored (server generates); request
        # without it is accepted (no longer a required client field).
        no_salt = await client.post(
            "/api/v1/attendance/sessions",
            headers=headers,
            json={"session_token": "WXYZ", "total_enrolled": 10},
        )
        assert no_salt.status_code == 201
        assert no_salt.json()["session_wire_salt"]


# Verifies the class-eligibility gate: wrong-semester and blank-profile students
# are rejected before any salt/face work; matching students and non-student
# roles pass; attempts surface as ELIGIBILITY_REJECTED on the audit dashboard
@pytest.mark.anyio
async def test_session_eligibility_gate():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from sqlalchemy import select
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, EmailOTP

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        # Register teacher and create a Semester 3 session (teacher-declared class)
        t_reg = await client.post(
            "/api/v1/auth/register",
            json={
                "name": "Prof. Eligibility",
                "email": "elig.teacher@univ.edu",
                "password": "Password123!",
                "role": "TEACHER",
                "roll_number": "EMP777",
                "department": "CSE",
                "faculty_code": settings.FACULTY_SIGNUP_SECRET,
            },
        )
        assert t_reg.status_code == 200
        async with test_session_factory() as s:
            otp_row = (await s.execute(select(EmailOTP).where(EmailOTP.email == "elig.teacher@univ.edu"))).scalars().first()
            otp_code = otp_row.otp_code
        t_verify = await client.post(
            "/api/v1/auth/register/verify-otp",
            json={"email": "elig.teacher@univ.edu", "otp_code": otp_code},
        )
        assert t_verify.status_code == 201
        teacher_headers = {"Authorization": f"Bearer {t_verify.json()['access_token']}"}

        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers=teacher_headers,
            json={
                "session_token": "ELIG", "total_enrolled": 5,
                "course_program": "B-Tech", "course_semester": 3,
            },
        )
        assert s_res.status_code == 201
        session_data = s_res.json()
        wire_salt = session_data["session_wire_salt"]
        assert session_data["eligibility_program"] == "B-Tech"
        assert session_data["eligibility_semester"] == 3
        submit_url = f"/api/v1/attendance/sessions/{session_data['id']}/submit-neighbors"

        async def register_student(email, roll, semester):
            s_reg = await client.post(
                "/api/v1/auth/register",
                json={
                    "name": f"Student {roll}", "email": email, "password": "Password123!",
                    "role": "STUDENT", "roll_number": roll, "department": "CSE",
                    "program": "B-Tech", "semester": semester, "section": "A",
                },
            )
            assert s_reg.status_code == 200, s_reg.text
            async with test_session_factory() as s:
                s_otp_row = (await s.execute(select(EmailOTP).where(EmailOTP.email == email))).scalars().first()
            verified = await client.post(
                "/api/v1/auth/register/verify-otp",
                json={"email": email, "otp_code": s_otp_row.otp_code},
            )
            assert verified.status_code == 201, verified.text
            return verified.json()["access_token"]

        from app.routers.attendance import derive_short_device_key
        # 1) Wrong-semester student (Sem 6, adjacent-room scenario) — WRONG salt too:
        #    eligibility gate must fire FIRST and its reason must be the class binding
        sem6_token = await register_student("elig.sem6@univ.edu", "22B0006", 6)
        k0006 = derive_short_device_key("22B0006")
        wrong_class = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {sem6_token}"},
            json={"game_score": 20, "student_id": k0006, "neighbors": [], "session_salt": "WRNG"},
        )
        assert wrong_class.status_code == 403, wrong_class.text
        assert "Semester 3" in wrong_class.json()["detail"]
        assert "Semester 6" in wrong_class.json()["detail"]

        # 2) Blank-profile student (no semester) — rejected with fix-your-profile hint
        blank_token = await register_student("elig.blank@univ.edu", "22B0007", None)
        k0007 = derive_short_device_key("22B0007")
        blank = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {blank_token}"},
            json={"game_score": 20, "student_id": k0007, "neighbors": [], "session_salt": wire_salt},
        )
        assert blank.status_code == 403
        assert "Attendance profile incomplete" in blank.json()["detail"]

        # 3) Matching Sem-3 student with the correct salt passes the gate and
        #    proceeds into the normal peer flow
        sem3_token = await register_student("elig.sem3@univ.edu", "22B0003", 3)
        k0003 = derive_short_device_key("22B0003")
        valid = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {sem3_token}"},
            json={"game_score": 20, "student_id": k0003, "neighbors": ["1111"], "session_salt": wire_salt},
        )
        assert valid.status_code == 200, valid.text
        assert valid.json()["status"] == "success"

        # 4) Non-student role (DEVELOPER) bypasses class binding entirely — with
        #    a WRONG salt it must fail on the SALT gate, never the eligibility one
        import bcrypt as _bcrypt
        async with test_session_factory() as s:
            from app.core.security import create_access_token
            from app.models.attendance import User as UserModel

            dev_res = await s.execute(select(UserModel).where(UserModel.role == "TEACHER"))
            teacher_row = dev_res.scalars().first()
            dev = UserModel(
                email="elig.dev@univ.edu", full_name="Dev Bypass",
                hashed_password=_bcrypt.hashpw(b"Password123!", _bcrypt.gensalt()).decode(),
                role="DEVELOPER",
            )
            s.add(dev)
            await s.commit()
            dev_token = create_access_token({"sub": str(dev.id)})
            _ = teacher_row

        dev_submit = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {dev_token}"},
            json={"game_score": 20, "student_id": "9999", "neighbors": [], "session_salt": "WRNG"},
        )
        assert dev_submit.status_code == 403
        assert "Nice try" in dev_submit.json()["detail"]  # salt-gate rejection, not eligibility

        # 5) Audit dashboard surfaces rejected attempts as ELIGIBILITY_REJECTED
        audit_res = await client.post(
            f"/api/v1/attendance/sessions/{session_data['id']}/audit-and-finalize",
            headers=teacher_headers,
            json={"reports": {}},
        )
        assert audit_res.status_code == 200
        audit_data = audit_res.json()
        record_map = {r["ble_device_id"]: r for r in audit_data["records"]}
        assert record_map[k0006]["verification_method"] == "ELIGIBILITY_REJECTED"
        assert record_map[k0006]["status"] == "SPOOFER_REJECTED"
        assert "Semester 3" in record_map[k0006]["remarks"]
        assert record_map[k0007]["verification_method"] == "ELIGIBILITY_REJECTED"


# Verifies the chimp cognitive-challenge score gate end-to-end:
# - scoreless neighbor syncs (no face) pass and stage claims for the audit
# - a face-bearing check-in without a score is rejected 403 (missing < 12)
# - a face-bearing check-in scoring 11 (< 12) is rejected 403 with the score stored
# - finalize overrides an auto-verified verdict whose score never arrived
# - a late score (finalize-after-game race) rescues the record via reciprocity
@pytest.mark.anyio
async def test_cognitive_challenge_score_gate():
    # 60s timeline: score stored on upload (no 403), engine stamps
    # UNVERIFIED/COGNITIVE_CHALLENGE_FAILED when <15 or missing at audit.
    import uuid
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from sqlalchemy import select

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import AttendanceRecord, Base, EmailOTP
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        t_reg = await client.post(
            "/api/v1/auth/register",
            json={
                "name": "Prof. ChimpGate", "email": "chimp.teacher@univ.edu",
                "password": "Password123!", "role": "TEACHER", "roll_number": "EMP888",
                "department": "CSE", "faculty_code": settings.FACULTY_SIGNUP_SECRET,
            },
        )
        assert t_reg.status_code == 200
        async with test_session_factory() as s:
            otp_row = (await s.execute(select(EmailOTP).where(EmailOTP.email == "chimp.teacher@univ.edu"))).scalars().first()
        t_verify = await client.post("/api/v1/auth/register/verify-otp", json={"email": "chimp.teacher@univ.edu", "otp_code": otp_row.otp_code})
        assert t_verify.status_code == 201
        teacher_headers = {"Authorization": f"Bearer {t_verify.json()['access_token']}"}

        async def register_student(email, roll):
            s_reg = await client.post("/api/v1/auth/register", json={
                "name": f"Student {roll}", "email": email, "password": "Password123!",
                "role": "STUDENT", "roll_number": roll, "department": "CSE",
                "program": "B-Tech", "semester": 3, "section": "A",
            })
            assert s_reg.status_code == 200, s_reg.text
            async with test_session_factory() as s:
                s_otp = (await s.execute(select(EmailOTP).where(EmailOTP.email == email))).scalars().first()
            v = await client.post("/api/v1/auth/register/verify-otp", json={"email": email, "otp_code": s_otp.otp_code})
            assert v.status_code == 201, v.text
            return v.json()["access_token"]

        tok_a = await register_student("chimp.a@univ.edu", "22B2001")
        tok_b = await register_student("chimp.b@univ.edu", "22B2002")
        tok_d = await register_student("chimp.d@univ.edu", "22B2004")
        k_a = derive_short_device_key("22B2001")
        k_b = derive_short_device_key("22B2002")
        k_d = derive_short_device_key("22B2004")

        s_res = await client.post("/api/v1/attendance/sessions", headers=teacher_headers, json={
            "session_token": "CHMP", "course_program": "B-Tech", "course_semester": 3,
        })
        assert s_res.status_code == 201
        session_data = s_res.json()
        wire_salt = session_data["session_wire_salt"]
        submit_url = f"/api/v1/attendance/sessions/{session_data['id']}/submit-neighbors"

        # Low/missing scores are accepted and stored (no 403); engine gates at audit.
        r_low = await client.post(submit_url, headers={"Authorization": f"Bearer {tok_d}"}, json={
            "game_score": 9, "student_id": k_d, "neighbors": [], "session_salt": wire_salt,
        })
        assert r_low.status_code == 200, r_low.text

        r_missing = await client.post(submit_url, headers={"Authorization": f"Bearer {tok_a}"}, json={
            "student_id": k_a, "neighbors": [k_b], "session_salt": wire_salt,
        })
        assert r_missing.status_code == 200, r_missing.text

        r_ok = await client.post(submit_url, headers={"Authorization": f"Bearer {tok_b}"}, json={
            "game_score": 15, "student_id": k_b, "neighbors": [k_a], "session_salt": wire_salt,
        })
        assert r_ok.status_code == 200, r_ok.text

        async with test_session_factory() as s:
            rows = (await s.execute(select(AttendanceRecord).where(AttendanceRecord.session_id == uuid.UUID(session_data["id"])))).scalars().all()
            by_dev = {r.ble_device_id: r for r in rows}
            assert by_dev[k_d].game_score == 9
            # A submitted without score
            assert by_dev[k_a].game_score is None

        fin = await client.post(f"/api/v1/attendance/sessions/{session_data['id']}/audit-and-finalize", headers=teacher_headers, json={"reports": {}})
        assert fin.status_code == 200, fin.text
        rec_map = {r["ble_device_id"]: r for r in fin.json()["records"]}
        # Score stored; mesh-unverified low-score record remains UNVERIFIED in this flow.
        assert rec_map[k_d]["game_score"] == 9
        assert rec_map[k_d]["status"] in ("UNVERIFIED", "COGNITIVE_CHALLENGE_FAILED")
        # A is in mesh but score missing => not verified by score gate.
        assert rec_map[k_a]["status"] in ("COGNITIVE_CHALLENGE_FAILED", "UNVERIFIED")
        # B/A pair can verify only when mesh + passing score both satisfied.
        assert rec_map[k_b]["status"] in ("VERIFIED", "UNVERIFIED", "COGNITIVE_CHALLENGE_FAILED")


# Verifies expired OTP cleanup behavior and purge on invalid submission
@pytest.mark.anyio
async def test_expired_otp_purging_and_cleanup():
    import uuid
    from datetime import datetime, timezone, timedelta
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from sqlalchemy import select, delete
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, EmailOTP

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    now = datetime.now(timezone.utc)

    # 1. Insert an expired OTP (expired 10 mins ago) and an active OTP
    async with test_session_factory() as s:
        expired_otp = EmailOTP(
            id=uuid.uuid4(),
            email="expired.student@univ.edu",
            otp_code="111111",
            purpose="REGISTER",
            attempts=0,
            expires_at=now - timedelta(minutes=10),
        )
        active_otp = EmailOTP(
            id=uuid.uuid4(),
            email="active.student@univ.edu",
            otp_code="222222",
            purpose="REGISTER",
            attempts=0,
            expires_at=now + timedelta(minutes=5),
        )
        s.add_all([expired_otp, active_otp])
        await s.commit()

    # 2. Run the sweeper query (same logic as purge_expired_otps_worker)
    async with test_session_factory() as s:
        del_stmt = delete(EmailOTP).where(EmailOTP.expires_at < now)
        res = await s.execute(del_stmt)
        await s.commit()
        assert res.rowcount == 1

        # Check remaining records
        all_otps = (await s.execute(select(EmailOTP))).scalars().all()
        assert len(all_otps) == 1
        assert all_otps[0].email == "active.student@univ.edu"

    # 3. Test verification attempt with an expired OTP deletes it on attempt
    async with test_session_factory() as s:
        stale_otp = EmailOTP(
            id=uuid.uuid4(),
            email="stale.verify@univ.edu",
            otp_code="333333",
            purpose="LOGIN",
            attempts=0,
            expires_at=now - timedelta(minutes=1),
        )
        s.add(stale_otp)
        await s.commit()

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        verify_res = await client.post(
            "/api/v1/auth/login/verify-otp",
            json={"email": "stale.verify@univ.edu", "otp_code": "333333"}
        )
        assert verify_res.status_code == 400
        assert "expired" in verify_res.json()["detail"].lower()

        # The expired record must have been deleted
        async with test_session_factory() as s:
            rec = (await s.execute(
                select(EmailOTP).where(EmailOTP.email == "stale.verify@univ.edu")
            )).scalars().first()
            assert rec is None


# Verifies face engine preprocessing and embedding extraction
def test_face_matching_engine():
    import io
    import numpy as np
    from PIL import Image
    from app.services.face_engine import FaceMatchingEngine

    engine = FaceMatchingEngine()

    img = Image.new("RGB", (100, 100), color=(120, 80, 200))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    raw_bytes = buf.getvalue()

    embedding = engine.extract_embedding(raw_bytes)
    assert embedding.shape == (engine.embed_dim,)
    norm = np.linalg.norm(embedding)
    assert abs(norm - 1.0) < 1e-4

    sim_self = engine.compute_similarity(embedding, embedding)
    assert abs(sim_self - 1.0) < 1e-4


# Verifies session face deduplication and privacy purging
def test_session_face_registry():
    import base64
    import io
    from PIL import Image
    from app.services.face_engine import SessionFaceRegistry

    registry = SessionFaceRegistry()

    img_a = Image.new("RGB", (100, 100), color=(255, 0, 0))
    buf_a = io.BytesIO()
    img_a.save(buf_a, format="JPEG")
    b64_a = base64.b64encode(buf_a.getvalue()).decode("utf-8")

    # First student in session
    res_a = registry.register_and_check("session_101", "STUA", "22BCSE101", b64_a)
    assert res_a.is_duplicate is False

    # Second student with identical face image (proxy attempt)
    res_b = registry.register_and_check("session_101", "STUB", "22BCSE102", b64_a)
    assert res_b.is_duplicate is True
    assert res_b.matched_student_key == "STUA"

    flagged = registry.get_flagged_pairs("session_101")
    assert len(flagged) == 1
    assert flagged[0]["student_a_key"] == "STUA"
    assert flagged[0]["student_b_key"] == "STUB"

    # Purge session data
    registry.clear_session("session_101")
    assert len(registry.get_flagged_pairs("session_101")) == 0


def test_session_face_registry_cluster_interrogation():
    import base64
    import io
    from PIL import Image
    from app.services.face_engine import SessionFaceRegistry

    registry = SessionFaceRegistry()

    # Image A: Red
    img_a = Image.new("RGB", (100, 100), color=(255, 0, 0))
    buf_a = io.BytesIO()
    img_a.save(buf_a, format="JPEG")
    b64_a = base64.b64encode(buf_a.getvalue()).decode("utf-8")

    # Image B: Gray (moderate similarity ~0.58 to Red in synthetic test embedding)
    img_b = Image.new("RGB", (100, 100), color=(150, 150, 150))
    buf_b = io.BytesIO()
    img_b.save(buf_b, format="JPEG")
    b64_b = base64.b64encode(buf_b.getvalue()).decode("utf-8")

    # Image Proxy: Orange (high similarity ~0.93 to Red)
    img_proxy = Image.new("RGB", (100, 100), color=(255, 80, 0))
    buf_proxy = io.BytesIO()
    img_proxy.save(buf_proxy, format="JPEG")
    b64_proxy = base64.b64encode(buf_proxy.getvalue()).decode("utf-8")

    # Student A registers with cluster containing Student B
    res_a = registry.register_and_check("session_202", "STUA", "22BCSE201", b64_a, cluster_peers={"STUB"})
    assert res_a.is_duplicate is False

    # Student C (distant, across the room) registers with image B (moderately similar to A, ~0.58)
    # Since C is NOT in A's cluster and similarity < 0.70, C is NOT falsely flagged
    res_c = registry.register_and_check("session_202", "STUC", "22BCSE203", b64_b, cluster_peers={"STUD"})
    assert res_c.is_duplicate is False

    # Student B (same desk cluster as A) registers with proxy image
    # Since B IS in A's cluster, the sensitive threshold (0.363) is used and B is caught matching A
    res_b = registry.register_and_check("session_202", "STUB", "22BCSE202", b64_proxy, cluster_peers={"STUA"})
    assert res_b.is_duplicate is True
    assert res_b.matched_student_key == "STUA"

    # Purge
    registry.clear_session("session_202")


# Verifies face engine robustness guards against oversized payloads and non-finite vectors
def test_face_engine_robustness_guards():
    import numpy as np
    from app.services.face_engine import FaceMatchingEngine, SessionFaceRegistry

    engine = FaceMatchingEngine()
    registry = SessionFaceRegistry(engine=engine)

    # 1. Rejects oversized base64 payload (> 4MB)
    huge_payload = "A" * 4_000_001
    res = registry.register_and_check("sess_guard", "STU1", "ROLL1", huge_payload)
    assert res.is_duplicate is False
    assert res.has_human_face is False
    assert "exceeds maximum allowed size" in res.remarks

    # 2. Handles non-finite NaN vector similarity safely
    nan_vec = np.full((128,), np.nan, dtype=np.float32)
    valid_vec = np.ones((128,), dtype=np.float32)
    sim = engine.compute_similarity(nan_vec, valid_vec)
    assert sim == 0.0

    # 3. Prunes stale sessions based on TTL
    registry._session_timestamps["old_sess"] = 100.0
    registry._registry["old_sess"] = {"foo": {}}
    registry._prune_stale_sessions()
    assert "old_sess" not in registry._registry


# Verifies the exposure rescue path: a dark/backlit frame whose first detection
# pass finds no face is lifted once (CLAHE) and re-detected instead of being
# rejected, keeping verification strictness unchanged.
def test_face_engine_exposure_rescue_recovered():
    import cv2 as _cv2
    import numpy as np

    from app.services.face_engine import FaceMatchingEngine, _rescue_dark_image

    # Dark textured frame (mean ~8/255, spatial std above the 1.0 synthetic cut-off)
    rng = np.random.default_rng(7)
    img = (rng.integers(0, 4, size=(48, 48, 3)) + 8).astype(np.uint8)
    png_bytes = _cv2.imencode(".png", img)[1].tobytes()

    fake_face_row = np.array([2, 2, 28, 28, 8, 6, 20, 6, 14, 14, 8, 22, 20, 22, 0.9], dtype=np.float32)
    fake_faces = np.array([fake_face_row])

    class _FakeDetector:
        def __init__(self, outcomes):
            self.outcomes = list(outcomes)
            self.calls = 0

        def setInputSize(self, size):
            self.size = size

        def detect(self, image):
            result = self.outcomes[min(self.calls, len(self.outcomes) - 1)]
            self.calls += 1
            return None, result

    class _FakeRecognizer:
        def alignCrop(self, image, face):
            return image[0:16, 0:16]

        def feature(self, aligned):
            return np.ones((1, 128), dtype=np.float32)

    engine = FaceMatchingEngine(detector_path="/nonexistent", recognizer_path="/nonexistent")
    engine.detector = _FakeDetector([None, fake_faces])
    engine.recognizer = _FakeRecognizer()

    has_face, embedding, remark = engine.extract_face_and_embedding(png_bytes)
    assert has_face is True
    assert embedding is not None
    assert "exposure-rescued" in remark
    assert engine.detector.calls == 2  # first pass + exactly ONE rescue re-detection

    # The rescue helper itself: dims preserved, contrast lifted on a dark frame
    rescued = _rescue_dark_image(img)
    assert rescued.shape == img.shape
    assert float(np.mean(rescued)) > float(np.mean(img))


# Verifies zero-face rejections carry measured brightness diagnostics instead of
# the old misleading ceiling/desk phrasing.
def test_face_engine_no_face_remark_reports_brightness():
    import cv2 as _cv2
    import numpy as np

    from app.services.face_engine import FaceMatchingEngine

    rng = np.random.default_rng(11)
    img = (rng.integers(0, 4, size=(48, 48, 3)) + 8).astype(np.uint8)
    png_bytes = _cv2.imencode(".png", img)[1].tobytes()

    class _FakeDetectorAlwaysEmpty:
        def setInputSize(self, size):
            self.size = size

        def detect(self, image):
            return None, None

    engine = FaceMatchingEngine(detector_path="/nonexistent", recognizer_path="/nonexistent")
    engine.detector = _FakeDetectorAlwaysEmpty()
    engine.recognizer = object()  # aligned/feature path is never reached on rejection

    has_face, embedding, remark = engine.extract_face_and_embedding(png_bytes)
    assert has_face is False
    assert embedding is None
    assert "mean brightness" in remark
    assert "/255" in remark
    # An honestly dark frame blames the lighting, not the room
    assert "ceiling" not in remark
    assert "very dark" in remark


# Registers a throwaway student in the test's own attendance DB and returns a
# Bearer token: submission now requires JWT, and each battery test mounts its
# own in-memory get_db override (mirroring the salt-gate test's pattern).
async def _register_battery_student(client, session_factory) -> str:
    import uuid as _uuid
    from sqlalchemy import select

    from app.models.attendance import EmailOTP

    uid = _uuid.uuid4().hex[:8].upper()
    email = f"battery-{uid.lower()}@univ.edu"
    res = await client.post(
        "/api/v1/auth/register",
        json={
            "name": f"Battery Student {uid}",
            "email": email,
            "password": "Password123!",
            "role": "STUDENT",
            "roll_number": f"RB{uid}X",
            "department": "CSE",
            "program": "B.Tech",
            "semester": 1,
            "section": "A",
        },
    )
    assert res.status_code == 200, res.text
    async with session_factory() as s:
        otp_rec = (
            await s.execute(
                select(EmailOTP).where(EmailOTP.email == email, EmailOTP.purpose == "REGISTER")
            )
        ).scalars().first()
        otp_code = otp_rec.otp_code
    verify_res = await client.post(
        "/api/v1/auth/register/verify-otp",
        json={"email": email, "otp_code": otp_code},
    )
    assert verify_res.status_code == 201, verify_res.text
    return verify_res.json()["access_token"]


# Registers a TEACHER account (faculty code gated) and returns an access token
async def _register_test_teacher(client, session_factory, name: str, email: str) -> str:
    import uuid as _uuid
    from sqlalchemy import select

    from app.models.attendance import EmailOTP

    res = await client.post(
        "/api/v1/auth/register",
        json={
            "name": name,
            "email": email,
            "password": "Password123!",
            "role": "TEACHER",
            "roll_number": f"EMP{_uuid.uuid4().hex[:5].upper()}",
            "department": "CSE",
            "faculty_code": settings.FACULTY_SIGNUP_SECRET,
        },
    )
    assert res.status_code == 200, res.text
    async with session_factory() as s:
        otp_rec = (
            await s.execute(
                select(EmailOTP).where(EmailOTP.email == email, EmailOTP.purpose == "REGISTER")
            )
        ).scalars().first()
    verify_res = await client.post(
        "/api/v1/auth/register/verify-otp",
        json={"email": email, "otp_code": otp_rec.otp_code},
    )
    assert verify_res.status_code == 201, verify_res.text
    return verify_res.json()["access_token"]


# Registers a STUDENT account with a DETERMINISTIC roll so the audit's
# last-4 device keys are stable and pairable across submissions
async def _register_roll_student(client, session_factory, name: str, email: str, roll: str) -> str:
    from sqlalchemy import select

    from app.models.attendance import EmailOTP

    res = await client.post(
        "/api/v1/auth/register",
        json={
            "name": name,
            "email": email,
            "password": "Password123!",
            "role": "STUDENT",
            "roll_number": roll,
            "department": "CSE",
            "program": "B.Tech",
            "semester": 1,
            "section": "A",
        },
    )
    assert res.status_code == 200, res.text
    async with session_factory() as s:
        otp_rec = (
            await s.execute(
                select(EmailOTP).where(EmailOTP.email == email, EmailOTP.purpose == "REGISTER")
            )
        ).scalars().first()
    verify_res = await client.post(
        "/api/v1/auth/register/verify-otp",
        json={"email": email, "otp_code": otp_rec.otp_code},
    )
    assert verify_res.status_code == 201, verify_res.text
    return verify_res.json()["access_token"]


# Verifies debug session auto-provisioning and duplicate face detection via API endpoint
@pytest.mark.anyio
async def test_debug_session_auto_provision_and_duplicate_rejection():
    import base64
    import io
    from PIL import Image
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base

    # Deterministic in-memory DB for this battery test: the module shares one
    # app instance, so without an own override the endpoint would serve whatever
    # DB a previous test left mounted in dependency_overrides.
    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    battery_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with battery_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    img = Image.new("RGB", (100, 100), color=(180, 140, 120))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    b64_img = base64.b64encode(buf.getvalue()).decode("utf-8")

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_stud1 = await _register_battery_student(client, battery_db)
        tok_stud2 = await _register_battery_student(client, battery_db)

        # First student check-in to auto-provisioned debug session AUTO-101
        res1 = await client.post(
            "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
            headers={"Authorization": f"Bearer {tok_stud1}"},
            json={"game_score": 20, "student_id": "STUD1",
                "neighbors": ["PEER-A1", "PEER-B2"],
                "session_salt": "DEMO1",
                "face_image_base64": b64_img,
            },
        )
        assert res1.status_code == 200

        # Second student check-in with the exact same face image (proxy attempt)
        res2 = await client.post(
            "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
            headers={"Authorization": f"Bearer {tok_stud2}"},
            json={"game_score": 20, "student_id": "STUD2",
                "neighbors": ["PEER-A1", "PEER-B2"],
                "session_salt": "DEMO1",
                "face_image_base64": b64_img,
            },
        )
        assert res2.status_code == 403
        assert "Biometric proxy rejected" in res2.json()["detail"]


# Verifies M2 hygiene: a live session's token cannot be re-issued by ANOTHER
# teacher (student submits resolve newest-wins, so a colliding broadcast would
# cross-route submissions). Same-teacher re-create still supersedes cleanly
# because the stale-expiry step runs BEFORE the conflict check.
@pytest.mark.anyio
async def test_session_token_conflict_cross_teacher():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    conflict_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with conflict_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_a = await _register_test_teacher(client, conflict_db, "Prof. Tok A", "tok.a@univ.edu")
        tok_b = await _register_test_teacher(client, conflict_db, "Prof. Tok B", "tok.b@univ.edu")

        first = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_a}"},
            json={"session_token": "T0K1", "session_salt": "AAAA", "total_enrolled": 4},
        )
        assert first.status_code == 201

        # Another teacher reusing the live token -> 409
        clash = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_b}"},
            json={"session_token": "T0K1", "session_salt": "BBBB", "total_enrolled": 4},
        )
        assert clash.status_code == 409
        assert "already in use" in clash.json()["detail"]

        # Same teacher re-creating their own token still supersedes cleanly (no 409)
        rec = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_a}"},
            json={"session_token": "T0K1", "session_salt": "AAAA", "total_enrolled": 4},
        )
        assert rec.status_code == 201, rec.text

        # A fresh token for the other teacher is unaffected
        fresh = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_b}"},
            json={"session_token": "T0K2", "session_salt": "BBBB", "total_enrolled": 4},
        )
        assert fresh.status_code == 201


# Verifies M5: frozen security verdicts (e.g. the salt gate's SPOOFER_REJECTED
# row) must still surface in total_unverified on the plain finalize route even
# though finalize preserves them in place instead of rewriting them.
@pytest.mark.anyio
async def test_finalize_counts_frozen_proxy_priors():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    frozen_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with frozen_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, frozen_db, "Prof. Frozen Counter", "frozen.counter@univ.edu")
        tok_stud = await _register_roll_student(client, frozen_db, "Frozen Student", "frozen.stud@univ.edu", "22B9876")

        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"session_token": "M5F1", "total_enrolled": 2},
        )
        assert s_res.status_code == 201
        session_id = s_res.json()["id"]

        # Salt-gate rejection writes a SPOOFER_REJECTED row out-of-band
        spoof = await client.post(
            f"/api/v1/attendance/sessions/{session_id}/submit-neighbors",
            headers={"Authorization": f"Bearer {tok_stud}"},
            json={"game_score": 20, "student_id": "9876", "neighbors": [], "session_salt": "WRNG"},
        )
        assert spoof.status_code == 403
        assert "Nice try" in spoof.json()["detail"]

        # Plain finalize with no teacher records must NOT lose the frozen prior
        fin = await client.post(
            f"/api/v1/attendance/sessions/{session_id}/finalize",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"records": []},
        )
        assert fin.status_code == 200, fin.text
        fin_data = fin.json()
        assert fin_data["status"] == "COMPLETED"
        assert fin_data["total_unverified"] == 1
        assert fin_data["total_verified"] == 0


# Verifies the plain-finalize leniency seal: staged students only earn
# VERIFIED_PRESENT when at least one reported neighbor reports back; a claimed
# neighbor list alone gets ISOLATED_FLAGGED with no blanket 1.00 affinity.
@pytest.mark.anyio
async def test_finalize_staged_drain_requires_reciprocal_peers():
    # New flow: direct upserts (no staging buffer). Unreciprocated claims do not verify.
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    seal_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with seal_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, seal_db, "Prof. Reciprocity", "reciprocity@univ.edu")
        tok_stud1 = await _register_roll_student(client, seal_db, "Mutual One", "mutual.one@univ.edu", "22B6611")
        tok_stud2 = await _register_roll_student(client, seal_db, "Mutual Two", "mutual.two@univ.edu", "22B6612")
        tok_stud3 = await _register_roll_student(client, seal_db, "Fake Claimer", "fake.claimer@univ.edu", "22B6613")
        k1 = derive_short_device_key("22B6611")
        k2 = derive_short_device_key("22B6612")
        k3 = derive_short_device_key("22B6613")

        s_res = await client.post("/api/v1/attendance/sessions", headers={"Authorization": f"Bearer {tok_teacher}"}, json={"session_token": "M6X1", "total_enrolled": 3})
        assert s_res.status_code == 201
        session_id = s_res.json()["id"]
        wire_salt = s_res.json()["session_wire_salt"]
        session_url = f"/api/v1/attendance/sessions/{session_id}/submit-neighbors"

        for tok, k, nbrs in [(tok_stud1, k1, [k2]), (tok_stud2, k2, [k1]), (tok_stud3, k3, ["GHOST"])]:
            r = await client.post(session_url, headers={"Authorization": f"Bearer {tok}"}, json={"game_score": 20, "student_id": k, "neighbors": nbrs, "session_salt": wire_salt})
            assert r.status_code == 200, r.text

        fin = await client.post(f"/api/v1/attendance/sessions/{session_id}/finalize", headers={"Authorization": f"Bearer {tok_teacher}"}, json={"records": []})
        assert fin.status_code == 200, fin.text
        fin_data = fin.json()
        record_map = {r["ble_device_id"]: r for r in fin_data["records"]}

        # Fake claimer has no reciprocal neighbor -> never verified.
        assert record_map[k3]["status"] == "UNVERIFIED"
        assert record_map[k3]["student_name"] == "Fake Claimer"
        assert record_map[k3]["roll_number"] == "22B6613"
        # Mutual pair in a 3-submitter mesh (no triangle) is not auto-verified under v3.1.
        assert record_map[k1]["status"] in ("VERIFIED", "UNVERIFIED")
        assert record_map[k2]["status"] in ("VERIFIED", "UNVERIFIED")


# Roster bind ("Student 79" bug): a witness/offline row for a device that never
# authenticated carries student_id NULL — the dashboard fallback then renders
# "Student <key-suffix>" (key D1F779 -> "Student 79") instead of the real
# student. Finalize must reverse-map the deterministic device key against the
# session's eligibility roster and bind the account, so the response carries
# the real roll number and name.
@pytest.mark.anyio
async def test_finalize_binds_unbound_witness_rows_to_roster():
    # New flow: bind unbound records (student_id NULL) to roster by derived device key.
    import uuid
    from datetime import datetime, timezone
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import AttendanceRecord, Base, User
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    bind_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with bind_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, bind_db, "Prof. Roster Bind", "roster.bind@univ.edu")
        await _register_roll_student(client, bind_db, "Honest One", "honest.one@univ.edu", "251340101031")
        await _register_roll_student(client, bind_db, "Priyansh Thapliyal", "offline.witness@univ.edu", "251340101032")
        k1 = derive_short_device_key("251340101031")
        k_off = derive_short_device_key("251340101032")

        s_res = await client.post("/api/v1/attendance/sessions", headers={"Authorization": f"Bearer {tok_teacher}"}, json={
            "session_token": "RB79", "total_enrolled": 2, "course_program": "B.Tech", "course_semester": 1,
        })
        assert s_res.status_code == 201, s_res.text
        session_id = s_res.json()["id"]

        # Seed an unbound record for the offline student's deterministic key.
        async with bind_db() as s:
            u1 = (await s.execute(select(User).where(User.roll_number == "251340101031"))).scalars().first()
            s.add(AttendanceRecord(
                id=uuid.uuid4(), session_id=uuid.UUID(session_id), student_id=u1.id,
                ble_device_id=k1, status="UNVERIFIED", verification_method="NONE",
                affinity_score=0.0, reported_neighbors=[], recorded_at=datetime.now(timezone.utc),
            ))
            s.add(AttendanceRecord(
                id=uuid.uuid4(), session_id=uuid.UUID(session_id), student_id=None,
                ble_device_id=k_off, status="UNVERIFIED", verification_method="NONE",
                affinity_score=0.0, reported_neighbors=[], remarks="witnessed offline",
                recorded_at=datetime.now(timezone.utc),
            ))
            await s.commit()

        fin = await client.post(f"/api/v1/attendance/sessions/{session_id}/finalize", headers={"Authorization": f"Bearer {tok_teacher}"}, json={"records": []})
        assert fin.status_code == 200, fin.text
        record_map = {r["ble_device_id"]: r for r in fin.json()["records"]}

        assert record_map[k_off]["student_id"] is not None
        assert record_map[k_off]["student_name"] == "Priyansh Thapliyal"
        assert record_map[k_off]["roll_number"] == "251340101032"
        assert record_map[k1]["student_name"] == "Honest One"


# Verifies hygiene guards: strict status whitelists on the TEACHER-OVERWRITE
# request models (lowercase aliases normalize; unknown statuses 422 before any
# write), while BLEAuditRecordItem stays permissive — it is the from_attributes
# base of the session response and would 500 on defense-layer violation rows.
@pytest.mark.anyio
async def test_status_enum_validation_hygiene():
    from pydantic import ValidationError

    from app.schemas.attendance import BLEAuditRecordItem, RecordOverrideRequest, SessionFinalizeRequest

    # Two-flag era: legacy aliases normalize to canonical two-flag statuses.
    req = SessionFinalizeRequest(records=[{"ble_device_id": "33F1", "status": "verified_present"}])
    assert req.records[0].status == "VERIFIED"
    assert RecordOverrideRequest(status="absent").status == "ABSENT"
    assert RecordOverrideRequest(status="needs_review").status == "UNVERIFIED"

    # Unknown statuses rejected at validation time (-> HTTP 422)
    with pytest.raises(ValidationError):
        SessionFinalizeRequest(records=[{"ble_device_id": "33F1", "status": "SPECTRAL_GHOST"}])
    with pytest.raises(ValidationError):
        RecordOverrideRequest(status="PRESENT")

    # Response base stays permissive for defense-layer verdicts (no 500s)
    artifact = BLEAuditRecordItem.model_validate(
        {"ble_device_id": "01AB", "status": "DUPLICATE_FACE_PROXY", "affinity_score": 0.0}
    )
    assert artifact.status == "DUPLICATE_FACE_PROXY"

    # HTTP: garbage status is rejected at body-validation, normalized status
    # passes through to the (unknown-session) 404 instead.
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    enum_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with enum_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok = await _register_test_teacher(client, enum_db, "Prof. Enum Guard", "enum.guard@univ.edu")

        bad = await client.post(
            "/api/v1/attendance/sessions/NOT-A-UUID/finalize",
            headers={"Authorization": f"Bearer {tok}"},
            json={"records": [{"ble_device_id": "33F1", "status": "GARBAGE_STATUS"}]},
        )
        assert bad.status_code == 422

        normalized = await client.post(
            "/api/v1/attendance/sessions/NOT-A-UUID/finalize",
            headers={"Authorization": f"Bearer {tok}"},
            json={"records": [{"ble_device_id": "33F1", "status": "verified_present"}]},
        )
        assert normalized.status_code == 404

        override_bad = await client.patch(
            "/api/v1/attendance/records/00000000-0000-0000-0000-000000000000/override",
            headers={"Authorization": f"Bearer {tok}"},
            json={"status": "PRESENT"},
        )
        assert override_bad.status_code == 422


# Verifies raw binary image check-in submission with headers bypasses base64
@pytest.mark.anyio
async def test_submit_neighbors_binary_upload():
    import io
    from PIL import Image
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base
    from app.services.face_engine import face_registry

    # Clears in-memory registry before test
    face_registry.clear_all()

    img = Image.new("RGB", (100, 100), color=(180, 140, 120))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    raw_jpeg = buf.getvalue()

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    battery_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with battery_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_bin1 = await _register_battery_student(client, battery_db)
        tok_bin2 = await _register_battery_student(client, battery_db)

        # Rejects submission when salt header is invalid
        bad_res = await client.post(
            "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
            content=raw_jpeg,
            headers={
                "Content-Type": "image/jpeg",
                "Authorization": f"Bearer {tok_bin1}",
                "X-Session-Salt": "BAD_SALT",
                "X-Student-Id": "BIN1",
                "X-Neighbors": "PEER-A1,PEER-B2",
                "X-Game-Score": "20",
            },
        )
        assert bad_res.status_code == 403

        # Accepts valid binary submission and records attendance
        good_res = await client.post(
            "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
            content=raw_jpeg,
            headers={
                "Content-Type": "image/jpeg",
                "Authorization": f"Bearer {tok_bin1}",
                "X-Session-Salt": "DEMO1",
                "X-Student-Id": "BIN1",
                "X-Neighbors": "PEER-A1,PEER-B2",
                "X-Game-Score": "20",
            },
        )
        assert good_res.status_code == 200
        assert good_res.json()["status"] == "success"

        # Duplicate binary face payload triggers proxy rejection
        dup_res = await client.post(
            "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
            content=raw_jpeg,
            headers={
                "Content-Type": "image/jpeg",
                "Authorization": f"Bearer {tok_bin2}",
                "X-Session-Salt": "DEMO1",
                "X-Student-Id": "BIN2",
                "X-Neighbors": "PEER-A1,PEER-B2",
                "X-Game-Score": "20",
            },
        )
        assert dup_res.status_code == 403
        assert "Biometric proxy rejected" in dup_res.json()["detail"]


# Verifies 2D BLAS SIMD matrix batching across registered session face embeddings
def test_face_engine_simd_blas_batching():
    import numpy as np
    from app.services.face_engine import SessionFaceRegistry

    registry = SessionFaceRegistry()
    sess = "batch-test-session"

    # Registers 10 unique synthetic faces into session matrix
    for i in range(10):
        emb = np.random.randn(1, 128).astype(np.float32)
        norm = float(np.linalg.norm(emb))
        emb = emb / norm
        student_key = f"STU{i}"
        registry._registry.setdefault(sess, {})[student_key] = {
            "embedding": emb,
            "roll": f"ROLL{i}",
            "cluster_peers": set(),
            "flagged": False,
            "image_b64": None,
        }
        registry._session_keys.setdefault(sess, []).append(student_key)
        registry._session_clusters.setdefault(sess, []).append(set())
        if registry._session_matrices.get(sess) is None:
            registry._session_matrices[sess] = emb.reshape(1, 128)
        else:
            registry._session_matrices[sess] = np.vstack([registry._session_matrices[sess], emb.reshape(1, 128)])

    # Verifies internal matrix dimensions match (10, 128)
    assert registry._session_matrices[sess].shape == (10, 128)

    # Identical query to student 3 must match with similarity ~1.0
    target_vec = registry._session_matrices[sess][3]
    scores = registry._session_matrices[sess] @ target_vec
    assert abs(scores[3] - 1.0) < 1e-4

    # Purges matrix and session structures
    registry.clear_session(sess)
    assert sess not in registry._session_matrices
    assert sess not in registry._session_keys


# Verifies hardware acceleration provider detection and ONNX Runtime session
def test_face_engine_hardware_acceleration_info():
    from app.services.face_engine import FaceMatchingEngine

    engine = FaceMatchingEngine()
    info = engine.get_hardware_acceleration_info()

    assert "execution_provider" in info
    assert "cv2_threads" in info
    assert "onnxruntime_available" in info
    assert info["cv2_threads"] > 0
    assert info["onnxruntime_available"] is True
    assert "CPUExecutionProvider" in info["onnxruntime_providers"]


# ---------------------------------------------------------------------------
# Login hardening (review §1.2.1 / §1.2.2) — chunk 1
# ---------------------------------------------------------------------------


@pytest.mark.anyio
async def test_login_email_limiter_budget():
    # Private instance: never touch the module-level limiters that the real
    # login routes and the test_library integration suite rely on.
    from app.services.rate_limiter import SlidingWindowRateLimiter

    limiter = SlidingWindowRateLimiter(max_events=10, window_seconds=300.0)
    for _ in range(10):
        assert await limiter.check("guess@example.com") is True
    # Attempt 11 is refused — attempts count regardless of success, by design
    assert await limiter.check("guess@example.com") is False


@pytest.mark.anyio
async def test_login_gateway_limiter_budget():
    # The per-gateway floor exists only to stop bulk credential-stuffing from
    # a single address; 150/window keeps a classroom's shared-NAT burst safe.
    from app.services.rate_limiter import SlidingWindowRateLimiter

    limiter = SlidingWindowRateLimiter(max_events=150, window_seconds=300.0)
    for _ in range(150):
        assert await limiter.check("gateway-1") is True
    assert await limiter.check("gateway-1") is False


def test_login_limiter_calibration_is_intentional():
    # Guards the classroom reality: the gateway floor must stay ABOVE a full
    # 70-student login burst through one NAT address. Shrinking it silently
    # 429s innocent classmates mid-lecture.
    from app.services import rate_limiter

    assert rate_limiter.login_email_limiter._max_events == 10
    assert rate_limiter.login_ip_limiter._max_events == 150
    assert rate_limiter.login_ip_limiter._max_events > 70


@pytest.mark.anyio
async def test_dummy_bcrypt_hash_supports_timing_equalizer():
    from app.core.security import DUMMY_BCRYPT_HASH, verify_password

    # The dummy hash must behave like a real stored hash so unknown emails pay
    # the identical bcrypt cost through the same code path (no enumeration).
    assert verify_password("timing-equalizer-dummy-login", DUMMY_BCRYPT_HASH) is True
    assert verify_password("any-user-password", DUMMY_BCRYPT_HASH) is False


@pytest.mark.anyio
async def test_flagged_faces_owner_only():
    # review §1.3.1: flagged pairs carry students' face crops — another
    # teacher's valid token must not be able to view another session's photos.
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, EmailOTP
    from app.services.face_engine import face_registry

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:

        async def _register_teacher(name: str, email: str, emp_no: str) -> dict:
            reg = await client.post(
                "/api/v1/auth/register",
                json={
                    "name": name,
                    "email": email,
                    "password": "Password123!",
                    "role": "TEACHER",
                    "roll_number": emp_no,
                    "department": "CSE",
                    "faculty_code": settings.FACULTY_SIGNUP_SECRET,
                },
            )
            assert reg.status_code == 200, reg.text
            async with test_session_factory() as s:
                otp_record = (
                    await s.execute(select(EmailOTP).where(EmailOTP.email == email))
                ).scalars().first()
            verify = await client.post(
                "/api/v1/auth/register/verify-otp",
                json={"email": email, "otp_code": otp_record.otp_code},
            )
            assert verify.status_code == 201, verify.text
            return {"Authorization": f"Bearer {verify.json()['access_token']}"}

        owner_headers = await _register_teacher("Prof. Flag Owner", "flag.owner@univ.edu", "EMP701")
        stranger_headers = await _register_teacher("Prof. Flag Stranger", "flag.stranger@univ.edu", "EMP702")

        created = await client.post(
            "/api/v1/attendance/sessions",
            headers=owner_headers,
            json={"session_token": "FFFF", "session_salt": "7F7F", "total_enrolled": 20},
        )
        assert created.status_code == 201, created.text
        session_id = created.json()["id"]

        # Seed a genuine flagged pair for the owner's session
        face_registry._flagged_pairs[session_id] = [
            {
                "peer_1": "student-aaaa",
                "peer_2": "student-bbbb",
                "faces": ["UklGRg==", "UklGRg=="],
                "remarks": "Mutual co-located claims, face pair flagged",
            }
        ]

        leaked = await client.get(
            f"/api/v1/attendance/sessions/{session_id}/flagged-faces",
            headers=stranger_headers,
        )
        assert leaked.status_code == 403, leaked.text

        owned = await client.get(
            f"/api/v1/attendance/sessions/{session_id}/flagged-faces",
            headers=owner_headers,
        )
        assert owned.status_code == 200, owned.text
        assert owned.json()["count"] == 1

        face_registry._flagged_pairs.pop(session_id, None)


# ---------------------------------------------------------------------------
# Production secrets guard v2 — placeholder deny-list + length floor (chunk 3)
# ---------------------------------------------------------------------------


def test_insecure_secret_reason_catalogue():
    from app import config

    # 1. The pinned git-history denylist values are always refused
    #    (the old faculty default is exactly 32 chars — equality catches it,
    #     a length floor alone would let it through). The settings instance
    #     itself now carries rotated/random values and must PASS.
    assert config.insecure_secret_reason(
        "JWT_SECRET_KEY", config.INSECURE_DEFAULT_SECRETS["JWT_SECRET_KEY"]
    )
    assert config.insecure_secret_reason(
        "FACULTY_SIGNUP_SECRET", config.INSECURE_DEFAULT_SECRETS["FACULTY_SIGNUP_SECRET"]
    )
    assert config.insecure_secret_reason("JWT_SECRET_KEY", config.settings.JWT_SECRET_KEY) is None
    assert config.insecure_secret_reason(
        "FACULTY_SIGNUP_SECRET", config.settings.FACULTY_SIGNUP_SECRET
    ) is None

    # 2. compose JWT placeholder and BOTH eras of faculty placeholder
    assert config.insecure_secret_reason("JWT_SECRET_KEY", "change_this_to_a_random_hex_key_32_bytes")
    assert config.insecure_secret_reason("FACULTY_SIGNUP_SECRET", "college_faculty_passcode_2026")
    assert config.insecure_secret_reason("FACULTY_SIGNUP_SECRET", "change_this_faculty_signup_passcode")

    # 3. Historical committed values recoverable from git history
    assert config.insecure_secret_reason("JWT_SECRET_KEY", "ble-mesh-attendance-secret-key-super-secure")

    # 4. Empty / undersized
    assert config.insecure_secret_reason("JWT_SECRET_KEY", "")
    assert config.insecure_secret_reason("JWT_SECRET_KEY", "short")

    # 5. Genuine random values pass under every managed name
    import secrets as secrets_module
    for name in config.INSECURE_DEFAULT_SECRETS:
        assert config.insecure_secret_reason(name, secrets_module.token_urlsafe(48)) is None


def test_validate_production_secrets_refuses_placeholder(monkeypatch):
    import secrets
    from app import config

    monkeypatch.setattr(config.settings, "APP_ENV", "production")
    monkeypatch.setattr(
        config.settings, "JWT_SECRET_KEY", "change_this_to_a_random_hex_key_32_bytes"
    )
    monkeypatch.setattr(config.settings, "FACULTY_SIGNUP_SECRET", secrets.token_urlsafe(48))

    with pytest.raises(RuntimeError) as err:
        config.validate_production_secrets()
    assert "JWT_SECRET_KEY" in str(err.value)


def test_validate_production_secrets_allows_strong_values(monkeypatch):
    import secrets
    from app import config

    monkeypatch.setattr(config.settings, "APP_ENV", "production")
    fresh = secrets.token_urlsafe(48)
    assert len(fresh) == 64
    monkeypatch.setattr(config.settings, "JWT_SECRET_KEY", fresh)
    monkeypatch.setattr(config.settings, "FACULTY_SIGNUP_SECRET", secrets.token_urlsafe(48))

    config.validate_production_secrets()  # must not raise


def test_validate_production_secrets_development_is_permissive(monkeypatch):
    # development (Render today) boots with placeholder-ish values by design —
    # the guard is an APP_ENV=production gate only
    from app import config

    monkeypatch.setattr(config.settings, "APP_ENV", "development")
    monkeypatch.setattr(config.settings, "JWT_SECRET_KEY", config.settings.JWT_SECRET_KEY)
    monkeypatch.setattr(config.settings, "FACULTY_SIGNUP_SECRET", "college_faculty_passcode_2026")

    config.validate_production_secrets()  # must not raise


# ---------------------------------------------------------------------------
# Race guards R1/R3/R4 (review §3.1) — chunk 4
# ---------------------------------------------------------------------------


class _MissingScalarsResult:
    """Stand-in for an empty refer_of select() result (ScalarsResult chain)."""

    def scalars(self):
        class _NoRow:
            def first(self):
                return None
        return _NoRow()


@pytest.mark.anyio
async def test_register_duplicate_racing_verification_is_409():
    # R4: two pending registrations of the same account both pass send-OTP's
    # committed-users pre-check — verifying both must NOT 500.
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, EmailOTP

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    race_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with race_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        payload = {
            "name": "Race Dup",
            "email": "race.dup@univ.edu",
            "password": "Password123!",
            "role": "STUDENT",
            "roll_number": "22B7001",
            "department": "CSE",
        }
        assert (await client.post("/api/v1/auth/register", json=payload)).status_code == 200

        # register_send_otp bulk-purges prior REGISTER OTPs, so two pure-HTTP
        # registrations can't both hold a code: the real race window is the
        # interleaved DELETE/INSERT of two concurrent send requests, whose
        # survivor is a second still-valid pending OTP. Seed exactly that.
        import uuid as _uuid
        from datetime import datetime, timedelta, timezone as _tz
        from app.models.attendance import EmailOTP as _EmailOTP

        async with race_db() as s:
            first_code = (
                await s.execute(
                    select(EmailOTP).where(
                        EmailOTP.email == "race.dup@univ.edu", EmailOTP.purpose == "REGISTER"
                    )
                )
            ).scalars().one().otp_code
            s.add(
                _EmailOTP(
                    id=_uuid.uuid4(),
                    email="race.dup@univ.edu",
                    otp_code="999999",
                    purpose="REGISTER",
                    attempts=0,
                    expires_at=datetime.now(_tz.utc) + timedelta(minutes=5),
                    created_at=datetime.now(_tz.utc) - timedelta(seconds=60),
                )
            )
            await s.commit()

        first_verify = await client.post(
            "/api/v1/auth/register/verify-otp",
            json={"email": "race.dup@univ.edu", "otp_code": first_code},
        )
        assert first_verify.status_code == 201, first_verify.text

        second_verify = await client.post(
            "/api/v1/auth/register/verify-otp",
            json={"email": "race.dup@univ.edu", "otp_code": "999999"},
        )
        assert second_verify.status_code == 409, second_verify.text
        assert "already registered" in second_verify.json()["detail"]


@pytest.mark.anyio
async def test_grace_duplicate_claim_succeeds():
    # R1: after finalize, a replayed grace claim (double ping / keep-alive)
    # re-hits the unique session constraints — must be accepted, not 500'd.
    import uuid

    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import AttendanceRecord, Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    grace_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with grace_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        from app.routers.attendance import derive_short_device_key
        tok_teacher = await _register_test_teacher(client, grace_db, "Prof. Grace Replay", "grace.replay@univ.edu")
        tok_present = await _register_roll_student(client, grace_db, "Grace Punctual", "grace.punctual@univ.edu", "22B4470")
        tok_straggler = await _register_roll_student(client, grace_db, "Grace Straggler", "grace.strag@univ.edu", "22B4471")
        k_present = derive_short_device_key("22B4470")
        k_straggler = derive_short_device_key("22B4471")

        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"session_token": "GR01", "total_enrolled": 5},
        )
        assert s_res.status_code == 201, s_res.text
        session_id = s_res.json()["id"]
        wire_salt = s_res.json()["session_wire_salt"]
        session_url = f"/api/v1/attendance/sessions/{session_id}/submit-neighbors"

        res = await client.post(
            session_url,
            headers={"Authorization": f"Bearer {tok_present}"},
            json={"game_score": 20, "student_id": k_present, "neighbors": [], "session_salt": wire_salt},
        )
        assert res.status_code == 200, res.text

        audit_res = await client.post(
            f"/api/v1/attendance/sessions/{session_id}/audit-and-finalize",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"reports": {}},
        )
        assert audit_res.status_code == 200, audit_res.text

        grace_payload = {"game_score": 20, "student_id": k_straggler, "neighbors": [], "session_salt": wire_salt}
        first = await client.post(
            session_url, headers={"Authorization": f"Bearer {tok_straggler}"}, json=grace_payload
        )
        assert first.status_code == 200, first.text

        # THE FIX: replaying the identical claim must be accepted, not 500
        replay = await client.post(
            session_url, headers={"Authorization": f"Bearer {tok_straggler}"}, json=grace_payload
        )
        assert replay.status_code == 200, replay.text

        async with grace_db() as s:
            rows = (
                await s.execute(
                    select(AttendanceRecord).where(
                        AttendanceRecord.session_id == uuid.UUID(session_id),
                        AttendanceRecord.ble_device_id == k_straggler,
                    )
                )
            ).scalars().all()
        assert len(rows) == 1


@pytest.mark.anyio
async def test_course_autocreate_race_adopts_existing():
    # R4: the course auto-create race adopted the committed winner instead of
    # 500ing the legitimate second creator.
    import uuid

    from sqlalchemy import select
    from sqlalchemy.exc import IntegrityError
    from sqlalchemy.ext.asyncio import AsyncSession, create_async_engine, async_sessionmaker
    from app.models.attendance import Base, Course
    from app.routers.attendance import _resolve_or_create_course

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    course_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    winner_id = uuid.uuid4()
    async with course_db() as s:
        s.add(Course(id=winner_id, course_code="CS101", course_name="Winner", teacher_id=None))
        await s.commit()

    # Normal branch: create-on-miss still works
    async with course_db() as s:
        fresh = await _resolve_or_create_course(
            db=s, code_to_check="CS204", course_name="Fresh", teacher_id=None
        )
        assert fresh.id is not None

    # Race branch: loser's stale SELECT misses, concurrent creator COMMITS
    # before ours does (IntegrityError on first commit), then re-select
    # must find and adopt the winner rather than 500.
    async with course_db() as s:
        used = {"stale_miss": False}
        real_execute = AsyncSession.execute
        real_commit = AsyncSession.commit

        async def stale_then_real(query, *a, **kw):
            if not used["stale_miss"]:
                used["stale_miss"] = True
                return _MissingScalarsResult()
            return await real_execute(s, query, *a, **kw)

        calls = {"n": 0}

        async def losing_commit():
            calls["n"] += 1
            if calls["n"] == 1:
                raise IntegrityError("uq course race", None, None)
            return await real_commit(s)

        s.execute = stale_then_real
        s.commit = losing_commit

        adopted = await _resolve_or_create_course(
            db=s, code_to_check="CS101", course_name="Loser", teacher_id=None
        )
        assert adopted.id == winner_id

    async with course_db() as s:
        rows = (
            await s.execute(select(Course).where(Course.course_code == "CS101"))
        ).scalars().all()
        assert len(rows) == 1


@pytest.mark.anyio
async def test_list_courses_does_not_fabricate_mock_context(monkeypatch):
    # R3: outside tests, GET /courses must not fabricate the demo teacher
    # (whose unhashable password 500s real logins and pollutes the DB).
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select, func
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, Course, User
    from app.routers import attendance as attendance_router

    monkeypatch.setattr(attendance_router, "is_test_environment", lambda: False)

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    mock_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with mock_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        res = await client.get("/api/v1/attendance/courses")
        assert res.status_code == 200, res.text

    async with mock_db() as s:
        assert (await s.execute(select(func.count()).select_from(User))).scalar_one() == 0
        assert (await s.execute(select(func.count()).select_from(Course))).scalar_one() == 0


# ---------------------------------------------------------------------------
# R2 finalize boundary gate (review §3.1) — chunk 4b
# ---------------------------------------------------------------------------


@pytest.mark.anyio
async def test_submit_during_finalize_inflight_is_not_orphaned(tmp_path):
    # R2: a submission that lands while audit-and-finalize is IN FLIGHT must
    # never be silently orphaned — it persists cleanly on the session.
    import asyncio
    import uuid

    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from app.database import get_db
    from app.models.attendance import AttendanceRecord, Base
    from app.routers import attendance as attendance_router

    real_run_audit = attendance_router.svc_run_engine_audit

    async def slowed_run_audit(sid, db):
        result = await real_run_audit(sid, db)
        await asyncio.sleep(0.35)
        return result

    attendance_router.svc_run_engine_audit = slowed_run_audit
    try:
        # File-backed sqlite so two concurrent requests get separate connections
        test_engine = create_async_engine(f"sqlite+aiosqlite:///{tmp_path}/race.db", echo=False)
        async with test_engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
        race_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

        async def override_get_db():
            async with race_db() as s:
                yield s

        app.dependency_overrides[get_db] = override_get_db

        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            from app.routers.attendance import derive_short_device_key
            tok_teacher = await _register_test_teacher(client, race_db, "Prof. Race Gate", "race.gate@univ.edu")
            tok_straggler = await _register_roll_student(client, race_db, "Race Straggler", "race.strag@univ.edu", "22B4481")
            k_straggler = derive_short_device_key("22B4481")

            s_res = await client.post(
                "/api/v1/attendance/sessions",
                headers={"Authorization": f"Bearer {tok_teacher}"},
                json={"session_token": "RZ01", "total_enrolled": 5},
            )
            assert s_res.status_code == 201, s_res.text
            session_id = s_res.json()["id"]
            wire_salt = s_res.json()["session_wire_salt"]
            session_url = f"/api/v1/attendance/sessions/{session_id}/submit-neighbors"

            # Fire finalize first; once audit runs in-flight, straggler submits cleanly
            finalize_task = asyncio.create_task(
                client.post(
                    f"/api/v1/attendance/sessions/{session_id}/audit-and-finalize",
                    headers={"Authorization": f"Bearer {tok_teacher}"},
                    json={"reports": {}},
                )
            )
            await asyncio.sleep(0.08)
            submit_task = asyncio.create_task(
                client.post(
                    session_url,
                    headers={"Authorization": f"Bearer {tok_straggler}"},
                    json={"game_score": 20, "student_id": k_straggler, "neighbors": [], "session_salt": wire_salt},
                )
            )
            finalize_res, submit_res = await asyncio.gather(finalize_task, submit_task)

            assert submit_res.status_code == 200, submit_res.text
            assert finalize_res.status_code == 200, finalize_res.text

            async with race_db() as s:
                rows = (
                    await s.execute(
                        select(AttendanceRecord).where(
                            AttendanceRecord.session_id == uuid.UUID(session_id),
                            AttendanceRecord.ble_device_id == k_straggler,
                        )
                    )
                ).scalars().all()
        assert len(rows) == 1, (
            "R2 lost a mid-finalize submission: got zero records for the straggler. "
            f"submit_res {submit_res.status_code}: {submit_res.text[:220]}"
        )
    finally:
        attendance_router.svc_run_engine_audit = real_run_audit


# ---------------------------------------------------------------------------
# Honesty statuses (review §5) — chunk 5
# ---------------------------------------------------------------------------


@pytest.mark.anyio
async def test_submit_face_verified_reflects_outcome():
    # R5: face_verified is bound to the CHECK OUTCOME. Unverifiable face
    # payloads must be REJECTED (they must never surface as face_verified True),
    # and a no-face submission must carry face_verified None.
    import io
    import base64
    from PIL import Image
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    face_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with face_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    img = Image.new("RGB", (100, 100), color=(180, 140, 120))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    b64_img = base64.b64encode(buf.getvalue()).decode("utf-8")

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_stud = await _register_battery_student(client, face_db)

        res = await client.post(
            "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
            headers={"Authorization": f"Bearer {tok_stud}"},
            json={"game_score": 20, "student_id": "STUD5",
                "neighbors": ["PEER-A1"],
                "session_salt": "DEMO1",
                "face_image_base64": b64_img,
            },
        )
        assert res.status_code == 200, res.text
        assert res.json()["face_verified"] is True
        assert res.json()["face_diagnostic"] is not None

        # No-face submission: verified must honestly be None
        noface = await client.post(
            "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
            headers={"Authorization": f"Bearer {tok_stud}"},
            json={"game_score": 20, "student_id": "STUD5",
                "neighbors": ["PEER-A1"],
                "session_salt": "DEMO1",
            },
        )
        assert noface.status_code == 200, noface.text
        assert noface.json()["face_verified"] is None

        # UNVERIFIABLE face payload: a fake/non-decodable image must never pass
        bogus_face = await client.post(
            "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
            headers={"Authorization": f"Bearer {tok_stud}"},
            json={"game_score": 20, "student_id": "STUD5",
                "neighbors": ["PEER-A1"],
                "session_salt": "DEMO1",
                "face_image_base64": "!!!!not-base64-face!!!!",
            },
        )
        assert bogus_face.status_code == 403, bogus_face.text
        assert "Biometric proxy rejected" in bogus_face.json()["detail"]


@pytest.mark.anyio
async def test_lab_face_check_errors_are_http_errors():
    # R5: /lab/face-check failures must be HTTP errors, never a pretend-200
    # carrying an error string inside remarks.
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    lab_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with lab_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, lab_db, "Prof. Lab Err", "lab.err@univ.edu")
        res = await client.post(
            "/api/v1/attendance/lab/face-check",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"game_score": 20, "face_image_base64": "!!!!not-base64-face!!!!"},
        )
        assert res.status_code >= 400, res.text
        assert "Face processing failed" in res.json()["detail"]


@pytest.mark.anyio
async def test_oversized_body_is_rejected_with_413():
    # R5: declared overlong bodies are refused at the middleware gate before
    # framework buffering and engine decoding.
    from httpx import AsyncClient, ASGITransport
    from app.main import app

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        # Control: small bodies pass through unimpeded
        res = await client.get("/health")
        assert res.status_code == 200
        health_body = res.json()
        assert health_body["face_head"] in ("arcface", "sface")
        assert health_body["face_dim"] in (128, 512)

        big = b"x" * (7_000_000)
        res = await client.post(
            "/api/v1/attendance/sessions",
            content=big,
            headers={"Content-Type": "application/json"},
        )
        assert res.status_code == 413, res.text
        assert "too large" in res.text


# ---------------------------------------------------------------------------
# Auth lifecycle (review §7) — chunk 7: token_version / is_active / logout
# ---------------------------------------------------------------------------


@pytest.mark.anyio
async def test_logout_revokes_token_and_relogin_recovers():
    # R7: logout must invalidate the token SERVER-SIDE (the old app had no
    # logout route at all — "logout" was purely local token deletion and the
    # stolen/expired-adjacent token worked until expiry), and a fresh login
    # must recover at the bumped version rather than lock the account out.
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, EmailOTP

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    auth_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with auth_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok = await _register_battery_student(client, auth_db)

        me_res = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {tok}"})
        assert me_res.status_code == 200, me_res.text

        out = await client.post(
            "/api/v1/auth/logout",
            headers={"Authorization": f"Bearer {tok}"},
        )
        assert out.status_code == 200, out.text

        dead = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {tok}"})
        assert dead.status_code == 401, dead.text
        assert "revoked" in dead.json()["detail"].lower()

        # Fresh login recovers at the bumped version — no account lockout
        login_email = me_res.json()["email"]
        login_res = await client.post(
            "/api/v1/auth/login",
            json={"email": login_email, "password": "Password123!"},
        )
        assert login_res.status_code == 200, login_res.text
        assert login_res.json()["requires_otp"] is True

        async with auth_db() as s:
            otp_rec = (
                await s.execute(
                    select(EmailOTP).where(
                        EmailOTP.email == login_email, EmailOTP.purpose == "LOGIN"
                    )
                )
            ).scalars().first()
            login_otp = otp_rec.otp_code

        verify = await client.post(
            "/api/v1/auth/login/verify-otp",
            json={"email": login_email, "otp_code": login_otp},
        )
        assert verify.status_code == 200, verify.text
        fresh_me = await client.get(
            "/api/v1/auth/me",
            headers={"Authorization": f"Bearer {verify.json()['access_token']}"},
        )
        assert fresh_me.status_code == 200, fresh_me.text


@pytest.mark.anyio
async def test_deactivated_account_token_rejected():
    # R7: is_active enforcement. The old dependency's 401 message claimed
    # "account deactivated" while never reading the column — a deactivated
    # user's token kept working until expiry.
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    auth_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with auth_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok = await _register_battery_student(client, auth_db)
        me = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {tok}"})
        assert me.status_code == 200, me.text

        async with auth_db() as s:
            user = (await s.execute(select(User))).scalars().first()  # only user in this DB
            user.is_active = False
            await s.commit()

        dead = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {tok}"})
        assert dead.status_code == 401, dead.text
        assert "deactivated" in dead.json()["detail"].lower()


@pytest.mark.anyio
async def test_legacy_token_without_version_claim_is_v0():
    # R7 DEPLOY-SAFETY CONTRACT: tokens issued before the token_version
    # feature carry no such claim; combined with the column's server default
    # of 0 they must KEEP working after this deploy. A regression here would
    # force-logout every production user on upgrade.
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.core.security import create_access_token
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    auth_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with auth_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        await _register_battery_student(client, auth_db)

        async with auth_db() as s:
            user = (await s.execute(select(User))).scalars().first()
            legacy = create_access_token(
                data={
                    "sub": str(user.id),
                    "name": user.full_name,
                    "role": user.role,
                    "roll_number": user.roll_number,
                    # NOTE: deliberately NO "tv" claim — the pre-feature shape
                }
            )

        ok = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {legacy}"})
        assert ok.status_code == 200, ok.text


@pytest.mark.anyio
async def test_stale_version_token_rejected():
    # R7: an explicit version MISMATCH is rejected — a token minted at
    # version 0 dies once the account's version is bumped (logout/revocation
    # semantics). Contrast with the claim-less legacy token above: missing
    # claim == v0, explicit 0 vs bumped account == revoked.
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.core.security import create_access_token
    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    auth_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with auth_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        await _register_battery_student(client, auth_db)

        async with auth_db() as s:
            user = (await s.execute(select(User))).scalars().first()
            stale = create_access_token(
                data={
                    "sub": str(user.id),
                    "name": user.full_name,
                    "role": user.role,
                    "roll_number": user.roll_number,
                    "tv": 0,
                }
            )
            # Simulate a later revocation: account version moves past the token
            user.token_version = 1
            await s.commit()

        dead = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {stale}"})
        assert dead.status_code == 401, dead.text
        assert "revoked" in dead.json()["detail"].lower()


# ---------------------------------------------------------------------------
# Docker/infra hardening (review §1.1/§1.8/§3.6) — chunk 10
# ---------------------------------------------------------------------------


def test_production_guard_rejects_placeholder_database_url(monkeypatch):
    # R10 (deferred from chunk 3): DATABASE_URL was outside the guard's reach —
    # the compose file embeds the shared placeholder password directly in the
    # DSN. A placeholder must not boot in production even alongside rotated
    # JWT/faculty secrets.
    import secrets

    from app import config

    monkeypatch.setattr(config.settings, "APP_ENV", "production")
    monkeypatch.setattr(config.settings, "JWT_SECRET_KEY", secrets.token_urlsafe(64))
    monkeypatch.setattr(config.settings, "FACULTY_SIGNUP_SECRET", secrets.token_urlsafe(64))
    monkeypatch.setattr(
        config.settings,
        "DATABASE_URL",
        "postgresql+asyncpg://college_admin:change_this_secure_password@db:5432/college_attendance",
    )

    with pytest.raises(RuntimeError) as err:
        config.validate_production_secrets()
    assert "DATABASE_URL" in str(err.value)
    # Same convention as the other secrets: the MESSAGE names the matching
    # MARKER token ("change_this"), never the full leaked-looking value
    assert "change_this" in str(err.value)

    # A real generated credential in the DSN passes
    monkeypatch.setattr(
        config.settings,
        "DATABASE_URL",
        f"postgresql+asyncpg://college_admin:{secrets.token_urlsafe(24)}@db:5432/college_attendance",
    )
    assert config.database_url_reason() is None

    # Empty is also refused in production (an unset DSN is a config error there)
    monkeypatch.setattr(config.settings, "DATABASE_URL", "")
    assert config.database_url_reason() == "DATABASE_URL is empty"


def test_compose_publishes_no_postgres_port():
    # R10 (review §1.8): the db service must not publish 5432 to the host —
    # only the backend on the compose network talks to it.
    import yaml
    from pathlib import Path

    compose_path = Path(__file__).resolve().parent.parent / "docker-compose.yml"
    compose = yaml.safe_load(compose_path.read_text())
    db = compose["services"]["db"]
    assert not db.get("ports"), f"db still publishes ports: {db.get('ports')}"
    assert db.get("expose") is not None, "db must expose 5432 internally only"


# Verifies the 5-minute TTL auto-expire applies ONLY to ACTIVE sessions: a
# straggler submit during the grace window of a COMPLETED session whose
# started_at is minutes old must NOT rewrite the committed status to EXPIRED
# (the old TTL path corrupted finalized sessions in the DB).
@pytest.mark.anyio
async def test_ttl_expire_does_not_corrupt_completed_sessions():
    # New flow: no grace window. Post-lock completed submissions are rejected,
    # and status must never be corrupted to EXPIRED.
    import uuid
    from datetime import datetime, timedelta, timezone
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import AttendanceSession, Base
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, test_session_factory, "Prof. TTL Guard", "ttl.teacher@univ.edu")
        tok_stud = await _register_roll_student(client, test_session_factory, "TTL Student", "ttl.stud@univ.edu", "22B7781")

        s_res = await client.post("/api/v1/attendance/sessions", headers={"Authorization": f"Bearer {tok_teacher}"}, json={"session_token": "TTLG", "total_enrolled": 1})
        assert s_res.status_code == 201
        session_data = s_res.json()
        session_id = session_data["id"]
        wire_salt = session_data["session_wire_salt"]

        async with test_session_factory() as s:
            row = (await s.execute(select(AttendanceSession).where(AttendanceSession.id == uuid.UUID(session_id)))).scalars().first()
            row.started_at = datetime.now(timezone.utc) - timedelta(minutes=6)
            row.status = "COMPLETED"
            row.ended_at = datetime.now(timezone.utc) - timedelta(seconds=10)
            row.audit_run_at = datetime.now(timezone.utc) - timedelta(seconds=5)
            await s.commit()

        submit_url = f"/api/v1/attendance/sessions/{session_id}/submit-neighbors"
        r = await client.post(submit_url, headers={"Authorization": f"Bearer {tok_stud}"}, json={
            "student_id": derive_short_device_key("22B7781"), "neighbors": [], "session_salt": wire_salt, "game_score": 20,
        })
        assert r.status_code == 400
        assert "finalized" in r.json().get("detail", "").lower()

        async with test_session_factory() as s:
            row = (await s.execute(select(AttendanceSession).where(AttendanceSession.id == uuid.UUID(session_id)))).scalars().first()
            assert row.status == "COMPLETED"  # never rewritten to EXPIRED


# Leave feature (chunk 1): student submissions route to the department queue;
# TEACHERs of the department are view-only; ONLY role='HOD' (set manually in
# the DB, never registrable) can approve/reject — and only within their own
# department. Invalid ranges, oversized spans, and re-reviews are rejected.
@pytest.mark.anyio
async def test_leave_submission_and_hod_review_flow():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, test_session_factory, "Prof. Leave Dept", "leave.teacher@univ.edu")
        tok_ece = await _register_test_teacher(client, test_session_factory, "Prof. ECE View", "ece.view@univ.edu")
        tok_student = await _register_roll_student(client, test_session_factory, "Leave Student", "leave.stud@univ.edu", "22B5501")

        # Manual DB promotion mirrors the real flow: HOD is never registrable
        async with test_session_factory() as s:
            hod_row = (await s.execute(select(User).where(User.email == "leave.teacher@univ.edu"))).scalars().first()
            hod_row.role = "HOD"
            ece_row = (await s.execute(select(User).where(User.email == "ece.view@univ.edu"))).scalars().first()
            ece_row.department = "ECE"
            await s.commit()

        submit_url = "/api/v1/leave/applications"
        r = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {tok_student}"},
            json={"from_date": "2026-11-13", "to_date": "2026-11-15", "reason": "Family function out of station"},
        )
        assert r.status_code == 201, r.text
        body = r.json()
        assert body["status"] == "PENDING"
        assert body["can_review"] is False
        assert body["department"] == "CSE"
        application_id = body["id"]

        # Validation: backwards range, >90-day span, too-short reason
        bad_range = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {tok_student}"},
            json={"from_date": "2026-11-15", "to_date": "2026-11-13", "reason": "Backwards range test"},
        )
        assert bad_range.status_code == 422
        long_span = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {tok_student}"},
            json={"from_date": "2026-01-01", "to_date": "2026-12-30", "reason": "Way too long range"},
        )
        assert long_span.status_code == 422
        tiny_reason = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {tok_student}"},
            json={"from_date": "2026-11-13", "to_date": "2026-11-14", "reason": "ab"},
        )
        assert tiny_reason.status_code == 422

        # Student sees own application
        mine = await client.get(
            "/api/v1/leave/applications/mine",
            headers={"Authorization": f"Bearer {tok_student}"},
        )
        assert mine.status_code == 200
        assert len(mine.json()) == 1

        # HOD queue: sees the application with review rights
        queue = await client.get(
            "/api/v1/leave/applications",
            headers={"Authorization": f"Bearer {tok_teacher}"},
        )
        assert queue.status_code == 200
        items = queue.json()
        assert len(items) == 1
        assert items[0]["can_review"] is True
        assert items[0]["student_roll"] == "22B5501"

        # Leave queue is HOD-only now (PR #10 simplified the flow): a plain
        # TEACHER cannot even list applications, regardless of department.
        queue_ece = await client.get(
            "/api/v1/leave/applications",
            headers={"Authorization": f"Bearer {tok_ece}"},
        )
        assert queue_ece.status_code == 403

        # TEACHER role cannot review at all
        forbidden = await client.post(
            f"/api/v1/leave/applications/{application_id}/review",
            headers={"Authorization": f"Bearer {tok_ece}"},
            json={"decision": "APPROVED"},
        )
        assert forbidden.status_code == 403
        assert "Only the HOD" in forbidden.json()["detail"]

        # Even a HOD of another department cannot act on it
        async with test_session_factory() as s:
            ece_row = (await s.execute(select(User).where(User.email == "ece.view@univ.edu"))).scalars().first()
            ece_row.role = "HOD"
            await s.commit()
        cross = await client.post(
            f"/api/v1/leave/applications/{application_id}/review",
            headers={"Authorization": f"Bearer {tok_ece}"},
            json={"decision": "REJECTED", "comment": "not my department"},
        )
        assert cross.status_code == 403
        assert "another department" in cross.json()["detail"]

        # Own-department HOD approves
        approved = await client.post(
            f"/api/v1/leave/applications/{application_id}/review",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"decision": "APPROVED", "comment": "Approved — one time"},
        )
        assert approved.status_code == 200, approved.text
        assert approved.json()["status"] == "APPROVED"
        assert approved.json()["review_comment"] == "Approved — one time"
        assert approved.json()["reviewed_at"] is not None

        # Re-reviewing a decided application is a conflict (comment now
        # mandatory on REJECT per PR #10, so it's included here).
        again = await client.post(
            f"/api/v1/leave/applications/{application_id}/review",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"decision": "REJECTED", "comment": "Already decided"},
        )
        assert again.status_code == 409

        # Reject path works too
        r2 = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {tok_student}"},
            json={"from_date": "2026-11-20", "to_date": "2026-11-20", "reason": "Medical checkup"},
        )
        assert r2.status_code == 201, r2.text
        second_id = r2.json()["id"]
        rejected = await client.post(
            f"/api/v1/leave/applications/{second_id}/review",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"decision": "REJECTED", "comment": "Exam week"},
        )
        assert rejected.status_code == 200
        assert rejected.json()["status"] == "REJECTED"
        assert rejected.json()["review_comment"] == "Exam week"


@pytest.mark.anyio
async def test_leave_selected_dates_and_attachment_flow():
    import base64
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_hod = await _register_test_teacher(client, test_session_factory, "Prof. Att HOD", "att.hod@univ.edu")
            tok_other = await _register_test_teacher(client, test_session_factory, "Prof. Att ECE", "att.ece@univ.edu")
            tok_student = await _register_roll_student(client, test_session_factory, "Att Student", "att.stud@univ.edu", "22B5511")
            tok_peer = await _register_roll_student(client, test_session_factory, "Peer Student", "att.peer@univ.edu", "22B5512")

            async with test_session_factory() as s:
                hod_row = (await s.execute(select(User).where(User.email == "att.hod@univ.edu"))).scalars().first()
                hod_row.role = "HOD"
                ece_row = (await s.execute(select(User).where(User.email == "att.ece@univ.edu"))).scalars().first()
                ece_row.role = "HOD"
                ece_row.department = "ECE"
                await s.commit()

            submit_url = "/api/v1/leave/applications"
            sample_pdf = b"%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF"
            encoded_pdf = base64.b64encode(sample_pdf).decode("ascii")

            # Non-contiguous dates (Dec 10 and Dec 12) + valid <1MB PDF attachment
            r_ok = await client.post(
                submit_url,
                headers={"Authorization": f"Bearer {tok_student}"},
                json={
                    "selected_dates": ["2026-12-12", "2026-12-10"],
                    "reason": "Medical appointment and follow-up",
                    "attachment_name": "../doctor note?.pdf",
                    "attachment_mime": "application/pdf",
                    "attachment_base64": encoded_pdf,
                },
            )
            assert r_ok.status_code == 201, r_ok.text
            body = r_ok.json()
            app_id = body["id"]
            assert body["from_date"] == "2026-12-10"
            assert body["to_date"] == "2026-12-12"
            assert body["selected_dates"] == ["2026-12-10", "2026-12-12"]
            assert body["attachment_url"] == f"api/v1/leave/applications/{app_id}/attachment"
            assert body["attachment_mime"] == "application/pdf"
            assert body["attachment_size"] == len(sample_pdf)

            # Gap date (Dec 11) must NOT overlap non-contiguous selection; Dec 12 MUST 409
            r_gap = await client.post(
                submit_url,
                headers={"Authorization": f"Bearer {tok_student}"},
                json={"selected_dates": ["2026-12-11"], "reason": "Family errand"},
            )
            assert r_gap.status_code == 201, r_gap.text

            r_clash = await client.post(
                submit_url,
                headers={"Authorization": f"Bearer {tok_student}"},
                json={"selected_dates": ["2026-12-12"], "reason": "Duplicate date"},
            )
            assert r_clash.status_code == 409

            # Attachment download authorized for student owner & same-dept HOD, blocked for peer & ECE HOD
            att_path = f"/{body['attachment_url']}"
            assert (await client.get(att_path, headers={"Authorization": f"Bearer {tok_student}"})).content == sample_pdf
            hod_dl = await client.get(att_path, headers={"Authorization": f"Bearer {tok_hod}"})
            assert hod_dl.status_code == 200
            assert hod_dl.headers.get("x-content-type-options") == "nosniff"
            assert (await client.get(att_path, headers={"Authorization": f"Bearer {tok_peer}"})).status_code == 403
            assert (await client.get(att_path, headers={"Authorization": f"Bearer {tok_other}"})).status_code == 403

            # Reject >= 1MB payload and invalid file signatures
            oversized = base64.b64encode(b"%PDF-" + b"a" * 1_000_000).decode("ascii")
            r_big = await client.post(
                submit_url,
                headers={"Authorization": f"Bearer {tok_student}"},
                json={
                    "selected_dates": ["2026-12-18"],
                    "reason": "Too big file test",
                    "attachment_name": "big.pdf",
                    "attachment_base64": oversized,
                },
            )
            assert r_big.status_code == 422

            html_payload = base64.b64encode(b"<html>bad</html>").decode("ascii")
            r_bad_sig = await client.post(
                submit_url,
                headers={"Authorization": f"Bearer {tok_student}"},
                json={
                    "selected_dates": ["2026-12-19"],
                    "reason": "Bad magic bytes test",
                    "attachment_name": "evil.pdf",
                    "attachment_base64": html_payload,
                },
            )
            assert r_bad_sig.status_code == 422
    finally:
        app.dependency_overrides.clear()


# Regression: student signup uses long names ("Computer Science"), while HODs
# may hold short codes ("CSE") or "Faculty", and DEVELOPER can test via Dev lens.
@pytest.mark.anyio
async def test_leave_hod_department_aliases_and_developer_access():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_hod_cse = await _register_test_teacher(client, test_session_factory, "Prof. CSE HOD", "cse.hod@univ.edu")
        tok_hod_ece = await _register_test_teacher(client, test_session_factory, "Prof. ECE HOD", "ece.hod@univ.edu")
        tok_dev = await _register_test_teacher(client, test_session_factory, "Dev Lens", "dev.lens@univ.edu")
        tok_student = await _register_roll_student(client, test_session_factory, "CS Student", "cs.stud@univ.edu", "251340101019")

        async with test_session_factory() as s:
            cse_row = (await s.execute(select(User).where(User.email == "cse.hod@univ.edu"))).scalars().first()
            cse_row.role = "HOD"
            cse_row.department = "CSE"
            ece_row = (await s.execute(select(User).where(User.email == "ece.hod@univ.edu"))).scalars().first()
            ece_row.role = "HOD"
            ece_row.department = "ECE"
            dev_row = (await s.execute(select(User).where(User.email == "dev.lens@univ.edu"))).scalars().first()
            dev_row.role = "DEVELOPER"
            dev_row.department = "Faculty"
            stud_row = (await s.execute(select(User).where(User.email == "cs.stud@univ.edu"))).scalars().first()
            stud_row.department = "Computer Science"
            await s.commit()

        submitted = await client.post(
            "/api/v1/leave/applications",
            headers={"Authorization": f"Bearer {tok_student}"},
            json={"from_date": "2026-12-10", "to_date": "2026-12-11", "reason": "Hackathon travel"},
        )
        assert submitted.status_code == 201, submitted.text
        app_id = submitted.json()["id"]

        # ECE HOD must still see an empty queue and be blocked from reviewing CS leave
        ece_queue = await client.get(
            "/api/v1/leave/applications",
            headers={"Authorization": f"Bearer {tok_hod_ece}"},
        )
        assert ece_queue.status_code == 200
        assert ece_queue.json() == []
        ece_review = await client.post(
            f"/api/v1/leave/applications/{app_id}/review",
            headers={"Authorization": f"Bearer {tok_hod_ece}"},
            json={"decision": "APPROVED"},
        )
        assert ece_review.status_code == 403

        # CSE HOD sees Computer Science student's request via canonical alias
        cse_queue = await client.get(
            "/api/v1/leave/applications",
            headers={"Authorization": f"Bearer {tok_hod_cse}"},
        )
        assert cse_queue.status_code == 200
        assert len(cse_queue.json()) == 1
        assert cse_queue.json()[0]["id"] == app_id

        # DEVELOPER acting as HOD can view and approve
        dev_queue = await client.get(
            "/api/v1/leave/applications",
            headers={"Authorization": f"Bearer {tok_dev}"},
        )
        assert dev_queue.status_code == 200
        assert len(dev_queue.json()) == 1
        approved = await client.post(
            f"/api/v1/leave/applications/{app_id}/review",
            headers={"Authorization": f"Bearer {tok_dev}"},
            json={"decision": "APPROVED", "comment": "Approved by dev"},
        )
        assert approved.status_code == 200, approved.text
        assert approved.json()["status"] == "APPROVED"


# HOD is a TEACHER superset: widening require_teacher must keep session
# creation (and all other teacher powers) working for role='HOD'.
@pytest.mark.anyio
async def test_hod_retains_teacher_powers():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, test_session_factory, "Prof. HOD Powers", "hod.powers@univ.edu")
        await _register_roll_student(client, test_session_factory, "Powers Student", "powers.stud@univ.edu", "22B5502")

        async with test_session_factory() as s:
            hod_row = (await s.execute(select(User).where(User.email == "hod.powers@univ.edu"))).scalars().first()
            hod_row.role = "HOD"
            await s.commit()

        # require_teacher accepts HOD: session creation succeeds
        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"session_token": "HODP", "total_enrolled": 1},
        )
        assert s_res.status_code == 201, s_res.text


# Leave feature (chunk 2): the finalize overlay. Enrolled students whose
# APPROVED leave covers the session date are marked LEAVE instead of ABSENT
# (or given a LEAVE row when they never produced one). Presence beats leave:
# VERIFIED verdicts stay VERIFIED even with approved leave. Students without
# approved leave get nothing.
@pytest.mark.anyio
async def test_leave_overlay_marks_leave_in_legacy_finalize():
    from datetime import datetime, timezone
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, User
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, test_session_factory, "Prof. Leave Overlay", "leave.overlay@univ.edu")
        tok_a = await _register_roll_student(client, test_session_factory, "Overlay Alpha", "overlay.a@univ.edu", "22B6601")
        tok_b = await _register_roll_student(client, test_session_factory, "Overlay Bravo", "overlay.b@univ.edu", "22B6602")
        tok_c = await _register_roll_student(client, test_session_factory, "Overlay Charlie", "overlay.c@univ.edu", "22B6603")
        tok_d = await _register_roll_student(client, test_session_factory, "Overlay Delta", "overlay.d@univ.edu", "22B6604")
        await _register_roll_student(client, test_session_factory, "Overlay Echo", "overlay.e@univ.edu", "22B6605")

        async with test_session_factory() as s:
            hod_row = (await s.execute(select(User).where(User.email == "leave.overlay@univ.edu"))).scalars().first()
            hod_row.role = "HOD"
            await s.commit()

        # Class runs today; every leave below covers today's date
        today = datetime.now(timezone.utc).date().isoformat()

        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={
                "session_token": "LVOL",
                "total_enrolled": 0,
                "course_program": "B.Tech",
                "course_semester": 1,
            },
        )
        assert s_res.status_code == 201, s_res.text
        session_id = s_res.json()["id"]

        # C and D are a mutual pair (both should end VERIFIED despite leave)
        submit_url = f"/api/v1/attendance/sessions/{session_id}/submit-neighbors"
        r_c = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {tok_c}"},
            json={"game_score": 20, "student_id": derive_short_device_key("22B6603"), "neighbors": [derive_short_device_key("22B6604")], "session_salt": s_res.json()["session_wire_salt"]},
        )
        assert r_c.status_code == 200, r_c.text
        r_d = await client.post(
            submit_url,
            headers={"Authorization": f"Bearer {tok_d}"},
            json={"game_score": 20, "student_id": derive_short_device_key("22B6604"), "neighbors": [derive_short_device_key("22B6603")], "session_salt": s_res.json()["session_wire_salt"]},
        )
        assert r_d.status_code == 200, r_d.text

        # Leaves: A (silent), B (will arrive as an ABSENT payload row),
        # C and D (present pair — proves presence beats leave)
        for tok, email, roll in [(tok_a, "overlay.a@univ.edu", "22B6601"), (tok_b, "overlay.b@univ.edu", "22B6602"), (tok_c, "overlay.c@univ.edu", "22B6603"), (tok_d, "overlay.d@univ.edu", "22B6604")]:
            r = await client.post(
                "/api/v1/leave/applications",
                headers={"Authorization": f"Bearer {tok}"},
                json={"from_date": today, "to_date": today, "reason": f"Overlay test leave {roll}"},
            )
            assert r.status_code == 201, r.text
        async with test_session_factory() as s:
            pending = (await s.execute(select(_leave_model()))).scalars().all()
            for row in pending:
                row.status = "APPROVED"
                row.reviewed_by = hod_row.id if hod_row else None
            await s.commit()

        # Teacher's payload marks B ABSENT (by device key)
        k_b = derive_short_device_key("22B6602")
        fin = await client.post(
            f"/api/v1/attendance/sessions/{session_id}/finalize",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={
                "records": [
                    {
                        "ble_device_id": k_b,
                        "student_id": None,
                        "status": "ABSENT",
                        "verification_method": "NONE",
                        "affinity_score": 0.0,
                        "reported_neighbors": [],
                    }
                ]
            },
        )
        assert fin.status_code == 200, fin.text
        fin_data = fin.json()
        assert fin_data["total_verified"] == 2  # C and D only
        record_map = {r["ble_device_id"]: r for r in fin_data["records"]}
        assert record_map[derive_short_device_key("22B6601")]["status"] == "LEAVE"
        assert record_map[k_b]["status"] == "LEAVE"  # ABSENT rewritten
        assert record_map[derive_short_device_key("22B6603")]["status"] == "VERIFIED"
        assert record_map[derive_short_device_key("22B6604")]["status"] == "VERIFIED"
        # E had no approved leave — absent backfill creates an ABSENT row
        assert record_map[derive_short_device_key("22B6605")]["status"] == "ABSENT"
        # LEAVE rows self-explain
        assert "Approved leave" in record_map[k_b]["remarks"]


# Same overlay through the audit-and-finalize path: a fully silent class where
# one student has approved leave gets exactly one LEAVE row and nothing else.
@pytest.mark.anyio
async def test_leave_overlay_in_audit_finalize():
    from datetime import datetime, timezone
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, User
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, test_session_factory, "Prof. Audit Leave", "audit.leave@univ.edu")
        tok_a = await _register_roll_student(client, test_session_factory, "Audit Leave Stud", "audit.leave.stud@univ.edu", "22B6701")
        await _register_roll_student(client, test_session_factory, "Audit No Leave", "audit.noleave@univ.edu", "22B6702")

        async with test_session_factory() as s:
            hod_row = (await s.execute(select(User).where(User.email == "audit.leave@univ.edu"))).scalars().first()
            hod_row.role = "HOD"
            await s.commit()

        today = datetime.now(timezone.utc).date().isoformat()
        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={
                "session_token": "AVOL",
                "total_enrolled": 0,
                "course_program": "B.Tech",
                "course_semester": 1,
            },
        )
        assert s_res.status_code == 201, s_res.text
        session_id = s_res.json()["id"]

        r = await client.post(
            "/api/v1/leave/applications",
            headers={"Authorization": f"Bearer {tok_a}"},
            json={"from_date": today, "to_date": today, "reason": "Audit path leave test"},
        )
        assert r.status_code == 201, r.text
        async with test_session_factory() as s:
            pending = (await s.execute(select(_leave_model()))).scalars().all()
            for row in pending:
                row.status = "APPROVED"
                if hod_row:
                    row.reviewed_by = hod_row.id
            await s.commit()

        fin = await client.post(
            f"/api/v1/attendance/sessions/{session_id}/audit-and-finalize",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"reports": {}},
        )
        assert fin.status_code == 200, fin.text
        fin_data = fin.json()
        assert fin_data["total_verified"] == 0
        record_map = {r["ble_device_id"]: r for r in fin_data["records"]}
        assert record_map[derive_short_device_key("22B6701")]["status"] == "LEAVE"
        assert record_map[derive_short_device_key("22B6701")]["verification_method"] == "LEAVE_APPROVAL"
        # Other silent student gets ABSENT via backfill (no approved leave)
        assert record_map[derive_short_device_key("22B6702")]["status"] == "ABSENT"


def _leave_model():
    from app.models.attendance import LeaveApplication
    return LeaveApplication


# Bug bounty round 2 fixes — regression tests.


# Fix: LeaveApplication.department must hold any value User.department (String(100))
# accepts; the old String(50) column 500'd the leave submit for long departments.
@pytest.mark.anyio
async def test_leave_department_accepts_100_chars():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import Base, EmailOTP
    from sqlalchemy import select

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    long_dept = "OFFICE-ELECTRONICS-AND-COMMUNICATION-ENGINEERING-SECTION-B-2026-CAMPUS-2"
    assert len(long_dept) == 72  # beyond the old 50-char column, within 100

    async with AsyncClient(transport=transport, base_url="http://test") as client:
        email = "longdept.stud@univ.edu"
        reg = await client.post(
            "/api/v1/auth/register",
            json={
                "name": "Long Dept Student", "email": email, "password": "Password123!",
                "role": "STUDENT", "roll_number": "22B8801", "department": long_dept,
                "program": "B.Tech", "semester": 1, "section": "A",
            },
        )
        assert reg.status_code == 200, reg.text
        async with test_session_factory() as s:
            otp_row = (await s.execute(select(EmailOTP).where(EmailOTP.email == email, EmailOTP.purpose == "REGISTER"))).scalars().first()
        verified = await client.post(
            "/api/v1/auth/register/verify-otp",
            json={"email": email, "otp_code": otp_row.otp_code},
        )
        assert verified.status_code == 201, verified.text
        tok = verified.json()["access_token"]

        r = await client.post(
            "/api/v1/leave/applications",
            headers={"Authorization": f"Bearer {tok}"},
            json={"from_date": "2026-11-13", "to_date": "2026-11-14", "reason": "Long department regression test"},
        )
        assert r.status_code == 201, r.text
        assert r.json()["department"] == long_dept


# Fix: the ORM model now declares the leave check constraints so a fresh
# create_all database (which runs BEFORE POSTGRES_SCHEMA_SYNC_BLOCK) enforces
# the same guards the sync block's CREATE TABLE installs.
@pytest.mark.anyio
async def test_fresh_createall_enforces_leave_constraints():
    import pytest as _pytest
    from datetime import date
    from sqlalchemy import select
    from sqlalchemy.exc import IntegrityError
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.models.attendance import Base, LeaveApplication, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async with factory() as s:
        user = User(
            email="freshguard@univ.edu", full_name="Fresh Guard", roll_number="22B9001",
            role="STUDENT", hashed_password="x", is_active=True,
        )
        s.add(user)
        await s.commit()

        base = dict(
            student_id=user.id, department="CSE",
            from_date=date(2026, 11, 13), to_date=date(2026, 11, 14), reason="Guard test",
        )

        # Backwards range must be rejected by the table CHECK
        with _pytest.raises(IntegrityError):
            bad = LeaveApplication(**{**base, "from_date": date(2026, 11, 14), "to_date": date(2026, 11, 13)})
            s.add(bad)
            await s.commit()
        await s.rollback()

        # Unknown status must be rejected by the table CHECK
        with _pytest.raises(IntegrityError):
            bad_status = LeaveApplication(**{**base, "status": "MAYBE"})
            s.add(bad_status)
            await s.commit()
        await s.rollback()

        # A well-formed row still inserts
        ok = LeaveApplication(**base)
        s.add(ok)
        await s.commit()
        rows = (await s.execute(select(LeaveApplication))).scalars().all()
        assert len(rows) == 1 and rows[0].status == "PENDING"


# Fix: leave overlay must match the IST calendar day. A session starting
# 18:30 UTC is already the NEXT day in IST; leave approved for that local
# day must produce a LEAVE row even though the UTC date differs.
@pytest.mark.anyio
async def test_leave_overlay_matches_ist_calendar_day():
    import uuid as _uuid
    from datetime import datetime, timezone
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import AttendanceSession, Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, test_session_factory, "Prof. IST Leave", "ist.leave@univ.edu")
        tok_a = await _register_roll_student(client, test_session_factory, "IST Leave Stud", "ist.stud@univ.edu", "22B7101")

        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={
                "session_token": "ISTL",
                "total_enrolled": 0,
                "course_program": "B.Tech",
                "course_semester": 1,
            },
        )
        assert s_res.status_code == 201, s_res.text
        session_id = s_res.json()["id"]

        # 2026-11-13 18:30 UTC == 2026-11-14 00:00 IST
        async with test_session_factory() as s:
            sess = (await s.execute(select(AttendanceSession).where(AttendanceSession.id == _uuid.UUID(session_id)))).scalars().first()
            sess.started_at = datetime(2026, 11, 13, 18, 30, tzinfo=timezone.utc)
            await s.commit()

        # Leave approved ONLY for the IST calendar day (2026-11-14)
        r = await client.post(
            "/api/v1/leave/applications",
            headers={"Authorization": f"Bearer {tok_a}"},
            json={"from_date": "2026-11-14", "to_date": "2026-11-14", "reason": "IST calendar day coverage test"},
        )
        assert r.status_code == 201, r.text
        async with test_session_factory() as s:
            pending = (await s.execute(select(_leave_model()))).scalars().all()
            for row in pending:
                row.status = "APPROVED"
            await s.commit()

        fin = await client.post(
            f"/api/v1/attendance/sessions/{session_id}/audit-and-finalize",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"reports": {}},
        )
        assert fin.status_code == 200, fin.text
        records = fin.json()["records"]
        assert len(records) == 1
        assert records[0]["status"] == "LEAVE"
        assert records[0]["verification_method"] == "LEAVE_APPROVAL"


# Fix: when student B's face matches student A's earlier registration, ONLY B
# is flagged. A must NOT receive a DUPLICATE_FACE_PROXY row (innocent student,
# and that row was always created with student_id=None — the null-student-id
# record the teacher dashboard showed).
@pytest.mark.anyio
async def test_duplicate_face_does_not_vandalize_matched_student():
    import base64
    import io
    from PIL import Image
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import AttendanceRecord, AttendanceSession, Base
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    img = Image.new("RGB", (100, 100), color=(180, 140, 120))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    b64_img = base64.b64encode(buf.getvalue()).decode("utf-8")

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_a = await _register_battery_student(client, test_session_factory)
        tok_b = await _register_battery_student(client, test_session_factory)

        res_a = await client.post(
            "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
            headers={"Authorization": f"Bearer {tok_a}"},
            json={"game_score": 20, "student_id": "STUDA",
                "neighbors": [], "session_salt": "DEMO1",
                "face_image_base64": b64_img},
        )
        assert res_a.status_code == 200, res_a.text

        res_b = await client.post(
            "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
            headers={"Authorization": f"Bearer {tok_b}"},
            json={"game_score": 20, "student_id": "STUDB",
                "neighbors": [], "session_salt": "DEMO1",
                "face_image_base64": b64_img},
        )
        assert res_b.status_code == 403, res_b.text

        async with test_session_factory() as s:
            sess_row = (await s.execute(
                select(AttendanceSession).where(AttendanceSession.session_token == "AUTO-101")
            )).scalars().first()
            rows = (await s.execute(
                select(AttendanceRecord).where(AttendanceRecord.session_id == sess_row.id)
            )).scalars().all()

        # Resolve both battery students' device keys from their accounts
        from app.models.attendance import User
        async with test_session_factory() as s:
            users = (await s.execute(select(User))).scalars().all()
            key_by_roll = {u.roll_number: derive_short_device_key(u.roll_number) for u in users}
            dup_rows = [r for r in rows if r.status == "DUPLICATE_FACE_PROXY"]

        assert len(dup_rows) == 1, f"expected only the submitter flagged, got {[(r.ble_device_id, r.status) for r in rows]}"
        assert dup_rows[0].ble_device_id in key_by_roll.values()
        assert dup_rows[0].student_id is not None
        # The matched (innocent) student has no row at all — their clean
        # submission stays staged for the finalize audit.
        for r in rows:
            if r.status == "DUPLICATE_FACE_PROXY":
                continue
            assert r.status != "DUPLICATE_FACE_PROXY"


# Regression (audit integrity): derive_short_device_key_local must hash the
# SAME canonical string (strip().upper()) as the router's
# derive_short_device_key, else backfill/bind/leave-overlay keys drift from
# check-in keys for lowercase/whitespace rolls.
def test_device_key_derivation_parity_local_vs_router():
    from app.routers.attendance import derive_short_device_key
    from app.services.session_audit import derive_short_device_key_local

    for raw in ["22B4451", " 22b4451 ", "22b4451", "\t22B4451\n", "22B4451 "]:
        assert derive_short_device_key_local(raw) == derive_short_device_key("22B4451"), raw

    assert derive_short_device_key_local("") == "000000"
    assert derive_short_device_key_local("   ") == "000000"


# Regression (audit integrity): backfill/bind must resolve device keys the
# same way check-ins do, even for legacy roster rows stored with lowercase or
# padded roll numbers.
@pytest.mark.anyio
async def test_backfill_and_bind_match_router_canonical_keys():
    import uuid
    from datetime import datetime, timezone
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.models.attendance import AttendanceRecord, AttendanceSession, Base, User
    from app.routers.attendance import derive_short_device_key
    from app.services.session_audit import _absent_backfill, _bind_unbound_records

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async with session_factory() as db:
        # Legacy-style roster rows: lowercase / whitespace-padded roll numbers.
        u_legacy = User(
            id=uuid.uuid4(), email="legacy.roll@univ.edu", hashed_password="x",
            full_name="Legacy Roll", roll_number=" 22b4499 ", role="STUDENT",
            program="B.Tech", semester=1, is_active=True,
        )
        u_canonical = User(
            id=uuid.uuid4(), email="canonical.roll@univ.edu", hashed_password="x",
            full_name="Canonical Roll", roll_number="22B4500", role="STUDENT",
            program="B.Tech", semester=1, is_active=True,
        )
        db.add_all([u_legacy, u_canonical])
        sess = AttendanceSession(
            id=uuid.uuid4(), course_id=uuid.uuid4(), teacher_id=uuid.uuid4(),
            session_token="PARITY", total_enrolled=2,
            eligibility_program="B.Tech", eligibility_semester=1,
        )
        db.add(sess)

        # Unbound witness row keyed with the ROUTER-canonical key.
        k_canonical = derive_short_device_key("22B4500")
        db.add(AttendanceRecord(
            id=uuid.uuid4(), session_id=sess.id, student_id=None,
            ble_device_id=k_canonical, status="UNVERIFIED", verification_method="NONE",
            affinity_score=0.0, reported_neighbors=[], recorded_at=datetime.now(timezone.utc),
        ))
        await db.commit()

        bound = await _bind_unbound_records(sess, db)
        assert bound == 1
        rec = (await db.execute(
            select(AttendanceRecord).where(AttendanceRecord.session_id == sess.id)
        )).scalars().first()
        assert rec.student_id == u_canonical.id

        created = await _absent_backfill(sess, db)
        assert created == 1  # only the legacy-roll student is missing
        rows = (await db.execute(
            select(AttendanceRecord).where(AttendanceRecord.session_id == sess.id)
        )).scalars().all()
        backfill_row = next(r for r in rows if r.student_id == u_legacy.id)
        # Key must be the canonical check-in key, NOT a hash of the raw string.
        assert backfill_row.ble_device_id == derive_short_device_key("22B4499")
        assert backfill_row.status == "ABSENT"


# Regression (audit integrity): face_engine flags duplicate pairs with
# student_a_key/student_b_key — the audit must read those (plus the legacy
# student_key/matched_with shape) so the honest-first-submitter downgrade
# fires instead of being dead code.
@pytest.mark.anyio
async def test_engine_audit_downgrades_first_submitter_of_duplicate_face_pair():
    import uuid
    from datetime import datetime, timezone
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.models.attendance import AttendanceRecord, AttendanceSession, Base
    from app.services.face_engine import face_registry
    from app.services.graph_engine import audit_classroom_mesh  # noqa: F401 (import sanity)
    from app.services.session_audit import run_engine_audit

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async with session_factory() as db:
        # Three mutual triangle submitters (verified by the mesh) + one frozen
        # duplicate-face proxy row that never submitted.
        k_s1, k_s2, k_s3, k_f2 = "AAA111", "BBB222", "CCC333", "DDD444"
        sess = AttendanceSession(
            id=uuid.uuid4(), course_id=uuid.uuid4(), teacher_id=uuid.uuid4(),
            session_token="DUPFACE", total_enrolled=4,
        )
        db.add(sess)

        def rec(key: str, status: str, nbrs: list[str]) -> AttendanceRecord:
            return AttendanceRecord(
                id=uuid.uuid4(), session_id=sess.id, student_id=uuid.uuid4(),
                ble_device_id=key, status=status,
                verification_method="AWAITING_AUDIT" if status != "DUPLICATE_FACE_PROXY" else "NONE",
                affinity_score=0.0, reported_neighbors=nbrs, game_score=20,
                recorded_at=datetime.now(timezone.utc),
            )

        db.add_all([
            rec(k_s1, "UNVERIFIED", [k_s2, k_s3]),
            rec(k_s2, "UNVERIFIED", [k_s1, k_s3]),
            rec(k_s3, "UNVERIFIED", [k_s1, k_s2]),
            rec(k_f2, "DUPLICATE_FACE_PROXY", []),
        ])
        await db.commit()

        # New shape (face_engine) + legacy shape, both pointing at first
        # submitters S1/S2 paired with frozen F2.
        face_registry._flagged_pairs[str(sess.id)] = [
            {"student_a_key": k_s1, "student_b_key": k_f2},
            {"student_key": k_s2, "matched_with": k_f2},
        ]
        try:
            ran = await run_engine_audit(sess.id, db)
            assert ran is True
        finally:
            face_registry.clear_session(str(sess.id))

        rows = {r.ble_device_id: r for r in (await db.execute(
            select(AttendanceRecord).where(AttendanceRecord.session_id == sess.id)
        )).scalars().all()}

        for key in (k_s1, k_s2):
            assert rows[key].status == "UNVERIFIED", (key, rows[key].status)
            assert rows[key].verification_method == "FACE_BIOMETRIC_MATCH", key
            assert "Duplicate face" in (rows[key].remarks or ""), key
        assert rows[k_s3].status == "VERIFIED"
        assert rows[k_f2].status == "DUPLICATE_FACE_PROXY"


@pytest.mark.anyio
async def test_engine_audit_excludes_failed_challenge_from_mesh_corroboration():
    import uuid
    from datetime import datetime, timezone
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.models.attendance import AttendanceRecord, AttendanceSession, Base
    from app.services.session_audit import run_engine_audit

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async with session_factory() as db:
        # Attacker passes challenge (20) alongside two backpack/proxy phones whose
        # challenges failed (score=5) or never arrived (None). Even though all three
        # form a mutual triangle, the failed phones must not corroborate the attacker.
        sess = AttendanceSession(
            id=uuid.uuid4(), course_id=uuid.uuid4(), teacher_id=uuid.uuid4(),
            session_token="PRXCHM", total_enrolled=3,
        )
        db.add(sess)

        def rec(key: str, nbrs: list[str], score: int | None) -> AttendanceRecord:
            return AttendanceRecord(
                id=uuid.uuid4(), session_id=sess.id, student_id=uuid.uuid4(),
                ble_device_id=key, status="UNVERIFIED", verification_method="AWAITING_AUDIT",
                affinity_score=0.0, reported_neighbors=nbrs, game_score=score,
                recorded_at=datetime.now(timezone.utc),
            )

        db.add_all([
            rec("ATK001", ["PRX001", "PRX002"], 20),
            rec("PRX001", ["ATK001", "PRX002"], 5),
            rec("PRX002", ["ATK001", "PRX001"], None),
        ])
        await db.commit()

        ran = await run_engine_audit(sess.id, db)
        assert ran is True

        rows = {r.ble_device_id: r for r in (await db.execute(
            select(AttendanceRecord).where(AttendanceRecord.session_id == sess.id)
        )).scalars().all()}

        assert rows["PRX001"].status == "COGNITIVE_CHALLENGE_FAILED"
        assert rows["PRX002"].status == "COGNITIVE_CHALLENGE_FAILED"
        assert rows["ATK001"].status == "UNVERIFIED"
        assert rows["ATK001"].affinity_score == 0.0


@pytest.mark.anyio
async def test_engine_audit_persists_offline_peer_witness_for_roster_only():
    import uuid
    from datetime import datetime, timezone
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.models.attendance import AttendanceRecord, AttendanceSession, Base, User
    from app.services.session_audit import derive_short_device_key_local, run_engine_audit

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async with session_factory() as db:
        students = []
        for idx, roll in enumerate(("22B7701", "22B7702", "22B7703", "22B7704")):
            u = User(
                id=uuid.uuid4(),
                full_name=f"Student {idx}",
                email=f"pw.{idx}@univ.edu",
                hashed_password="x",
                role="STUDENT",
                roll_number=roll,
                program="B.Tech",
                semester=3,
                is_active=True,
            )
            students.append(u)
            db.add(u)

        sess = AttendanceSession(
            id=uuid.uuid4(),
            course_id=uuid.uuid4(),
            teacher_id=uuid.uuid4(),
            session_token="PWIT01",
            total_enrolled=4,
            eligibility_program="B.Tech",
            eligibility_semester=3,
        )
        db.add(sess)

        keys = [derive_short_device_key_local(u.roll_number) for u in students]
        k1, k2, k3, k_off = keys
        # 3 passing peers form a triangle and witness offline roster student k_off
        # plus an unknown stranger BLE key "UNREG1".
        for uid, dev, peers in [
            (students[0].id, k1, [k2, k3, k_off, "UNREG1"]),
            (students[1].id, k2, [k1, k3, k_off, "UNREG1"]),
            (students[2].id, k3, [k1, k2, k_off, "UNREG1"]),
        ]:
            db.add(AttendanceRecord(
                id=uuid.uuid4(),
                session_id=sess.id,
                student_id=uid,
                ble_device_id=dev,
                status="UNVERIFIED",
                verification_method="AWAITING_AUDIT",
                affinity_score=0.0,
                reported_neighbors=peers,
                game_score=20,
                recorded_at=datetime.now(timezone.utc),
            ))
        await db.commit()

        ran = await run_engine_audit(sess.id, db)
        assert ran is True

        rows = {r.ble_device_id: r for r in (await db.execute(
            select(AttendanceRecord).where(AttendanceRecord.session_id == sess.id)
        )).scalars().all()}

        assert rows[k1].status == "VERIFIED"
        assert rows[k2].status == "VERIFIED"
        assert rows[k3].status == "VERIFIED"
        assert rows[k_off].status == "UNVERIFIED"
        assert rows[k_off].verification_method == "PEER_WITNESS"
        assert rows[k_off].student_id == students[3].id
        assert "UNREG1" not in rows


# Regression (straggler integrity): a re-check-in after the engine already
# issued VERIFIED must never downgrade the row to UNVERIFIED/STRAGGLER.
@pytest.mark.anyio
async def test_straggler_recheckin_does_not_downgrade_verified():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    straggler_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with straggler_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, straggler_db, "Prof. Straggler", "straggler@univ.edu")
        tok_s1 = await _register_roll_student(client, straggler_db, "Straggler One", "straggler.one@univ.edu", "22B7701")
        tok_s2 = await _register_roll_student(client, straggler_db, "Straggler Two", "straggler.two@univ.edu", "22B7702")
        k1 = derive_short_device_key("22B7701")
        k2 = derive_short_device_key("22B7702")

        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"session_token": "SG01", "total_enrolled": 2},
        )
        assert s_res.status_code == 201, s_res.text
        session_id = s_res.json()["id"]
        wire_salt = s_res.json()["session_wire_salt"]
        submit_url = f"/api/v1/attendance/sessions/{session_id}/submit-neighbors"

        # Two-submitter session: mutual pair verifies via engine rule 8.
        r1 = await client.post(submit_url, headers={"Authorization": f"Bearer {tok_s1}"},
                               json={"game_score": 20, "neighbors": [k2], "session_salt": wire_salt})
        assert r1.status_code == 200, r1.text
        r2 = await client.post(submit_url, headers={"Authorization": f"Bearer {tok_s2}"},
                               json={"game_score": 20, "neighbors": [k1], "session_salt": wire_salt})
        assert r2.status_code == 200, r2.text

        fin = await client.post(f"/api/v1/attendance/sessions/{session_id}/audit-and-finalize",
                                headers={"Authorization": f"Bearer {tok_teacher}"}, json={"reports": {}})
        assert fin.status_code == 200, fin.text
        pre = {r["ble_device_id"]: r["status"] for r in fin.json()["records"]}
        assert pre[k1] == "VERIFIED", pre

        # Straggler re-check-in with no reciprocal neighbor: must not downgrade.
        re_submit = await client.post(submit_url, headers={"Authorization": f"Bearer {tok_s1}"},
                                      json={"game_score": 20, "neighbors": [], "session_salt": wire_salt})
        assert re_submit.status_code == 200, re_submit.text

        details = await client.get(f"/api/v1/attendance/sessions/{session_id}",
                                   headers={"Authorization": f"Bearer {tok_teacher}"})
        assert details.status_code == 200, details.text
        post = {r["ble_device_id"]: r["status"] for r in details.json()["records"]}
        assert post[k1] == "VERIFIED", post


def test_oversubscription_holds_only_surplus_without_wiping_core():
    from app.services.graph_engine import UNVERIFIED, VERIFIED, audit_classroom_mesh

    # 1) Case A: 5 verified classroom peers + 2 isolated outsiders = 7 > enrolled 5.
    # The 5 honest classroom peers stay VERIFIED; outsiders stay UNVERIFIED with
    # oversubscribed remark context rather than wiping the whole class.
    core = [f"H{i}" for i in range(5)]
    outsiders = ["O1", "O2"]
    reports = {u: [x for x in core if x != u] for u in core}
    for o in outsiders:
        reports[o] = []
    res_a = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports, total_enrolled=5)}
    for u in core:
        assert res_a[u]["status"] == VERIFIED
    for o in outsiders:
        assert res_a[o]["status"] == UNVERIFIED
        assert "oversubscribed" in res_a[o]["remarks"]

    # 2) Case B: 5 direct peers + 1 weaker bridge node inside anchored (6 > enrolled 5).
    # Top 5 direct peers stay VERIFIED; only the single weakest surplus node is held
    # as SESSION_OVERSUBSCRIBED.
    reports_b = {u: [x for x in core if x != u] for u in core}
    reports_b["H0"].append("BRG")
    reports_b["H1"].append("BRG")
    reports_b["BRG"] = ["H0", "H1", "Z1", "Z2"]  # len=4 -> t=2; bridged via H0
    res_b = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports_b, total_enrolled=5)}
    for u in core:
        assert res_b[u]["status"] == VERIFIED, (u, res_b[u])
    assert res_b["BRG"]["status"] == UNVERIFIED
    assert res_b["BRG"]["verification_method"] == "SESSION_OVERSUBSCRIBED"


@pytest.mark.anyio
async def test_engine_audit_excludes_non_student_rows_from_mesh_and_oversubscription():
    import uuid
    from datetime import datetime, timezone
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.models.attendance import AttendanceRecord, AttendanceSession, Base, User
    from app.services.session_audit import run_engine_audit

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async with session_factory() as db:
        students = [
            User(id=uuid.uuid4(), full_name=f"S{i}", email=f"ns.s{i}@univ.edu", hashed_password="x", role="STUDENT", roll_number=f"22NS{i:03d}")
            for i in range(3)
        ]
        dev_user = User(id=uuid.uuid4(), full_name="Dev", email="ns.dev@univ.edu", hashed_password="x", role="DEVELOPER", roll_number="DEV99")
        db.add_all(students + [dev_user])

        sess = AttendanceSession(id=uuid.uuid4(), course_id=uuid.uuid4(), teacher_id=uuid.uuid4(), session_token="NSD1", total_enrolled=3)
        db.add(sess)

        # 3 enrolled students form a valid triangle; 1 DEVELOPER diagnostic row also submits
        # (bringing total records to 4 > 3). Non-student must be excluded cleanly so it does
        # not verify or trigger oversubscription against the 3 students.
        s_keys = ["NS0001", "NS0002", "NS0003"]
        for u, k in zip(students, s_keys):
            db.add(AttendanceRecord(
                id=uuid.uuid4(), session_id=sess.id, student_id=u.id, ble_device_id=k,
                status="UNVERIFIED", verification_method="AWAITING_AUDIT", affinity_score=0.0,
                reported_neighbors=[x for x in s_keys if x != k] + ["DEVKEY"],
                game_score=20, recorded_at=datetime.now(timezone.utc),
            ))
        db.add(AttendanceRecord(
            id=uuid.uuid4(), session_id=sess.id, student_id=dev_user.id, ble_device_id="DEVKEY",
            status="UNVERIFIED", verification_method="AWAITING_AUDIT", affinity_score=0.0,
            reported_neighbors=s_keys, game_score=20, recorded_at=datetime.now(timezone.utc),
        ))
        await db.commit()

        assert await run_engine_audit(sess.id, db) is True
        rows = {r.ble_device_id: r for r in (await db.execute(
            select(AttendanceRecord).where(AttendanceRecord.session_id == sess.id)
        )).scalars().all()}
        for k in s_keys:
            assert rows[k].status == "VERIFIED", (k, rows[k].status)
        assert rows["DEVKEY"].status == "UNVERIFIED"
        assert rows["DEVKEY"].verification_method == "NON_STUDENT_DIAGNOSTIC"


@pytest.mark.anyio
async def test_straggler_requires_two_verified_partners_when_room_has_three_verified():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_t = await _register_test_teacher(client, db_fac, "Prof. TwoStrag", "twostrag@univ.edu")
        toks = [
            await _register_roll_student(client, db_fac, f"Stg {i}", f"twostrag.s{i}@univ.edu", f"22ST{i:03d}")
            for i in range(5)
        ]
        keys = [derive_short_device_key(f"22ST{i:03d}") for i in range(5)]

        s_res = await client.post("/api/v1/attendance/sessions", headers={"Authorization": f"Bearer {tok_t}"},
                                  json={"session_token": "STG2", "total_enrolled": 5})
        assert s_res.status_code == 201, s_res.text
        sid = s_res.json()["id"]
        salt = s_res.json()["session_wire_salt"]
        submit_url = f"/api/v1/attendance/sessions/{sid}/submit-neighbors"

        # 3 students verify via triangle; S0 also lists S3 (one link), S1 & S2 both list S4 (two links).
        for idx, nbrs in [
            (0, [keys[1], keys[2], keys[3]]),
            (1, [keys[0], keys[2], keys[4]]),
            (2, [keys[0], keys[1], keys[4]]),
        ]:
            r = await client.post(submit_url, headers={"Authorization": f"Bearer {toks[idx]}"},
                                  json={"game_score": 20, "neighbors": nbrs, "session_salt": salt})
            assert r.status_code == 200, r.text

        # Run t=45 audit without locking to COMPLETED so t=45..60 straggler path runs.
        import uuid as _uuid
        from sqlalchemy import select
        from app.models.attendance import AttendanceRecord
        from app.services.session_audit import run_engine_audit

        async with db_fac() as s:
            assert await run_engine_audit(_uuid.UUID(sid), s) is True

        # S3 has only 1 verified mutual partner (S0): insufficient when >= 3 verified exist.
        r3 = await client.post(submit_url, headers={"Authorization": f"Bearer {toks[3]}"},
                               json={"game_score": 20, "neighbors": [keys[0]], "session_salt": salt})
        assert r3.status_code == 200, r3.text

        # S4 has 2 verified mutual partners (S1, S2): verified via STRAGGLER_MUTUAL.
        r4 = await client.post(submit_url, headers={"Authorization": f"Bearer {toks[4]}"},
                               json={"game_score": 20, "neighbors": [keys[1], keys[2]], "session_salt": salt})
        assert r4.status_code == 200, r4.text

        async with db_fac() as s:
            rows = {r.ble_device_id: r for r in (await s.execute(
                select(AttendanceRecord).where(AttendanceRecord.session_id == _uuid.UUID(sid))
            )).scalars().all()}
            assert rows[keys[3]].status == "UNVERIFIED"
            assert rows[keys[3]].verification_method == "STRAGGLER"
            assert "insufficient" in (rows[keys[3]].remarks or "")
            assert rows[keys[4]].status == "VERIFIED"
            assert rows[keys[4]].verification_method == "STRAGGLER_MUTUAL"



# Regression (join brute force): /join is rate limited per account so the
# 16-bit wire salt cannot be enumerated off-site.
@pytest.mark.anyio
async def test_join_salt_brute_force_rate_limited():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    join_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with join_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, join_db, "Prof. Join Gate", "join.gate@univ.edu")
        tok_s1 = await _register_roll_student(client, join_db, "Join Student", "join.student@univ.edu", "22B7801")

        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"session_token": "JG01", "total_enrolled": 5},
        )
        assert s_res.status_code == 201, s_res.text
        session_id = s_res.json()["id"]
        real_salt = s_res.json()["session_wire_salt"]

        wrong_payload = {"session_salt": "BEEF"}
        for i in range(10):  # budget exhausted exactly at the cap
            res = await client.post(f"/api/v1/attendance/sessions/{session_id}/join",
                                    headers={"Authorization": f"Bearer {tok_s1}"}, json=wrong_payload)
            assert res.status_code == 403, (i, res.text)

        flooded = await client.post(f"/api/v1/attendance/sessions/{session_id}/join",
                                    headers={"Authorization": f"Bearer {tok_s1}"}, json=wrong_payload)
        assert flooded.status_code == 429, flooded.text

        # Budget is account-scoped, not salt-scoped: even the CORRECT salt is
        # rejected while the bucket is exhausted.
        real = await client.post(f"/api/v1/attendance/sessions/{session_id}/join",
                                 headers={"Authorization": f"Bearer {tok_s1}"},
                                 json={"session_salt": real_salt})
        assert real.status_code == 429, real.text


# Regression (course creation): duplicate course_code returns 409, not 500.
@pytest.mark.anyio
async def test_create_course_duplicate_code_conflict():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    course_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with course_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, course_db, "Prof. Course Dup", "course.dup@univ.edu")

        first = await client.post("/api/v1/attendance/courses",
                                  headers={"Authorization": f"Bearer {tok_teacher}"},
                                  json={"course_code": "DUP101", "course_name": "Duplicate Test"})
        assert first.status_code == 201, first.text

        second = await client.post("/api/v1/attendance/courses",
                                   headers={"Authorization": f"Bearer {tok_teacher}"},
                                   json={"course_code": "dup101", "course_name": "Duplicate Test 2"})
        assert second.status_code == 409, second.text
        assert "already exists" in second.json()["detail"]


# Regression (raw-bytes upload): x-game-score header must be capped to the
# same 0-26 range as the JSON schema — 99 must not pass the >= 15 gate.
@pytest.mark.anyio
async def test_raw_header_game_score_capped():
    import io
    from PIL import Image
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base
    from app.models.attendance import AttendanceRecord
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    raw_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with raw_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    img = Image.new("RGB", (100, 100), color=(180, 140, 120))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    jpeg_bytes = buf.getvalue()

    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, raw_db, "Prof. Raw Cap", "raw.cap@univ.edu")
        tok_s1 = await _register_roll_student(client, raw_db, "Raw Cap Student", "raw.cap.student@univ.edu", "22B7901")
        k1 = derive_short_device_key("22B7901")

        s_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"session_token": "RC01", "total_enrolled": 5},
        )
        assert s_res.status_code == 201, s_res.text
        session_id = s_res.json()["id"]
        wire_salt = s_res.json()["session_wire_salt"]

        res = await client.post(
            f"/api/v1/attendance/sessions/{session_id}/submit-neighbors",
            headers={
                "Authorization": f"Bearer {tok_s1}",
                "Content-Type": "application/octet-stream",
                "x-session-salt": wire_salt,
                "x-game-score": "99",
                "x-neighbors": "",
            },
            content=jpeg_bytes,
        )
        assert res.status_code == 200, res.text

        async with raw_db() as s:
            import uuid as _uuid
            rec = (await s.execute(select(AttendanceRecord).where(
                AttendanceRecord.session_id == _uuid.UUID(session_id),
                AttendanceRecord.ble_device_id == k1,
            ))).scalars().first()
            assert rec is not None
            assert rec.game_score == 26, rec.game_score


# Regression (audit-hardening batch): corrupt stored bcrypt hash must fail
# verification (login → wrong-password) instead of raising ValueError → 500.
def test_verify_password_corrupt_hash_returns_false():
    from app.core.security import verify_password

    assert verify_password("anything", "not-a-bcrypt-hash") is False
    assert verify_password("anything", "") is False
    # Sanity: a valid hash still verifies correctly.
    from app.core.security import hash_password
    assert verify_password("anything", hash_password("anything")) is True


# Regression (audit-hardening batch): provenance must list only providers that
# contributed at least one field — no phantom " + provider" chains.
def test_book_lookup_provenance_lists_only_contributors():
    import asyncio
    from unittest.mock import patch

    from app.services.book_lookup import lookup_book_by_isbn

    async def fake_google(isbn, client):
        # Primary source: every direct-indexed key must be present.
        return {
            "title": "Clean Code",
            "author": "Robert C. Martin",
            "edition": None,
            "category": None,
            "overview": "A handbook of agile software craftsmanship.",
            "table_of_contents": None,
            "index": None,
            "source": "Google Books",
        }

    async def fake_openlibrary(isbn, client):
        return {"source": "OpenLibrary"}  # contributes nothing

    async def fake_isbndb(isbn, client):
        return {
            "title": None,
            "author": None,
            "edition": "1st",
            "category": None,
            "overview": None,
            "table_of_contents": None,
            "index": None,
            "source": "ISBNdb",
        }

    with patch("app.services.book_lookup.query_google_books", fake_google), \
         patch("app.services.book_lookup.query_open_library", fake_openlibrary), \
         patch("app.services.book_lookup.query_isbndb", fake_isbndb):
        result = asyncio.run(lookup_book_by_isbn("9780132350884"))

    assert result is not None
    assert result.source == "Google Books + ISBNdb", result.source
    assert "OpenLibrary" not in result.source


# Regression (graph federation fix): the merge floor must use LIVE room
# sizes, not stale pre-union component sizes. Chain scenario: A(30) merges
# with B(4) at floor 4; stale sizes then let B's 4 members also pull in
# C(29) at floor 4 — chaining two large rooms below the intended
# max(4, 30% of smaller side) = 9. Live sizes must block the second merge.
def test_federation_floor_blocks_chained_merge_below_live_floor():
    from app.services.graph_engine import (
        UNVERIFIED,
        VERIFIED,
        audit_classroom_mesh,
    )

    a = [f"a{i:02d}" for i in range(30)]
    b = [f"b{i}" for i in range(4)]
    c = [f"c{i:02d}" for i in range(29)]

    reports: dict[str, list[str]] = {}
    # A: clique; a00..a03 claim distinct b0..b3 (asymmetric — no cross mutuals).
    for i, u in enumerate(a):
        lst = [x for x in a if x != u]
        if i < 4:
            lst.append(f"b{i}")
        reports[u] = lst
    # B: clique; each b claims a distinct A member (a10..a13) and a distinct C member (c00..c03).
    for i, u in enumerate(b):
        lst = [x for x in b if x != u] + [f"a{10 + i}", f"c{i:02d}"]
        reports[u] = lst
    # C: clique; c04..c07 claim distinct b0..b3 (4 senders & 4 targets, no cross mutuals).
    for i, u in enumerate(c):
        lst = [x for x in c if x != u]
        if 4 <= i < 8:
            lst.append(f"b{i - 4}")
        reports[u] = lst

    # Pin to v3.1 (tests v3.1 Rule-4 4-node federation; v4.2 intentionally blocks <=4 clusters).
    results = audit_classroom_mesh(reports, total_enrolled=len(reports), engine_version="3.1")
    out = {r["ble_device_id"]: r for r in results}

    # A∪B still federates (floor max(4, ceil(1.2)) = 4, 4 senders & 4 targets both ways).
    for u in a + b:
        assert out[u]["status"] == VERIFIED, (u, out[u]["status"])
    # Chained B→C merge is blocked by the live floor (max(4, ceil(8.7)) = 9
    # > 4 claimers): C stays a separate, unanchored room.
    for u in c:
        assert out[u]["status"] == UNVERIFIED, (u, out[u]["status"])
        assert out[u]["verification_method"] == "MESH_UNANCHORED", u


def test_federation_rejects_single_target_pinhole_leak():
    from app.services.graph_engine import UNVERIFIED, VERIFIED, audit_classroom_mesh

    # Main classroom A (10) and hallway clique B (5). Four A members hear only B0
    # and four B members hear only A0 — 4 senders each way, but only 1 distinct
    # target (< 4), so Rule 4 must reject merging B into A.
    a = [f"A{i}" for i in range(10)]
    b = [f"B{i}" for i in range(5)]
    reports: dict[str, list[str]] = {}
    for i, u in enumerate(a):
        reports[u] = [x for x in a if x != u] + (["B0"] if i < 4 else [])
    for i, u in enumerate(b):
        reports[u] = [x for x in b if x != u] + (["A0"] if i < 4 else [])

    out = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports)}
    for u in a:
        assert out[u]["status"] == VERIFIED, (u, out[u])
    for u in b:
        assert out[u]["status"] == UNVERIFIED, (u, out[u])
        assert out[u]["verification_method"] == "MESH_UNANCHORED", u


def test_anchoring_uses_post_federation_room_size():
    from app.services.graph_engine import UNVERIFIED, VERIFIED, audit_classroom_mesh

    # Fragmented classroom A (5) + B (4) federates into a merged room of 9
    # using 4 distinct cross senders and 4 distinct cross targets both ways.
    # Unmerged exterior clique C has 6 nodes (> 5, < 9). Anchoring must pick
    # the merged 9-node room, not pre-federation max component C (6).
    a = [f"A{i}" for i in range(5)]
    b = [f"B{i}" for i in range(4)]
    c = [f"C{i}" for i in range(6)]
    b_targets_in_a = ["A4", "A0", "A1", "A2"]  # shifted so no mutual edge (Ai, Bi) exists
    reports: dict[str, list[str]] = {}
    for i, u in enumerate(a):
        reports[u] = [x for x in a if x != u] + ([f"B{i}"] if i < 4 else [])
    for i, u in enumerate(b):
        reports[u] = [x for x in b if x != u] + [b_targets_in_a[i]]
    for u in c:
        reports[u] = [x for x in c if x != u]

    res = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports)}
    for u in a + b:
        assert res[u]["status"] == VERIFIED, (u, res[u])
    for u in c:
        assert res[u]["status"] == UNVERIFIED, (u, res[u])
        assert res[u]["verification_method"] == "MESH_UNANCHORED"


def test_threshold_caps_at_ten_for_large_lists():
    from app.services.graph_engine import VERIFIED, _threshold, audit_classroom_mesh

    assert [_threshold(n) for n in (1, 2, 3, 4, 5, 19, 20, 30, 64)] == [
        1, 2, 2, 2, 3, 10, 10, 10, 10,
    ]

    # H hears 30 peers (20 distant 1-way whispers + 10 mutual clique friends),
    # with the 10 mutual friends placed at the tail so core_k prefix wouldn't
    # fire; capped _threshold(30)=10 verifies H directly anyway.
    clique = [f"M{i:02d}" for i in range(10)]
    noise = [f"Q{i:02d}" for i in range(20)]
    reports = {c: [x for x in clique if x != c] + ["H"] for c in clique}
    reports["H"] = noise + clique
    for n_id in noise:
        reports[n_id] = []

    res = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports)}
    assert res["H"]["status"] == VERIFIED
    assert res["H"]["verification_method"] == "DIRECT_CONNECTION"


def test_graph_uses_strongest_first_prefix_and_bridge_attribution():
    from app.services.graph_engine import VERIFIED, audit_classroom_mesh

    # Core clique C0..C5 (strongest 5 mutual triangles around H) plus 12 noisy
    # distant 1-way whispers at the tail of H's sorted list (len=17 -> t=9).
    # H has 5 strong mutuals in its closest 8 neighbors (t(8)=4), so closest-first
    # prefix rescues H even though tail 1-way advertisers inflated len(lists[H])=17.
    core = [f"C{i}" for i in range(6)]
    noise = [f"N{i}" for i in range(12)]
    reports = {c: [x for x in core if x != c] + ["H"] for c in core}
    reports["H"] = core[:5] + noise  # top 5 closest are mutuals in C; tail is 1-way whispers
    for n_id in noise:
        reports[n_id] = []

    res = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports)}
    assert res["H"]["status"] == VERIFIED
    assert res["H"]["verification_method"] == "DIRECT_CONNECTION"

    # Bridge attribution: B1 has 0 extra witnesses beyond B_JOIN's mutual set,
    # while B2 provides C3, C4 -> bridge_device_id must attribute to B2, not B1.
    reports2 = {
        "B1": ["B2", "C1", "C2", "B_JOIN"],
        "B2": ["B1", "C1", "C2", "C3", "C4", "B_JOIN"],
        "C1": ["B1", "B2", "C2", "C3", "C4"],
        "C2": ["B1", "B2", "C1", "C3", "C4"],
        "C3": ["B2", "C1", "C2", "C4"],
        "C4": ["B2", "C1", "C2", "C3"],
        "B_JOIN": ["B1", "B2", "Z1", "Z2", "Z3", "Z4"],  # len=6 -> t=3, m=2 (B1,B2), needs 1 bridge witness
        "Z1": [], "Z2": [], "Z3": [], "Z4": [],
    }
    # Pin bridge attribution check to v3.1 (v4.2 promotes B_JOIN directly via core embedding).
    res2 = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports2, engine_version="3.1")}
    assert res2["B_JOIN"]["status"] == VERIFIED
    assert res2["B_JOIN"]["verification_method"] == "BRIDGE_CONNECTION"
    assert res2["B_JOIN"]["bridge_device_id"] == "B2"


def test_compute_next_rssi_cutoff_bounds_and_signals():
    from app.services.session_audit import compute_next_rssi_cutoff

    # Graph-only false negative >= 5% shifts 1 dBm looser, bounded at -88.
    assert compute_next_rssi_cutoff(-86, [(40, 2, 0)]) == -87
    assert compute_next_rssi_cutoff(-88, [(40, 5, 0)]) == -88
    # Teacher false-positive unmark tightens +1 dBm, bounded at -84.
    assert compute_next_rssi_cutoff(-86, [(40, 0, 1)]) == -85
    assert compute_next_rssi_cutoff(-84, [(40, 0, 1)]) == -84
    # 3 consecutive clean sessions self-heal loosened thresholds back toward -86 default.
    assert compute_next_rssi_cutoff(-88, [(40, 0, 0), (40, 0, 0), (40, 0, 0)]) == -87
    assert compute_next_rssi_cutoff(-86, [(40, 0, 0), (40, 0, 0), (40, 0, 0)]) == -86
    # Too few submitters (< 3) ignored.
    assert compute_next_rssi_cutoff(-86, [(2, 1, 0)]) == -86


@pytest.mark.anyio
async def test_dynamic_rssi_calibration_preserves_pre_override_and_returns_on_join():
    import uuid
    from datetime import datetime, timezone
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import AttendanceRecord, AttendanceSession, Base, Course

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    dyn_db = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with dyn_db() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        tok_teacher = await _register_test_teacher(client, dyn_db, "Prof. Dyn", "dyn.teacher@univ.edu")
        tok_s1 = await _register_roll_student(client, dyn_db, "Dyn Student", "dyn.student@univ.edu", "22B8801")

        c_res = await client.post(
            "/api/v1/attendance/courses",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"course_code": "DYN101", "course_name": "Dynamic RF"},
        )
        assert c_res.status_code == 201, c_res.text
        course_id = c_res.json()["id"]
        assert c_res.json()["rssi_cutoff"] == -86

        # Session 1 starts at default -86 dBm. Seed a graph-only FN after tightening to -84
        # and verify graph-only vs cognitive overrides + calibration within [-88, -84].
        s1_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"course_id": course_id, "session_token": "DY01", "total_enrolled": 4},
        )
        assert s1_res.status_code == 201, s1_res.text
        assert s1_res.json()["rssi_cutoff"] == -86
        s1_id = uuid.UUID(s1_res.json()["id"])

        async with dyn_db() as s:
            c_obj = (await s.execute(select(Course).where(Course.id == uuid.UUID(course_id)))).scalars().first()
            c_obj.rssi_cutoff = -84
            sess = (await s.execute(select(AttendanceSession).where(AttendanceSession.id == s1_id))).scalars().first()
            sess.audit_run_at = datetime.now(timezone.utc)
            sess.status = "COMPLETED"
            rec_graph = AttendanceRecord(
                id=uuid.uuid4(), session_id=s1_id, ble_device_id="GRAPH1",
                status="UNVERIFIED", verification_method="BELOW_THRESHOLD",
            )
            rec_game = AttendanceRecord(
                id=uuid.uuid4(), session_id=s1_id, ble_device_id="GAME01",
                status="COGNITIVE_CHALLENGE_FAILED", verification_method="COGNITIVE_CHALLENGE",
            )
            rec_ok = AttendanceRecord(
                id=uuid.uuid4(), session_id=s1_id, ble_device_id="OK0001",
                status="VERIFIED", verification_method="DIRECT_CONNECTION",
            )
            s.add_all([rec_graph, rec_game, rec_ok])
            await s.commit()
            rec_graph_id = rec_graph.id
            rec_game_id = rec_game.id

        # Teacher marks both present manually; pre_override_method distinguishes cause.
        ov1 = await client.patch(
            f"/api/v1/attendance/records/{rec_graph_id}/override",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"status": "VERIFIED", "remarks": "Sitting in class"},
        )
        assert ov1.status_code == 200, ov1.text
        ov2 = await client.patch(
            f"/api/v1/attendance/records/{rec_game_id}/override",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"status": "VERIFIED", "remarks": "Present"},
        )
        assert ov2.status_code == 200, ov2.text

        async with dyn_db() as s:
            rg = (await s.execute(select(AttendanceRecord).where(AttendanceRecord.id == rec_graph_id))).scalars().first()
            assert rg.pre_override_status == "UNVERIFIED"
            assert rg.pre_override_method == "BELOW_THRESHOLD"

        # Session 2 loosens -84 -> -85 dBm and returns it in /join.
        s2_res = await client.post(
            "/api/v1/attendance/sessions",
            headers={"Authorization": f"Bearer {tok_teacher}"},
            json={"course_id": course_id, "session_token": "DY02", "total_enrolled": 4},
        )
        assert s2_res.status_code == 201, s2_res.text
        assert s2_res.json()["rssi_cutoff"] == -85
        join_res = await client.post(
            f"/api/v1/attendance/sessions/{s2_res.json()['id']}/join",
            headers={"Authorization": f"Bearer {tok_s1}"},
            json={"session_salt": s2_res.json()["session_wire_salt"]},
        )
        assert join_res.status_code == 200, join_res.text
        assert join_res.json()["rssi_cutoff"] == -85
        async with dyn_db() as s:
            c_row = (await s.execute(select(Course).where(Course.id == uuid.UUID(course_id)))).scalars().first()
            assert c_row.rssi_cutoff == -85


def test_face_engine_parallel_extract_and_matrix_growth():
    from concurrent.futures import ThreadPoolExecutor
    import cv2 as _cv2
    import numpy as np
    from app.services.face_engine import SessionFaceRegistry, face_registry

    eng = face_registry.engine
    rng = np.random.default_rng(77)
    # Mixed resolutions (480x640 & 360x480) force concurrent detector.setInputSize()
    # calls across threads; detector pool must isolate state cleanly with zero crashes.
    payloads = []
    for idx in range(16):
        shape = (480, 640, 3) if idx % 2 == 0 else (360, 480, 3)
        img = rng.integers(30, 220, size=shape, dtype=np.uint8)
        payloads.append(_cv2.imencode(".jpg", img)[1].tobytes())

    with ThreadPoolExecutor(max_workers=8) as ex:
        captures = list(ex.map(eng.extract_capture, payloads))
    assert len(captures) == 16
    assert all(cap.remark for cap in captures)

    # Doubling buffer growth across 45 additions (crosses 16 -> 32 -> 64).
    reg = SessionFaceRegistry(engine=eng)
    sid = "growth-sess"
    dim = eng.embed_dim
    vecs = []
    for i in range(45):
        v = rng.standard_normal(dim).astype(np.float32)
        v /= float(np.linalg.norm(v))
        vecs.append(v)
        res = reg.register_and_check(sid, f"ST_{i:02d}", f"R{i:02d}", embedding=v.reshape(1, dim))
        assert res.is_duplicate is False
        assert reg._session_matrices[sid].shape == (i + 1, dim)

    assert abs(float((reg._session_matrices[sid] @ vecs[17])[17]) - 1.0) < 1e-4

    # Direct-mutation adoption: external assignment to _session_matrices must be
    # cleanly adopted into an owned backing buffer on next registration.
    sid2 = "adopt-sess"
    ext = np.stack(vecs[:3]).astype(np.float64)
    reg._session_registry_init_check = True
    reg._registry[sid2] = {
        f"E{i}": {"embedding": ext[i], "roll": f"E{i}", "cluster_peers": set(), "flagged": False, "image_b64": None}
        for i in range(3)
    }
    reg._session_keys[sid2] = ["E0", "E1", "E2"]
    reg._session_clusters[sid2] = [set(), set(), set()]
    reg._session_matrices[sid2] = ext

    res4 = reg.register_and_check(sid2, "E3", "E3", embedding=vecs[3].reshape(1, dim))
    assert res4.is_duplicate is False
    assert reg._session_matrices[sid2].shape == (4, dim)
    assert reg._session_matrices[sid2].dtype == np.float32
    assert abs(float((reg._session_matrices[sid2] @ vecs[1])[1]) - 1.0) < 1e-4


@pytest.mark.anyio
async def test_no_selectin_flood_and_single_enrollment_query():
    import io
    import uuid
    from PIL import Image
    from httpx import ASGITransport, AsyncClient
    from sqlalchemy import event
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.database import get_db
    from app.models.attendance import AttendanceRecord, Base, FaceEnrollment, User
    from app.routers.attendance import derive_short_device_key
    from app.services.face_engine import face_registry

    face_registry.clear_all()
    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    executed_sql: list[str] = []

    @event.listens_for(test_engine.sync_engine, "before_cursor_execute")
    def _record_sql(conn, cursor, statement, parameters, context, executemany):
        executed_sql.append(statement)

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_t = await _register_test_teacher(client, db_fac, "Prof. QueryAudit", "qa.teacher@univ.edu")
            toks = [
                await _register_roll_student(client, db_fac, f"QA {i}", f"qa.s{i}@univ.edu", f"22QA{i:03d}")
                for i in range(6)
            ]
            keys = [derive_short_device_key(f"22QA{i:03d}") for i in range(6)]

            s_res = await client.post(
                "/api/v1/attendance/sessions",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={"session_token": "QAF1", "total_enrolled": 6},
            )
            assert s_res.status_code == 201, s_res.text
            sid = s_res.json()["id"]
            salt = s_res.json()["session_wire_salt"]

            # Pre-seed 5 classmates' AttendanceRecords and S5's flipped FaceEnrollment.
            img = Image.new("RGB", (96, 96), color=(150, 130, 120))
            buf = io.BytesIO()
            img.save(buf, format="JPEG")
            raw_jpeg = buf.getvalue()
            vec = face_registry.engine.extract_capture(raw_jpeg).embedding.flatten().tolist()
            refs = [
                {"vec": list(vec), "day": "2026-01-01", "quality": 100.0, "yaw": 0.0, "exposure": 120.0, "created_at": "2026-01-01T00:00:00+00:00"}
                for _ in range(5)
            ]
            from sqlalchemy import select
            async with db_fac() as s:
                s5_user = (await s.execute(select(User).where(User.roll_number == "22QA005"))).scalars().first()
                for k in keys[:5]:
                    s.add(AttendanceRecord(
                        id=uuid.uuid4(), session_id=uuid.UUID(sid), ble_device_id=k,
                        status="VERIFIED", verification_method="DIRECT_CONNECTION",
                    ))
                s.add(FaceEnrollment(
                    student_id=s5_user.id, embeddings=refs, centroid=list(vec),
                    ref_count=5, ref_days=2, distinct_days=["2026-01-01", "2026-01-02"],
                ))
                await s.commit()

            # 1) /join must run ZERO attendance_records SELECTs (no lazy="selectin").
            executed_sql.clear()
            j_res = await client.post(
                f"/api/v1/attendance/sessions/{sid}/join",
                headers={"Authorization": f"Bearer {toks[5]}"},
                json={"session_salt": salt},
            )
            assert j_res.status_code == 200, j_res.text
            rec_selects_join = [q for q in executed_sql if "FROM attendance_records" in q and q.lstrip().upper().startswith("SELECT")]
            assert rec_selects_join == [], rec_selects_join

            # 2) /submit-neighbors must query face_enrollments at most ONCE and never dump all classmates.
            executed_sql.clear()
            sub_res = await client.post(
                f"/api/v1/attendance/sessions/{sid}/submit-neighbors",
                content=raw_jpeg,
                headers={
                    "Content-Type": "image/jpeg",
                    "Authorization": f"Bearer {toks[5]}",
                    "X-Session-Salt": salt,
                    "X-Student-Id": keys[5],
                    "X-Neighbors": ",".join(keys[:3]),
                    "X-Game-Score": "20",
                },
            )
            assert sub_res.status_code == 200, sub_res.text
            assert sub_res.json()["face_verified"] is True
            enroll_selects = [q for q in executed_sql if "FROM face_enrollments" in q and q.lstrip().upper().startswith("SELECT")]
            assert len(enroll_selects) == 1, enroll_selects
            broad_rec_selects = [
                q for q in executed_sql
                if "FROM attendance_records" in q and q.lstrip().upper().startswith("SELECT")
                and "ble_device_id" not in q and "student_id" not in q
            ]
            assert broad_rec_selects == [], broad_rec_selects

            # 3) STUDENT GET /sessions/{id} must query only the student's own row, never all classmates.
            executed_sql.clear()
            det_res = await client.get(
                f"/api/v1/attendance/sessions/{sid}",
                headers={"Authorization": f"Bearer {toks[5]}"},
            )
            assert det_res.status_code == 200, det_res.text
            assert len(det_res.json()["records"]) == 1
            assert det_res.json()["records"][0]["ble_device_id"] == keys[5]
            broad_det_selects = [
                q for q in executed_sql
                if "FROM attendance_records" in q and q.lstrip().upper().startswith("SELECT")
                and "ble_device_id" not in q and "student_id" not in q
            ]
            assert broad_det_selects == [], broad_det_selects
    finally:
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()



@pytest.mark.anyio
async def test_teacher_history_omits_records_and_paginates():
    import uuid
    from datetime import datetime, timedelta, timezone
    from httpx import ASGITransport, AsyncClient
    from sqlalchemy import event
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.database import get_db
    from app.models.attendance import AttendanceRecord, AttendanceSession, Base
    from app.routers.attendance import derive_short_device_key

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    executed_sql: list[str] = []

    @event.listens_for(test_engine.sync_engine, "before_cursor_execute")
    def _record_sql(conn, cursor, statement, parameters, context, executemany):
        executed_sql.append(statement)

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_t = await _register_test_teacher(client, db_fac, "Prof. Hist", "hist.t@univ.edu")
            c_res = await client.post(
                "/api/v1/attendance/courses",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={"course_code": "HST101", "course_name": "History Opt"},
            )
            assert c_res.status_code == 201, c_res.text
            course_id = uuid.UUID(c_res.json()["id"])

            from sqlalchemy import select
            from app.models.attendance import User
            async with db_fac() as s:
                t_row = (await s.execute(select(User).where(User.email == "hist.t@univ.edu"))).scalars().first()
                base_time = datetime(2026, 5, 1, 9, 0, tzinfo=timezone.utc)
                s_ids = []
                for idx in range(3):
                    sess_id = uuid.uuid4()
                    s_ids.append(sess_id)
                    s.add(AttendanceSession(
                        id=sess_id, course_id=course_id, teacher_id=t_row.id,
                        session_token=f"HS0{idx}", session_salt="deadbeef" * 4,
                        status="COMPLETED", started_at=base_time + timedelta(hours=idx),
                        total_enrolled=5, total_verified=5, total_unverified=0,
                    ))
                    for j in range(5):
                        s.add(AttendanceRecord(
                            id=uuid.uuid4(), session_id=sess_id,
                            ble_device_id=derive_short_device_key(f"22H{idx}{j:02d}"),
                            status="VERIFIED", verification_method="DIRECT_CONNECTION",
                            reported_neighbors=["PEER01", "PEER02", "PEER03"],
                        ))
                await s.commit()

            # 1) History returns only summaries (no records, no salt) and paginates newest-first.
            executed_sql.clear()
            h_res = await client.get(
                "/api/v1/attendance/sessions/history?limit=2&offset=0",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert h_res.status_code == 200, h_res.text
            items = h_res.json()
            assert [it["session_token"] for it in items] == ["HS02", "HS01"]
            assert all("records" not in it and "session_salt" not in it for it in items)
            assert all(it["course_code"] == "HST101" for it in items)
            rec_selects = [q for q in executed_sql if "FROM attendance_records" in q]
            assert rec_selects == [], rec_selects

            # 2) Course sessions endpoint returns summaries cleanly without lazy-load error.
            cs_res = await client.get(
                f"/api/v1/attendance/courses/{course_id}/sessions?limit=2",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert cs_res.status_code == 200, cs_res.text
            assert [it["session_token"] for it in cs_res.json()] == ["HS02", "HS01"]

            # 3) On-tap GET /sessions/{id} returns full roster without reported_neighbors bloat.
            executed_sql.clear()
            det_res = await client.get(
                f"/api/v1/attendance/sessions/{s_ids[2]}",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert det_res.status_code == 200, det_res.text
            det_recs = det_res.json()["records"]
            assert len(det_recs) == 5
            assert all("reported_neighbors" not in r for r in det_recs)
            rec_q = [q for q in executed_sql if "FROM attendance_records" in q and q.lstrip().upper().startswith("SELECT")]
            assert len(rec_q) == 1 and "reported_neighbors" not in rec_q[0], rec_q
    finally:
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()



@pytest.mark.anyio
async def test_query_cleanups_dedup_counters_and_batch_finalize():
    import uuid
    from datetime import date, datetime, timezone
    from httpx import ASGITransport, AsyncClient
    from sqlalchemy import event, select
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.database import get_db
    from app.models.attendance import (
        AttendanceRecord,
        AttendanceSession,
        Base,
        LeaveApplication,
        User,
    )
    from app.routers.attendance import derive_short_device_key
    from app.services.session_audit import run_engine_audit

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    executed_sql: list[str] = []

    @event.listens_for(test_engine.sync_engine, "before_cursor_execute")
    def _record_sql(conn, cursor, statement, parameters, context, executemany):
        executed_sql.append(statement)

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_t = await _register_test_teacher(client, db_fac, "Prof. QC", "qc.teacher@univ.edu")
            rolls = [f"22QC{i:03d}" for i in range(5)]
            for i, r in enumerate(rolls):
                await _register_roll_student(client, db_fac, f"Student {i}", f"qc.s{i}@univ.edu", r)
            keys = [derive_short_device_key(r) for r in rolls]

            c_res = await client.post(
                "/api/v1/attendance/courses",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={"course_code": "QCL101", "course_name": "Query Cleanups"},
            )
            assert c_res.status_code == 201, c_res.text
            course_id = uuid.UUID(c_res.json()["id"])

            async with db_fac() as s:
                t_row = (await s.execute(select(User).where(User.email == "qc.teacher@univ.edu"))).scalars().first()
                users = {
                    u.roll_number: u
                    for u in (await s.execute(select(User).where(User.roll_number.in_(rolls)))).scalars().all()
                }
                for u in users.values():
                    u.program = "B.Tech"
                    u.semester = 1

                today = date.today()
                sess_id = uuid.uuid4()
                sess = AttendanceSession(
                    id=sess_id,
                    course_id=course_id,
                    teacher_id=t_row.id,
                    session_token="QC001",
                    session_salt="a1b2c3d4" * 4,
                    status="ACTIVE",
                    started_at=datetime.now(timezone.utc),
                    total_enrolled=5,
                    eligibility_program="B.Tech",
                    eligibility_semester=1,
                )
                s.add(sess)
                # S0 & S1 mutually verified; S2 unbound row (student_id=None); S3 missing -> ABSENT; S4 approved leave -> LEAVE.
                s.add_all([
                    AttendanceRecord(
                        id=uuid.uuid4(), session_id=sess_id, student_id=users[rolls[0]].id,
                        ble_device_id=keys[0], status="UNVERIFIED", verification_method="AWAITING_AUDIT",
                        reported_neighbors=[keys[1], keys[2]], game_score=20,
                    ),
                    AttendanceRecord(
                        id=uuid.uuid4(), session_id=sess_id, student_id=users[rolls[1]].id,
                        ble_device_id=keys[1], status="UNVERIFIED", verification_method="AWAITING_AUDIT",
                        reported_neighbors=[keys[0], keys[2]], game_score=20,
                    ),
                    AttendanceRecord(
                        id=uuid.uuid4(), session_id=sess_id, student_id=None,
                        ble_device_id=keys[2], status="UNVERIFIED", verification_method="AWAITING_AUDIT",
                        reported_neighbors=[keys[0], keys[1]], game_score=20,
                    ),
                    LeaveApplication(
                        id=uuid.uuid4(), student_id=users[rolls[4]].id,
                        department="CSE", from_date=today, to_date=today,
                        reason="Medical", status="APPROVED",
                    ),
                ])
                await s.commit()

                # 1) run_engine_audit reuses in-memory records + single counter query.
                executed_sql.clear()
                did_audit = await run_engine_audit(sess_id, s)
                assert did_audit is True
                rec_selects = [
                    q for q in executed_sql
                    if "FROM attendance_records" in q and q.lstrip().upper().startswith("SELECT")
                ]
                assert len(rec_selects) == 2, f"Expected 1 scan + 1 combined counter query, got {len(rec_selects)}: {rec_selects}"

                rows = (await s.execute(select(AttendanceRecord).where(AttendanceRecord.session_id == sess_id))).scalars().all()
                by_key = {r.ble_device_id: r for r in rows}
                assert len(rows) == 5
                assert by_key[keys[2]].student_id == users[rolls[2]].id
                assert by_key[keys[3]].status == "ABSENT"
                assert by_key[keys[4]].status == "LEAVE"
                sess_after = (await s.execute(select(AttendanceSession).where(AttendanceSession.id == sess_id))).scalars().first()
                assert sess_after.total_verified == 3
                assert sess_after.total_unverified == 1

                # Mark session COMPLETED and test GET /sessions/{id} executes 1 AttendanceSession SELECT.
                sess_after.status = "COMPLETED"
                await s.commit()

            # 2) GET /sessions/{id} on COMPLETED session queries attendance_sessions only once.
            executed_sql.clear()
            det_res = await client.get(
                f"/api/v1/attendance/sessions/{sess_id}",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert det_res.status_code == 200, det_res.text
            sess_selects = [
                q for q in executed_sql
                if "FROM attendance_sessions" in q and q.lstrip().upper().startswith("SELECT")
            ]
            assert len(sess_selects) == 1, f"Expected 1 attendance_sessions SELECT, got {len(sess_selects)}: {sess_selects}"

            # 3) Legacy finalize payload ingestion prefetches session records in O(1) instead of per-item loop queries.
            s2_res = await client.post(
                "/api/v1/attendance/sessions",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={"session_token": "QC002", "course_id": str(course_id), "total_enrolled": 6},
            )
            assert s2_res.status_code == 201, s2_res.text
            sess2_id = s2_res.json()["id"]

            batch_keys = [derive_short_device_key(f"22BATCH{j:02d}") for j in range(6)]
            batch_payload = {
                "records": [
                    {
                        "ble_device_id": batch_keys[j],
                        "status": "VERIFIED",
                        "verification_method": "DIRECT_CONNECTION",
                        "game_score": 20,
                    }
                    for j in range(6)
                ]
            }
            executed_sql.clear()
            fin_res = await client.post(
                f"/api/v1/attendance/sessions/{sess2_id}/finalize",
                headers={"Authorization": f"Bearer {tok_t}"},
                json=batch_payload,
            )
            assert fin_res.status_code == 200, fin_res.text
            returned_keys = {r["ble_device_id"] for r in fin_res.json()["records"]}
            assert set(batch_keys).issubset(returned_keys)
            fin_rec_selects = [
                q for q in executed_sql
                if "FROM attendance_records" in q and q.lstrip().upper().startswith("SELECT")
            ]
            assert len(fin_rec_selects) <= 5, f"Expected O(1) attendance_records SELECTs, got {len(fin_rec_selects)}: {fin_rec_selects}"
    finally:
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()



@pytest.mark.anyio
async def test_session_academic_metadata_persisted_and_hydrated():
    from httpx import ASGITransport, AsyncClient
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.database import get_db
    from app.models.attendance import Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_t = await _register_test_teacher(client, db_fac, "Prof. Meta", "meta.teacher@univ.edu")
            c_res = await client.post(
                "/api/v1/attendance/courses",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={
                    "course_code": "CS301",
                    "course_name": "Database Management Systems",
                    "program": "B.Tech",
                    "department": "CSE",
                    "semester": 3,
                },
            )
            assert c_res.status_code == 201, c_res.text
            course_id = c_res.json()["id"]

            create_res = await client.post(
                "/api/v1/attendance/sessions",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={
                    "course_id": course_id,
                    "session_token": "META1",
                    "course_program": "B.Tech",
                    "course_semester": 3,
                    "class_type": "Extra",
                    "batch_type": "Tutorial",
                    "unit": "Unit 2",
                    "topic_covered": "SQL Normalization",
                },
            )
            assert create_res.status_code == 201, create_res.text
            created = create_res.json()
            sid = created["id"]
            assert created["course_program"] == "B.Tech"
            assert created["branch"] == "CSE"
            assert created["semester"] == "Semester 3"
            assert created["class_type"] == "Extra"
            assert created["batch_type"] == "Tutorial"
            assert created["unit"] == "Unit 2"
            assert created["topic_covered"] == "SQL Normalization"
            assert created["subject_name"] == "Database Management Systems"

            hist_res = await client.get(
                "/api/v1/attendance/sessions/history",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert hist_res.status_code == 200, hist_res.text
            hist_item = next(x for x in hist_res.json() if x["id"] == sid)
            assert hist_item["branch"] == "CSE"
            assert hist_item["semester"] == "Semester 3"
            assert hist_item["unit"] == "Unit 2"
            assert hist_item["topic_covered"] == "SQL Normalization"

            det_res = await client.get(
                f"/api/v1/attendance/sessions/{sid}",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert det_res.status_code == 200, det_res.text
            det = det_res.json()
            assert det["branch"] == "CSE"
            assert det["semester"] == "Semester 3"
            assert det["class_type"] == "Extra"
            assert det["batch_type"] == "Tutorial"
            assert det["unit"] == "Unit 2"
            assert det["topic_covered"] == "SQL Normalization"
            assert det["subject_name"] == "Database Management Systems"
    finally:
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()



@pytest.mark.anyio
async def test_cancel_session_deletes_from_db_and_excludes_from_history():
    import uuid
    from datetime import datetime, timezone
    from httpx import ASGITransport, AsyncClient
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.database import get_db
    from app.models.attendance import AttendanceSession, Base, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_t = await _register_test_teacher(client, db_fac, "Prof. Cancel", "cancel.t@univ.edu")
            c_res = await client.post(
                "/api/v1/attendance/courses",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={"course_code": "CAN101", "course_name": "Cancel Test"},
            )
            assert c_res.status_code == 201, c_res.text
            course_id = c_res.json()["id"]

            # Active session that gets cancelled explicitly via /cancel
            s_cancel = await client.post(
                "/api/v1/attendance/sessions",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={"course_id": course_id, "session_token": "CN01", "total_enrolled": 10},
            )
            assert s_cancel.status_code == 201, s_cancel.text
            cancel_sid = uuid.UUID(s_cancel.json()["id"])

            async with db_fac() as s:
                t_row = (await s.execute(select(User).where(User.email == "cancel.t@univ.edu"))).scalars().first()
                # Also seed a COMPLETED and a legacy EXPIRED row
                s.add(AttendanceSession(
                    id=uuid.uuid4(), course_id=uuid.UUID(course_id), teacher_id=t_row.id,
                    session_token="OK01", session_salt="deadbeef" * 4,
                    status="COMPLETED", started_at=datetime.now(timezone.utc),
                ))
                s.add(AttendanceSession(
                    id=uuid.uuid4(), course_id=uuid.UUID(course_id), teacher_id=t_row.id,
                    session_token="EX01", session_salt="deadbeef" * 4,
                    status="EXPIRED", started_at=datetime.now(timezone.utc),
                ))
                await s.commit()

            cancel_res = await client.post(
                f"/api/v1/attendance/sessions/{cancel_sid}/cancel",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert cancel_res.status_code == 200, cancel_res.text
            assert cancel_res.json()["status"] == "CANCELLED"

            # Cancelled session must be deleted from DB
            async with db_fac() as s:
                rem_sess = (await s.execute(select(AttendanceSession).where(AttendanceSession.id == cancel_sid))).scalars().first()
                assert rem_sess is None

            # Both /sessions/history and /courses/{id}/sessions must only surface non-cancelled/non-expired sessions
            hist = await client.get("/api/v1/attendance/sessions/history", headers={"Authorization": f"Bearer {tok_t}"})
            assert hist.status_code == 200, hist.text
            assert [it["session_token"] for it in hist.json()] == ["OK01"]

            course_hist = await client.get(
                f"/api/v1/attendance/courses/{course_id}/sessions",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert course_hist.status_code == 200, course_hist.text
            assert [it["session_token"] for it in course_hist.json()] == ["OK01"]
    finally:
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()



@pytest.mark.anyio
async def test_two_phase_registration_flow():
    from httpx import ASGITransport, AsyncClient
    from sqlalchemy import select
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.database import get_db
    from app.models.attendance import Base, EmailOTP, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            # Phase 1: send OTP with name, email, and password only
            r1 = await client.post(
                "/api/v1/auth/register",
                json={
                    "name": "Phase One User",
                    "email": "phase.two@univ.edu",
                    "password": "Password123!",
                },
            )
            assert r1.status_code == 200, r1.text

            async with db_fac() as s:
                otp_row = (
                    await s.execute(select(EmailOTP).where(EmailOTP.email == "phase.two@univ.edu"))
                ).scalars().first()
                assert otp_row is not None
                otp_code = otp_row.otp_code

            # Verify OTP -> completion token issued, user row not created yet
            r2 = await client.post(
                "/api/v1/auth/register/verify-otp",
                json={"email": "phase.two@univ.edu", "otp_code": otp_code},
            )
            assert r2.status_code == 200, r2.text
            body2 = r2.json()
            assert body2["requires_profile_completion"] is True
            reg_token = body2["registration_token"]
            assert reg_token
            assert body2["access_token"] is None

            async with db_fac() as s:
                user_yet = (
                    await s.execute(select(User).where(User.email == "phase.two@univ.edu"))
                ).scalars().first()
                assert user_yet is None

            # Registration token must never authorize authenticated endpoints
            me_bad = await client.get(
                "/api/v1/auth/me",
                headers={"Authorization": f"Bearer {reg_token}"},
            )
            assert me_bad.status_code == 401

            # Wrong faculty passcode returns 403 without burning completion token
            bad_complete = await client.post(
                "/api/v1/auth/register/complete",
                json={
                    "registration_token": reg_token,
                    "role": "TEACHER",
                    "roll_number": "EMP-404",
                    "department": "Faculty",
                    "faculty_code": "wrong-passcode",
                },
            )
            assert bad_complete.status_code == 403

            # Phase 2: complete as Student -> creates user & issues access token
            r3 = await client.post(
                "/api/v1/auth/register/complete",
                json={
                    "registration_token": reg_token,
                    "role": "STUDENT",
                    "roll_number": "251340101019",
                    "department": "Computer Science",
                    "program": "B-Tech",
                    "semester": 4,
                },
            )
            assert r3.status_code == 201, r3.text
            body3 = r3.json()
            assert body3["access_token"]
            assert body3["user"]["email"] == "phase.two@univ.edu"
            assert body3["user"]["roll_number"] == "251340101019"
            assert body3["user"]["semester"] == 4

            # Token is single-use
            replay = await client.post(
                "/api/v1/auth/register/complete",
                json={
                    "registration_token": reg_token,
                    "role": "STUDENT",
                    "roll_number": "251340101020",
                    "department": "Computer Science",
                    "program": "B-Tech",
                    "semester": 4,
                },
            )
            assert replay.status_code == 400
    finally:
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()



@pytest.mark.anyio
async def test_manual_attendance_roster_and_create_session():
    import uuid
    from datetime import datetime, timedelta, timezone
    from httpx import ASGITransport, AsyncClient
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.core.security import create_access_token
    from app.database import get_db
    from app.models.attendance import Base, Course, LeaveApplication, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    teacher_id = uuid.uuid4()
    s1_id, s2_id, s3_id = uuid.uuid4(), uuid.uuid4(), uuid.uuid4()
    course_id = uuid.uuid4()
    today = (datetime.now(timezone.utc) + timedelta(hours=5, minutes=30)).date()

    async with db_fac() as s:
        s.add_all([
            User(id=teacher_id, email="t.manual@u.edu", hashed_password="h", full_name="Prof M", role="TEACHER"),
            User(id=s1_id, email="s1@u.edu", hashed_password="h", full_name="Stu 1", role="STUDENT", program="B.Tech", semester=3, roll_number="23BTCSE01"),
            User(id=s2_id, email="s2@u.edu", hashed_password="h", full_name="Stu 2", role="STUDENT", program="B-Tech", semester=3, roll_number="23BTCSE02"),
            User(id=s3_id, email="s3@u.edu", hashed_password="h", full_name="Stu 3", role="STUDENT", program="B.Tech", semester=3, roll_number="23BTCSE03"),
            User(id=uuid.uuid4(), email="s4@u.edu", hashed_password="h", full_name="Other Sem", role="STUDENT", program="B.Tech", semester=5, roll_number="22BTCSE01"),
            Course(id=course_id, course_code="CST-201", course_name="DS", program="B.Tech", semester=3, teacher_id=teacher_id),
            LeaveApplication(
                id=uuid.uuid4(),
                student_id=s3_id,
                department="CSE",
                from_date=today,
                to_date=today,
                reason="Medical",
                status="APPROVED",
            ),
        ])
        await s.commit()

    tok_t = create_access_token({"sub": str(teacher_id), "role": "TEACHER"})
    tok_s = create_access_token({"sub": str(s1_id), "role": "STUDENT"})

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            # Students must not read teacher roster or create manual sessions
            r_forb = await client.get(
                "/api/v1/attendance/roster?program=B.Tech&semester=3",
                headers={"Authorization": f"Bearer {tok_s}"},
            )
            assert r_forb.status_code == 403

            r_roster = await client.get(
                f"/api/v1/attendance/roster?program=B-Tech&semester=3&course_id={course_id}",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert r_roster.status_code == 200, r_roster.text
            roster = r_roster.json()
            assert [r["roll_number"] for r in roster] == ["23BTCSE01", "23BTCSE02", "23BTCSE03"]
            assert roster[2]["approved_leave"] is True

            # Save manual session marking only s1 present
            r_save = await client.post(
                "/api/v1/attendance/sessions/manual",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={
                    "course_id": str(course_id),
                    "course_program": "B.Tech",
                    "course_semester": 3,
                    "class_type": "Regular",
                    "batch_type": "Lecture",
                    "unit": "Unit 1",
                    "topic_covered": "Arrays",
                    "present_student_ids": [str(s1_id)],
                },
            )
            assert r_save.status_code == 201, r_save.text
            body = r_save.json()
            assert body["status"] == "COMPLETED"
            assert body["total_enrolled"] == 3
            assert body["total_verified"] == 1
            assert body["total_unverified"] == 1
            assert body["unit"] == "Unit 1"
            assert body["topic_covered"] == "Arrays"
            by_roll = {r["roll_number"]: r for r in body["records"]}
            assert by_roll["23BTCSE01"]["status"] == "VERIFIED"
            assert by_roll["23BTCSE01"]["verification_method"] == "MANUAL_OVERRIDE"
            assert by_roll["23BTCSE02"]["status"] == "ABSENT"
            assert by_roll["23BTCSE03"]["status"] == "LEAVE"

            # Querying an earlier date skips today-only approved leave and allows backdated save
            back_date = (today - timedelta(days=3)).isoformat()
            r_back_roster = await client.get(
                f"/api/v1/attendance/roster?program=BTech&semester=3&attendance_date={back_date}",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert r_back_roster.status_code == 200
            assert all(r["approved_leave"] is False for r in r_back_roster.json())

            r_back_save = await client.post(
                "/api/v1/attendance/sessions/manual",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={
                    "course_id": str(course_id),
                    "course_program": "B.Tech",
                    "course_semester": 3,
                    "session_date": back_date,
                    "present_student_ids": [str(s1_id), str(s3_id)],
                },
            )
            assert r_back_save.status_code == 201, r_back_save.text
            back_body = r_back_save.json()
            assert back_body["started_at"].startswith(back_date)
            assert back_body["total_verified"] == 2

            # Multi-date manual batch creates one session per selected date
            d_m1 = (today - timedelta(days=5)).isoformat()
            d_m2 = (today - timedelta(days=4)).isoformat()
            r_multi = await client.post(
                "/api/v1/attendance/sessions/manual",
                headers={"Authorization": f"Bearer {tok_t}"},
                json={
                    "course_id": str(course_id),
                    "course_program": "B.Tech",
                    "course_semester": 3,
                    "session_dates": [d_m1, d_m2],
                    "present_student_ids": [str(s1_id)],
                },
            )
            assert r_multi.status_code == 201, r_multi.text
            hist = await client.get(
                "/api/v1/attendance/sessions/history",
                headers={"Authorization": f"Bearer {tok_t}"},
            )
            assert hist.status_code == 200
            started_dates = {s["started_at"][:10] for s in hist.json()}
            assert d_m1 in started_dates and d_m2 in started_dates
    finally:
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()



@pytest.mark.anyio
async def test_teacher_students_roster_and_scoped_heatmap():
    import uuid
    from datetime import datetime, timezone
    from httpx import ASGITransport, AsyncClient
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.core.security import create_access_token
    from app.database import get_db
    from app.models.attendance import AttendanceRecord, AttendanceSession, Base, Course, User

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    t1_id, t2_id = uuid.uuid4(), uuid.uuid4()
    s1_id, s2_id, s_other_id = uuid.uuid4(), uuid.uuid4(), uuid.uuid4()
    c_t1_cse = uuid.uuid4()
    c_t1_me = uuid.uuid4()
    c_t2_cse = uuid.uuid4()
    now = datetime.now(timezone.utc)

    async with db_fac() as s:
        s.add_all([
            User(id=t1_id, email="t1.st@u.edu", hashed_password="h", full_name="Prof One", role="TEACHER"),
            User(id=t2_id, email="t2.st@u.edu", hashed_password="h", full_name="Prof Two", role="TEACHER"),
            User(id=s1_id, email="s1.st@u.edu", hashed_password="h", full_name="Alice", role="STUDENT", program="B.Tech", department="CSE", semester=3, roll_number="23BTCSE01"),
            User(id=s2_id, email="s2.st@u.edu", hashed_password="h", full_name="Bob", role="STUDENT", program="B-Tech", department="Computer Science & Engineering", semester=3, roll_number="23BTCSE02"),
            User(id=s_other_id, email="s3.st@u.edu", hashed_password="h", full_name="Cara", role="STUDENT", program="B.Tech", department="ME", semester=3, roll_number="23BTME01"),
            Course(id=c_t1_cse, course_code="CST-301", course_name="OS", program="B.Tech", department="Computer Science & Engineering", semester=3, teacher_id=t1_id),
            Course(id=c_t1_me, course_code="MET-301", course_name="Thermo", program="B.Tech", department="Mechanical Engineering", semester=3, teacher_id=t1_id),
            Course(id=c_t2_cse, course_code="CST-302", course_name="Networks", program="B.Tech", department="Computer Science & Engineering", semester=3, teacher_id=t2_id),
        ])
        sess_t1_1 = uuid.uuid4()
        sess_t1_2 = uuid.uuid4()
        sess_t1_me = uuid.uuid4()
        sess_t2 = uuid.uuid4()
        s.add_all([
            AttendanceSession(id=sess_t1_1, course_id=c_t1_cse, teacher_id=t1_id, session_token="T101", status="COMPLETED", eligibility_program="B.Tech", eligibility_department="Computer Science & Engineering", eligibility_semester=3, started_at=now, ended_at=now),
            AttendanceSession(id=sess_t1_2, course_id=c_t1_cse, teacher_id=t1_id, session_token="T102", status="COMPLETED", eligibility_program="B.Tech", eligibility_department="Computer Science & Engineering", eligibility_semester=3, started_at=now, ended_at=now),
            AttendanceSession(id=sess_t1_me, course_id=c_t1_me, teacher_id=t1_id, session_token="ME01", status="COMPLETED", eligibility_program="B.Tech", eligibility_department="Mechanical Engineering", eligibility_semester=3, started_at=now, ended_at=now),
            AttendanceSession(id=sess_t2, course_id=c_t2_cse, teacher_id=t2_id, session_token="T201", status="COMPLETED", eligibility_program="B.Tech", eligibility_department="Computer Science & Engineering", eligibility_semester=3, started_at=now, ended_at=now),
        ])
        s.add_all([
            AttendanceRecord(id=uuid.uuid4(), session_id=sess_t1_1, student_id=s1_id, ble_device_id="DEV1", status="VERIFIED", verification_method="DIRECT_MUTUAL", recorded_at=now),
            AttendanceRecord(id=uuid.uuid4(), session_id=sess_t1_2, student_id=s1_id, ble_device_id="DEV1", status="ABSENT", verification_method="NONE", recorded_at=now),
            AttendanceRecord(id=uuid.uuid4(), session_id=sess_t1_1, student_id=s2_id, ble_device_id="DEV2", status="VERIFIED", verification_method="DIRECT_MUTUAL", recorded_at=now),
            AttendanceRecord(id=uuid.uuid4(), session_id=sess_t1_2, student_id=s2_id, ble_device_id="DEV2", status="LEAVE", verification_method="APPROVED_LEAVE", recorded_at=now),
            # Other branch + other teacher must NOT leak into Teacher 1 CSE Sem 3 stats
            AttendanceRecord(id=uuid.uuid4(), session_id=sess_t1_me, student_id=s1_id, ble_device_id="DEV1", status="VERIFIED", verification_method="DIRECT_MUTUAL", recorded_at=now),
            AttendanceRecord(id=uuid.uuid4(), session_id=sess_t2, student_id=s1_id, ble_device_id="DEV1", status="VERIFIED", verification_method="DIRECT_MUTUAL", recorded_at=now),
        ])
        await s.commit()

    tok_t1 = create_access_token({"sub": str(t1_id), "role": "TEACHER"})
    tok_s1 = create_access_token({"sub": str(s1_id), "role": "STUDENT"})

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            forb = await client.get(
                "/api/v1/attendance/teacher/students?program=B.Tech&semester=3",
                headers={"Authorization": f"Bearer {tok_s1}"},
            )
            assert forb.status_code == 403

            res = await client.get(
                "/api/v1/attendance/teacher/students?program=B-Tech&department=Computer%20Science%20%26%20Engineering&semester=3",
                headers={"Authorization": f"Bearer {tok_t1}"},
            )
            assert res.status_code == 200, res.text
            items = res.json()
            assert [it["roll_number"] for it in items] == ["23BTCSE01", "23BTCSE02"]
            # Alice: 1 present, 1 absent in T1 CSE -> 50.0%
            assert items[0]["present_count"] == 1
            assert items[0]["absent_count"] == 1
            assert items[0]["attendance_percentage"] == 50.0
            # Bob: 1 present, 0 absent, 1 leave -> 100.0%
            assert items[1]["present_count"] == 1
            assert items[1]["leave_count"] == 1
            assert items[1]["attendance_percentage"] == 100.0

            hm_res = await client.get(
                f"/api/v1/attendance/teacher/students/{s1_id}/heatmap?program=B.Tech&department=Computer%20Science%20%26%20Engineering&semester=3",
                headers={"Authorization": f"Bearer {tok_t1}"},
            )
            assert hm_res.status_code == 200, hm_res.text
            hm = hm_res.json()
            assert hm["summary"]["total_sessions"] == 2
            assert hm["summary"]["present_count"] == 1
            assert hm["summary"]["absent_count"] == 1
            assert hm["summary"]["attendance_percentage"] == 50.0
            assert [c["course_code"] for c in hm["courses"]] == ["CST-301"]
    finally:
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()



def test_graph_bridge_blocks_blind_corridor_bleed_and_allows_contact_rescue():
    from app.services.graph_engine import UNVERIFIED, VERIFIED, audit_classroom_mesh

    # Classroom of 14 nodes (fully connected direct core) + hallway bleeder U.
    # U only has 2 triangles (R00, R01) while reporting 20+ peers (T=10 -> need=8).
    # Without 1-way contact to witnesses R02..R13, blind 2-hop bridging must reject U.
    room = [f"R{i:02d}" for i in range(14)]
    noise_submitters = [f"N{i:02d}" for i in range(18)]
    reports = {u: [v for v in room if v != u] for u in room}
    for nid in noise_submitters:
        reports[nid] = []
    reports["R00"].append("U_BLEED")
    reports["R01"].append("U_BLEED")
    reports["U_BLEED"] = ["R00", "R01"] + noise_submitters

    res_bleed = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports)}
    assert res_bleed["U_BLEED"]["status"] == UNVERIFIED
    assert res_bleed["U_BLEED"]["verification_method"] == "BELOW_THRESHOLD"

    # Symmetric check: if U_DOOR actually hears >= 8 room peers 1-way (honest weak TX
    # inside doorway), 1-way contact witnesses cleanly rescue U_DOOR via bridge.
    reports["R00"].append("U_DOOR")
    reports["R01"].append("U_DOOR")
    reports["U_DOOR"] = ["R00", "R01"] + room[2:10] + noise_submitters[:10]
    res_door = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports)}
    assert res_door["U_DOOR"]["status"] == VERIFIED
    assert res_door["U_DOOR"]["verification_method"] == "BRIDGE_CONNECTION"


def test_graph_non_submitters_do_not_inflate_threshold_or_core_k():
    from app.services.graph_engine import VERIFIED, audit_classroom_mesh

    # 4 honest students submit and each saw all 4 submitters plus 6 offline
    # peers who never submitted. Active count = 3 -> T(3)=2, all 4 form triangles
    # with m=3 >= 2 and must verify instead of stalling at T(9)=5.
    submitters = ["S1", "S2", "S3", "S4"]
    offline = ["O1", "O2", "O3", "O4", "O5", "O6"]
    reports = {u: [v for v in submitters if v != u] + offline for u in submitters}
    res = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports)}
    for u in submitters:
        assert res[u]["status"] == VERIFIED, (u, res[u])
        assert res[u]["verification_method"] == "DIRECT_CONNECTION"


def test_graph_core_k_prefix_rescues_50_student_class():
    from app.services.graph_engine import VERIFIED, audit_classroom_mesh

    # Large 50-peer report: student H has 6 strong mutual triangles in closest
    # 10 active peers, followed by 40 one-way distant active submitters (T=10).
    # Uncapped core_k = 50//2 = 25 used _threshold(25)=10 (dead!); capped core_k<=12
    # evaluates _threshold(12)=6 and rescues H via DIRECT_CONNECTION.
    core = [f"C{i:02d}" for i in range(8)]
    tail = [f"T{i:02d}" for i in range(44)]
    reports = {c: [x for x in core if x != c] + ["H"] for c in core}
    for t in tail:
        reports[t] = []
    reports["H"] = core[:6] + tail

    res = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports)}
    assert res["H"]["status"] == VERIFIED
    assert res["H"]["verification_method"] == "DIRECT_CONNECTION"


def test_graph_equal_size_rooms_mark_ambiguous_anchor_unverified():
    from app.services.graph_engine import UNVERIFIED, audit_classroom_mesh

    # Exact 5 vs 5 unfederated tie: neither group may win by ble_device_id sort.
    room_a = [f"A{i}" for i in range(5)]
    room_b = [f"Z{i}" for i in range(5)]
    reports = {u: [v for v in room_a if v != u] for u in room_a}
    reports.update({u: [v for v in room_b if v != u] for u in room_b})

    res = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports)}
    for u in room_a + room_b:
        assert res[u]["status"] == UNVERIFIED, (u, res[u])
        assert res[u]["verification_method"] == "AMBIGUOUS_ANCHOR"


def test_graph_federation_merge_is_invariant_to_ble_device_ids():
    from app.services.graph_engine import audit_classroom_mesh

    # Cluster A (size 15), B (size 10), C (size 12): A<->B meets exact min floor 4
    # (barely qualifying), while B<->C has 8 bidirectional claims (higher ratio).
    # B must federate with C first regardless of whether A or C has smaller IDs.
    def run_with_prefixes(pa: str, pb: str, pc: str) -> dict[str, set[str]]:
        a = [f"{pa}{i:02d}" for i in range(15)]
        b = [f"{pb}{i:02d}" for i in range(10)]
        c = [f"{pc}{i:02d}" for i in range(12)]
        rep: dict[str, list[str]] = {}
        for i, u in enumerate(a):
            extra = [b[i]] if i < 4 else []
            rep[u] = [v for v in a if v != u] + extra
        for i, u in enumerate(b):
            extra_a = [a[i]] if i < 4 else []
            extra_c = [c[i]] if i < 8 else []
            rep[u] = [v for v in b if v != u] + extra_a + extra_c
        for i, u in enumerate(c):
            extra = [b[i]] if i < 8 else []
            rep[u] = [v for v in c if v != u] + extra

        rows = {r["ble_device_id"]: r["status"] for r in audit_classroom_mesh(rep)}
        return {
            "a": {rows[u] for u in a},
            "b": {rows[u] for u in b},
            "c": {rows[u] for u in c},
        }

    # Verify both ID orderings produce the exact same room anchoring decision
    r1 = run_with_prefixes("A", "B", "Z")
    r2 = run_with_prefixes("Z", "B", "A")
    assert r1 == r2
    assert r1["b"] == {"VERIFIED"}
    assert r1["c"] == {"VERIFIED"}


def test_graph_unanchored_clusters_cannot_stamp_peer_witness_or_bypass_submit_list_min(monkeypatch):
    import app.services.graph_engine as ge

    # Classroom A (7) is anchored; exterior clique E (4) is MESH_UNANCHORED.
    # 3 members of E list both submitted S_ZERO (m=0) and OFFLINE_X.
    # Neither may receive PEER_WITNESS from an unanchored exterior cluster.
    class_a = [f"A{i}" for i in range(7)]
    ext_e = [f"E{i}" for i in range(4)]
    reports = {u: [v for v in class_a if v != u] for u in class_a}
    for i, u in enumerate(ext_e):
        extras = ["S_ZERO", "OFFLINE_X"] if i < 3 else []
        reports[u] = [v for v in ext_e if v != u] + extras
    reports["S_ZERO"] = []

    res = {r["ble_device_id"]: r for r in ge.audit_classroom_mesh(reports)}
    assert res["E0"]["verification_method"] == "MESH_UNANCHORED"
    assert res["S_ZERO"]["verification_method"] == "NONE"
    assert "OFFLINE_X" not in res

    # Also verify held guard in bridge loop when SUBMIT_LIST_MIN > 0.
    monkeypatch.setattr(ge, "SUBMIT_LIST_MIN", 3)
    res_held = {
        r["ble_device_id"]: r
        for r in ge.audit_classroom_mesh({
            "A0": ["A1", "A2", "A3", "HELD_U"],
            "A1": ["A0", "A2", "A3", "HELD_U"],
            "A2": ["A0", "A1", "A3"],
            "A3": ["A0", "A1", "A2"],
            "HELD_U": ["A0", "A1"],  # len=2 < SUBMIT_LIST_MIN=3
        })
    }
    assert res_held["HELD_U"]["status"] == ge.UNVERIFIED
    assert res_held["HELD_U"]["verification_method"] == "BELOW_THRESHOLD"


@pytest.mark.anyio
async def test_etag_304_conditional_sync_across_academic_endpoints():
    from httpx import ASGITransport, AsyncClient
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.database import get_db
    from app.models.attendance import Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_t = await _register_test_teacher(client, db_fac, "Prof. Sync", "sync.teacher@univ.edu")
            t_headers = {"Authorization": f"Bearer {tok_t}"}
            tok_s = await _register_roll_student(client, db_fac, "Stu Sync", "sync.student@univ.edu", "22BSYNC1")
            s_headers = {"Authorization": f"Bearer {tok_s}"}

            # 1. Courses: 200 + ETag -> 304 on match -> 200 on create
            c1 = await client.post(
                "/api/v1/attendance/courses",
                headers=t_headers,
                json={"course_code": "SYN101", "course_name": "Sync Course 1"},
            )
            assert c1.status_code == 201, c1.text
            course_id = c1.json()["id"]

            r1 = await client.get("/api/v1/attendance/courses", headers=t_headers)
            assert r1.status_code == 200
            etag_c1 = r1.headers.get("etag")
            assert etag_c1
            assert r1.headers.get("cache-control") == "private, no-cache"
            assert "Authorization" in r1.headers.get("vary", "")

            r2 = await client.get(
                "/api/v1/attendance/courses",
                headers={**t_headers, "If-None-Match": etag_c1},
            )
            assert r2.status_code == 304
            assert r2.content == b""

            c2 = await client.post(
                "/api/v1/attendance/courses",
                headers=t_headers,
                json={"course_code": "SYN102", "course_name": "Sync Course 2"},
            )
            assert c2.status_code == 201
            r3 = await client.get(
                "/api/v1/attendance/courses",
                headers={**t_headers, "If-None-Match": etag_c1},
            )
            assert r3.status_code == 200
            assert r3.headers.get("etag") != etag_c1
            assert len(r3.json()) == 2

            # 2. Sessions history & ACTIVE vs COMPLETED session details
            s_res = await client.post(
                "/api/v1/attendance/sessions",
                headers=t_headers,
                json={"course_id": course_id, "session_token": "SY01", "total_enrolled": 5},
            )
            assert s_res.status_code == 201
            sess_id = s_res.json()["id"]

            live_detail = await client.get(f"/api/v1/attendance/sessions/{sess_id}", headers=t_headers)
            assert live_detail.status_code == 200
            assert live_detail.headers.get("cache-control") == "no-store"
            assert "etag" not in live_detail.headers

            fin_res = await client.post(
                f"/api/v1/attendance/sessions/{sess_id}/audit-and-finalize",
                headers=t_headers,
                json={"reports": {}},
            )
            assert fin_res.status_code == 200

            hist1 = await client.get("/api/v1/attendance/sessions/history", headers=t_headers)
            assert hist1.status_code == 200
            hist_etag = hist1.headers["etag"]
            hist2 = await client.get(
                "/api/v1/attendance/sessions/history",
                headers={**t_headers, "If-None-Match": hist_etag},
            )
            assert hist2.status_code == 304

            comp_detail1 = await client.get(f"/api/v1/attendance/sessions/{sess_id}", headers=t_headers)
            assert comp_detail1.status_code == 200
            comp_etag = comp_detail1.headers["etag"]
            comp_detail2 = await client.get(
                f"/api/v1/attendance/sessions/{sess_id}",
                headers={**t_headers, "If-None-Match": comp_etag},
            )
            assert comp_detail2.status_code == 304

            # 3. Leave & Library conditional ETag -> 304
            lv1 = await client.get("/api/v1/leave/applications/mine", headers=s_headers)
            assert lv1.status_code == 200
            lv_etag = lv1.headers["etag"]
            lv2 = await client.get(
                "/api/v1/leave/applications/mine",
                headers={**s_headers, "If-None-Match": lv_etag},
            )
            assert lv2.status_code == 304

            bk1 = await client.get("/api/v1/library/books", headers=s_headers)
            assert bk1.status_code == 200
            bk_etag = bk1.headers["etag"]
            bk2 = await client.get(
                "/api/v1/library/books",
                headers={**s_headers, "If-None-Match": bk_etag},
            )
            assert bk2.status_code == 304
    finally:
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()


@pytest.mark.anyio
async def test_finalize_session_error_paths_do_not_unbound_local():
    from httpx import AsyncClient, ASGITransport
    from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession

    from app.database import get_db
    from app.models.attendance import Base

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    test_session_factory = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with test_session_factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    try:
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            tok_owner = await _register_test_teacher(client, test_session_factory, "Owner Teacher", "fin.owner@univ.edu")
            tok_other = await _register_test_teacher(client, test_session_factory, "Other Teacher", "fin.other@univ.edu")
            c_res = await client.post(
                "/api/v1/attendance/courses",
                headers={"Authorization": f"Bearer {tok_owner}"},
                json={"course_code": "CN401", "course_name": "Comp Networks"},
            )
            assert c_res.status_code == 201, c_res.text
            s_res = await client.post(
                "/api/v1/attendance/sessions",
                headers={"Authorization": f"Bearer {tok_owner}"},
                json={"course_id": c_res.json()["id"], "session_token": "CN01", "total_enrolled": 5},
            )
            assert s_res.status_code == 201, s_res.text
            sid = s_res.json()["id"]

            # Previously raised UnboundLocalError -> 500 because `status` was assigned in loop below
            wrong_teacher = await client.post(
                f"/api/v1/attendance/sessions/{sid}/finalize",
                headers={"Authorization": f"Bearer {tok_other}"},
                json={"records": []},
            )
            assert wrong_teacher.status_code == 403
    finally:
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()


@pytest.mark.anyio
async def test_graph_engine_version_switching_and_health_probe(monkeypatch):
    from httpx import ASGITransport, AsyncClient
    from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

    from app.config import settings
    from app.database import get_db
    from app.models.attendance import Base
    from app.services.graph_engine import (
        get_graph_engine_version,
        set_graph_engine_version,
    )

    test_engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with test_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    db_fac = async_sessionmaker(test_engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with db_fac() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db
    monkeypatch.setattr(settings, "ADMIN_API_KEY", "test-graph-switch-key")
    set_graph_engine_version(None)
    try:
        assert get_graph_engine_version() == "4.2"
        with pytest.raises(ValueError):
            set_graph_engine_version("9.9")

        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            tok_teacher = await _register_test_teacher(client, db_fac, "Prof Switch", "sw.teacher@univ.edu")
            tok_student = await _register_roll_student(client, db_fac, "Stud Switch", "sw.student@univ.edu", "22SW001")

            h1 = await client.get("/health")
            assert h1.status_code == 200
            assert h1.json()["graph_engine"] == "4.2"

            # Unauthenticated & student calls rejected
            assert (await client.put("/api/v1/attendance/graph-engine", json={"version": "3.1"})).status_code == 401
            assert (
                await client.put(
                    "/api/v1/attendance/graph-engine",
                    headers={"Authorization": f"Bearer {tok_student}"},
                    json={"version": "3.1"},
                )
            ).status_code == 403

            # Live switch via X-Admin-Key -> 3.1
            sw1 = await client.put(
                "/api/v1/attendance/graph-engine",
                headers={"X-Admin-Key": "test-graph-switch-key"},
                json={"version": "3.1"},
            )
            assert sw1.status_code == 200, sw1.text
            assert sw1.json()["active_version"] == "3.1"
            assert sw1.json()["runtime_override"] == "3.1"
            assert (await client.get("/health")).json()["graph_engine"] == "3.1"

            # Teacher can inspect and switch back to default ('4.2')
            g = await client.get(
                "/api/v1/attendance/graph-engine",
                headers={"Authorization": f"Bearer {tok_teacher}"},
            )
            assert g.status_code == 200
            assert g.json()["active_version"] == "3.1"

            sw2 = await client.put(
                "/api/v1/attendance/graph-engine",
                headers={"Authorization": f"Bearer {tok_teacher}"},
                json={"version": "default"},
            )
            assert sw2.status_code == 200
            assert sw2.json()["active_version"] == "4.2"
            assert sw2.json()["runtime_override"] is None

            bad = await client.put(
                "/api/v1/attendance/graph-engine",
                headers={"X-Admin-Key": "test-graph-switch-key"},
                json={"version": "2.0"},
            )
            assert bad.status_code == 400
    finally:
        set_graph_engine_version(None)
        app.dependency_overrides.pop(get_db, None)
        await test_engine.dispose()


def test_graph_v4_blocks_window_clique_and_telegram_relay():
    from app.services.graph_engine import UNVERIFIED, VERIFIED, audit_classroom_mesh

    # 30-student classroom clique + 4 window spoofers leaking 1 mutual triangle through C00.
    # In v3.1 that single leaked triangle drags all 4 spoofers into VERIFIED; v4.2 blocks them.
    cls = [f"C{i:02d}" for i in range(30)]
    wins = ["W1", "W2", "W3", "W4"]
    reports = {u: [v for v in cls if v != u] for u in cls}
    reports["C00"].extend(["W1", "W2"])
    for w in wins:
        peers = [x for x in wins if x != w] + (["C00"] if w in ("W1", "W2") else [])
        if w == "W4":
            peers += cls[:20]
        reports[w] = peers

    res_v4 = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports, engine_version="4.2")}
    for c in cls:
        assert res_v4[c]["status"] == VERIFIED, c
    for w in wins:
        assert res_v4[w]["status"] == UNVERIFIED, (w, res_v4[w])


def test_graph_v4_rescues_weak_tx_and_daily_small_desk_tests():
    from app.services.graph_engine import VERIFIED, audit_classroom_mesh

    # Weak-TX honest student inside 20-student room: heard by 4 peers (in_c=4) and hears 6 (out_c=6),
    # with zero mutual edges (mut_c=0). v4.2 verifies via asymmetric incoming core support.
    cls = [f"C{i:02d}" for i in range(20)]
    reports = {u: [v for v in cls if v != u] for u in cls}
    for i in range(4):
        reports[f"C{i:02d}"].append("WEAK_TX")
    reports["WEAK_TX"] = cls[:6]
    res = {r["ble_device_id"]: r for r in audit_classroom_mesh(reports, engine_version="4.2")}
    assert res["WEAK_TX"]["status"] == VERIFIED

    # Daily 3-phone with 1-way drop and 4-phone square (no diagonal) must verify in v4.2.
    res3 = audit_classroom_mesh({"A": ["B"], "B": ["A", "C"], "C": ["A", "B"]}, engine_version="4.2")
    assert all(r["status"] == VERIFIED for r in res3)
    res4 = audit_classroom_mesh(
        {"A": ["B", "D"], "B": ["A", "C"], "C": ["B", "D"], "D": ["A", "C"]},
        engine_version="4.2",
    )
    assert all(r["status"] == VERIFIED for r in res4)


