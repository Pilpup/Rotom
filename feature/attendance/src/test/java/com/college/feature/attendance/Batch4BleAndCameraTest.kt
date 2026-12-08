package com.college.feature.attendance

import com.college.feature.attendance.ble.BleScanner
import com.college.feature.attendance.camera.FrameQualityScorer
import com.college.feature.attendance.viewmodel.PeerData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class Batch4BleAndCameraTest {

    @Test
    fun bleScanner_rawByteGate_acceptsSessionPrefixAndRejectsNoise() {
        val sessionBytes = "SESSION:AB12:1234:3".toByteArray(Charsets.UTF_8)
        assertTrue(BleScanner.passesRawByteShapeGate(sessionBytes))
        assertTrue(BleScanner.looksLikeAttendanceMessage("SESSION:AB12:1234:3"))

        assertTrue(BleScanner.passesRawByteShapeGate("/AB1212343".toByteArray(Charsets.UTF_8)))
        assertTrue(BleScanner.passesRawByteShapeGate("\\3FA9C1".toByteArray(Charsets.UTF_8)))
        assertTrue(BleScanner.passesRawByteShapeGate("S:AB12:1234".toByteArray(Charsets.UTF_8)))
        assertTrue(BleScanner.passesRawByteShapeGate("V:3FA9C1:OK".toByteArray(Charsets.UTF_8)))
        assertTrue(BleScanner.passesRawByteShapeGate("AB123FA9C1".toByteArray(Charsets.UTF_8)))

        assertFalse(BleScanner.passesRawByteShapeGate("HELLO_WORLD".toByteArray(Charsets.UTF_8)))
        assertFalse(BleScanner.passesRawByteShapeGate(ByteArray(0)))
    }

    @Test
    fun peerData_threadLocalMedianScratch_keepsWindowAndExactMedians() {
        val p1 = PeerData("peer1").withSample(-80).withSample(-60).withSample(-70)
        assertEquals(3, p1.sampleCount)
        assertEquals(-70, p1.medianRssi)

        var rolling = PeerData("peer2")
        val inputs = listOf(-90, -88, -86, -84, -82, -80, -78, -76, -74, -72, -70, -68)
        for (rssi in inputs) {
            rolling = rolling.withSample(rssi, maxSamples = 10)
        }
        assertEquals(10, rolling.sampleCount)
        // Last 10: [-86, -84, -82, -80, -78, -76, -74, -72, -70, -68] -> sorted[5] == -76
        assertEquals(-76, rolling.medianRssi)
        // Earlier immutable snapshot unaffected by subsequent medianScratch reuse
        assertEquals(-70, p1.medianRssi)
    }

    @Test
    fun frameQualityScorer_tightStrideAndTruncatedBuffersNeverThrow() {
        val width = 64
        val height = 64
        val buf = ByteBuffer.allocate(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                // 4x4 block checkerboard around brightness 10-20 exercises low-light threshold (> 12.0) and non-zero Laplacian variance across 4-px stride
                val v = if (((x / 4) + (y / 4)) % 2 == 0) 20 else 10
                buf.put((y * width + x), v.toByte())
            }
        }

        val tightResult = FrameQualityScorer.scoreBuffer(
            buffer = buf,
            width = width,
            height = height,
            rowStride = width,
            pixelStride = 1
        )
        assertTrue("Unexpected rejection: ${tightResult.rejectionReason}", tightResult.isAcceptable)
        assertTrue("Expected positive sharpness variance", tightResult.sharpnessScore > 0.0)

        // Undersized / truncated buffer must fail cleanly with a rejectionReason, never BufferUnderflowException
        val tinyBuf = ByteBuffer.allocate(16)
        val tinyResult = FrameQualityScorer.scoreBuffer(
            buffer = tinyBuf,
            width = width,
            height = height,
            rowStride = width,
            pixelStride = 1
        )
        assertFalse(tinyResult.isAcceptable)
        assertNotNull(tinyResult.rejectionReason)
    }
}
