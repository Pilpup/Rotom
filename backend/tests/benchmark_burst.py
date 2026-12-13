# Burst Benchmark

from __future__ import annotations

import asyncio
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import io
import os
import statistics
import time
import uuid

import cv2
from httpx import ASGITransport, AsyncClient
import numpy as np
from PIL import Image
from sqlalchemy import event
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.core.college import ensure_default_college_and_backfill
from app.core.security import create_access_token
from app.database import get_db
from app.main import app
from app.models.attendance import AttendanceSession, Base, Course, FaceEnrollment, User
from app.routers.attendance import valid_wire_salts
from app.services.face_engine import SessionFaceRegistry, face_registry
from app.services.rate_limiter import submit_rate_limiter


# Synthetic Image
def _build_synthetic_face_like_jpeg() -> bytes:
    rng = np.random.default_rng(123)
    img = rng.integers(60, 200, size=(480, 640, 3), dtype=np.uint8)
    ok, buf = cv2.imencode(".jpg", img)
    assert ok
    return buf.tobytes()


# Face Benchmark
def bench_face_stage(n: int = 70) -> None:
    eng = face_registry.engine
    raw = _build_synthetic_face_like_jpeg()

    # Warmup — excludes first-call model initialization from timed runs
    eng.extract_capture(raw)

    # Pooled Extraction
    t0 = time.perf_counter()
    with ThreadPoolExecutor(max_workers=min(8, max(2, os.cpu_count() or 2))) as ex:
        list(ex.map(eng.extract_capture, [raw] * n))
    t_par = (time.perf_counter() - t0) * 1000.0

    # Serialized Extraction — measures contention under eng._lock
    t0 = time.perf_counter()
    for _ in range(n):
        with eng._lock:
            eng.extract_capture(raw)
    t_ser = (time.perf_counter() - t0) * 1000.0

    # ArcFace Inference
    crop = np.zeros((112, 112, 3), dtype=np.uint8)
    t0 = time.perf_counter()
    with ThreadPoolExecutor(max_workers=min(8, max(2, os.cpu_count() or 2))) as ex:
        list(ex.map(eng._arcface_feature, [crop] * n))
    t_arc_par = (time.perf_counter() - t0) * 1000.0

    t0 = time.perf_counter()
    for _ in range(n):
        eng._arcface_feature(crop)
    t_arc_ser = (time.perf_counter() - t0) * 1000.0

    # Registry Buffer — compares preallocated buffer writes vs repeated np.vstack
    rng = np.random.default_rng(7)
    dim = eng.embed_dim
    vecs = [rng.standard_normal(dim).astype(np.float32) for _ in range(n)]
    reg = SessionFaceRegistry(engine=eng)
    t0 = time.perf_counter()
    for i, v in enumerate(vecs):
        reg.register_and_check("bench", f"S{i}", f"R{i}", embedding=v.reshape(1, dim))
    t_buf = (time.perf_counter() - t0) * 1000.0

    t0 = time.perf_counter()
    mat = None
    for v in vecs:
        row = v.reshape(1, dim)
        mat = row if mat is None else np.vstack([mat, row])
    t_vstack = (time.perf_counter() - t0) * 1000.0

    print(
        f"[Face YuNet N={n}] pooled={t_par:.1f}ms vs serialized={t_ser:.1f}ms "
        f"(speedup={t_ser / max(t_par, 1e-3):.2f}x)"
    )
    print(
        f"[ArcFace ORT N={n}] concurrent={t_arc_par:.1f}ms vs serial={t_arc_ser:.1f}ms "
        f"(speedup={t_arc_ser / max(t_arc_par, 1e-3):.2f}x) | "
        f"matrix_buf={t_buf:.2f}ms vs vstack={t_vstack:.2f}ms"
    )


# HTTP Benchmark
async def bench_http_70_burst(tmp_db_path: str = "/tmp/rotom_burst_bench.sqlite3") -> None:
    if os.path.exists(tmp_db_path):
        os.remove(tmp_db_path)

    # Test DB — clears shared registries and rate limiters so runs stay isolated
    face_registry.clear_all()
    submit_rate_limiter._events.clear()
    engine = create_async_engine(
        f"sqlite+aiosqlite:///{tmp_db_path}",
        echo=False,
        connect_args={"check_same_thread": False},
    )
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    active_txns = 0
    max_active_txns = 0

    # Transaction Counter — tracks peak concurrent DB transactions under burst load
    @event.listens_for(engine.sync_engine, "begin")
    def _on_begin(conn):
        nonlocal active_txns, max_active_txns
        active_txns += 1
        if active_txns > max_active_txns:
            max_active_txns = active_txns

    @event.listens_for(engine.sync_engine, "commit")
    def _on_commit(conn):
        nonlocal active_txns
        active_txns = max(0, active_txns - 1)

    @event.listens_for(engine.sync_engine, "rollback")
    def _on_rollback(conn):
        nonlocal active_txns
        active_txns = max(0, active_txns - 1)

    # DB Override
    async def override_get_db():
        async with factory() as s:
            yield s

    app.dependency_overrides[get_db] = override_get_db

    # Request Payload
    img = Image.new("RGB", (96, 96), color=(160, 140, 120))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    raw_jpeg = buf.getvalue()

    try:
        # Seed Data — sets PYTEST_CURRENT_TEST so face engine accepts solid synthetic JPEGs
        async with factory() as s:
            college = await ensure_default_college_and_backfill(s)
            teacher = User(
                id=uuid.uuid4(), college_id=college.id, full_name="Prof Burst", email="burst.t@univ.edu",
                hashed_password="x", role="TEACHER", roll_number="EMP900",
            )
            course = Course(
                id=uuid.uuid4(), college_id=college.id, course_code="BRST70", course_name="Burst Load",
                teacher_id=teacher.id, program="B.Tech", semester=3,
            )
            now = datetime.now(timezone.utc)
            sess = AttendanceSession(
                id=uuid.uuid4(), college_id=college.id, course_id=course.id, teacher_id=teacher.id,
                session_token="BR70", session_salt="deadbeef" * 4, status="ACTIVE",
                eligibility_program="B.Tech", eligibility_semester=3,
                total_enrolled=70, started_at=now,
                game_starts_at=now + timedelta(seconds=10),
                game_ends_at=now + timedelta(seconds=32),
            )
            s.add_all([teacher, course, sess])
            students = []
            for i in range(70):
                u = User(
                    id=uuid.uuid4(), college_id=college.id, full_name=f"S{i}", email=f"burst.s{i}@univ.edu",
                    hashed_password="x", role="STUDENT", roll_number=f"22BR{i:03d}",
                    program="B.Tech", semester=3,
                )
                students.append(u)
            s.add_all(students)

            os.environ["PYTEST_CURRENT_TEST"] = "benchmark_burst"
            vec = face_registry.engine.extract_capture(raw_jpeg).embedding.flatten().tolist()
            refs = [
                {
                    "vec": list(vec), "day": "2026-01-01", "quality": 100.0,
                    "yaw": 0.0, "exposure": 120.0, "created_at": "2026-01-01T00:00:00+00:00",
                }
                for _ in range(5)
            ]
            for u in students:
                s.add(FaceEnrollment(
                    student_id=u.id, embeddings=refs, centroid=list(vec),
                    ref_count=5, ref_days=2, distinct_days=["2026-01-01", "2026-01-02"],
                ))
            await s.commit()
            wire_salt = valid_wire_salts(sess)[0]
            sid = str(sess.id)
            tokens = [create_access_token({"sub": str(u.id)}) for u in students]

        # Burst Execution
        prev_pytest_env = os.environ.get("PYTEST_CURRENT_TEST")
        os.environ["PYTEST_CURRENT_TEST"] = "benchmark_burst"
        latencies_ms: list[float] = []
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            async def one_student(i: int):
                t_start = time.perf_counter()
                res = await client.post(
                    f"/api/v1/attendance/sessions/{sid}/submit-neighbors",
                    content=raw_jpeg,
                    headers={
                        "Content-Type": "image/jpeg",
                        "Authorization": f"Bearer {tokens[i]}",
                        "X-Session-Salt": wire_salt,
                        "X-Neighbors": "PEER01,PEER02,PEER03",
                        "X-Game-Score": "20",
                    },
                )
                latencies_ms.append((time.perf_counter() - t_start) * 1000.0)
                return res.status_code

            t_all = time.perf_counter()
            codes = await asyncio.gather(*(one_student(i) for i in range(70)))
            wall_ms = (time.perf_counter() - t_all) * 1000.0

        # Latency Metrics
        ok_count = sum(1 for c in codes if c == 200)
        lat_sorted = sorted(latencies_ms)
        p50 = statistics.median(lat_sorted)
        p95 = lat_sorted[min(len(lat_sorted) - 1, int(0.95 * len(lat_sorted)))]
        print(
            f"[HTTP Burst 70] ok={ok_count}/70 | wall={wall_ms:.1f}ms | "
            f"p50={p50:.1f}ms | p95={p95:.1f}ms | max_concurrent_db_txns={max_active_txns}"
        )
    finally:
        # Cleanup — restores env and overrides so repeated runs stay clean
        if "prev_pytest_env" in locals():
            if prev_pytest_env is None:
                os.environ.pop("PYTEST_CURRENT_TEST", None)
            else:
                os.environ["PYTEST_CURRENT_TEST"] = prev_pytest_env
        app.dependency_overrides.pop(get_db, None)
        await engine.dispose()
        if os.path.exists(tmp_db_path):
            os.remove(tmp_db_path)


# CLI Entrypoint
if __name__ == "__main__":
    bench_face_stage(70)
    asyncio.run(bench_http_70_burst())
