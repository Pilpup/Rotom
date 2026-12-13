// Auth Interceptor

package com.college.core.network

import okhttp3.Interceptor
import okhttp3.Response

class AuthInterceptor(
    private val sessionManager: SessionManager
) : Interceptor {

    // Request Intercept
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = sessionManager.activeToken
        val path = request.url.encodedPath.trimEnd('/')
        val isExplicitNoAuth = request.header(NO_AUTH_HEADER)?.equals("true", ignoreCase = true) == true
        // Auth Routing — /auth/me and /logout require bearer tokens unlike public /auth/ routes
        val isMePath = path.contains("/auth/me")
        val isAuthEndpoint = isExplicitNoAuth ||
            (path.contains("/auth/") && !isMePath && !path.endsWith("/logout"))

        val requestBuilder = request.newBuilder()
        if (isExplicitNoAuth) {
            requestBuilder.removeHeader(NO_AUTH_HEADER)
        }
        if (token != null && !isAuthEndpoint) {
            requestBuilder.header(AUTHORIZATION_HEADER, "$BEARER_PREFIX$token")
        }
        val authorized = requestBuilder.build()

        val response = chain.proceed(authorized)

        // Session Expiry — clears local session on 401 without replaying request
        if (response.code == 401 && !isAuthEndpoint) {
            sessionManager.endSession()
        }

        return response
    }

    // Header Constants
    companion object {
        const val NO_AUTH_HEADER = "No-Auth"
        private const val AUTHORIZATION_HEADER = "Authorization"
        private const val BEARER_PREFIX = "Bearer "
    }
}
