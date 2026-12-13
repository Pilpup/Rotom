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

// Stores the best candidate frame captured during an attendance challenge
data class BestFrameCandidate(
    val bitmap: Bitmap,
    val sharpnessScore: Double,
    val rotationDegrees: Int,
    val timestamp: Long,
    val hasDetectedFace: Boolean = false,
    val normalizedFaceRect: NormalizedRect? = null
)

// Samples incoming camera frames, detects frontal faces on-device via bundled ML Kit,
// scores interior face sharpness/brightness, and retains the highest-scoring candidate.
class BestFrameAnalyzer(
    private val sampleIntervalMillis: Long = 400L,
    private val onBestScoreUpdated: ((Double) -> Unit)? = null,
    private val onFaceObserved: ((centerX: Float, centerY: Float, faceBrightness: Double) -> Unit)? = null
) : ImageAnalysis.Analyzer {

    companion object {
        // Minimum sharpness variance to qualify as a valid face candidate
        const val MIN_ACCEPTABLE_SHARPNESS = 12.0

        // Required relative improvement (10%) to justify allocating a new high-res Bitmap within same tier
        private const val SHARPNESS_IMPROVEMENT_RATIO = 1.10
        private const val MIN_MLKIT_FACE_SIZE_RATIO = 0.18f
        private const val DETECTOR_TIMEOUT_MS = 350L
        const val MIN_BACKUP_SEPARATION_MS = 2_000L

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

        private fun isHigherRank(candidate: BestFrameCandidate, other: BestFrameCandidate?): Boolean {
            if (other == null) return true
            if (candidate.hasDetectedFace != other.hasDetectedFace) return candidate.hasDetectedFace
            return candidate.sharpnessScore >= other.sharpnessScore
        }

        /**
         * Updates (primary, backup) candidate pair while ensuring >= MIN_BACKUP_SEPARATION_MS
         * temporal spacing and returning any displaced Bitmaps for safe off-lock recycling.
         */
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

    // Bundled fast detector: initialized lazily on first frame reaching Stage 2 so
    // early teardown never allocates a detector just to close it.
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

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        // NOTE: no early path closes the proxy — the single close in `finally` owns it.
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

            // Stage 1: sub-millisecond early brightness pre-gate before waking ML Kit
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

            // Stage 2: on-device bundled ML Kit face detection directly on YUV_420_888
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
                // Always notify AE/AF metering when a face is located (even if slightly under/overexposed)
                // so CameraX converges exposure directly onto the student's face box on subsequent frames.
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

            // Last-resort fallback: if no verified frontal face has been retained yet, keep best
            // general sharpness candidate at fallback tier (never overwrites a real detected face).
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
            // Fail gracefully without crashing camera stream
        } finally {
            imageProxy.close()
        }
    }

    // Pauses or resumes frame analysis
    fun setPaused(paused: Boolean) {
        isPaused.set(paused)
    }

    // R11 (review §2.3): detaches up to 2 diverse winning candidates WITHOUT recycling
    // their bitmaps — ownership transfers to the caller for off-main JPEG encode.
    fun takeBestCandidates(): List<BestFrameCandidate> {
        synchronized(lock) {
            val taken = listOfNotNull(bestCandidate, backupCandidate)
            bestCandidate = null
            backupCandidate = null
            return taken
        }
    }

    fun takeBestCandidate(): BestFrameCandidate? {
        synchronized(lock) {
            val taken = bestCandidate
            bestCandidate = null
            backupCandidate?.bitmap?.let { if (!it.isRecycled) it.recycle() }
            backupCandidate = null
            return taken
        }
    }

    // Detaches the current top candidate for early R3 upload and immediately clears
    // R1-R3 candidates + bumps resetGeneration so R4 captures only fresh frames.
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

    // Purges stored candidate bitmaps from memory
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

    // Releases all allocated resources (intended to run on cameraExecutor after teardown or when idle)
    fun release() {
        isReleased.set(true)
        reset()
        try {
            detectorInstance?.close()
        } catch (_: Exception) {}
        detectorInstance = null
    }
}
