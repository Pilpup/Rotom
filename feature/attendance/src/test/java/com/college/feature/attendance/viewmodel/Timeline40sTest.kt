// Timeline Tests

package com.college.feature.attendance.viewmodel

import com.college.feature.attendance.game.GRID_R1_TAP
import com.college.feature.attendance.game.GRID_R1_VIEW
import com.college.feature.attendance.game.GRID_R2_TAP
import com.college.feature.attendance.game.GRID_R2_VIEW
import com.college.feature.attendance.game.GRID_R3_CUMULATIVE_END_MS
import com.college.feature.attendance.game.GRID_R3_TAP
import com.college.feature.attendance.game.GRID_R3_VIEW
import com.college.feature.attendance.game.GRID_R4_TAP
import com.college.feature.attendance.game.GRID_R4_VIEW
import com.college.feature.attendance.game.GRID_TOTAL_DURATION_MS
import com.college.feature.attendance.network.AttendanceApiService
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

// Timeline Suite
class Timeline40sTest {

    // Early Face
    @Test
    fun retrofitSubmitEarlyFaceBinarySendsExpectedPostAndParsesResponse() = runBlocking {
        var capturedUrl: String? = null
        var capturedSalt: String? = null
        var capturedBodyLen = -1
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedUrl = req.url.toString()
                capturedSalt = req.header("X-Session-Salt")
                val buf = okio.Buffer()
                req.body?.writeTo(buf)
                capturedBodyLen = buf.size.toInt()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{\"face_verified\":true,\"is_duplicate\":false}".toResponseBody("application/json".toMediaTypeOrNull()))
                    .build()
            }
            .build()
        val api = Retrofit.Builder()
            .baseUrl("https://example.trycloudflare.com/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(AttendanceApiService::class.java)

        val body = byteArrayOf(1, 2, 3, 4).toRequestBody("image/jpeg".toMediaTypeOrNull())
        val res = api.submitEarlyFaceBinary(sessionId = "A84B", sessionSalt = "1234", imageBytes = body)
        assertTrue(res.isSuccessful)
        assertEquals("https://example.trycloudflare.com/api/v1/attendance/sessions/A84B/submit-face", capturedUrl)
        assertEquals("1234", capturedSalt)
        assertEquals(4, capturedBodyLen)
        assertEquals(true, res.body()?.faceVerified)
    }

    // Grid Timing
    @Test
    fun chimpScheduleMatches22SecondFourRoundBudgetWith14SecondR3Trigger() {
        assertEquals(3_500L, GRID_R1_VIEW + GRID_R1_TAP)
        assertEquals(4_500L, GRID_R2_VIEW + GRID_R2_TAP)
        assertEquals(6_000L, GRID_R3_VIEW + GRID_R3_TAP)
        assertEquals(14_000L, GRID_R3_CUMULATIVE_END_MS)
        assertEquals(8_000L, GRID_R4_VIEW + GRID_R4_TAP)
        assertEquals(22_000L, GRID_TOTAL_DURATION_MS)
    }

    // Latch Delay — skips wait window when <= 1 eligible session exists
    @Test
    fun conditionalLatchWindowDropsToZeroForZeroOrOneEligibleSession() {
        assertEquals(0L, AttendanceViewModel.computeLatchDelayMs(0))
        assertEquals(0L, AttendanceViewModel.computeLatchDelayMs(1))
        assertEquals(1_500L, AttendanceViewModel.computeLatchDelayMs(2))
        assertEquals(1_500L, AttendanceViewModel.computeLatchDelayMs(null))
    }

    // Teacher Countdown
    @Test
    fun teacherTickStateTransitionsCleanlyBetween10sWarmupAnd30sCountdown() {
        assertEquals(10 to 30, AttendanceViewModel.computeTeacherTickState(40_000L))
        assertEquals(1 to 30, AttendanceViewModel.computeTeacherTickState(30_500L))
        assertEquals(0 to 30, AttendanceViewModel.computeTeacherTickState(30_000L))
        assertEquals(0 to 17, AttendanceViewModel.computeTeacherTickState(16_500L))
        assertEquals(0 to 1, AttendanceViewModel.computeTeacherTickState(500L))
        assertEquals(0 to 0, AttendanceViewModel.computeTeacherTickState(0L))
    }
}
