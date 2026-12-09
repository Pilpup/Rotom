package com.college.feature.attendance.camera

import java.nio.ByteBuffer

// Holds the evaluation result for a candidate camera frame
data class FrameQuality(
    val isAcceptable: Boolean,
    val sharpnessScore: Double,
    val meanBrightness: Double,
    val rejectionReason: String? = null
)

// Evaluates raw camera luminance buffers for blur and exposure
object FrameQualityScorer {

    private const val MIN_FACE_BRIGHTNESS = 12.0
    private const val MIN_ROI_FACE_BRIGHTNESS = 22.0
    private const val MAX_FACE_BRIGHTNESS = 240.0
    private const val MAX_BACKLIGHT_RATIO = 3.0
    private const val DEFAULT_SAMPLE_STEP = 4
    private const val ROI_SAMPLE_STEP = 2

    private data class ExposureProbe(
        val acceptable: Boolean,
        val earlyCenterMean: Double,
        val earlyPerimeterMean: Double,
        val rejectionReason: String? = null
    )

    private fun runEarlyExposureProbe(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): ExposureProbe {
        val limit = buffer.limit()
        val probeStepX = width / 8
        val probeStepY = height / 8
        var perimeterSum = 0L
        var perimeterCount = 0
        var centerSum = 0L
        var centerCount = 0

        for (py in 1..7) {
            val rOffset = (py * probeStepY) * rowStride
            val isPerimeterY = (py == 1 || py == 7)
            for (px in 1..7) {
                val idx = rOffset + (px * probeStepX * pixelStride)
                if (idx !in 0 until limit) continue
                val isPerimeterX = (px == 1 || px == 7)
                val pixel = buffer.get(idx).toInt() and 0xFF
                if (isPerimeterX || isPerimeterY) {
                    perimeterSum += pixel
                    perimeterCount++
                } else if (px in 3..5 && py in 3..5) {
                    centerSum += pixel
                    centerCount++
                }
            }
        }

        if (centerCount == 0 || perimeterCount == 0) {
            return ExposureProbe(false, 0.0, 0.0, "Empty sample buffer")
        }

        val earlyCenterMean = centerSum.toDouble() / centerCount
        val earlyPerimeterMean = perimeterSum.toDouble() / perimeterCount
        return ExposureProbe(true, earlyCenterMean, earlyPerimeterMean)
    }

    /**
     * Sub-millisecond pre-gate executed before ML Kit face detection to skip
     * pitch-dark or completely washed-out frames without waking the neural detector.
     */
    fun probeFastExposure(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int = 1
    ): Boolean {
        val limit = buffer.limit()
        if (width < 8 || height < 8 || rowStride <= 0 || pixelStride <= 0 || limit <= 0) {
            return false
        }
        buffer.rewind()
        val probe = runEarlyExposureProbe(buffer, width, height, rowStride, pixelStride)
        if (!probe.acceptable) return false
        val center = probe.earlyCenterMean
        val perimeter = probe.earlyPerimeterMean
        val overallAvg = (center + perimeter) * 0.5
        return overallAvg >= 12.0 && center <= 248.0
    }

    /**
     * Evaluates exposure and Laplacian sharpness strictly inside a detected face's raw Y-plane ROI.
     */
    fun scoreFaceRoi(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int = 1,
        roi: PixelRect,
        sampleStep: Int = ROI_SAMPLE_STEP
    ): FrameQuality {
        val limit = buffer.limit()
        if (width < 8 || height < 8 || rowStride <= 0 || pixelStride <= 0 || sampleStep <= 0 || limit <= 0) {
            return FrameQuality(false, 0.0, 0.0, "Frame dimensions too small")
        }
        buffer.rewind()
        val probe = runEarlyExposureProbe(buffer, width, height, rowStride, pixelStride)
        val earlyPerimeterMean = if (probe.acceptable) probe.earlyPerimeterMean else 0.0

        val minRoiX = roi.left.coerceIn(1, (width - 2).coerceAtLeast(1))
        val maxRoiX = roi.right.coerceIn(minRoiX, (width - 1).coerceAtLeast(minRoiX))
        val minRoiY = roi.top.coerceIn(1, (height - 2).coerceAtLeast(1))
        val maxRoiY = roi.bottom.coerceIn(minRoiY, (height - 1).coerceAtLeast(minRoiY))

        return evaluateRoiLaplacian(
            buffer = buffer,
            limit = limit,
            rowStride = rowStride,
            pixelStride = pixelStride,
            minRoiX = minRoiX,
            maxRoiX = maxRoiX,
            minRoiY = minRoiY,
            maxRoiY = maxRoiY,
            sampleStep = sampleStep,
            minBrightness = MIN_ROI_FACE_BRIGHTNESS,
            earlyPerimeterMean = earlyPerimeterMean
        )
    }

    // Evaluates a raw Y-plane buffer directly without allocating bitmaps or RGB conversions
    fun scoreBuffer(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int = 1,
        sampleStep: Int = DEFAULT_SAMPLE_STEP
    ): FrameQuality {
        val limit = buffer.limit()
        if (width < 8 || height < 8 || rowStride <= 0 || pixelStride <= 0 || sampleStep <= 0 || limit <= 0) {
            return FrameQuality(
                isAcceptable = false,
                sharpnessScore = 0.0,
                meanBrightness = 0.0,
                rejectionReason = "Frame dimensions too small"
            )
        }

        buffer.rewind()
        val probe = runEarlyExposureProbe(buffer, width, height, rowStride, pixelStride)
        if (!probe.acceptable) {
            return FrameQuality(
                isAcceptable = false,
                sharpnessScore = 0.0,
                meanBrightness = 0.0,
                rejectionReason = probe.rejectionReason
            )
        }

        val earlyCenterMean = probe.earlyCenterMean
        val earlyPerimeterMean = probe.earlyPerimeterMean

        if (earlyCenterMean < MIN_FACE_BRIGHTNESS / 2.0) {
            return FrameQuality(
                isAcceptable = false,
                sharpnessScore = 0.0,
                meanBrightness = earlyCenterMean,
                rejectionReason = "Underexposed: Face area too dark"
            )
        }
        if (earlyCenterMean > (MAX_FACE_BRIGHTNESS + 255.0) / 2.0) {
            return FrameQuality(
                isAcceptable = false,
                sharpnessScore = 0.0,
                meanBrightness = earlyCenterMean,
                rejectionReason = "Overexposed: Face area washed out"
            )
        }
        if (earlyPerimeterMean > 150.0 && earlyCenterMean < 50.0) {
            return FrameQuality(
                isAcceptable = false,
                sharpnessScore = 0.0,
                meanBrightness = earlyCenterMean,
                rejectionReason = "Backlit: Face silhouetted by background light"
            )
        }

        // Center ROI bounds where face resides (fallback path), clamped inside valid 5-point stencil coordinates
        val minRoiX = (width * 0.25).toInt().coerceAtLeast(sampleStep).coerceAtLeast(1)
        val maxRoiX = (width * 0.75).toInt().coerceAtMost(width - sampleStep).coerceAtMost(width - 1)
        val minRoiY = (height * 0.20).toInt().coerceAtLeast(sampleStep).coerceAtLeast(1)
        val maxRoiY = (height * 0.80).toInt().coerceAtMost(height - sampleStep).coerceAtMost(height - 1)

        return evaluateRoiLaplacian(
            buffer = buffer,
            limit = limit,
            rowStride = rowStride,
            pixelStride = pixelStride,
            minRoiX = minRoiX,
            maxRoiX = maxRoiX,
            minRoiY = minRoiY,
            maxRoiY = maxRoiY,
            sampleStep = sampleStep,
            minBrightness = MIN_FACE_BRIGHTNESS,
            earlyPerimeterMean = earlyPerimeterMean
        )
    }

    private fun evaluateRoiLaplacian(
        buffer: ByteBuffer,
        limit: Int,
        rowStride: Int,
        pixelStride: Int,
        minRoiX: Int,
        maxRoiX: Int,
        minRoiY: Int,
        maxRoiY: Int,
        sampleStep: Int,
        minBrightness: Double,
        earlyPerimeterMean: Double
    ): FrameQuality {
        var brightnessSum = 0L
        var laplacianSum = 0L
        var laplacianSqSum = 0L
        var sampleCount = 0

        var y = minRoiY
        while (y < maxRoiY) {
            val rowOffset = y * rowStride
            var x = minRoiX
            while (x < maxRoiX) {
                val centerIdx = rowOffset + (x * pixelStride)
                val upIdx = centerIdx - rowStride
                val downIdx = centerIdx + rowStride
                val leftIdx = centerIdx - pixelStride
                val rightIdx = centerIdx + pixelStride
                if (upIdx < 0 || leftIdx < 0 || downIdx >= limit || rightIdx >= limit || centerIdx !in 0 until limit) {
                    x += sampleStep
                    continue
                }
                val center = buffer.get(centerIdx).toInt() and 0xFF
                val up = buffer.get(upIdx).toInt() and 0xFF
                val down = buffer.get(downIdx).toInt() and 0xFF
                val left = buffer.get(leftIdx).toInt() and 0xFF
                val right = buffer.get(rightIdx).toInt() and 0xFF

                brightnessSum += center

                val laplacian = (up + down + left + right) - (center shl 2)
                laplacianSum += laplacian
                laplacianSqSum += laplacian.toLong() * laplacian
                sampleCount++

                x += sampleStep
            }
            y += sampleStep
        }

        if (sampleCount == 0) {
            return FrameQuality(
                isAcceptable = false,
                sharpnessScore = 0.0,
                meanBrightness = 0.0,
                rejectionReason = "Empty sample buffer"
            )
        }

        val faceBrightness = brightnessSum.toDouble() / sampleCount

        if (faceBrightness < minBrightness) {
            return FrameQuality(
                isAcceptable = false,
                sharpnessScore = 0.0,
                meanBrightness = faceBrightness,
                rejectionReason = "Underexposed: Face area too dark"
            )
        }

        if (faceBrightness > MAX_FACE_BRIGHTNESS) {
            return FrameQuality(
                isAcceptable = false,
                sharpnessScore = 0.0,
                meanBrightness = faceBrightness,
                rejectionReason = "Overexposed: Face area washed out"
            )
        }

        if (earlyPerimeterMean > 140.0 && (earlyPerimeterMean / faceBrightness.coerceAtLeast(1.0)) > MAX_BACKLIGHT_RATIO) {
            return FrameQuality(
                isAcceptable = false,
                sharpnessScore = 0.0,
                meanBrightness = faceBrightness,
                rejectionReason = "Backlit: Face silhouetted by background light"
            )
        }

        val meanLap = laplacianSum.toDouble() / sampleCount
        val variance = (laplacianSqSum.toDouble() / sampleCount) - (meanLap * meanLap)
        val sharpness = if (variance > 0.0) variance else 0.0

        return FrameQuality(
            isAcceptable = true,
            sharpnessScore = sharpness,
            meanBrightness = faceBrightness,
            rejectionReason = null
        )
    }
}
