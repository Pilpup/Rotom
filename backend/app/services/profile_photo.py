# Profile Photo

from __future__ import annotations

import base64
import binascii
import colorsys
import hashlib
import io
from dataclasses import dataclass
from typing import Optional

from PIL import Image, ImageOps, UnidentifiedImageError

# HEIC Support — optional dependency so startup succeeds if pillow_heif is absent
try:
    import pillow_heif

    pillow_heif.register_heif_opener()
except ImportError:
    pillow_heif = None

# Photo Limits
MAX_UPLOAD_BYTES = 2 * 1024 * 1024
MAX_SOURCE_DIMENSION = 4000
AVATAR_SIZE = 256
MAX_STORED_BYTES = 128 * 1024
JPEG_QUALITY = 82


# Photo Error
class ProfilePhotoError(ValueError):
    # Error Init
    def __init__(self, detail: str, status_code: int = 400):
        super().__init__(detail)
        self.detail = detail
        self.status_code = status_code


# Processed Photo
@dataclass(frozen=True)
class ProcessedPhoto:
    data: bytes
    mime: str
    etag: str
    color_primary: str
    color_secondary: str
    color_tertiary: str


# Magic Sniffing
def _detect_kind(raw: bytes) -> Optional[str]:
    if raw.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    if raw.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if len(raw) >= 12 and raw[:4] == b"RIFF" and raw[8:12] == b"WEBP":
        return "image/webp"
    # ISO BMFF — checks container brand bytes for HEIC, HEIF, and AVIF
    if len(raw) >= 12 and raw[4:8] == b"ftyp":
        brand = raw[8:12]
        if brand in (b"heic", b"heix", b"hevc", b"hevx", b"mif1", b"msf1", b"avif", b"avis"):
            return "image/heic"
    return None


# Base64 Decode
def _decode_base64(value: str) -> bytes:
    try:
        raw = base64.b64decode(value, validate=True)
    except (binascii.Error, ValueError):
        raise ProfilePhotoError("Image payload is not valid base64")
    if not raw:
        raise ProfilePhotoError("Image payload is empty")
    if len(raw) > MAX_UPLOAD_BYTES:
        raise ProfilePhotoError("Image is too large (2 MB limit)", 413)
    if _detect_kind(raw) is None:
        raise ProfilePhotoError("Only JPEG, PNG, WebP and HEIC images are accepted")
    return raw


# Palette Extraction
def _extract_palette(image: Image.Image) -> tuple[str, str, str]:
    # Color Quantization — 12-bit buckets reduce noise before ranking
    small = image.resize((24, 24), Image.Resampling.BILINEAR).convert("RGB")
    buckets: dict[tuple[int, int, int], list[tuple[int, int, int]]] = {}
    for r, g, b in small.get_flattened_data():
        key = (r >> 4, g >> 4, b >> 4)
        buckets.setdefault(key, []).append((r, g, b))

    # Bucket Ranking
    ranked: list[tuple[float, tuple[int, int, int]]] = []
    for values in buckets.values():
        avg = tuple(sum(c[i] for c in values) // len(values) for i in range(3))
        _, saturation, value = colorsys.rgb_to_hsv(*(c / 255 for c in avg))
        score = len(values) * (0.30 + saturation * 1.7) * (0.35 + value * 0.9)
        ranked.append((score, avg))  # type: ignore[arg-type]
    ranked.sort(key=lambda item: -item[0])

    # Accent Selection — enforces minimum channel distance so colors stay distinct
    chosen: list[tuple[int, int, int]] = []
    for _, avg in ranked:
        if max(avg) < 40:
            continue
        if any(sum(abs(a - b) for a, b in zip(avg, other)) < 70 for other in chosen):
            continue
        chosen.append(avg)
        if len(chosen) == 3:
            break

    # Default Fallback
    defaults = [(124, 58, 237), (255, 122, 0), (59, 130, 246)]
    for color in defaults:
        if len(chosen) >= 3:
            break
        if all(sum(abs(a - b) for a, b in zip(color, other)) >= 70 for other in chosen):
            chosen.append(color)

    return tuple("#%02X%02X%02X" % color for color in chosen[:3])  # type: ignore[return-value]


# Photo Processing
def process_profile_photo(image_base64: str) -> ProcessedPhoto:
    raw = _decode_base64(image_base64)

    # Header Probe — checks dimensions before pixel decode to block decompression bombs
    try:
        with Image.open(io.BytesIO(raw)) as probe:
            if probe.width < 1 or probe.height < 1:
                raise ProfilePhotoError("Image has invalid dimensions")
            if probe.width > MAX_SOURCE_DIMENSION or probe.height > MAX_SOURCE_DIMENSION:
                raise ProfilePhotoError("Image dimensions are too large", 413)
            probe.verify()
    except ProfilePhotoError:
        raise
    except (UnidentifiedImageError, OSError, ValueError):
        raise ProfilePhotoError("Image file is corrupt")

    # Square Crop — transposes EXIF orientation and flattens alpha onto white
    try:
        with Image.open(io.BytesIO(raw)) as opened:
            opened.load()
            image = ImageOps.exif_transpose(opened)
            side = min(image.width, image.height)
            left = (image.width - side) // 2
            top = (image.height - side) // 2
            image = image.crop((left, top, left + side, top + side))
            image = image.resize((AVATAR_SIZE, AVATAR_SIZE), Image.Resampling.LANCZOS)

            rgba = image.convert("RGBA")
            rgb = Image.new("RGB", (AVATAR_SIZE, AVATAR_SIZE), (255, 255, 255))
            rgb.paste(rgba, mask=rgba.getchannel("A"))
    except (UnidentifiedImageError, OSError, ValueError, Image.DecompressionBombError):
        raise ProfilePhotoError("Image could not be processed")

    # JPEG Encode
    primary, secondary, tertiary = _extract_palette(rgb)
    out = io.BytesIO()
    rgb.save(out, format="JPEG", quality=JPEG_QUALITY, optimize=True, progressive=False)
    data = out.getvalue()
    if len(data) > MAX_STORED_BYTES:
        raise ProfilePhotoError("Processed image is too large", 413)

    return ProcessedPhoto(
        data=data,
        mime="image/jpeg",
        etag=hashlib.sha256(data).hexdigest()[:16],
        color_primary=primary,
        color_secondary=secondary,
        color_tertiary=tertiary,
    )
