package com.college.core.network

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.lang.reflect.Type
import java.security.MessageDigest

/**
 * Lightweight, user- & server-scoped JSON cache on app-private internal storage.
 *
 * Hydrates ViewModel Compose state instantaneously on cold open or screen entry
 * (zero skeleton flash) while HTTP ETag / If-None-Match (304) silently syncs updates
 * in the background. Active session state is never cached here.
 */
class DeviceCacheStore {

    @PublishedApi
    internal val gson get() = SharedJson.gson

    @Volatile
    private var cacheDir: File? = null

    private val ioLock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun init(context: Context) {
        if (cacheDir != null) return
        val dir = File(context.applicationContext.filesDir, CACHE_DIR_NAME)
        initDirectory(dir)
    }

    internal fun initDirectory(dir: File) {
        synchronized(ioLock) {
            if (!dir.exists()) {
                dir.mkdirs()
            }
            cacheDir = dir
        }
    }

    private fun resolveTargetFile(
        logicalKey: String,
        userId: String?,
        baseUrl: String?
    ): File? {
        val dir = cacheDir ?: return null
        val uid = userId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val base = baseUrl?.trim()?.ifEmpty { ServerConfigManager.DEFAULT_BASE_URL }
            ?: ServerConfigManager.DEFAULT_BASE_URL
        val digest = sha256Hex("$base|$uid|$logicalKey")
        return File(dir, "$digest.json")
    }

    fun <T> read(
        logicalKey: String,
        type: Type,
        userId: String? = SessionManager.default.currentUser?.id,
        baseUrl: String? = ServerConfigManager.default.activeHttpUrl.toString()
    ): T? {
        val target = resolveTargetFile(logicalKey, userId, baseUrl) ?: return null
        return synchronized(ioLock) {
            if (!target.isFile || target.length() == 0L) return@synchronized null
            try {
                target.bufferedReader(Charsets.UTF_8).use { reader ->
                    gson.fromJson<T>(reader, type)
                }
            } catch (_: Exception) {
                runCatching { target.delete() }
                null
            }
        }
    }

    inline fun <reified T> readList(
        logicalKey: String,
        userId: String? = SessionManager.default.currentUser?.id,
        baseUrl: String? = ServerConfigManager.default.activeHttpUrl.toString()
    ): List<T>? {
        val listType = TypeToken.getParameterized(List::class.java, T::class.java).type
        return read(logicalKey, listType, userId, baseUrl)
    }

    inline fun <reified T> readObject(
        logicalKey: String,
        userId: String? = SessionManager.default.currentUser?.id,
        baseUrl: String? = ServerConfigManager.default.activeHttpUrl.toString()
    ): T? {
        return read(logicalKey, T::class.java, userId, baseUrl)
    }

    fun write(
        logicalKey: String,
        value: Any?,
        userId: String? = SessionManager.default.currentUser?.id,
        baseUrl: String? = ServerConfigManager.default.activeHttpUrl.toString()
    ) {
        val target = resolveTargetFile(logicalKey, userId, baseUrl) ?: return
        synchronized(ioLock) {
            try {
                if (value == null) {
                    target.delete()
                    return@synchronized
                }
                val parent = target.parentFile
                if (parent != null && !parent.exists()) {
                    parent.mkdirs()
                }
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
                    gson.toJson(value, writer)
                }
                if (!tmp.renameTo(target)) {
                    target.bufferedWriter(Charsets.UTF_8).use { writer ->
                        gson.toJson(value, writer)
                    }
                    tmp.delete()
                }
            } catch (_: Exception) {
                // Best-effort cache: failures never block UI or server calls.
            }
        }
    }

    fun writeAsync(
        logicalKey: String,
        value: Any?,
        userId: String? = SessionManager.default.currentUser?.id,
        baseUrl: String? = ServerConfigManager.default.activeHttpUrl.toString()
    ) {
        if (cacheDir == null || userId.isNullOrBlank()) return
        ioScope.launch {
            write(logicalKey, value, userId, baseUrl)
        }
    }

    fun clearAll() {
        val dir = cacheDir ?: return
        synchronized(ioLock) {
            dir.listFiles()?.forEach { file ->
                runCatching { file.delete() }
            }
        }
    }

    fun clearAllAsync() {
        if (cacheDir == null) return
        ioScope.launch {
            clearAll()
        }
    }

    companion object {
        fun termScopedKey(
            baseKey: String,
            user: com.college.core.model.User? = SessionManager.default.currentUser
        ): String {
            val cid = user?.collegeId ?: "default"
            val tid = user?.activeTermId ?: "paused"
            return "${baseKey}_${cid}_$tid"
        }

        private const val CACHE_DIR_NAME = "rotom_cache"

        val default: DeviceCacheStore by lazy { DeviceCacheStore() }

        private fun sha256Hex(raw: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            return buildString(bytes.size * 2) {
                for (b in bytes) {
                    val v = b.toInt() and 0xFF
                    append(HEX_CHARS[v ushr 4])
                    append(HEX_CHARS[v and 0x0F])
                }
            }
        }

        private const val HEX_CHARS = "0123456789abcdef"
    }
}
