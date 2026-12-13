// Server Config Tests
package com.college.core.network

import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException

// Config Tests
class ServerConfigManagerTest {

    // URL Normalization
    @Test
    fun normalizeAndValidateHttpsUrl_handlesValidAndInvalidInputs() {
        assertEquals(
            "https://foo-bar.trycloudflare.com/",
            ServerConfigManager.normalizeAndValidateHttpsUrl("https://foo-bar.trycloudflare.com")?.toString()
        )
        assertEquals(
            "https://foo-bar.trycloudflare.com/",
            ServerConfigManager.normalizeAndValidateHttpsUrl("  foo-bar.trycloudflare.com/health?x=1  ")?.toString()
        )
        assertNull(ServerConfigManager.normalizeAndValidateHttpsUrl(""))
        assertNull(ServerConfigManager.normalizeAndValidateHttpsUrl("   "))
        assertNull(ServerConfigManager.normalizeAndValidateHttpsUrl("http://127.0.0.1:8000"))
        assertNull(ServerConfigManager.normalizeAndValidateHttpsUrl("not a url"))
    }

    // Override Lifecycle
    @Test
    fun setOverrideAndClearOverride_updatesActiveUrlAndFlag() {
        val manager = ServerConfigManager()
        assertFalse(manager.isOverrideActive)
        assertTrue(ServerConfigManager.DEFAULT_BASE_URL.startsWith("https://"))
        assertEquals(ServerConfigManager.DEFAULT_BASE_URL, manager.activeHttpUrl.toString())

        val ok = manager.setOverrideUrl("new-tunnel.trycloudflare.com/health")
        assertTrue(ok.isSuccess)
        assertTrue(manager.isOverrideActive)
        assertEquals("https://new-tunnel.trycloudflare.com/", manager.activeHttpUrl.toString())

        val bad = manager.setOverrideUrl("http://insecure.example.com")
        assertTrue(bad.isFailure)
        assertEquals("https://new-tunnel.trycloudflare.com/", manager.activeHttpUrl.toString())

        manager.clearOverrideUrl()
        assertFalse(manager.isOverrideActive)
        assertEquals(ServerConfigManager.DEFAULT_BASE_URL, manager.activeHttpUrl.toString())
    }

    // Fake Chain
    private fun fakeChain(
        req: Request,
        onProceed: (Request) -> Response
    ): Interceptor.Chain = object : Interceptor.Chain {
        override fun request(): Request = req
        override fun proceed(request: Request): Response = onProceed(request)
        override fun connection() = null
        override fun call() = throw UnsupportedOperationException()
        override fun connectTimeoutMillis() = 30_000
        override fun withConnectTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
        override fun readTimeoutMillis() = 30_000
        override fun withReadTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
        override fun writeTimeoutMillis() = 30_000
        override fun withWriteTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
    }

    // Fake Response
    private fun fakeResponse(request: Request, code: Int): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body("".toResponseBody())
            .build()

    // Host Rewrite
    @Test
    fun dynamicBaseUrlInterceptor_rewritesDefaultHostAndLeavesOthersUntouched() {
        val manager = ServerConfigManager()
        manager.setOverrideUrl("https://new-host.trycloudflare.com")
        val interceptor = DynamicBaseUrlInterceptor(manager)
        val seen = mutableListOf<String>()

        val req1 = Request.Builder().url("${ServerConfigManager.DEFAULT_BASE_URL}api/v1/attendance/sessions").build()
        interceptor.intercept(fakeChain(req1) { r ->
            seen.add(r.url.toString())
            fakeResponse(r, 200)
        })
        assertEquals(listOf("https://new-host.trycloudflare.com/api/v1/attendance/sessions"), seen)

        seen.clear()
        val req2 = Request.Builder().url("https://other.example.com/health").build()
        interceptor.intercept(fakeChain(req2) { r ->
            seen.add(r.url.toString())
            fakeResponse(r, 200)
        })
        assertEquals(listOf("https://other.example.com/health"), seen)
    }

    // Fallback Behavior
    @Test
    fun dynamicBaseUrlInterceptor_fallsBackToRenderOnIoExceptionOrTunnelUnavailable() {
        val manager = ServerConfigManager()
        manager.setOverrideUrl("https://dead-tunnel.trycloudflare.com")
        val interceptor = DynamicBaseUrlInterceptor(manager)

        // IO Failure — retries on default host when override transport fails
        val ioSeen = mutableListOf<String>()
        val res1 = interceptor.intercept(
            fakeChain(Request.Builder().url("${ServerConfigManager.DEFAULT_BASE_URL}health").build()) { r ->
                ioSeen.add(r.url.toString())
                if (r.url.host == "dead-tunnel.trycloudflare.com") throw UnknownHostException("dead")
                fakeResponse(r, 200)
            }
        )
        assertEquals(200, res1.code)
        assertEquals(
            listOf(
                "https://dead-tunnel.trycloudflare.com/health",
                "${ServerConfigManager.DEFAULT_BASE_URL}health"
            ),
            ioSeen
        )

        // Tunnel 530 — retries on default host when Cloudflare tunnel is down
        val errSeen = mutableListOf<String>()
        val res2 = interceptor.intercept(
            fakeChain(Request.Builder().url("${ServerConfigManager.DEFAULT_BASE_URL}health").build()) { r ->
                errSeen.add(r.url.toString())
                if (r.url.host == "dead-tunnel.trycloudflare.com") fakeResponse(r, 530) else fakeResponse(r, 200)
            }
        )
        assertEquals(200, res2.code)
        assertEquals(
            listOf(
                "https://dead-tunnel.trycloudflare.com/health",
                "${ServerConfigManager.DEFAULT_BASE_URL}health"
            ),
            errSeen
        )

        // API 401 — preserves backend error without falling back to default host
        val authSeen = mutableListOf<String>()
        val res3 = interceptor.intercept(
            fakeChain(Request.Builder().url("${ServerConfigManager.DEFAULT_BASE_URL}api/v1/auth/me").build()) { r ->
                authSeen.add(r.url.toString())
                fakeResponse(r, 401)
            }
        )
        assertEquals(401, res3.code)
        assertEquals(listOf("https://dead-tunnel.trycloudflare.com/api/v1/auth/me"), authSeen)
    }
}
