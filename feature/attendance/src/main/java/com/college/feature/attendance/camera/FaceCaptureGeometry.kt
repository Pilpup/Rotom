package com.college.feature.attendance.camera

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Last camera AE/AF metering coordinates and source (center fallback vs detected face).
 */
data class MeteringTarget(
    val x: Float,
    val y: Float,
    val timestampMs: Long,
    val fromFace: Boolean
)

/**
 * Axis-aligned integer bounds in pixel coordinates (left inclusive, right exclusive).
 */
data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

/**
 * Face bounding box normalized to [0f..1f] in the upright (post-rotation) image frame.
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

/**
 * Pure coordinate transforms and composite quality scoring for on-device face-aware capture.
 */
object FaceCaptureGeometry {

    const val MAX_ABS_YAW_DEGREES = 25f
    const val MAX_ABS_PITCH_DEGREES = 22f
    const val PRIMARY_FACE_TIER_OFFSET = 10_000.0
    private const val CROP_PADDING_MULTIPLIER = 1.95f
    private const val MIN_CROP_FRACTION = 0.52f
    private const val INITIAL_FACE_REFOCUS_DELAY_MS = 800L
    private const val FACE_REFOCUS_COOLDOWN_MS = 3_000L
    private const val INITIAL_FACE_SHIFT_THRESHOLD = 0.08f
    private const val FACE_SHIFT_THRESHOLD = 0.14f

    fun normalizeRotation(rotationDegrees: Int): Int =
        ((rotationDegrees % 360) + 360) % 360

    fun uprightSize(rawWidth: Int, rawHeight: Int, rotationDegrees: Int): Pair<Int, Int> {
        return when (normalizeRotation(rotationDegrees)) {
            90, 270 -> rawHeight to rawWidth
            else -> rawWidth to rawHeight
        }
    }

    /**
     * Converts a pixel rectangle in upright (post-rotation) image coordinates back to raw
     * unrotated sensor/bitmap coordinates, clamping strictly inside [0..rawWidth] x [0..rawHeight].
     */
    fun uprightRectToRaw(
        uprightRect: PixelRect,
        rawWidth: Int,
        rawHeight: Int,
        rotationDegrees: Int
    ): PixelRect {
        if (rawWidth <= 0 || rawHeight <= 0) {
            return PixelRect(0, 0, 0, 0)
        }
        val (uW, uH) = uprightSize(rawWidth, rawHeight, rotationDegrees)
        val uL = uprightRect.left.coerceIn(0, uW)
        val uT = uprightRect.top.coerceIn(0, uH)
        val uR = uprightRect.right.coerceIn(uL, uW)
        val uB = uprightRect.bottom.coerceIn(uT, uH)

        val (rL, rT, rR, rB) = when (normalizeRotation(rotationDegrees)) {
            90 -> intArrayOf(uT, rawHeight - uR, uB, rawHeight - uL)
            180 -> intArrayOf(rawWidth - uR, rawHeight - uB, rawWidth - uL, rawHeight - uT)
            270 -> intArrayOf(rawWidth - uB, uL, rawWidth - uT, uR)
            else -> intArrayOf(uL, uT, uR, uB)
        }
        return PixelRect(
            left = rL.coerceIn(0, rawWidth),
            top = rT.coerceIn(0, rawHeight),
            right = rR.coerceIn(0, rawWidth),
            bottom = rB.coerceIn(0, rawHeight)
        )
    }

    fun normalizeUprightRect(
        uprightRect: PixelRect,
        uprightWidth: Int,
        uprightHeight: Int
    ): NormalizedRect? {
        if (uprightWidth <= 0 || uprightHeight <= 0) return null
        val l = (uprightRect.left.toFloat() / uprightWidth).coerceIn(0f, 1f)
        val t = (uprightRect.top.toFloat() / uprightHeight).coerceIn(0f, 1f)
        val r = (uprightRect.right.toFloat() / uprightWidth).coerceIn(l, 1f)
        val b = (uprightRect.bottom.toFloat() / uprightHeight).coerceIn(t, 1f)
        if (r <= l || b <= t) return null
        return NormalizedRect(l, t, r, b)
    }

    /**
     * Computes a square crop in upright image space centered on the detected face with generous
     * forehead/chin/ear padding (1.95x face box, at least 52% of min dimension) so backend
     * YuNet keeps clean alignment landmarks even when the phone is held slightly off-center.
     */
    fun computeFaceCenteredUprightCrop(
        normalizedFace: NormalizedRect,
        uprightWidth: Int,
        uprightHeight: Int
    ): PixelRect {
        val minDim = min(uprightWidth, uprightHeight)
        if (minDim <= 0) return PixelRect(0, 0, 0, 0)

        val faceW = (normalizedFace.right - normalizedFace.left) * uprightWidth
        val faceH = (normalizedFace.bottom - normalizedFace.top) * uprightHeight
        val centerX = ((normalizedFace.left + normalizedFace.right) * 0.5f) * uprightWidth
        val centerY = ((normalizedFace.top + normalizedFace.bottom) * 0.5f) * uprightHeight

        val desiredSide = max(max(faceW, faceH) * CROP_PADDING_MULTIPLIER, minDim * MIN_CROP_FRACTION)
        val side = desiredSide.roundToInt().coerceIn(1, minDim)

        val left = (centerX - side * 0.5f).roundToInt().coerceIn(0, uprightWidth - side)
        val top = (centerY - side * 0.5f).roundToInt().coerceIn(0, uprightHeight - side)
        return PixelRect(left, top, left + side, top + side)
    }

    fun isAcceptablePose(yawDeg: Float, pitchDeg: Float): Boolean =
        abs(yawDeg) <= MAX_ABS_YAW_DEGREES && abs(pitchDeg) <= MAX_ABS_PITCH_DEGREES

    /**
     * Primary-tier composite score for verified face frames (always >= PRIMARY_FACE_TIER_OFFSET,
     * guaranteeing any valid detected face strictly outranks non-face fallback candidates).
     */
    fun computeFaceCompositeScore(
        roiSharpness: Double,
        meanBrightness: Double,
        faceAreaFraction: Double,
        yawDeg: Float,
        pitchDeg: Float,
        rollDeg: Float = 0f
    ): Double {
        val posePenalty = 1.0 + (abs(yawDeg) + abs(pitchDeg) + 0.35 * abs(rollDeg)) / 20.0
        val sizeFactor = (faceAreaFraction / 0.12).coerceIn(0.65, 1.35)
        val exposureFactor = if (meanBrightness in 45.0..205.0) 1.15 else 0.90
        return PRIMARY_FACE_TIER_OFFSET +
            (roiSharpness.coerceAtLeast(0.0) * sizeFactor * exposureFactor) / posePenalty
    }

    fun fallbackTierScore(rawSharpness: Double): Double =
        rawSharpness.coerceIn(0.0, PRIMARY_FACE_TIER_OFFSET - 1.0)

    /**
     * Decides when AE/AF should re-target onto the detected face center without causing AF hunting.
     * Switches quickly from initial blind center metering, then enforces a 3s cooldown and 14% shift.
     */
    fun shouldRefocusOnFace(
        faceCenterX: Float,
        faceCenterY: Float,
        faceBrightness: Double,
        nowMs: Long,
        lastTarget: MeteringTarget?
    ): Boolean {
        if (lastTarget == null) return true
        val elapsed = nowMs - lastTarget.timestampMs
        if (!lastTarget.fromFace) {
            if (elapsed < INITIAL_FACE_REFOCUS_DELAY_MS) return false
            val dist = hypot(faceCenterX - lastTarget.x, faceCenterY - lastTarget.y)
            return dist >= INITIAL_FACE_SHIFT_THRESHOLD || faceBrightness < 60.0 || faceBrightness > 200.0
        }
        if (elapsed < FACE_REFOCUS_COOLDOWN_MS) return false
        val dist = hypot(faceCenterX - lastTarget.x, faceCenterY - lastTarget.y)
        return dist >= FACE_SHIFT_THRESHOLD || faceBrightness < 55.0 || faceBrightness > 205.0
    }
}
