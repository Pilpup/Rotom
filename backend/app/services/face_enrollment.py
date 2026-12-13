# Face Enrollment

from __future__ import annotations

import logging
import math
import uuid
from datetime import datetime, timedelta, timezone
from typing import Optional

from sqlalchemy import inspect as sa_inspect, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.attendance import FaceEnrollment

logger = logging.getLogger("uvicorn.error")

_UNSET = object()

# Enrollment Constants
OUTLIER_MIN_SIMILARITY = 0.36
MIN_REFS_FOR_FLIP = 5
MIN_DAYS_FOR_FLIP = 2
MAX_EXEMPLARS = 5
EWMA_ALPHA = 0.10
VERIFY_SIMILARITY = 0.50
T_MIN = VERIFY_SIMILARITY
T_MAX = 0.80
ADAPTIVE_MAX_UPLIFT = 0.04
ADAPTIVE_K = 2.0
ADAPTIVE_SIGMA_FLOOR = 0.03
ADAPT_STRONG_SIMILARITY = 0.64
ENROLLMENT_TTL_DAYS = 180

# SFace Bounds — 128-d fallback embeddings have lower cosine spread than 512-d models
SFACE_DIM = 128
SFACE_VERIFY_SIMILARITY = 0.40
SFACE_ADAPTIVE_MAX_UPLIFT = 0.04
SFACE_ADAPT_STRONG_SIMILARITY = 0.52

# Quality Gates
MIN_ENROLL_FACE_PX = 4900.0
MIN_ENROLL_BLUR = 15.0
MAX_ENROLL_YAW = 0.45
MIN_ENROLL_EXPOSURE = 28.0
MAX_ENROLL_EXPOSURE = 235.0


# Adaptive Ceiling
def adaptive_ceiling() -> float:
    return min(T_MAX, T_MIN + ADAPTIVE_MAX_UPLIFT)


# Dimension Bounds
def _bounds_for_dim(vec_dim: Optional[int]) -> tuple[float, float, float]:
    if vec_dim == SFACE_DIM:
        floor = SFACE_VERIFY_SIMILARITY
        return floor, min(T_MAX, floor + SFACE_ADAPTIVE_MAX_UPLIFT), SFACE_ADAPT_STRONG_SIMILARITY
    return T_MIN, adaptive_ceiling(), ADAPT_STRONG_SIMILARITY


# Adaptation Gate
def adaptation_gate(threshold: float, vec_dim: Optional[int] = None) -> float:
    _, _, strong = _bounds_for_dim(vec_dim)
    return max(threshold, strong)


# Cosine Similarity
def _cos(a: list[float], b: list[float]) -> float:
    dot = 0.0
    na = 0.0
    nb = 0.0
    for x, y in zip(a, b):
        dot += x * y
        na += x * x
        nb += y * y
    if na <= 1e-12 or nb <= 1e-12:
        return 0.0
    return max(-1.0, min(1.0, dot / math.sqrt(na * nb)))


# Vector Flatten
def _vec(embedding) -> list[float]:
    return [float(x) for x in embedding.flatten()]


# Reference Vector
def _ref_vec(ref) -> list[float]:
    if isinstance(ref, dict):
        return [float(x) for x in ref.get("vec", [])]
    return _vec(ref) if hasattr(ref, "flatten") else [float(x) for x in ref]


# Quality Score
def _capture_quality_score(face_px: float, blur: float, yaw: float) -> float:
    base = max(0.0, float(face_px))
    b = max(0.0, float(blur))
    y = max(0.0, float(yaw))
    if b <= 0.0:
        return base / (1.0 + y) if y > 0.0 else base
    sharpness_factor = min(max(b, 1.0), 150.0) / 50.0
    return (base * sharpness_factor) / (1.0 + y)


# Reference Quality
def _ref_quality(ref) -> float:
    if not isinstance(ref, dict):
        return 0.0
    return _capture_quality_score(
        float(ref.get("quality", 0.0) or 0.0),
        float(ref.get("blur", 0.0) or 0.0),
        float(ref.get("yaw", 0.0) or 0.0),
    )


# Reference Record
def _make_ref(vec: list[float], meta: Optional[dict], day: str) -> dict:
    meta = meta or {}
    return {
        "vec": vec,
        "day": day,
        "quality": float(meta.get("face_px", 0.0) or 0.0),
        "blur": float(meta.get("blur", 0.0) or 0.0),
        "yaw": float(meta.get("yaw", 0.0) or 0.0),
        "exposure": float(meta.get("exposure", 0.0) or 0.0),
        "created_at": datetime.now(timezone.utc).isoformat(),
    }


# Quality Rejection — excludes blurred, small, turned, or CLAHE-rescued frames from templates
def _capture_quality_rejection(meta: Optional[dict]) -> Optional[str]:
    if not meta:
        return None
    if meta.get("was_rescued"):
        return "CLAHE exposure-rescued frame excluded from enrollment"
    blur = meta.get("blur")
    if blur is not None and float(blur) < MIN_ENROLL_BLUR:
        return f"blur {float(blur):.1f} < {MIN_ENROLL_BLUR}"
    if blur is not None and meta.get("face_px") is not None and float(meta["face_px"]) < MIN_ENROLL_FACE_PX:
        return f"face_px {float(meta['face_px']):.0f} < {MIN_ENROLL_FACE_PX:.0f}"
    yaw = meta.get("yaw")
    if yaw is not None and float(yaw) > MAX_ENROLL_YAW:
        return f"yaw {float(yaw):.3f} > {MAX_ENROLL_YAW}"
    exposure = meta.get("exposure")
    if exposure is not None:
        exp_val = float(exposure)
        if exp_val < MIN_ENROLL_EXPOSURE or exp_val > MAX_ENROLL_EXPOSURE:
            return f"exposure {exp_val:.1f} outside [{MIN_ENROLL_EXPOSURE}, {MAX_ENROLL_EXPOSURE}]"
    return None


# UTC Timestamp
def _utc_now() -> datetime:
    return datetime.now(timezone.utc)


# Load Enrollment
async def load_enrollment(db: AsyncSession, student_id: uuid.UUID) -> Optional[FaceEnrollment]:
    res = await db.execute(select(FaceEnrollment).where(FaceEnrollment.student_id == student_id))
    row = res.scalars().first()
    if row is None:
        return None
    # Expiry Eviction — normalizes naive SQLite timestamps before checking TTL
    expires = row.expires_at
    if expires is not None:
        if expires.tzinfo is None:
            expires = expires.replace(tzinfo=timezone.utc)
        if expires <= _utc_now():
            await db.delete(row)
            await db.flush()
            return None
    return row


# Flip Readiness
def is_flip_ready(row: Optional[FaceEnrollment]) -> bool:
    return (
        row is not None
        and (row.ref_count or 0) >= MIN_REFS_FOR_FLIP
        and (row.ref_days or 0) >= MIN_DAYS_FOR_FLIP
    )


# Adaptive Threshold
def adaptive_threshold(row: Optional[FaceEnrollment]) -> float:
    if row is None:
        return T_MIN
    vecs = [_ref_vec(r) for r in (row.embeddings or []) if _ref_vec(r)]
    if not vecs:
        return T_MIN
    floor, ceiling, _ = _bounds_for_dim(len(vecs[0]))
    pairs: list[float] = []
    for i in range(len(vecs)):
        for j in range(i + 1, len(vecs)):
            if len(vecs[i]) == len(vecs[j]) and vecs[i]:
                pairs.append(_cos(vecs[i], vecs[j]))
    if len(pairs) < 2:
        return floor
    mu = sum(pairs) / len(pairs)
    var = sum((p - mu) ** 2 for p in pairs) / len(pairs)
    sigma = max(math.sqrt(var), ADAPTIVE_SIGMA_FLOOR)
    return max(floor, min(ceiling, mu - ADAPTIVE_K * sigma))


# Template Harvest
async def harvest(
    db: AsyncSession,
    student_id: uuid.UUID,
    embedding,
    meta: Optional[dict] = None,
    *,
    row: Optional[FaceEnrollment] | object = _UNSET,
) -> Optional[str]:
    try:
        # Input Validation
        new_vec = _vec(embedding)
        if not new_vec or any(not math.isfinite(x) for x in new_vec):
            return None

        quality_reason = _capture_quality_rejection(meta)
        if quality_reason is not None:
            logger.info(f"[FaceEnrollment] Capture skipped for {student_id}: {quality_reason}")
            return None

        # Row Resolution — resets refs if embedding width changed across model upgrades
        resolved_row = await load_enrollment(db, student_id) if row is _UNSET else row
        if resolved_row is not None and sa_inspect(resolved_row).expired:
            resolved_row = await load_enrollment(db, student_id)
        if resolved_row is None:
            resolved_row = FaceEnrollment(student_id=student_id)
            db.add(resolved_row)
        row = resolved_row

        refs = list(row.embeddings or [])
        refs = [r if isinstance(r, dict) else _make_ref(_ref_vec(r), None, "") for r in refs]
        if refs and len(_ref_vec(refs[0])) != len(new_vec):
            logger.warning(
                f"[FaceEnrollment] Embedding width changed for {student_id} "
                f"({len(_ref_vec(refs[0]))} -> {len(new_vec)}); resetting references"
            )
            refs = []
            row.centroid = None
            row.centroid_day = None
            row.pending_vec = None
            row.pending_quality = None
            row.distinct_days = []

        # Outlier Guard
        if refs:
            best = max(_cos(new_vec, _ref_vec(r)) for r in refs)
            if best < OUTLIER_MIN_SIMILARITY:
                logger.info(
                    f"[FaceEnrollment] Outlier capture rejected for {student_id} "
                    f"(best sim {best:.3f} < {OUTLIER_MIN_SIMILARITY})"
                )
                return None

        # Exemplar Cap — evicts least consistent or most redundant ref over MAX_EXEMPLARS
        day = _utc_now().date().isoformat()
        days = list(row.distinct_days or [])
        if day not in days:
            days.append(day)

        quality = _capture_quality_score(
            float((meta or {}).get("face_px", 0.0) or 0.0),
            float((meta or {}).get("blur", 0.0) or 0.0),
            float((meta or {}).get("yaw", 0.0) or 0.0),
        )
        refs.append(_make_ref(new_vec, meta, day))

        evicted_outlier = False
        if len(refs) > MAX_EXEMPLARS:
            # Mean Similarity
            def mean_sim(i: int) -> float:
                others = [_ref_vec(refs[j]) for j in range(len(refs)) if j != i]
                return sum(_cos(_ref_vec(refs[i]), o) for o in others) / max(1, len(others))

            sims = [mean_sim(i) for i in range(len(refs))]
            least_consistent = min(
                range(len(refs)),
                key=lambda i: (sims[i], _ref_quality(refs[i]), -i),
            )
            if sims[least_consistent] < OUTLIER_MIN_SIMILARITY:
                refs.pop(least_consistent)
                evicted_outlier = True
            else:
                most_redundant = max(
                    range(len(refs)),
                    key=lambda i: (sims[i], -_ref_quality(refs[i]), -i),
                )
                refs.pop(most_redundant)

        # Centroid EWMA — blends best daily capture into centroid on day rollover
        if evicted_outlier and refs:
            dim = len(new_vec)
            mean_c = [sum(_ref_vec(r)[k] for r in refs) / len(refs) for k in range(dim)]
            c_norm = math.sqrt(sum(x * x for x in mean_c))
            row.centroid = [x / c_norm for x in mean_c] if c_norm > 1e-12 else list(new_vec)
            row.centroid_day = day
            row.pending_vec = list(new_vec)
            row.pending_quality = quality
        elif not row.centroid or row.centroid_day is None:
            row.centroid = list(new_vec)
            row.centroid_day = day
            row.pending_vec = None
            row.pending_quality = None
        elif row.centroid_day != day:
            pending = row.pending_vec
            if pending and len(pending) == len(row.centroid):
                blended = [
                    (1.0 - EWMA_ALPHA) * c + EWMA_ALPHA * p
                    for c, p in zip(row.centroid, pending)
                ]
                norm = math.sqrt(sum(x * x for x in blended))
                row.centroid = [x / norm for x in blended] if norm > 1e-12 else list(new_vec)
            row.centroid_day = day
            row.pending_vec = list(new_vec)
            row.pending_quality = quality
        elif row.pending_quality is None or quality > row.pending_quality:
            row.pending_vec = list(new_vec)
            row.pending_quality = quality

        # Persistence
        row.embeddings = refs
        row.distinct_days = days[-60:]
        row.ref_count = len(refs)
        row.ref_days = len(days)
        if row.consent_at is None:
            row.consent_at = _utc_now()
        row.expires_at = _utc_now() + timedelta(days=ENROLLMENT_TTL_DAYS)
        row.updated_at = _utc_now()
        await db.flush()
        return f"enrolled refs={len(refs)} days={len(days)}"
    except Exception as e:
        logger.error(f"[FaceEnrollment] Harvest failed for {student_id}: {e}")
        return None


# Reset Enrollment
async def reset_enrollment(db: AsyncSession, student_id: uuid.UUID) -> bool:
    row = await load_enrollment(db, student_id)
    if row is None:
        return False
    await db.delete(row)
    await db.flush()
    return True


# Verification Snapshot — rejects stale templates whose width differs from live detector
def snapshot_verification_profile(
    row: Optional[FaceEnrollment],
    *,
    expected_dim: Optional[int] = None,
) -> Optional[tuple[list[list[float]], float, Optional[list[float]]]]:
    if not is_flip_ready(row):
        return None
    vecs = [_ref_vec(ref) for ref in (row.embeddings or []) if _ref_vec(ref)]
    if not vecs:
        return None
    if expected_dim is not None and not any(len(v) == expected_dim for v in vecs):
        logger.warning(
            f"[FaceEnrollment] Stored width mismatch for {row.student_id} "
            f"(stored {len(vecs[0])} != live {expected_dim}); bypassing stale 1:1 profile"
        )
        return None
    target_dim = expected_dim if expected_dim is not None else len(vecs[0])
    centroid = list(row.centroid) if (row.centroid and len(row.centroid) == target_dim) else None
    return vecs, adaptive_threshold(row), centroid


# Vector Verification
def verify_1to1_vectors(
    ref_vecs: list[list[float]],
    threshold: float,
    embedding,
    *,
    centroid: Optional[list[float]] = None,
) -> tuple[bool, float, float]:
    vec = _vec(embedding)
    best = 0.0
    for r in ref_vecs:
        if len(r) == len(vec) and r:
            best = max(best, _cos(vec, r))
    if centroid and len(centroid) == len(vec):
        best = max(best, _cos(vec, centroid))
    return best >= threshold, best, threshold


# Student Verification
async def verify_1to1(
    db: AsyncSession,
    student_id: uuid.UUID,
    embedding,
    *,
    row: Optional[FaceEnrollment] | object = _UNSET,
) -> tuple[bool, float, float]:
    resolved = await load_enrollment(db, student_id) if row is _UNSET else row
    if not is_flip_ready(resolved):
        return False, 0.0, T_MIN
    ref_vecs = [_ref_vec(ref) for ref in (resolved.embeddings or [])]
    return verify_1to1_vectors(
        ref_vecs,
        adaptive_threshold(resolved),
        embedding,
        centroid=resolved.centroid,
    )
