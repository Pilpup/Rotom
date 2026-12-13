// Server Config — manages default Render URL with optional runtime HTTPS override

package com.college.core.network

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class ServerConfigManager {
    private var prefs: SharedPreferences? = null

    @Volatile
    private var overrideHttpUrl: HttpUrl? = null

    private val _activeBaseUrlFlow = MutableStateFlow(DEFAULT_BASE_URL)
    val activeBaseUrlFlow: StateFlow<String> = _activeBaseUrlFlow.asStateFlow()

    val activeHttpUrl: HttpUrl
        get() = overrideHttpUrl ?: DEFAULT_HTTP_URL

    val isOverrideActive: Boolean
        get() = overrideHttpUrl != null

    @Volatile
    private var initialized = false

    // Config Init
    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val saved = sp.getString(KEY_OVERRIDE_URL, null)
            val parsed = saved?.let(::normalizeAndValidateHttpsUrl)
            overrideHttpUrl = parsed
            _activeBaseUrlFlow.value = (parsed ?: DEFAULT_HTTP_URL).toString()
            initialized = true
        }
    }

    // Override Set — evicts HTTP cache to prevent cross-server response leaks
    fun setOverrideUrl(raw: String): Result<String> {
        val parsed = normalizeAndValidateHttpsUrl(raw)
            ?: return Result.failure(IllegalArgumentException("Enter a valid https:// URL"))
        overrideHttpUrl = parsed
        val canonical = parsed.toString()
        prefs?.edit()?.putString(KEY_OVERRIDE_URL, canonical)?.apply()
        _activeBaseUrlFlow.value = canonical
        NetworkClient.evictCacheAsync()
        return Result.success(canonical)
    }

    // Override Clear — evicts HTTP cache to prevent cross-server response leaks
    fun clearOverrideUrl() {
        overrideHttpUrl = null
        prefs?.edit()?.remove(KEY_OVERRIDE_URL)?.apply()
        _activeBaseUrlFlow.value = DEFAULT_BASE_URL
        NetworkClient.evictCacheAsync()
    }

    // Config Defaults
    companion object {
        const val DEFAULT_BASE_URL = "https://ble-attendance-api-dbf1.onrender.com/"
        val DEFAULT_HTTP_URL: HttpUrl = DEFAULT_BASE_URL.toHttpUrl()

        private const val PREFS_NAME = "server_config"
        private const val KEY_OVERRIDE_URL = "override_base_url"

        val default by lazy { ServerConfigManager() }

        // URL Normalization — enforces HTTPS origin so auth tokens never travel in cleartext
        fun normalizeAndValidateHttpsUrl(raw: String): HttpUrl? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val candidate = if ("://" in trimmed) trimmed else "https://$trimmed"
            val parsed = candidate.toHttpUrlOrNull() ?: return null
            if (!parsed.isHttps || parsed.host.isBlank()) return null
            return parsed.newBuilder()
                .encodedPath("/")
                .query(null)
                .fragment(null)
                .build()
        }
    }
}
