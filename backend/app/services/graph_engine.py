"""Graph engine dispatcher - switches cleanly between v3.1 (legacy) and v4.2 (production default).

Engine selection precedence:
1. Explicit ``engine_version=`` keyword argument on ``audit_classroom_mesh(...)``.
2. In-process runtime override set via ``set_graph_engine_version(...)`` (or the
   backend-only ``PUT /api/v1/attendance/graph-engine`` endpoint; single-worker safe).
3. ``settings.GRAPH_ENGINE_VERSION`` (from ``GRAPH_ENGINE_VERSION`` env / ``.env``,
   defaulting to ``"4.2"``).
"""

from __future__ import annotations

from typing import Optional

from app.config import settings
from app.services.graph_engine_v3 import (
    DIRECT_THRESHOLD_CAP,
    FED_ABS_MIN,
    FED_FRAC,
    FULL_LIST_CAP,
    SUBMIT_LIST_MIN as _V3_SUBMIT_LIST_MIN,
    UNVERIFIED,
    VERIFIED,
    _sanitize,
    _threshold,
    audit_classroom_mesh_v3,
)
from app.services.graph_engine_v4 import audit_classroom_mesh_v4

SUBMIT_LIST_MIN = _V3_SUBMIT_LIST_MIN
AVAILABLE_GRAPH_ENGINES = ("3.1", "4.2")

_VERSION_ALIASES = {
    "3": "3.1",
    "3.1": "3.1",
    "v3": "3.1",
    "v3.1": "3.1",
    "4": "4.2",
    "4.2": "4.2",
    "v4": "4.2",
    "v4.2": "4.2",
}

_runtime_engine_override: Optional[str] = None


def normalize_graph_engine_version(version: Optional[str]) -> str:
    """Normalize user/env engine version strings to canonical '3.1' or '4.2'."""
    key = (version or "").strip().lower()
    canonical = _VERSION_ALIASES.get(key)
    if canonical is None:
        raise ValueError(
            f"Unsupported graph engine version {version!r}; expected one of: 3.1, 4.2"
        )
    return canonical


def get_configured_graph_engine_version() -> str:
    """Return canonical version from settings.GRAPH_ENGINE_VERSION (fallback '4.2')."""
    try:
        return normalize_graph_engine_version(getattr(settings, "GRAPH_ENGINE_VERSION", "4.2"))
    except ValueError:
        return "4.2"


def get_graph_engine_version() -> str:
    """Return active graph engine version ('3.1' or '4.2')."""
    if _runtime_engine_override is not None:
        return _runtime_engine_override
    return get_configured_graph_engine_version()


def get_runtime_graph_engine_override() -> Optional[str]:
    """Return active in-process override, or None if using env/settings."""
    return _runtime_engine_override


def set_graph_engine_version(version: Optional[str]) -> str:
    """Set in-process graph engine override ('3.1' / '4.2'), or pass None/'default' to reset."""
    global _runtime_engine_override
    if version is None or version.strip().lower() in ("", "default", "auto", "env"):
        _runtime_engine_override = None
    else:
        _runtime_engine_override = normalize_graph_engine_version(version)
    return get_graph_engine_version()


def audit_classroom_mesh(
    reports: dict[str, list[str]],
    *,
    total_enrolled: int | None = None,
    face_verified_keys: set[str] | None = None,
    engine_version: str | None = None,
) -> list[dict]:
    """Audit BLE mesh reports using the configured or requested engine ('3.1' or '4.2')."""
    ver = (
        normalize_graph_engine_version(engine_version)
        if engine_version is not None
        else get_graph_engine_version()
    )
    if ver == "3.1":
        return audit_classroom_mesh_v3(
            reports,
            total_enrolled=total_enrolled,
            face_verified_keys=face_verified_keys,
            submit_list_min=SUBMIT_LIST_MIN,
        )
    return audit_classroom_mesh_v4(
        reports,
        total_enrolled=total_enrolled,
        face_verified_keys=face_verified_keys,
        submit_list_min=SUBMIT_LIST_MIN,
    )


__all__ = [
    "AVAILABLE_GRAPH_ENGINES",
    "DIRECT_THRESHOLD_CAP",
    "FED_ABS_MIN",
    "FED_FRAC",
    "FULL_LIST_CAP",
    "SUBMIT_LIST_MIN",
    "UNVERIFIED",
    "VERIFIED",
    "_sanitize",
    "_threshold",
    "audit_classroom_mesh",
    "audit_classroom_mesh_v3",
    "audit_classroom_mesh_v4",
    "get_configured_graph_engine_version",
    "get_graph_engine_version",
    "get_runtime_graph_engine_override",
    "normalize_graph_engine_version",
    "set_graph_engine_version",
]
