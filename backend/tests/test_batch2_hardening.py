import base64
import io
import math
import uuid
from datetime import datetime, timedelta, timezone

import numpy as np
import pytest
from httpx import ASGITransport, AsyncClient
from PIL import Image
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.database import get_db
from app.main import app
from app.models.attendance import AttendanceRecord, AttendanceSession, Base, Course, FaceEnrollment, User
from app.services import session_audit
from app.services.face_engine import SessionFaceRegistry, face_registry
from tests.test_backend import _register_battery_student, _register_test_teacher


def _make_jpeg_bytes(color=(180, 140, 120)) -> bytes:
    img = Image.new("RGB", (112, 112), color=color)
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    return buf.getvalue()


def test_face_engine_landmarks_rlock_and_json_image_b_b64():
    # 1. YuNet [4:14] landmark yaw proxy + ArcFace swapRB=True sanity check
    engine = face_registry.engine
    info = engine.get_hardware_acceleration_info()
    assert not hasattr(engine, "ort_recognizer_session")
    assert info["onnxruntime_available"] is True
    assert "CPUExecutionProvider" in info["onnxruntime_providers"]

    class _FakeDetector:
        def setInputSize(self, _sz):
            return None

        def detect(self, _img):
            # [x, y, w, h, rx, ry, lx, ly, nx, ny, rm_x, rm_y, lm_x, lm_y, score]
            face = np.array(
                [10, 10, 60, 80, 20, 30, 50, 30, 42, 48, 25, 65, 45, 65, 0.99],
                dtype=np.float32,
            )
            return 1, np.array([face], dtype=np.float32)

    orig_detector = engine.detector
    engine.detector = _FakeDetector()
    session_audit._schedule.clear()
    try:
        cap = engine.extract_capture(_make_jpeg_bytes())
        assert cap.has_face
        # eye_mid_x = (20 + 50)/2 = 35, nx = 42, interocular = hypot(30, 0) = 30 -> 7/30
        assert math.isclose(cap.yaw, 7.0 / 30.0, rel_tol=1e-4)
    finally:
        engine.detector = orig_detector

    # 2. RLock prevents deadlock when _prune_stale_sessions_locked runs under lock +
    #    JSON embedding path populates both image_a_b64 and image_b_b64.
    reg = SessionFaceRegistry(engine=engine)
    raw_a = _make_jpeg_bytes((180, 140, 120))
    raw_b = _make_jpeg_bytes((181, 140, 120))
    b64_a = base64.b64encode(raw_a).decode("utf-8")
    b64_b = base64.b64encode(raw_b).decode("utf-8")
    vec = np.ones(engine.embed_dim, dtype=np.float32)
    vec /= float(np.linalg.norm(vec))

    # Inject a stale session to exercise recursive _clear_session_locked inside lock
    reg._session_timestamps["stale-sess"] = 0.0
    reg._registry["stale-sess"] = {"X": {}}

    res_a = reg.register_and_check(
        session_id="live-sess",
        student_key="STU001",
        roll_number="2201",
        face_base64=b64_a,
        face_bytes=raw_a,
        embedding=vec,
    )
    assert not res_a.is_duplicate
    assert "stale-sess" not in reg._session_timestamps

    res_b = reg.register_and_check(
        session_id="live-sess",
        student_key="STU002",
        roll_number="2202",
        face_base64=b64_b,
        face_bytes=raw_b,
        embedding=vec,
    )
    assert res_b.is_duplicate
    pairs = reg.get_flagged_pairs("live-sess")
    assert len(pairs) == 1
    assert pairs[0]["image_a_b64"] == b64_a
    assert pairs[0]["image_b_b64"] == b64_b


@pytest.mark.anyio
async def test_audit_scheduler_clears_audit_due_after_audit():
    engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    session_audit._schedule.clear()
    try:
        async with factory() as db:
            now = datetime.now(timezone.utc)
            teacher = User(
                id=uuid.uuid4(),
                email="audit.sched@univ.edu",
                hashed_password="x",
                full_name="Audit Sched Teacher",
                role="TEACHER",
            )
            course = Course(
                id=uuid.uuid4(),
                course_code="CS-AUD",
                course_name="Audit Course",
                teacher_id=teacher.id,
            )
            db.add(teacher)
            db.add(course)
            await db.flush()
            sess = AttendanceSession(
                id=uuid.uuid4(),
                course_id=course.id,
                teacher_id=teacher.id,
                session_token="AUD1",
                status="ACTIVE",
                started_at=now - timedelta(seconds=50),
                game_starts_at=now - timedelta(seconds=48),
                game_ends_at=now - timedelta(seconds=10),
                total_enrolled=1,
            )
            db.add(sess)
            await db.commit()
            sid = str(sess.id)

            await session_audit.register_session_schedule(sid, sess.started_at, sess.game_ends_at)
            assert session_audit._schedule[sid][0] is not None

            did_run = await session_audit.run_engine_audit(sess.id, db)
            assert did_run is True
            # After audit runs, audit_due must be None so scheduler sleeps until lock_due (60s)
            audit_due, lock_due = session_audit._schedule[sid]
            assert audit_due is None
            assert session_audit._next_wake(now) == lock_due

            # Rebuild from DB while audit_run_at is already stamped keeps audit_due=None
            await session_audit.rebuild_schedule_from_db(db)
            assert session_audit._schedule[sid][0] is None
            await session_audit.unregister_session_schedule(sid)
    finally:
        session_audit._schedule.clear()
        await engine.dispose()


@pytest.mark.anyio
async def test_identity_mismatch_review_frozen_and_raw_headers_422():
    face_registry.clear_all()
    engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with factory() as session:
            yield session

    app.dependency_overrides[get_db] = override_get_db
    raw = _make_jpeg_bytes()

    session_audit._schedule.clear()
    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_teacher = await _register_test_teacher(client, factory, "Prof Freeze", "freeze.teacher@univ.edu")
            tok_student = await _register_battery_student(client, factory)

            async with factory() as session:
                student = (await session.execute(select(User).where(User.role == "STUDENT"))).scalars().first()
                assert student is not None
                capture = face_registry.engine.extract_capture(raw)
                vec = capture.embedding.flatten().tolist()
                orth = [0.0] * len(vec)
                orth[0], orth[1] = -vec[1], vec[0]
                norm = float(np.linalg.norm(orth))
                orth = [x / norm for x in orth]
                session.add(
                    FaceEnrollment(
                        student_id=student.id,
                        embeddings=[
                            {
                                "vec": list(orth),
                                "day": "2026-01-01",
                                "quality": 100.0,
                                "yaw": 0.0,
                                "exposure": 120.0,
                                "created_at": "2026-01-01T00:00:00+00:00",
                            }
                            for _ in range(5)
                        ],
                        centroid=list(orth),
                        ref_count=5,
                        ref_days=2,
                        distinct_days=["2026-01-01", "2026-01-02"],
                    )
                )
                await session.commit()
                student_id = student.id

            # Invalid header formats on raw bytes check-in must return HTTP 422, never 500
            bad_score = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                content=raw,
                headers={
                    "Authorization": f"Bearer {tok_student}",
                    "Content-Type": "image/jpeg",
                    "X-Session-Salt": "DEMO1",
                    "X-Game-Score": "not-an-int",
                },
            )
            assert bad_score.status_code == 422

            too_many_neighbors = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                content=raw,
                headers={
                    "Authorization": f"Bearer {tok_student}",
                    "Content-Type": "image/jpeg",
                    "X-Session-Salt": "DEMO1",
                    "X-Neighbors": "P" * 51,
                },
            )
            assert too_many_neighbors.status_code == 422

            # Trigger IDENTITY_MISMATCH_REVIEW
            mismatch_res = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                content=raw,
                headers={
                    "Authorization": f"Bearer {tok_student}",
                    "Content-Type": "image/jpeg",
                    "X-Session-Salt": "DEMO1",
                    "X-Game-Score": "22",
                },
            )
            assert mismatch_res.status_code == 200
            assert mismatch_res.json()["face_verified"] is False

            # Resubmitting cleanly without image or hitting finalize must NEVER clear IDENTITY_MISMATCH_REVIEW
            resubmit = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                headers={"Authorization": f"Bearer {tok_student}"},
                json={"neighbors": [], "session_salt": "DEMO1", "game_score": 25},
            )
            assert resubmit.status_code == 200

            async with factory() as session:
                sess = (
                    await session.execute(select(AttendanceSession))
                ).scalars().first()
                assert sess is not None
                fin = await client.post(
                    f"/api/v1/attendance/sessions/{sess.id}/finalize",
                    headers={"Authorization": f"Bearer {tok_teacher}"},
                    json={"records": []},
                )
                assert fin.status_code in (200, 403)

            async with factory() as session:
                rec = (
                    await session.execute(
                        select(AttendanceRecord).where(AttendanceRecord.student_id == student_id)
                    )
                ).scalars().first()
                assert rec is not None
                assert rec.status == "IDENTITY_MISMATCH_REVIEW"
    finally:
        app.dependency_overrides.pop(get_db, None)
        await engine.dispose()


@pytest.mark.anyio
async def test_active_eligible_count_and_40s_schedule():
    from app.core.college import ensure_default_college_and_backfill
    from app.core.security import create_access_token

    engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with factory() as session:
            yield session

    app.dependency_overrides[get_db] = override_get_db
    session_audit._schedule.clear()
    try:
        async with factory() as s:
            college = await ensure_default_college_and_backfill(s)
            teacher = User(
                id=uuid.uuid4(), college_id=college.id, full_name="Prof 40s",
                email="prof40s@univ.edu", hashed_password="x", role="TEACHER", roll_number="EMP40",
            )
            student = User(
                id=uuid.uuid4(), college_id=college.id, full_name="Stu 40s",
                email="stu40s@univ.edu", hashed_password="x", role="STUDENT",
                roll_number="24ST401", program="B.Tech", department="IT", semester=3,
            )
            c_match = Course(
                id=uuid.uuid4(), college_id=college.id, course_code="IT-301",
                course_name="DSA", teacher_id=teacher.id, program="B.Tech", department="IT", semester=3,
            )
            c_other = Course(
                id=uuid.uuid4(), college_id=college.id, course_code="IT-501",
                course_name="Compilers", teacher_id=teacher.id, program="B.Tech", department="IT", semester=5,
            )
            s.add_all([teacher, student, c_match, c_other])
            await s.commit()
            tok_teacher = create_access_token({"sub": str(teacher.id)})
            tok_student = create_access_token({"sub": str(student.id)})
            c_match_id = str(c_match.id)
            c_other_id = str(c_other.id)

        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            r_other = await client.post(
                "/api/v1/attendance/sessions",
                headers={"Authorization": f"Bearer {tok_teacher}"},
                json={"session_token": "S501", "course_id": c_other_id},
            )
            assert r_other.status_code == 201

            r0 = await client.get(
                "/api/v1/attendance/sessions/active-eligible",
                headers={"Authorization": f"Bearer {tok_student}"},
            )
            assert r0.status_code == 200
            assert r0.json()["eligible_count"] == 0

            r_match = await client.post(
                "/api/v1/attendance/sessions",
                headers={"Authorization": f"Bearer {tok_teacher}"},
                json={"session_token": "S301", "course_id": c_match_id},
            )
            assert r_match.status_code == 201
            sess_data = r_match.json()
            sid = sess_data["id"]

            r1 = await client.get(
                "/api/v1/attendance/sessions/active-eligible",
                headers={"Authorization": f"Bearer {tok_student}"},
            )
            assert r1.status_code == 200
            assert r1.json()["eligible_count"] == 1

            # Verify 10s lead-in, 32s game end, 37.5s audit_due, 40s lock_due
            def _utc(iso: str) -> datetime:
                dt = datetime.fromisoformat(iso)
                return dt if dt.tzinfo else dt.replace(tzinfo=timezone.utc)

            started_at = _utc(sess_data["started_at"])
            game_starts_at = _utc(sess_data["game_starts_at"])
            game_ends_at = _utc(sess_data["game_ends_at"])
            assert round((game_starts_at - started_at).total_seconds(), 2) == 10.0
            assert round((game_ends_at - started_at).total_seconds(), 2) == 32.0
            audit_due, lock_due = session_audit._schedule[sid]
            assert audit_due is not None and lock_due is not None
            assert round((audit_due - started_at).total_seconds(), 2) == 37.5
            assert round((lock_due - started_at).total_seconds(), 2) == 40.0
    finally:
        session_audit._schedule.clear()
        app.dependency_overrides.pop(get_db, None)
        await engine.dispose()


@pytest.mark.anyio
async def test_submit_face_precheck_fastpath_rescue_and_cluster_recheck(monkeypatch):
    from app.core.college import ensure_default_college_and_backfill
    from app.core.security import create_access_token
    from app.services.face_engine import FaceCapture

    face_registry.clear_all()
    engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with factory() as session:
            yield session

    app.dependency_overrides[get_db] = override_get_db
    raw_good = _make_jpeg_bytes((190, 150, 130))
    raw_bad = _make_jpeg_bytes((40, 40, 220))
    raw_cluster_peer = _make_jpeg_bytes((185, 148, 128))

    dim = face_registry.engine.embed_dim
    base_vec = np.zeros(dim, dtype=np.float32)
    base_vec[0] = 1.0
    orth_vec = np.zeros(dim, dtype=np.float32)
    orth_vec[1] = 1.0
    # Cosine similarity with base_vec = 0.56 (below 0.68 distant gate, above 0.52 cluster gate)
    cluster_vec = np.zeros(dim, dtype=np.float32)
    cluster_vec[0] = 0.56
    cluster_vec[2] = math.sqrt(1.0 - 0.56 ** 2)

    decode_calls = 0

    def fake_extract_capture(img_bytes: bytes):
        nonlocal decode_calls
        decode_calls += 1
        if img_bytes == raw_good:
            emb = base_vec.copy()
        elif img_bytes == raw_bad:
            emb = orth_vec.copy()
        elif img_bytes == raw_cluster_peer:
            emb = cluster_vec.copy()
        else:
            emb = orth_vec.copy()
        return FaceCapture(has_face=True, embedding=emb, remark="OK", blur=120.0, yaw=0.05, exposure=120.0)

    monkeypatch.setattr(face_registry.engine, "extract_capture", fake_extract_capture)
    session_audit._schedule.clear()

    try:
        async with factory() as s:
            college = await ensure_default_college_and_backfill(s)
            teacher = User(
                id=uuid.uuid4(), college_id=college.id, full_name="Prof Precheck",
                email="prof.pre@univ.edu", hashed_password="x", role="TEACHER", roll_number="EMP91",
            )
            stu_enrolled_ok = User(
                id=uuid.uuid4(), college_id=college.id, full_name="Stu Ok",
                email="stu.ok@univ.edu", hashed_password="x", role="STUDENT",
                roll_number="24PC001", program="B.Tech", semester=3,
            )
            stu_enrolled_rescue = User(
                id=uuid.uuid4(), college_id=college.id, full_name="Stu Rescue",
                email="stu.res@univ.edu", hashed_password="x", role="STUDENT",
                roll_number="24PC002", program="B.Tech", semester=3,
            )
            stu_unenrolled_a = User(
                id=uuid.uuid4(), college_id=college.id, full_name="Stu UnA",
                email="stu.una@univ.edu", hashed_password="x", role="STUDENT",
                roll_number="24PC003", program="B.Tech", semester=3,
            )
            stu_unenrolled_b = User(
                id=uuid.uuid4(), college_id=college.id, full_name="Stu UnB",
                email="stu.unb@univ.edu", hashed_password="x", role="STUDENT",
                roll_number="24PC004", program="B.Tech", semester=3,
            )
            course = Course(
                id=uuid.uuid4(), college_id=college.id, course_code="PC-101",
                course_name="Precheck", teacher_id=teacher.id, program="B.Tech", semester=3,
            )
            now = datetime.now(timezone.utc)
            sess = AttendanceSession(
                id=uuid.uuid4(), college_id=college.id, course_id=course.id, teacher_id=teacher.id,
                session_token="PC01", session_salt="deadcafe" * 4, status="ACTIVE",
                eligibility_program="B.Tech", eligibility_semester=3,
                started_at=now, game_starts_at=now + timedelta(seconds=10),
                game_ends_at=now + timedelta(seconds=32),
            )
            refs = [
                {
                    "vec": base_vec.tolist(), "day": "2026-01-01", "quality": 100.0,
                    "yaw": 0.0, "exposure": 120.0, "created_at": "2026-01-01T00:00:00+00:00",
                }
                for _ in range(5)
            ]
            s.add_all([teacher, stu_enrolled_ok, stu_enrolled_rescue, stu_unenrolled_a, stu_unenrolled_b, course, sess])
            s.add_all([
                FaceEnrollment(
                    student_id=stu_enrolled_ok.id, embeddings=refs, centroid=base_vec.tolist(),
                    ref_count=5, ref_days=2, distinct_days=["2026-01-01", "2026-01-02"],
                ),
                FaceEnrollment(
                    student_id=stu_enrolled_rescue.id, embeddings=refs, centroid=base_vec.tolist(),
                    ref_count=5, ref_days=2, distinct_days=["2026-01-01", "2026-01-02"],
                ),
            ])
            await s.commit()

            from app.routers.attendance import user_device_key, valid_wire_salts
            salt = valid_wire_salts(sess)[0]
            sid = str(sess.id)
            tok_ok = create_access_token({"sub": str(stu_enrolled_ok.id)})
            tok_res = create_access_token({"sub": str(stu_enrolled_rescue.id)})
            tok_una = create_access_token({"sub": str(stu_unenrolled_a.id)})
            tok_unb = create_access_token({"sub": str(stu_unenrolled_b.id)})
            key_una = user_device_key(stu_unenrolled_a)
            key_unb = user_device_key(stu_unenrolled_b)
            rescue_uid = stu_enrolled_rescue.id

        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            # 1. Enrolled F1 pass -> final /submit-neighbors with NO image skips decode cleanly.
            pre_ok = await client.post(
                f"/api/v1/attendance/sessions/{sid}/submit-face",
                content=raw_good,
                headers={"Authorization": f"Bearer {tok_ok}", "Content-Type": "image/jpeg", "X-Session-Salt": salt},
            )
            assert pre_ok.status_code == 200
            assert pre_ok.json()["face_verified"] is True
            calls_before_neighbors = decode_calls
            fin_ok = await client.post(
                f"/api/v1/attendance/sessions/{sid}/submit-neighbors",
                headers={"Authorization": f"Bearer {tok_ok}"},
                json={"neighbors": [], "session_salt": salt, "game_score": 25},
            )
            assert fin_ok.status_code == 200
            assert fin_ok.json()["face_verified"] is True
            assert "[precheck]" in (fin_ok.json()["face_diagnostic"] or "")
            assert decode_calls == calls_before_neighbors

            # 2. Enrolled F1 mismatch -> returns face_verified=False WITHOUT frozen mismatch, then Saviour frame rescues.
            pre_fail = await client.post(
                f"/api/v1/attendance/sessions/{sid}/submit-face",
                content=raw_bad,
                headers={"Authorization": f"Bearer {tok_res}", "Content-Type": "image/jpeg", "X-Session-Salt": salt},
            )
            assert pre_fail.status_code == 200
            assert pre_fail.json()["face_verified"] is False
            async with factory() as s:
                early_rec = (
                    await s.execute(select(AttendanceRecord).where(AttendanceRecord.student_id == rescue_uid))
                ).scalars().first()
                assert early_rec is None

            fin_rescue = await client.post(
                f"/api/v1/attendance/sessions/{sid}/submit-neighbors",
                content=raw_good,
                headers={
                    "Authorization": f"Bearer {tok_res}",
                    "Content-Type": "image/jpeg",
                    "X-Session-Salt": salt,
                    "X-Game-Score": "22",
                },
            )
            assert fin_rescue.status_code == 200
            assert fin_rescue.json()["face_verified"] is True

            # 3. Unenrolled precheck passes 0.68 distant gate, then 0.52 BLE cluster peer check catches duplicate on /submit-neighbors.
            p_una = await client.post(
                f"/api/v1/attendance/sessions/{sid}/submit-face",
                content=raw_good,
                headers={"Authorization": f"Bearer {tok_una}", "Content-Type": "image/jpeg", "X-Session-Salt": salt},
            )
            p_unb = await client.post(
                f"/api/v1/attendance/sessions/{sid}/submit-face",
                content=raw_cluster_peer,
                headers={"Authorization": f"Bearer {tok_unb}", "Content-Type": "image/jpeg", "X-Session-Salt": salt},
            )
            assert p_una.status_code == 200 and p_una.json()["face_verified"] is True
            assert p_unb.status_code == 200 and p_unb.json()["face_verified"] is True

            s_una = await client.post(
                f"/api/v1/attendance/sessions/{sid}/submit-neighbors",
                headers={"Authorization": f"Bearer {tok_una}"},
                json={"neighbors": [key_unb], "session_salt": salt, "game_score": 20},
            )
            assert s_una.status_code == 403
            assert "Duplicate face" in s_una.json()["detail"]
    finally:
        face_registry.clear_all()
        session_audit._schedule.clear()
        app.dependency_overrides.pop(get_db, None)
        await engine.dispose()
