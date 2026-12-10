package com.college.core.network

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Rewrites requests aimed at [ServerConfigManager.DEFAULT_HTTP_URL] to the active
 * override URL when set, automatically falling back to the default Render server
 * if the manual endpoint is unreachable or returns tunnel-unavailable errors.
 */
internal class DynamicBaseUrlInterceptor(
    private val configManager: ServerConfigManager
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val defaultUrl = ServerConfigManager.DEFAULT_HTTP_URL
        val activeUrl = configManager.activeHttpUrl
        if (activeUrl == defaultUrl) {
            return chain.proceed(request)
        }
        val reqUrl = request.url
        val targetsDefault = reqUrl.host == defaultUrl.host && reqUrl.port == defaultUrl.port
        val targetsOverride = reqUrl.host == activeUrl.host && reqUrl.port == activeUrl.port
        if (!targetsDefault && !targetsOverride) {
            return chain.proceed(request)
        }

        val overrideUrl = reqUrl.newBuilder()
            .scheme(activeUrl.scheme)
            .host(activeUrl.host)
            .port(activeUrl.port)
            .build()
        val fallbackUrl = reqUrl.newBuilder()
            .scheme(defaultUrl.scheme)
            .host(defaultUrl.host)
            .port(defaultUrl.port)
            .build()

        val overrideChain = chain.withConnectTimeout(
            minOf(chain.connectTimeoutMillis(), OVERRIDE_CONNECT_TIMEOUT_MS),
            TimeUnit.MILLISECONDS
        )
        val overrideResponse = try {
            overrideChain.proceed(request.newBuilder().url(overrideUrl).build())
        } catch (_: IOException) {
            null
        }

        if (overrideResponse != null && overrideResponse.code !in UNAVAILABLE_STATUS_CODES) {
            return overrideResponse
        }
        overrideResponse?.close()
        return chain.proceed(request.newBuilder().url(fallbackUrl).build())
    }

    companion object {
        private const val OVERRIDE_CONNECT_TIMEOUT_MS = 6_000
        private val UNAVAILABLE_STATUS_CODES = setOf(502, 503, 504, 530)
    }
}

// Central HTTP client provider delivering a unified OkHttpClient and Retrofit engine.
object NetworkClient {

    private const val HTTP_CACHE_MAX_BYTES = 16L * 1024L * 1024L

    @Volatile
    private var httpCache: Cache? = null
    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun init(context: Context) {
        if (httpCache != null) return
        synchronized(this) {
            if (httpCache == null) {
                val dir = File(context.applicationContext.cacheDir, "rotom_http_cache")
                httpCache = Cache(dir, HTTP_CACHE_MAX_BYTES)
            }
        }
    }

    fun evictCacheAsync() {
        val cache = httpCache ?: return
        cacheScope.launch {
            runCatching { cache.evictAll() }
        }
    }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .apply { httpCache?.let { cache(it) } }
            .addInterceptor(DynamicBaseUrlInterceptor(ServerConfigManager.default))
            .addInterceptor(AuthInterceptor(SessionManager.default))
            .addInterceptor(
                HttpLoggingInterceptor().apply {
                    // R6 (review P0): unconditional HEADERS logging printed the
                    // Authorization bearer token (and every request header) into
                    // logcat on release builds. Debug builds keep full header
                    // inspection; release builds log nothing, and R8 strips
                    // remaining Log.* calls as a second guard.
                    level = if (BuildConfig.DEBUG) {
                        HttpLoggingInterceptor.Level.HEADERS
                    } else {
                        HttpLoggingInterceptor.Level.NONE
                    }
                }
            )
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val retrofit: Retrofit by lazy {
        Retrofit.Builder()
            .baseUrl(ServerConfigManager.DEFAULT_BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create(SharedJson.gson))
            .build()
    }

    private val serviceCache = java.util.concurrent.ConcurrentHashMap<Class<*>, Any>()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> getService(serviceClass: Class<T>): T {
        return serviceCache.computeIfAbsent(serviceClass) {
            retrofit.create(it)
        } as T
    }

    inline fun <reified T : Any> createService(): T = getService(T::class.java)
}
