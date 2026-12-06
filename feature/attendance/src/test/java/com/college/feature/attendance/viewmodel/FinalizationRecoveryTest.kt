package com.college.feature.attendance.viewmodel

import com.college.core.network.NetworkResult
import com.college.feature.attendance.network.AttendanceSessionResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException

class FinalizationRecoveryTest {

    private fun sampleSession(status: String) = AttendanceSessionResponse(
        id = "sess-2036",
        sessionToken = "2036",
        status = status
    )

    @Test
    fun retriesTransientDnsExceptionAndRecoversOnSubsequentAttempt() = runBlocking {
        var finalizeCalls = 0
        var detailsCalls = 0
        val retryAttempts = mutableListOf<Int>()

        val result = finalizeSessionWithRecovery(
            retryDelaysMs = listOf(10L, 20L),
            onRetryAttempt = { retryAttempts.add(it) },
            delayFn = {},
            runAuditAndFinalize = {
                finalizeCalls++
                if (finalizeCalls < 3) {
                    NetworkResult.Exception(UnknownHostException("Unable to resolve host"))
                } else {
                    NetworkResult.Success(sampleSession("COMPLETED"))
                }
            },
            fetchSessionDetails = {
                detailsCalls++
                NetworkResult.Error(500, "unexpected")
            }
        )

        assertTrue(result is NetworkResult.Success)
        assertEquals(3, finalizeCalls)
        assertEquals(0, detailsCalls)
        assertEquals(listOf(1, 2), retryAttempts)
    }

    @Test
    fun fallsBackToCompletedSessionDetailsWhenAuditCallsKeepFailing() = runBlocking {
        var finalizeCalls = 0
        var detailsCalls = 0

        val result = finalizeSessionWithRecovery(
            retryDelaysMs = listOf(10L, 20L),
            delayFn = {},
            runAuditAndFinalize = {
                finalizeCalls++
                NetworkResult.Exception(UnknownHostException("Unable to resolve host"))
            },
            fetchSessionDetails = {
                detailsCalls++
                NetworkResult.Success(sampleSession("COMPLETED"))
            }
        )

        assertTrue(result is NetworkResult.Success)
        assertEquals("COMPLETED", (result as NetworkResult.Success).data.status)
        assertEquals(3, finalizeCalls)
        assertEquals(1, detailsCalls)
    }

    @Test
    fun retriesAuditOnceWhenFallbackDetailsShowsSessionStillActive() = runBlocking {
        var finalizeCalls = 0
        var detailsCalls = 0

        val result = finalizeSessionWithRecovery(
            retryDelaysMs = listOf(10L),
            delayFn = {},
            runAuditAndFinalize = {
                finalizeCalls++
                if (finalizeCalls <= 2) {
                    NetworkResult.Error(503, "Service Unavailable")
                } else {
                    NetworkResult.Success(sampleSession("COMPLETED"))
                }
            },
            fetchSessionDetails = {
                detailsCalls++
                NetworkResult.Success(sampleSession("ACTIVE"))
            }
        )

        assertTrue(result is NetworkResult.Success)
        assertEquals(3, finalizeCalls)
        assertEquals(1, detailsCalls)
    }

    @Test
    fun doesNotRetryClientErrorsLike404() = runBlocking {
        var finalizeCalls = 0
        var detailsCalls = 0

        val result = finalizeSessionWithRecovery(
            retryDelaysMs = listOf(10L, 20L),
            delayFn = {},
            runAuditAndFinalize = {
                finalizeCalls++
                NetworkResult.Error(404, "Not found")
            },
            fetchSessionDetails = {
                detailsCalls++
                NetworkResult.Success(sampleSession("COMPLETED"))
            }
        )

        assertTrue(result is NetworkResult.Error)
        assertEquals(404, (result as NetworkResult.Error).code)
        assertEquals(1, finalizeCalls)
        assertEquals(0, detailsCalls)
    }

    @Test
    fun stopsRetryingWhenCancelled() = runBlocking {
        var finalizeCalls = 0
        var cancelled = false

        val result = finalizeSessionWithRecovery(
            retryDelaysMs = listOf(10L, 20L),
            isCancelled = { cancelled },
            delayFn = {},
            runAuditAndFinalize = {
                finalizeCalls++
                cancelled = true
                NetworkResult.Exception(UnknownHostException("DNS failed"))
            },
            fetchSessionDetails = {
                NetworkResult.Success(sampleSession("COMPLETED"))
            }
        )

        assertTrue(result is NetworkResult.Exception)
        assertEquals(1, finalizeCalls)
    }
}
