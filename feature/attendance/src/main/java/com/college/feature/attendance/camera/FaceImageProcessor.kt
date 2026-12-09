package com.college.feature.attendance.camera

import android.graphics.Bitmap
import android.graphics.Matrix
import java.io.ByteArrayOutputStream
import kotlin.math.min

// Normalizes and encodes raw candidate camera frames for server-side biometric verification
object FaceImageProcessor {

    private const val TAG = "FaceImageProcessor"
    // 320px keeps the desk-distance face larger inside the square crop: the
    // server downscales anything above 640px anyway, and a bigger face region
    // measurably improves SFace cross-person separation (fewer false
    // "duplicate face" flags between different students sitting nearby).
    private const val TARGET_DIMENSION = 320
    private const val JPEG_COMPRESSION_QUALITY = 80
    private const val INITIAL_JPEG_STREAM_CAPACITY = 16 * 1024

    // Transforms candidate frame into compressed JPEG byte array
    fun processCandidateToBytes(candidate: BestFrameCandidate): ByteArray? {
        val originalBitmap = candidate.bitmap
        if (originalBitmap.isRecycled || originalBitmap.width <= 0 || originalBitmap.height <= 0) {
            return null
        }

        var processedBitmap: Bitmap? = null

        return try {
            val width = originalBitmap.width
            val height = originalBitmap.height

            val rawCrop = candidate.normalizedFaceRect?.let { normFace ->
                val (uW, uH) = FaceCaptureGeometry.uprightSize(width, height, candidate.rotationDegrees)
                val uprightCrop = FaceCaptureGeometry.computeFaceCenteredUprightCrop(normFace, uW, uH)
                FaceCaptureGeometry.uprightRectToRaw(uprightCrop, width, height, candidate.rotationDegrees)
            }

            val (cropX, cropY, cropW, cropH) = if (rawCrop != null && rawCrop.width >= 32 && rawCrop.height >= 32) {
                intArrayOf(rawCrop.left, rawCrop.top, rawCrop.width, rawCrop.height)
            } else {
                val squareDimension = min(width, height)
                intArrayOf((width - squareDimension) / 2, (height - squareDimension) / 2, squareDimension, squareDimension)
            }

            // Single composite matrix: crops, rotates, and downscales in one operation
            val matrix = Matrix().apply {
                if (candidate.rotationDegrees != 0) {
                    postRotate(candidate.rotationDegrees.toFloat())
                }
                val scale = TARGET_DIMENSION.toFloat() / min(cropW, cropH).toFloat()
                postScale(scale, scale)
            }

            // Directly produces the 320x320 target bitmap, eliminating intermediate allocations
            processedBitmap = Bitmap.createBitmap(
                originalBitmap,
                cropX,
                cropY,
                cropW,
                cropH,
                matrix,
                true
            )

            val outputStream = ByteArrayOutputStream(INITIAL_JPEG_STREAM_CAPACITY)
            processedBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_COMPRESSION_QUALITY, outputStream)
            outputStream.toByteArray()
        } catch (e: Exception) {
//             Log.e(TAG, "Error processing face frame: ${e.message}", e)
            null
        } finally {
            if (processedBitmap != null && processedBitmap !== originalBitmap) {
                processedBitmap.recycle()
            }
        }
    }
}
