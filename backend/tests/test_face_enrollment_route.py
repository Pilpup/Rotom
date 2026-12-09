import io

import numpy as np
import pytest
from httpx import ASGITransport, AsyncClient
from PIL import Image
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.database import get_db
from app.main import app
from app.models.attendance import AttendanceRecord, Base, FaceEnrollment, User
from app.services.face_engine import face_registry
from tests.test_backend import _register_battery_student, _register_test_teacher


@pytest.mark.anyio
async def test_flipped_student_1to1_match_and_remark_grade_mismatch():
    face_registry.clear_all()
    engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with factory() as session:
            yield session

    app.dependency_overrides[get_db] = override_get_db

    img = Image.new("RGB", (100, 100), color=(180, 140, 120))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    raw = buf.getvalue()

    headers = {
        "Content-Type": "image/jpeg",
        "X-Session-Salt": "DEMO1",
        "X-Student-Id": "FLIP1",
        "X-Neighbors": "PEER-A1",
        "X-Game-Score": "20",
    }

    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            token = await _register_battery_student(client, factory)
            headers["Authorization"] = f"Bearer {token}"
            async with factory() as session:
                student = (await session.execute(select(User).where(User.role == "STUDENT"))).scalars().first()
                assert student is not None
                capture = face_registry.engine.extract_capture(raw)
                assert capture.has_face
                vec = capture.embedding.flatten().tolist()
                refs = [
                    {"vec": list(vec), "day": "2026-01-01", "quality": 100.0,
                     "yaw": 0.0, "exposure": 120.0, "created_at": "2026-01-01T00:00:00+00:00"}
                    for _ in range(5)
                ]
                session.add(FaceEnrollment(
                    student_id=student.id, embeddings=refs, centroid=list(vec),
                    ref_count=5, ref_days=2, distinct_days=["2026-01-01", "2026-01-02"],
                ))
                await session.commit()
                student_id = student.id

            # Match: verified, no classmate cross-comparison, no 403.
            res = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                content=raw, headers=headers,
            )
            assert res.status_code == 200, res.text
            assert res.json()["face_verified"] is True
            assert "1:1 FACE VERIFIED" in res.json()["face_diagnostic"]

            # Mismatch: remark-grade hold, never a hard 403.
            orthogonal = [0.0] * len(vec)
            orthogonal[0], orthogonal[1] = -vec[1], vec[0]
            norm = float(np.linalg.norm(orthogonal))
            orthogonal = [x / norm for x in orthogonal]
            async with factory() as session:
                row = (await session.execute(
                    select(FaceEnrollment).where(FaceEnrollment.student_id == student_id)
                )).scalars().first()
                row.embeddings = [
                    {"vec": list(orthogonal), "day": "2026-01-01", "quality": 100.0,
                     "yaw": 0.0, "exposure": 120.0, "created_at": "2026-01-01T00:00:00+00:00"}
                    for _ in range(5)
                ]
                row.centroid = list(orthogonal)
                await session.commit()

            res2 = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                content=raw, headers=headers,
            )
            assert res2.status_code == 200, res2.text
            assert res2.json()["face_verified"] is False
            assert "IDENTITY MISMATCH" in res2.json()["face_diagnostic"]

            async with factory() as session:
                rec = (await session.execute(
                    select(AttendanceRecord).where(AttendanceRecord.student_id == student_id)
                )).scalars().first()
                assert rec is not None
                assert rec.status == "IDENTITY_MISMATCH_REVIEW"
    finally:
        app.dependency_overrides.pop(get_db, None)
        await engine.dispose()


@pytest.mark.anyio
async def test_mismatch_override_resets_enrollment_and_head_width_swap_recovers():
    face_registry.clear_all()
    engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with factory() as session:
            yield session

    app.dependency_overrides[get_db] = override_get_db

    img = Image.new("RGB", (100, 100), color=(180, 140, 120))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    raw = buf.getvalue()

    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_teacher = await _register_test_teacher(client, factory, "Prof Reset", "reset.teacher@univ.edu")
            tok_student = await _register_battery_student(client, factory)
            headers = {
                "Content-Type": "image/jpeg",
                "Authorization": f"Bearer {tok_student}",
                "X-Session-Salt": "DEMO1",
                "X-Student-Id": "FLIP-RESET",
                "X-Neighbors": "PEER-B1",
                "X-Game-Score": "20",
            }
            capture = face_registry.engine.extract_capture(raw)
            assert capture.has_face and capture.embedding is not None
            live_dim = len(capture.embedding.flatten())
            wrong_dim = 128 if live_dim != 128 else 512

            # 1) Stored enrollment from a different head width must auto-reset via open-set harvest.
            async with factory() as session:
                student = (await session.execute(select(User).where(User.role == "STUDENT"))).scalars().first()
                assert student is not None
                stale_vec = [1.0] + [0.0] * (wrong_dim - 1)
                session.add(FaceEnrollment(
                    student_id=student.id,
                    embeddings=[
                        {"vec": list(stale_vec), "day": "2026-01-01", "quality": 100.0,
                         "yaw": 0.0, "exposure": 120.0, "created_at": "2026-01-01T00:00:00+00:00"}
                        for _ in range(5)
                    ],
                    centroid=list(stale_vec),
                    ref_count=5,
                    ref_days=2,
                    distinct_days=["2026-01-01", "2026-01-02"],
                ))
                await session.commit()
                student_id = student.id

            res_swap = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                content=raw,
                headers=headers,
            )
            assert res_swap.status_code == 200, res_swap.text
            assert res_swap.json()["face_verified"] is True

            async with factory() as session:
                row = (await session.execute(
                    select(FaceEnrollment).where(FaceEnrollment.student_id == student_id)
                )).scalars().first()
                assert row is not None
                assert row.ref_count == 1
                assert len(row.embeddings[0]["vec"]) == live_dim

                # 2) Trigger IDENTITY_MISMATCH_REVIEW using an orthogonal flipped template.
                vec = capture.embedding.flatten().tolist()
                orth = [0.0] * len(vec)
                orth[0], orth[1] = -vec[1], vec[0]
                norm = float(np.linalg.norm(orth))
                orth = [x / norm for x in orth]
                row.embeddings = [
                    {"vec": list(orth), "day": "2026-01-01", "quality": 100.0,
                     "yaw": 0.0, "exposure": 120.0, "created_at": "2026-01-01T00:00:00+00:00"}
                    for _ in range(5)
                ]
                row.centroid = list(orth)
                row.ref_count = 5
                row.ref_days = 2
                row.distinct_days = ["2026-01-01", "2026-01-02"]
                await session.commit()

            face_registry.clear_all()
            res_mismatch = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                content=raw,
                headers=headers,
            )
            assert res_mismatch.status_code == 200, res_mismatch.text
            assert res_mismatch.json()["face_verified"] is False

            async with factory() as session:
                rec = (await session.execute(
                    select(AttendanceRecord).where(AttendanceRecord.student_id == student_id)
                )).scalars().first()
                assert rec is not None and rec.status == "IDENTITY_MISMATCH_REVIEW"
                assert "blur=" in (rec.remarks or "") and "rescued=" in (rec.remarks or "")
                rec_id = rec.id

            # Teacher verifies the student -> poisoned FaceEnrollment must reset cleanly.
            res_override = await client.patch(
                f"/api/v1/attendance/records/{rec_id}/override",
                headers={"Authorization": f"Bearer {tok_teacher}"},
                json={"status": "VERIFIED", "remarks": "Present in front row"},
            )
            assert res_override.status_code == 200, res_override.text
            assert res_override.json()["status"] == "VERIFIED"

            async with factory() as session:
                row_after = (await session.execute(
                    select(FaceEnrollment).where(FaceEnrollment.student_id == student_id)
                )).scalars().first()
                assert row_after is None

            # Re-enroll once, then test explicit teacher reset endpoint + student 403 guard.
            face_registry.clear_all()
            await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                content=raw,
                headers=headers,
            )
            res_forbidden = await client.post(
                f"/api/v1/attendance/students/{student_id}/face-enrollment/reset",
                headers={"Authorization": f"Bearer {tok_student}"},
            )
            assert res_forbidden.status_code == 403

            res_reset = await client.post(
                f"/api/v1/attendance/students/{student_id}/face-enrollment/reset",
                headers={"Authorization": f"Bearer {tok_teacher}"},
            )
            assert res_reset.status_code == 200, res_reset.text
            assert res_reset.json()["cleared"] is True
            async with factory() as session:
                assert (await session.execute(
                    select(FaceEnrollment).where(FaceEnrollment.student_id == student_id)
                )).scalars().first() is None
    finally:
        app.dependency_overrides.pop(get_db, None)
        await engine.dispose()


@pytest.mark.anyio
async def test_backup_face_lazy_rescue_and_zero_cpu_when_primary_passes(monkeypatch):
    import base64

    face_registry.clear_all()
    engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with factory() as session:
            yield session

    app.dependency_overrides[get_db] = override_get_db

    # Two distinct solid-color synthetic images -> orthogonal/distinct synthetic embeddings in pytest
    img_good = Image.new("RGB", (100, 100), color=(210, 140, 100))
    buf_good = io.BytesIO()
    img_good.save(buf_good, format="JPEG")
    raw_good = buf_good.getvalue()
    b64_good = base64.b64encode(raw_good).decode("ascii")

    img_bad = Image.new("RGB", (100, 100), color=(100, 100, 220))
    buf_bad = io.BytesIO()
    img_bad.save(buf_bad, format="JPEG")
    raw_bad = buf_bad.getvalue()
    b64_bad = base64.b64encode(raw_bad).decode("ascii")

    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            token = await _register_battery_student(client, factory)
            headers = {"Authorization": f"Bearer {token}"}
            async with factory() as session:
                student = (await session.execute(select(User).where(User.role == "STUDENT"))).scalars().first()
                assert student is not None
                cap_good = face_registry.engine.extract_capture(raw_good)
                vec = cap_good.embedding.flatten().tolist()
                session.add(FaceEnrollment(
                    student_id=student.id,
                    embeddings=[
                        {"vec": list(vec), "day": "2026-01-01", "quality": 100.0,
                         "yaw": 0.0, "exposure": 120.0, "created_at": "2026-01-01T00:00:00+00:00"}
                        for _ in range(5)
                    ],
                    centroid=list(vec),
                    ref_count=5,
                    ref_days=2,
                    distinct_days=["2026-01-01", "2026-01-02"],
                ))
                await session.commit()

            # Track extract_capture calls and return orthogonal vector for raw_bad
            calls = {"n": 0}
            orig_extract = face_registry.engine.extract_capture
            from app.services.face_engine import FaceCapture

            def counted_extract(b):
                calls["n"] += 1
                cap = orig_extract(b)
                if b == raw_bad and cap.embedding is not None:
                    v = cap.embedding.flatten()
                    orth = np.zeros_like(v)
                    orth[0], orth[1] = -vec[1], vec[0]
                    orth = orth / float(np.linalg.norm(orth))
                    return FaceCapture(True, orth.reshape(1, -1), cap.remark)
                return cap

            monkeypatch.setattr(face_registry.engine, "extract_capture", counted_extract)

            # 1) Primary passes -> backup is NOT even decoded (calls == 1)
            res_ok = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                headers=headers,
                json={
                    "neighbors": ["PEER-C1"],
                    "session_salt": "DEMO1",
                    "game_score": 20,
                    "face_image_base64": b64_good,
                    "face_image_backup_base64": b64_bad,
                },
            )
            assert res_ok.status_code == 200, res_ok.text
            assert res_ok.json()["face_verified"] is True
            assert calls["n"] == 1

            # 2) Primary mismatches 1:1 -> backup rescues in SAME request (calls increases by 2 -> total 3)
            res_rescue = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                headers=headers,
                json={
                    "neighbors": ["PEER-C1"],
                    "session_salt": "DEMO1",
                    "game_score": 20,
                    "face_image_base64": b64_bad,
                    "face_image_backup_base64": b64_good,
                },
            )
            assert res_rescue.status_code == 200, res_rescue.text
            assert res_rescue.json()["face_verified"] is True
            assert "via backup frame" in res_rescue.json()["face_diagnostic"]
            assert calls["n"] == 3
    finally:
        app.dependency_overrides.pop(get_db, None)
        await engine.dispose()


@pytest.mark.anyio
async def test_flagged_faces_includes_1to1_mismatch_and_survives_session_lock():
    import base64
    from app.models.attendance import AttendanceSession

    face_registry.clear_all()
    engine = create_async_engine("sqlite+aiosqlite:///:memory:", echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def override_get_db():
        async with factory() as session:
            yield session

    app.dependency_overrides[get_db] = override_get_db

    img = Image.new("RGB", (100, 100), color=(180, 140, 120))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    raw = buf.getvalue()
    b64_raw = base64.b64encode(raw).decode("utf-8")

    try:
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            tok_teacher = await _register_test_teacher(client, factory, "Prof Face", "face.teacher@univ.edu")
            tok_student = await _register_battery_student(client, factory)

            capture = face_registry.engine.extract_capture(raw)
            vec = capture.embedding.flatten().tolist()
            orth = [0.0] * len(vec)
            orth[0], orth[1] = -vec[1], vec[0]
            norm = float(np.linalg.norm(orth))
            orth = [x / norm for x in orth]

            async with factory() as session:
                student = (await session.execute(select(User).where(User.role == "STUDENT"))).scalars().first()
                session.add(FaceEnrollment(
                    student_id=student.id,
                    embeddings=[
                        {"vec": list(orth), "day": "2026-01-01", "quality": 100.0,
                         "yaw": 0.0, "exposure": 120.0, "created_at": "2026-01-01T00:00:00+00:00"}
                        for _ in range(5)
                    ],
                    centroid=list(orth),
                    ref_count=5,
                    ref_days=2,
                    distinct_days=["2026-01-01", "2026-01-02"],
                ))
                await session.commit()

            # Trigger 1:1 mismatch
            res_sub = await client.post(
                "/api/v1/attendance/sessions/AUTO-101/submit-neighbors",
                content=raw,
                headers={
                    "Content-Type": "image/jpeg",
                    "Authorization": f"Bearer {tok_student}",
                    "X-Session-Salt": "DEMO1",
                    "X-Game-Score": "20",
                },
            )
            assert res_sub.status_code == 200, res_sub.text
            assert res_sub.json()["face_verified"] is False

            # Simulate session lock (clears active matrices/embeddings, retains flagged thumbnails)
            async with factory() as session:
                sess = (await session.execute(select(AttendanceSession))).scalars().first()
                assert sess is not None
                sid = str(sess.id)
            face_registry.clear_session_embeddings(sid)

            res_flagged = await client.get(
                f"/api/v1/attendance/sessions/{sid}/flagged-faces",
                headers={"Authorization": f"Bearer {tok_teacher}"},
            )
            assert res_flagged.status_code == 200, res_flagged.text
            body = res_flagged.json()
            assert body["count"] == 1
            assert len(body["flagged_mismatches"]) == 1
            assert body["flagged_mismatches"][0]["image_b64"] == b64_raw
    finally:
        app.dependency_overrides.pop(get_db, None)
        await engine.dispose()
