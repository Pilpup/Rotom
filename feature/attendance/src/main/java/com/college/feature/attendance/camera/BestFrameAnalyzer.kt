package com.college.feature.attendance.camera

import android.graphics.Bitmap
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// Candidate Frame
data class BestFrameCandidate(
    val bitmap: Bitmap,
    val sharpnessScore: Double,
    val rotationDegrees: Int,
    val timestamp: Long,
    val hasDetectedFace: Boolean = false,
    val normalizedFaceRect: NormalizedRect? = null
)

// Frame Analyzer
class BestFrameAnalyzer(
    private val sampleIntervalMillis: Long = 400L,
    private val onBestScoreUpdated: ((Double) -> Unit)? = null,
    private val onFaceObserved: ((centerX: Float, centerY: Float, faceBrightness: Double) -> Unit)? = null
) : ImageAnalysis.Analyzer {

    companion object {
        const val MIN_ACCEPTABLE_SHARPNESS = 12.0

        private const val SHARPNESS_IMPROVEMENT_RATIO = 1.10
        private const val MIN_MLKIT_FACE_SIZE_RATIO = 0.18f
        private const val DETECTOR_TIMEOUT_MS = 350L
        const val MIN_BACKUP_SEPARATION_MS = 2_000L

        // Candidate Comparison — favors face frames and requires 10% score gain to avoid bitmap churn
        internal fun isBetterCandidate(
            candidateScore: Double,
            candidateHasFace: Boolean,
            current: BestFrameCandidate?
        ): Boolean {
            if (current == null) return true
            if (candidateHasFace && !current.hasDetectedFace) return true
            if (!candidateHasFace && current.hasDetectedFace) return false
            return candidateScore >= current.sharpnessScore * SHARPNESS_IMPROVEMENT_RATIO
        }

        // Slot Eligibility
        internal fun wantsCandidate(
            candidateScore: Double,
            candidateHasFace: Boolean,
            timestampMs: Long,
            currentBest: BestFrameCandidate?,
            currentBackup: BestFrameCandidate?
        ): Boolean {
            if (isBetterCandidate(candidateScore, candidateHasFace, currentBest)) return true
            if (currentBest == null) return false
            return kotlin.math.abs(timestampMs - currentBest.timestamp) >= MIN_BACKUP_SEPARATION_MS &&
                isBetterCandidate(candidateScore, candidateHasFace, currentBackup)
        }

        // Rank Check
        private fun isHigherRank(candidate: BestFrameCandidate, other: BestFrameCandidate?): Boolean {
            if (other == null) return true
            if (candidate.hasDetectedFace != other.hasDetectedFace) return candidate.hasDetectedFace
            return candidate.sharpnessScore >= other.sharpnessScore
        }

        // Candidate Pair — keeps primary and >=2s-separated backup while returning displaced bitmaps to recycle
        internal fun insertCandidate(
            incoming: BestFrameCandidate,
            currentBest: BestFrameCandidate?,
            currentBackup: BestFrameCandidate?
        ): Triple<BestFrameCandidate?, BestFrameCandidate?, List<Bitmap>> {
            val recycle = mutableListOf<Bitmap>()
            if (isBetterCandidate(incoming.sharpnessScore, incoming.hasDetectedFace, currentBest)) {
                val displaced = currentBest
                var nextBackup: BestFrameCandidate? = null

                if (displaced != null &&
                    kotlin.math.abs(incoming.timestamp - displaced.timestamp) >= MIN_BACKUP_SEPARATION_MS
                ) {
                    val backupStillSeparated = currentBackup != null &&
                        kotlin.math.abs(incoming.timestamp - currentBackup.timestamp) >= MIN_BACKUP_SEPARATION_MS
                    if (!backupStillSeparated || isHigherRank(displaced, currentBackup)) {
                        nextBackup = displaced
                        currentBackup?.let { recycle.add(it.bitmap) }
                    } else {
                        nextBackup = currentBackup
                        recycle.add(displaced.bitmap)
                    }
                } else {
                    displaced?.let { recycle.add(it.bitmap) }
                    if (currentBackup != null &&
                        kotlin.math.abs(incoming.timestamp - currentBackup.timestamp) >= MIN_BACKUP_SEPARATION_MS
                    ) {
                        nextBackup = currentBackup
                    } else {
                        currentBackup?.let { recycle.add(it.bitmap) }
                    }
                }
                return Triple(incoming, nextBackup, recycle)
            }

            if (currentBest != null &&
                kotlin.math.abs(incoming.timestamp - currentBest.timestamp) >= MIN_BACKUP_SEPARATION_MS &&
                isBetterCandidate(incoming.sharpnessScore, incoming.hasDetectedFace, currentBackup)
            ) {
                currentBackup?.let { recycle.add(it.bitmap) }
                return Triple(currentBest, incoming, recycle)
            }

            recycle.add(incoming.bitmap)
            return Triple(currentBest, currentBackup, recycle)
        }
    }

    private val isPaused = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)
    private var lastSampleTimestamp = 0L

    @Volatile
    private var bestCandidate: BestFrameCandidate? = null
    @Volatile
    private var backupCandidate: BestFrameCandidate? = null
    private var resetGeneration = 0L
    private val lock = Any()

    // Lazy Detector — defers ML Kit creation until Stage 2 so early teardown skips allocation
    @Volatile
    private var detectorInstance: FaceDetector? = null

    private fun getOrCreateDetector(): FaceDetector {
        detectorInstance?.let { return it }
        val opts = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setMinFaceSize(MIN_MLKIT_FACE_SIZE_RATIO)
            .build()
        return FaceDetection.getClient(opts).also { detectorInstance = it }
    }

    // Frame Analysis — single finally block owns imageProxy.close() across all paths
    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        try {
            if (isPaused.get() || isReleased.get()) {
                return
            }

            val now = System.currentTimeMillis()
            if (now - lastSampleTimestamp < sampleIntervalMillis) {
                return
            }
            lastSampleTimestamp = now

            val yPlane = imageProxy.planes[0]
            val rawW = imageProxy.width
            val rawH = imageProxy.height
            val rotationDegrees = imageProxy.imageInfo.rotationDegrees

            // Exposure Gate — sub-ms Y-plane check skips dark/blown frames before waking ML Kit
            if (!FrameQualityScorer.probeFastExposure(
                    buffer = yPlane.buffer,
                    width = rawW,
                    height = rawH,
                    rowStride = yPlane.rowStride,
                    pixelStride = yPlane.pixelStride
                )
            ) {
                return
            }

            // Face Detection
            var candidateHasFace = false
            var candidateScore = 0.0
            var candidateNormRect: NormalizedRect? = null

            val mediaImage = imageProxy.image
            val primaryFace: Face? = if (mediaImage != null && !isReleased.get()) {
                try {
                    val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)
                    val faces = Tasks.await(getOrCreateDetector().process(inputImage), DETECTOR_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    faces.maxByOrNull { f ->
                        f.boundingBox.width().coerceAtLeast(0) * f.boundingBox.height().coerceAtLeast(0)
                    }
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }

            // Face Scoring — always notifies AE/AF metering even if exposure still needs convergence
            if (primaryFace != null) {
                val (uW, uH) = FaceCaptureGeometry.uprightSize(rawW, rawH, rotationDegrees)
                val b = primaryFace.boundingBox
                val uprightBounds = PixelRect(b.left, b.top, b.right, b.bottom)
                val rawRoi = FaceCaptureGeometry.uprightRectToRaw(uprightBounds, rawW, rawH, rotationDegrees)
                val roiQuality = FrameQualityScorer.scoreFaceRoi(
                    buffer = yPlane.buffer,
                    width = rawW,
                    height = rawH,
                    rowStride = yPlane.rowStride,
                    pixelStride = yPlane.pixelStride,
                    roi = rawRoi
                )
                FaceCaptureGeometry.normalizeUprightRect(uprightBounds, uW, uH)?.let { norm ->
                    onFaceObserved?.invoke(
                        (norm.left + norm.right) * 0.5f,
                        (norm.top + norm.bottom) * 0.5f,
                        roiQuality.meanBrightness
                    )
                    if (roiQuality.isAcceptable &&
                        roiQuality.sharpnessScore >= MIN_ACCEPTABLE_SHARPNESS &&
                        FaceCaptureGeometry.isAcceptablePose(primaryFace.headEulerAngleY, primaryFace.headEulerAngleX)
                    ) {
                        val areaFrac = (rawRoi.width.toDouble() * rawRoi.height.toDouble()) /
                            (rawW.toDouble() * rawH.toDouble()).coerceAtLeast(1.0)
                        candidateHasFace = true
                        candidateNormRect = norm
                        candidateScore = FaceCaptureGeometry.computeFaceCompositeScore(
                            roiSharpness = roiQuality.sharpnessScore,
                            meanBrightness = roiQuality.meanBrightness,
                            faceAreaFraction = areaFrac,
                            yawDeg = primaryFace.headEulerAngleY,
                            pitchDeg = primaryFace.headEulerAngleX,
                            rollDeg = primaryFace.headEulerAngleZ
                        )
                    }
                }
            }

            // Fallback Scoring — keeps general sharpness only when no verified face is held
            if (!candidateHasFace) {
                val alreadyHasFace = synchronized(lock) { bestCandidate?.hasDetectedFace == true }
                if (alreadyHasFace) return
                val fallbackQuality = FrameQualityScorer.scoreBuffer(
                    buffer = yPlane.buffer,
                    width = rawW,
                    height = rawH,
                    rowStride = yPlane.rowStride,
                    pixelStride = yPlane.pixelStride
                )
                if (!fallbackQuality.isAcceptable || fallbackQuality.sharpnessScore < MIN_ACCEPTABLE_SHARPNESS) {
                    return
                }
                candidateScore = FaceCaptureGeometry.fallbackTierScore(fallbackQuality.sharpnessScore)
            }

            // Bitmap Retention — checks resetGeneration twice so concurrent resets drop stale frames
            var updatedScore: Double? = null
            val bitmapsToRecycle = mutableListOf<Bitmap>()

            val (shouldConvert, genAtCheck) = synchronized(lock) {
                wantsCandidate(candidateScore, candidateHasFace, now, bestCandidate, backupCandidate) to resetGeneration
            }

            if (shouldConvert) {
                val rawBitmap = imageProxy.toBitmap()
                val candidate = BestFrameCandidate(
                    bitmap = rawBitmap,
                    sharpnessScore = candidateScore,
                    rotationDegrees = rotationDegrees,
                    timestamp = now,
                    hasDetectedFace = candidateHasFace,
                    normalizedFaceRect = candidateNormRect
                )
                synchronized(lock) {
                    if (resetGeneration == genAtCheck && !isPaused.get() && !isReleased.get()) {
                        val prevBest = bestCandidate
                        val (nextBest, nextBackup, disposed) = insertCandidate(candidate, prevBest, backupCandidate)
                        bestCandidate = nextBest
                        backupCandidate = nextBackup
                        bitmapsToRecycle.addAll(disposed)
                        if (nextBest !== prevBest && nextBest != null) {
                            updatedScore = nextBest.sharpnessScore
                        }
                    } else {
                        bitmapsToRecycle.add(rawBitmap)
                    }
                    Unit
                }
            }

            for (bmp in bitmapsToRecycle) {
                if (!bmp.isRecycled) bmp.recycle()
            }

            updatedScore?.let { score ->
                onBestScoreUpdated?.invoke(score)
            }
        } catch (_: Exception) {
        } finally {
            imageProxy.close()
        }
    }

    // Pause Toggle
    fun setPaused(paused: Boolean) {
        isPaused.set(paused)
    }

    // Candidate Detach — transfers bitmap ownership to caller without recycling
    fun takeBestCandidates(): List<BestFrameCandidate> {
        synchronized(lock) {
            val taken = listOfNotNull(bestCandidate, backupCandidate)
            bestCandidate = null
            backupCandidate = null
            return taken
        }
    }

    // Early Snapshot — detaches top candidate and bumps generation so subsequent frames start fresh
    fun snapshotAndResetBest(): BestFrameCandidate? {
        synchronized(lock) {
            resetGeneration++
            val taken = bestCandidate
            bestCandidate = null
            backupCandidate?.bitmap?.let { if (!it.isRecycled) it.recycle() }
            backupCandidate = null
            lastSampleTimestamp = 0L
            return taken
        }
    }

    // State Reset
    fun reset() {
        synchronized(lock) {
            resetGeneration++
            bestCandidate?.bitmap?.let { if (!it.isRecycled) it.recycle() }
            bestCandidate = null
            backupCandidate?.bitmap?.let { if (!it.isRecycled) it.recycle() }
            backupCandidate = null
            lastSampleTimestamp = 0L
        }
    }

    // Resource Release
    fun release() {
        isReleased.set(true)
        reset()
        try {
            detectorInstance?.close()
        } catch (_: Exception) {}
        detectorInstance = null
    }
}
