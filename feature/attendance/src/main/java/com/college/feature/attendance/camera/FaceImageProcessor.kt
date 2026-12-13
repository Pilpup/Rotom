package com.college.feature.attendance.camera

import android.graphics.Bitmap
import android.graphics.Matrix
import java.io.ByteArrayOutputStream
import kotlin.math.min

// Image Processor — crops, rotates, and encodes 240px JPEG to keep burst uploads small while preserving YuNet landmarks
object FaceImageProcessor {

    private const val TARGET_DIMENSION = 240
    private const val JPEG_COMPRESSION_QUALITY = 80
    private const val INITIAL_JPEG_STREAM_CAPACITY = 16 * 1024

    // Frame Encoding — single composite Matrix avoids intermediate bitmap allocations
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

            val matrix = Matrix().apply {
                if (candidate.rotationDegrees != 0) {
                    postRotate(candidate.rotationDegrees.toFloat())
                }
                val scale = TARGET_DIMENSION.toFloat() / min(cropW, cropH).toFloat()
                postScale(scale, scale)
            }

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
        } catch (_: Exception) {
            null
        } finally {
            if (processedBitmap != null && processedBitmap !== originalBitmap) {
                processedBitmap.recycle()
            }
        }
    }
}
