# Graph Dispatcher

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

# Version Config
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


# Version Normalization
def normalize_graph_engine_version(version: Optional[str]) -> str:
    key = (version or "").strip().lower()
    canonical = _VERSION_ALIASES.get(key)
    if canonical is None:
        raise ValueError(
            f"Unsupported graph engine version {version!r}; expected one of: 3.1, 4.2"
        )
    return canonical


# Configured Version — defaults to 4.2 when settings holds an invalid version
def get_configured_graph_engine_version() -> str:
    try:
        return normalize_graph_engine_version(getattr(settings, "GRAPH_ENGINE_VERSION", "4.2"))
    except ValueError:
        return "4.2"


# Active Version
def get_graph_engine_version() -> str:
    if _runtime_engine_override is not None:
        return _runtime_engine_override
    return get_configured_graph_engine_version()


# Runtime Override
def get_runtime_graph_engine_override() -> Optional[str]:
    return _runtime_engine_override


# Set Override — sentinel strings clear override back to configured default
def set_graph_engine_version(version: Optional[str]) -> str:
    global _runtime_engine_override
    if version is None or version.strip().lower() in ("", "default", "auto", "env"):
        _runtime_engine_override = None
    else:
        _runtime_engine_override = normalize_graph_engine_version(version)
    return get_graph_engine_version()


# Mesh Audit — passes SUBMIT_LIST_MIN explicitly so dispatcher-level monkeypatches propagate
def audit_classroom_mesh(
    reports: dict[str, list[str]],
    *,
    total_enrolled: int | None = None,
    face_verified_keys: set[str] | None = None,
    engine_version: str | None = None,
) -> list[dict]:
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


# Public Exports — keeps v3 constants and helpers accessible via dispatcher imports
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
