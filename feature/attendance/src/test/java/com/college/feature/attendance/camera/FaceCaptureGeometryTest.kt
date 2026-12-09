package com.college.feature.attendance.camera

import android.graphics.Bitmap
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class FaceCaptureGeometryTest {

    @Test
    fun uprightRectToRaw_mapsAllFourRotationsAccurately() {
        val rawW = 640
        val rawH = 480

        assertEquals(
            PixelRect(100, 50, 300, 250),
            FaceCaptureGeometry.uprightRectToRaw(PixelRect(100, 50, 300, 250), rawW, rawH, 0)
        )

        assertEquals(
            PixelRect(80, 180, 280, 380),
            FaceCaptureGeometry.uprightRectToRaw(PixelRect(100, 80, 300, 280), rawW, rawH, 90)
        )

        assertEquals(
            PixelRect(340, 230, 540, 430),
            FaceCaptureGeometry.uprightRectToRaw(PixelRect(100, 50, 300, 250), rawW, rawH, 180)
        )

        assertEquals(
            PixelRect(360, 100, 560, 300),
            FaceCaptureGeometry.uprightRectToRaw(PixelRect(100, 80, 300, 280), rawW, rawH, 270)
        )
    }

    @Test
    fun uprightRectToRaw_clampsOutOfBoundsDetectorBox() {
        val raw = FaceCaptureGeometry.uprightRectToRaw(
            PixelRect(-30, -20, 510, 700),
            rawWidth = 640,
            rawHeight = 480,
            rotationDegrees = 270
        )
        assertEquals(PixelRect(0, 0, 640, 480), raw)
    }

    @Test
    fun computeFaceCenteredUprightCrop_keepsOffCenterFaceWithinBounds() {
        val norm = NormalizedRect(0.60f, 0.70f, 0.90f, 0.92f)
        val crop = FaceCaptureGeometry.computeFaceCenteredUprightCrop(norm, uprightWidth = 480, uprightHeight = 640)
        assertEquals(crop.width, crop.height)
        assertTrue(crop.left >= 0 && crop.top >= 0)
        assertTrue(crop.right <= 480 && crop.bottom <= 640)
        assertTrue(crop.left <= 288 && crop.right >= 432)
        assertTrue(crop.top <= 448 && crop.bottom >= 589)
    }

    @Test
    fun scoreFaceRoi_measuresFaceBoxOnlyAndIgnoresSharpBackground() {
        val w = 120
        val h = 120
        val buf = ByteBuffer.allocate(w * h)
        // Smooth uniform interior face region (brightness 110), harsh checkerboard outside
        for (y in 0 until h) {
            for (x in 0 until w) {
                val valByte = if (x in 25..95 && y in 25..95) {
                    110
                } else {
                    if (((x + y) % 2) == 0) 230 else 20
                }
                buf.put(y * w + x, valByte.toByte())
            }
        }
        val roiOnly = FrameQualityScorer.scoreFaceRoi(buf, w, h, w, 1, PixelRect(35, 35, 85, 85))
        assertTrue(roiOnly.isAcceptable)
        assertEquals(0.0, roiOnly.sharpnessScore, 1e-6)
        assertEquals(110.0, roiOnly.meanBrightness, 1e-6)

        val insideFace = FaceCaptureGeometry.computeFaceCompositeScore(
            roiSharpness = 40.0,
            meanBrightness = roiOnly.meanBrightness,
            faceAreaFraction = 0.25,
            yawDeg = 0f,
            pitchDeg = 0f
        )
        assertTrue(insideFace >= FaceCaptureGeometry.PRIMARY_FACE_TIER_OFFSET)

        assertTrue(FrameQualityScorer.probeFastExposure(buf, w, h, w, 1))
        val black = ByteBuffer.allocate(w * h)
        assertFalse(FrameQualityScorer.probeFastExposure(black, w, h, w, 1))
    }

    @Test
    fun poseBoundsAndTieredSelection_strictlyPreferVerifiedFrontalFace() {
        assertTrue(FaceCaptureGeometry.isAcceptablePose(yawDeg = 12f, pitchDeg = -10f))
        assertFalse(FaceCaptureGeometry.isAcceptablePose(yawDeg = 30f, pitchDeg = 0f))
        assertFalse(FaceCaptureGeometry.isAcceptablePose(yawDeg = 0f, pitchDeg = -28f))

        val dummyBitmap = mockk<Bitmap>(relaxed = true)
        val fallback = BestFrameCandidate(
            bitmap = dummyBitmap,
            sharpnessScore = FaceCaptureGeometry.fallbackTierScore(99_999.0),
            rotationDegrees = 270,
            timestamp = 1L,
            hasDetectedFace = false
        )
        val modestFaceScore = FaceCaptureGeometry.computeFaceCompositeScore(
            roiSharpness = 15.0,
            meanBrightness = 100.0,
            faceAreaFraction = 0.12,
            yawDeg = 5f,
            pitchDeg = 5f
        )
        assertTrue(BestFrameAnalyzer.isBetterCandidate(modestFaceScore, candidateHasFace = true, current = fallback))

        val primary = BestFrameCandidate(
            bitmap = dummyBitmap,
            sharpnessScore = modestFaceScore,
            rotationDegrees = 270,
            timestamp = 2L,
            hasDetectedFace = true
        )
        assertFalse(
            BestFrameAnalyzer.isBetterCandidate(
                FaceCaptureGeometry.fallbackTierScore(99_999.0),
                candidateHasFace = false,
                current = primary
            )
        )
        assertFalse(BestFrameAnalyzer.isBetterCandidate(modestFaceScore * 1.05, candidateHasFace = true, current = primary))
        assertTrue(BestFrameAnalyzer.isBetterCandidate(modestFaceScore * 1.12, candidateHasFace = true, current = primary))
    }

    @Test
    fun shouldRefocusOnFace_switchesQuicklyFromCenterThenHonorsCooldown() {
        val centerInit = MeteringTarget(0.5f, 0.5f, timestampMs = 1_000L, fromFace = false)
        // Too soon (< 800ms) -> wait for initial settle
        assertFalse(FaceCaptureGeometry.shouldRefocusOnFace(0.5f, 0.7f, 110.0, nowMs = 1_400L, lastTarget = centerInit))
        // After 800ms with shifted face -> refocus immediately
        assertTrue(FaceCaptureGeometry.shouldRefocusOnFace(0.5f, 0.7f, 110.0, nowMs = 1_900L, lastTarget = centerInit))

        val lockedOnFace = MeteringTarget(0.5f, 0.7f, timestampMs = 2_000L, fromFace = true)
        // Within 3s cooldown -> do not hunt even if slightly moved
        assertFalse(FaceCaptureGeometry.shouldRefocusOnFace(0.75f, 0.7f, 110.0, nowMs = 4_000L, lastTarget = lockedOnFace))
        // After 3s cooldown with small 5% jitter and normal lighting -> keep stable lock
        assertFalse(FaceCaptureGeometry.shouldRefocusOnFace(0.52f, 0.72f, 110.0, nowMs = 5_500L, lastTarget = lockedOnFace))
        // After 3s cooldown with large >= 14% shift -> refocus
        assertTrue(FaceCaptureGeometry.shouldRefocusOnFace(0.68f, 0.7f, 110.0, nowMs = 5_500L, lastTarget = lockedOnFace))
        // After 3s cooldown in dark/backlit spot -> refocus to fix exposure
        assertTrue(FaceCaptureGeometry.shouldRefocusOnFace(0.51f, 0.7f, 40.0, nowMs = 5_500L, lastTarget = lockedOnFace))
    }

    @Test
    fun insertCandidate_keepsDiverseBackupSeparatedByTwoSeconds() {
        val b1 = mockk<Bitmap>(relaxed = true)
        val b2 = mockk<Bitmap>(relaxed = true)
        val b3 = mockk<Bitmap>(relaxed = true)
        val b4 = mockk<Bitmap>(relaxed = true)

        val s1 = FaceCaptureGeometry.computeFaceCompositeScore(30.0, 110.0, 0.15, 0f, 0f)
        val c1 = BestFrameCandidate(b1, s1, 270, timestamp = 1_000L, hasDetectedFace = true)
        val (p1, bk1, d1) = BestFrameAnalyzer.insertCandidate(c1, null, null)
        assertEquals(c1, p1)
        assertEquals(null, bk1)
        assertTrue(d1.isEmpty())

        // Too close (< 2000ms) -> rejected as backup and disposed
        val c2 = BestFrameCandidate(b2, s1 * 0.9, 270, timestamp = 2_000L, hasDetectedFace = true)
        assertFalse(BestFrameAnalyzer.wantsCandidate(c2.sharpnessScore, true, c2.timestamp, p1, bk1))
        val (p2, bk2, d2) = BestFrameAnalyzer.insertCandidate(c2, p1, bk1)
        assertEquals(c1, p2)
        assertEquals(null, bk2)
        assertEquals(listOf(b2), d2)

        // Separated (>= 2000ms) -> fills backup cleanly
        val c3 = BestFrameCandidate(b3, s1 * 0.95, 270, timestamp = 3_500L, hasDetectedFace = true)
        assertTrue(BestFrameAnalyzer.wantsCandidate(c3.sharpnessScore, true, c3.timestamp, p2, bk2))
        val (p3, bk3, d3) = BestFrameAnalyzer.insertCandidate(c3, p2, bk2)
        assertEquals(c1, p3)
        assertEquals(c3, bk3)
        assertTrue(d3.isEmpty())

        // Much stronger candidate arriving >= 2000ms after both promotes c4 -> primary and keeps c1 -> backup
        val c4 = BestFrameCandidate(b4, s1 * 1.30, 270, timestamp = 6_000L, hasDetectedFace = true)
        val (p4, bk4, d4) = BestFrameAnalyzer.insertCandidate(c4, p3, bk3)
        assertEquals(c4, p4)
        assertEquals(c1, bk4)
        assertEquals(listOf(b3), d4)
    }
}
