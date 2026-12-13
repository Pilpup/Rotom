package com.college.core.network.repository

import com.college.core.model.AcademicTermInfo
import com.college.core.model.CollegePublicProfile
import com.college.core.network.DeviceCacheStore
import com.college.core.network.NetworkClient
import com.college.core.network.NetworkResult
import com.college.core.network.SessionManager
import com.college.core.network.model.TermArchiveResponseDto
import com.college.core.network.safeApiCall
import com.college.core.network.service.CollegeApiService
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CollegeRepository(
    private val service: CollegeApiService = NetworkClient.createService<CollegeApiService>(),
    private val cache: DeviceCacheStore = DeviceCacheStore.default,
    private val sessionManager: SessionManager = SessionManager.default
) {
    private val myCollegeMutex = Mutex()
    @Volatile private var lastMyCollegeSyncUserId: String? = null
    @Volatile private var lastMyCollegeSyncAtMs: Long = 0L
    @Volatile private var lastMyCollegeProfile: CollegePublicProfile? = null

    fun cachedPublicColleges(): List<CollegePublicProfile> =
        cache.readList<CollegePublicProfile>(KEY_PUBLIC_COLLEGES, userId = PUBLIC_SCOPE)
            .orEmpty()

    suspend fun fetchPublicColleges(): NetworkResult<List<CollegePublicProfile>> {
        val result = safeApiCall { service.listPublicColleges() }
        if (result is NetworkResult.Success) {
            val mapped = result.data.map { it.toDomain() }
            cache.write(KEY_PUBLIC_COLLEGES, mapped, userId = PUBLIC_SCOPE)
            return NetworkResult.Success(mapped)
        }
        return result as NetworkResult<List<CollegePublicProfile>>
    }

    /**
     * Fetches the authenticated user's live college profile & semester state and
     * updates [SessionManager] if semesterStatus, activeTermId, or config changed.
     * Coalesces concurrent and rapid back-to-back calls unless [force] is true.
     */
    suspend fun refreshMyCollegeAndSyncSession(force: Boolean = false): NetworkResult<CollegePublicProfile> =
        myCollegeMutex.withLock {
            val uid = sessionManager.currentUser?.id
            val nowMs = System.currentTimeMillis()
            val cached = lastMyCollegeProfile
            if (!force &&
                uid != null &&
                cached != null &&
                lastMyCollegeSyncUserId == uid &&
                nowMs - lastMyCollegeSyncAtMs < MY_COLLEGE_TTL_MS
            ) {
                return@withLock NetworkResult.Success(cached)
            }
            val result = safeApiCall { service.getMyCollege() }
            if (result is NetworkResult.Success) {
                val profile = result.data.toDomain()
                lastMyCollegeSyncUserId = uid
                lastMyCollegeSyncAtMs = System.currentTimeMillis()
                lastMyCollegeProfile = profile
                val curr = sessionManager.currentUser
                if (curr != null) {
                    val updated = curr.copy(
                        collegeId = profile.id,
                        collegeCode = profile.code,
                        collegeName = profile.name,
                        semesterStatus = profile.semesterStatus,
                        activeTermId = profile.activeTerm?.id,
                        activeTermName = profile.activeTerm?.name,
                        collegeConfig = profile.academicConfig
                    )
                    if (updated != curr) {
                        sessionManager.updateUser(updated)
                    }
                }
                return@withLock NetworkResult.Success(profile)
            }
            @Suppress("UNCHECKED_CAST")
            result as NetworkResult<CollegePublicProfile>
        }

    fun cachedTerms(): List<AcademicTermInfo> {
        val cid = sessionManager.currentUser?.collegeId ?: return emptyList()
        return cache.readList<AcademicTermInfo>("terms_$cid").orEmpty()
    }

    suspend fun fetchTerms(): NetworkResult<List<AcademicTermInfo>> {
        val result = safeApiCall { service.listTerms() }
        if (result is NetworkResult.Success) {
            val mapped = result.data.map { it.toDomain() }
            sessionManager.currentUser?.collegeId?.let { cid ->
                cache.write("terms_$cid", mapped)
            }
            return NetworkResult.Success(mapped)
        }
        return result as NetworkResult<List<AcademicTermInfo>>
    }

    fun cachedTermArchive(termId: String): TermArchiveResponseDto? =
        cache.readObject<TermArchiveResponseDto>("term_archive_$termId")

    suspend fun fetchTermArchive(termId: String): NetworkResult<TermArchiveResponseDto> {
        val result = safeApiCall { service.getTermArchive(termId) }
        if (result is NetworkResult.Success) {
            cache.write("term_archive_$termId", result.data)
        }
        return result
    }

    suspend fun exportTerm(termId: String, format: String = "csv"): NetworkResult<String> {
        return try {
            val res = service.exportTermArchive(termId, format)
            if (res.isSuccessful) {
                NetworkResult.Success(res.body()?.string().orEmpty())
            } else {
                NetworkResult.Error(code = res.code(), message = "Export failed (HTTP ${res.code()})")
            }
        } catch (e: Exception) {
            NetworkResult.Exception(e)
        }
    }

    companion object {
        private const val KEY_PUBLIC_COLLEGES = "public_colleges"
        private const val PUBLIC_SCOPE = "public"
        private const val MY_COLLEGE_TTL_MS = 60_000L
        val default by lazy { CollegeRepository() }
    }
}
