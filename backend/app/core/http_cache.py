# HTTP Cache

from __future__ import annotations

import hashlib
from typing import Any, Optional

from fastapi import Request, Response
from pydantic import TypeAdapter

# Adapter Cache — avoids rebuilding Pydantic TypeAdapters per request
_ADAPTER_CACHE: dict[Any, TypeAdapter[Any]] = {}


# Adapter Lookup
def _get_adapter(schema_type: Any) -> TypeAdapter[Any]:
    adapter = _ADAPTER_CACHE.get(schema_type)
    if adapter is None:
        adapter = TypeAdapter(schema_type)
        _ADAPTER_CACHE[schema_type] = adapter
    return adapter


# ETag Normalization
def _strip_etag(tag: str) -> str:
    cleaned = tag.strip()
    if cleaned.startswith(("W/", "w/")):
        cleaned = cleaned[2:].strip()
    if len(cleaned) >= 2 and cleaned.startswith('"') and cleaned.endswith('"'):
        cleaned = cleaned[1:-1]
    return cleaned


# ETag Match — supports wildcard, weak prefixes, and comma-separated If-None-Match headers
def etag_matches(header_value: Optional[str], current_etag: str) -> bool:
    if not header_value:
        return False
    raw = header_value.strip()
    if raw == "*":
        return True
    target = _strip_etag(current_etag)
    for part in raw.split(","):
        candidate = _strip_etag(part)
        if candidate and candidate == target:
            return True
    return False


# Conditional JSON — computes private ETag from serialized bytes and returns 304 on match
def conditional_json_response(
    request: Optional[Request],
    payload: Any,
    schema_type: Any,
    *,
    vary_auth: bool = True,
    cacheable: bool = True,
) -> Response:
    adapter = _get_adapter(schema_type)
    validated = adapter.validate_python(payload, from_attributes=True)
    raw_bytes = adapter.dump_json(validated)

    if not cacheable:
        return Response(
            content=raw_bytes,
            status_code=200,
            media_type="application/json",
            headers={"Cache-Control": "no-store"},
        )

    digest = hashlib.sha256(raw_bytes).hexdigest()[:24]
    etag = f'"{digest}"'
    headers = {
        "ETag": etag,
        "Cache-Control": "private, no-cache",
    }
    if vary_auth:
        headers["Vary"] = "Authorization"

    if request is not None and etag_matches(request.headers.get("if-none-match"), etag):
        return Response(status_code=304, headers=headers)

    return Response(
        content=raw_bytes,
        status_code=200,
        media_type="application/json",
        headers=headers,
    )
