package com.college.feature.attendance.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

// Manages background front-camera lifecycle, lightweight frame analysis, and candidate extraction
class PassiveFaceCaptureManager(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner
) {
    companion object {
        private const val TAG = "PassiveFaceCapture"
    }

    private val isCapturing = AtomicBoolean(false)
    private var cameraProvider: ProcessCameraProvider? = null
    private var cameraExecutor: ExecutorService? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var previewUseCase: Preview? = null
    private var boundCamera: androidx.camera.core.Camera? = null
    private var lastMeteringTarget: MeteringTarget? = null

    private var analyzer: BestFrameAnalyzer? = null

    @Volatile
    private var capturePaused = false

    val isRunning: Boolean get() = isCapturing.get()

    private fun triggerMetering(
        camera: androidx.camera.core.Camera,
        analysisUseCase: ImageAnalysis?,
        x: Float,
        y: Float,
        fromFace: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ) {
        try {
            val factory = if (analysisUseCase != null) {
                SurfaceOrientedMeteringPointFactory(1f, 1f, analysisUseCase)
            } else {
                SurfaceOrientedMeteringPointFactory(1f, 1f)
            }
            val point = factory.createPoint(x.coerceIn(0.05f, 0.95f), y.coerceIn(0.05f, 0.95f))
            val action = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AF
            ).build()
            camera.cameraControl.startFocusAndMetering(action)
            lastMeteringTarget = MeteringTarget(x, y, nowMs, fromFace)
        } catch (_: Exception) {}
    }

    fun setPaused(paused: Boolean) {
        capturePaused = paused
        analyzer?.setPaused(paused)
    }

    // Starts sampling without a preview
    fun startCapture(onScoreUpdate: ((Double) -> Unit)?) {
        startCapture(onScoreUpdate, null)
    }

    // Binds front-facing camera to lifecycle and starts sampling frames
    fun startCapture(
        onScoreUpdate: ((Double) -> Unit)?,
        previewSurfaceProvider: Preview.SurfaceProvider?
    ) {
        // Prevent concurrent or duplicate initialization
        if (!isCapturing.compareAndSet(false, true)) {
            return
        }

        // Verify camera permission before accessing hardware
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            isCapturing.set(false)
            return
        }

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            // Abort if capture was cancelled while provider was loading
            if (!isCapturing.get()) {
                return@addListener
            }

            try {
                val provider = cameraProviderFuture.get()
                cameraProvider = provider

                // Verify front camera sensor is available on device
                val cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
                if (!provider.hasCamera(cameraSelector)) {
                    isCapturing.set(false)
                    return@addListener
                }

                // Modern 640x480 resolution selector for CameraX 1.3+
                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                // Configure non-blocking frame analysis pipeline
                imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(resolutionSelector)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()

                val mainExecutor = ContextCompat.getMainExecutor(context)
                val frameAnalyzer = BestFrameAnalyzer(
                    sampleIntervalMillis = 400L,
                    onBestScoreUpdated = onScoreUpdate,
                    onFaceObserved = { faceX, faceY, brightness ->
                        mainExecutor.execute {
                            val cam = boundCamera
                            val activeAnalysis = imageAnalysis
                            val nowMs = System.currentTimeMillis()
                            if (isCapturing.get() && cam != null &&
                                FaceCaptureGeometry.shouldRefocusOnFace(
                                    faceCenterX = faceX,
                                    faceCenterY = faceY,
                                    faceBrightness = brightness,
                                    nowMs = nowMs,
                                    lastTarget = lastMeteringTarget
                                )
                            ) {
                                triggerMetering(cam, activeAnalysis, faceX, faceY, fromFace = true, nowMs = nowMs)
                            }
                        }
                    }
                )
                analyzer = frameAnalyzer

                cameraExecutor = Executors.newSingleThreadExecutor()
                frameAnalyzer.reset()
                frameAnalyzer.setPaused(capturePaused)
                imageAnalysis?.setAnalyzer(cameraExecutor!!, frameAnalyzer)

                provider.unbindAll()

                val camera = if (previewSurfaceProvider != null) {
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewSurfaceProvider)
                    }
                    previewUseCase = preview
                    provider.bindToLifecycle(lifecycleOwner, cameraSelector, preview, imageAnalysis)
                } else {
                    provider.bindToLifecycle(lifecycleOwner, cameraSelector, imageAnalysis)
                }
                boundCamera = camera

                // Initial center AE/AF lock; shifts onto actual detected face once ML Kit locates it
                triggerMetering(camera, imageAnalysis, 0.5f, 0.5f, fromFace = false)
            } catch (e: Exception) {
//                 Log.e(TAG, "Camera start error: ${e.message}", e)
                stopCamera()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    data class FaceCaptureResult(val bytes: ByteArray, val base64: String)
    data class FaceCapturePair(val primary: FaceCaptureResult, val backup: FaceCaptureResult? = null)

    fun stopCameraAndTakeCandidates(): List<BestFrameCandidate> {
        if (!isCapturing.get()) {
            return emptyList()
        }
        val taken = analyzer?.takeBestCandidates().orEmpty()
        stopCamera()
        return taken
    }

    // Legacy single-candidate entrypoint retained for callers expecting one candidate.
    fun stopCameraAndTakeCandidate(): BestFrameCandidate? {
        if (!isCapturing.get()) {
            return null
        }
        val taken = analyzer?.takeBestCandidate()
        stopCamera()
        return taken
    }

    // Snapshots the winning R1-R3 candidate while keeping camera active for R4 savior capture.
    fun takeSnapshotCandidateAndResetForEarlyUpload(): BestFrameCandidate? {
        if (!isCapturing.get()) {
            return null
        }
        return analyzer?.snapshotAndResetBest()
    }

    fun encodeCandidateResult(candidate: BestFrameCandidate): FaceCaptureResult? {
        val bytes = try {
            FaceImageProcessor.processCandidateToBytes(candidate)
        } finally {
            if (!candidate.bitmap.isRecycled) {
                candidate.bitmap.recycle()
            }
        }
        if (bytes == null) return null
        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        return FaceCaptureResult(bytes, b64)
    }

    fun encodeCandidatesResult(candidates: List<BestFrameCandidate>): FaceCapturePair? {
        if (candidates.isEmpty()) return null
        val encoded = mutableListOf<FaceCaptureResult>()
        try {
            for (c in candidates) {
                encodeCandidateResult(c)?.let { encoded.add(it) }
            }
        } finally {
            for (c in candidates) {
                if (!c.bitmap.isRecycled) {
                    c.bitmap.recycle()
                }
            }
        }
        val primary = encoded.firstOrNull() ?: return null
        val backup = encoded.getOrNull(1)
        return FaceCapturePair(primary = primary, backup = backup)
    }

    // Stops camera analysis without extracting candidate
    fun stopCamera() {
        if (!isCapturing.getAndSet(false)) {
            capturePaused = false
            return
        }

        capturePaused = false
        val activeAnalyzer = analyzer
        val activeExecutor = cameraExecutor
        analyzer = null
        cameraExecutor = null
        boundCamera = null
        lastMeteringTarget = null

        activeAnalyzer?.setPaused(true)
        activeAnalyzer?.reset()

        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {}

        // Queue detector close on the single-thread executor before shutdown so any in-flight
        // ML Kit Tasks.await(...) finishes cleanly on that thread before native close().
        if (activeExecutor != null) {
            try {
                activeExecutor.execute { activeAnalyzer?.release() }
                activeExecutor.shutdown()
            } catch (_: Exception) {
                activeAnalyzer?.release()
            }
        } else {
            activeAnalyzer?.release()
        }

        imageAnalysis = null
        previewUseCase = null
    }

    // Releases all hardware and memory resources
    fun release() {
        stopCamera()
    }
}
