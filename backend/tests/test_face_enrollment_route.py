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
