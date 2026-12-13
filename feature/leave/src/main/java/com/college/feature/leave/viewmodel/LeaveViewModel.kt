// Leave ViewModel
package com.college.feature.leave.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.college.core.model.SessionState
import com.college.core.network.DeviceCacheStore
import com.college.core.network.SessionManager
import com.college.feature.leave.network.LeaveApiClient
import com.college.feature.leave.network.LeaveApplicationResponse
import com.college.feature.leave.network.LeaveAttachmentDraft
import com.college.feature.leave.network.LeaveCreateRequest
import com.college.feature.leave.network.LeaveReviewRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// Leave State — clears cached lists when user, college, or term changes
class LeaveViewModel : ViewModel() {

    private val api by lazy { LeaveApiClient.service }
    private var observedSessionScope: String? = null
    private var myCacheKeyLoaded: String? = null
    private var deptCacheKeyLoaded: String? = null

    init {
        viewModelScope.launch {
            SessionManager.default.state.collect { state ->
                if (state is SessionState.Loading) return@collect
                val user = (state as? SessionState.Authenticated)?.user
                if (user == null) {
                    observedSessionScope = null
                    clearState()
                } else {
                    val scopeKey = "${user.id}:${user.collegeId}:${user.activeTermId ?: "paused"}"
                    if (observedSessionScope != null && observedSessionScope != scopeKey) {
                        clearState()
                    }
                    observedSessionScope = scopeKey
                }
            }
        }
    }

    // Student State
    var myLeaveApplications by mutableStateOf<List<LeaveApplicationResponse>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var isSubmitting by mutableStateOf(false)
        private set
    var isCancelling by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    // HOD State
    var departmentLeaveApplications by mutableStateOf<List<LeaveApplicationResponse>>(emptyList())
        private set
    var isLoadingDept by mutableStateOf(false)
        private set
    var isReviewing by mutableStateOf(false)
        private set
    var deptMessage by mutableStateOf<String?>(null)
        private set

    // Error Parsing
    private fun detailOrFallback(errorBody: String?, fallback: String): String {
        val detail = try {
            val raw = JSONObject(errorBody.orEmpty()).opt("detail")
            when (raw) {
                is JSONObject -> raw.optString("message").ifBlank { raw.optString("code") }
                else -> raw?.toString().orEmpty()
            }
        } catch (_: Exception) {
            ""
        }
        return detail.ifBlank { fallback }
    }

    // Session Expiry
    private suspend fun handleUnauthorized() {
        SessionManager.default.endSession()
        withContext(Dispatchers.Main) {
            message = "Session expired. Please sign in again."
            deptMessage = "Session expired. Please sign in again."
        }
    }

    // Load History
    fun loadMyLeaveApplications() {
        fetchMyLeaveApplications(showSkeleton = true)
    }

    // Cache Keys
    private fun myLeaveCacheKey(): String = DeviceCacheStore.termScopedKey(CACHE_KEY_MY_LEAVE)
    private fun deptLeaveCacheKey(): String = DeviceCacheStore.termScopedKey(CACHE_KEY_DEPT_LEAVE)

    // Fetch History — disk cache prevents skeleton flash when term is already known
    private fun fetchMyLeaveApplications(showSkeleton: Boolean) {
        if (!SessionManager.default.isLoggedIn) return
        val cacheKey = myLeaveCacheKey()
        val alreadyLoadedInMemory = myLeaveApplications.isNotEmpty() || myCacheKeyLoaded == cacheKey
        viewModelScope.launch(Dispatchers.IO) {
            var shouldShowSkeleton = false
            if (!alreadyLoadedInMemory) {
                val cached = DeviceCacheStore.default.readList<LeaveApplicationResponse>(cacheKey)
                if (cached != null) {
                    // Empty Cached — valid term state so refresh stays silent without skeleton flash
                    withContext(Dispatchers.Main) {
                        myCacheKeyLoaded = cacheKey
                        if (myLeaveApplications != cached) {
                            myLeaveApplications = cached
                        }
                        isLoading = false
                    }
                } else if (showSkeleton) {
                    shouldShowSkeleton = true
                    withContext(Dispatchers.Main) { isLoading = true }
                }
            }
            try {
                val res = api.getMyLeaveApplications()
                if (res.code() == 401) {
                    handleUnauthorized()
                    withContext(Dispatchers.Main) {
                        if (shouldShowSkeleton) isLoading = false
                    }
                    return@launch
                }
                if (res.isSuccessful) {
                    val remote = res.body().orEmpty()
                    DeviceCacheStore.default.write(cacheKey, remote)
                    withContext(Dispatchers.Main) {
                        myCacheKeyLoaded = cacheKey
                        isLoading = false
                        if (myLeaveApplications != remote) {
                            myLeaveApplications = remote
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        if (shouldShowSkeleton) isLoading = false
                        if (myLeaveApplications.isEmpty()) {
                            message = detailOrFallback(res.errorBody()?.string(), "Could not load leave applications")
                        }
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (shouldShowSkeleton) isLoading = false
                    if (myLeaveApplications.isEmpty()) {
                        message = "Could not load leave applications"
                    }
                }
            }
        }
    }

    // Submit Leave — blocks paused semester and prepends created item to skip re-fetch
    fun submitLeaveApplication(
        selectedDatesIso: List<String>,
        reason: String,
        attachment: LeaveAttachmentDraft? = null
    ) {
        val user = SessionManager.default.currentUser ?: return
        if (user.isSemesterPaused()) {
            message = "Semester ended — leave submissions are paused until the next semester starts."
            return
        }
        val normalizedDates = selectedDatesIso.distinct().sorted()
        val fromDate = normalizedDates.firstOrNull() ?: return
        val toDate = normalizedDates.lastOrNull() ?: return
        isSubmitting = true
        message = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val res = api.submitLeaveApplication(
                    LeaveCreateRequest(
                        fromDate = fromDate,
                        toDate = toDate,
                        selectedDates = normalizedDates,
                        reason = reason.trim(),
                        applicantReason = reason.trim(),
                        attachmentName = attachment?.fileName,
                        attachmentMime = attachment?.mimeType,
                        attachmentBase64 = attachment?.base64Data
                    )
                )
                if (res.code() == 401) {
                    handleUnauthorized()
                    withContext(Dispatchers.Main) { isSubmitting = false }
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    isSubmitting = false
                    if (res.isSuccessful) {
                        val created = res.body()
                        if (created != null) {
                            myLeaveApplications = listOf(created) + myLeaveApplications.filterNot { it.id == created.id }
                            DeviceCacheStore.default.writeAsync(myLeaveCacheKey(), myLeaveApplications)
                        } else {
                            fetchMyLeaveApplications(showSkeleton = myLeaveApplications.isEmpty())
                        }
                    } else {
                        message = detailOrFallback(res.errorBody()?.string(), "Could not submit application")
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    isSubmitting = false
                    message = "Could not submit application"
                }
            }
        }
    }

    // Cancel Leave — removes optimistically so card collapse matches drag dismiss
    fun cancelLeaveApplication(applicationId: String) {
        if (!SessionManager.default.isLoggedIn) return
        val previous = myLeaveApplications
        isCancelling = true
        message = null
        myLeaveApplications = previous.filterNot { it.id == applicationId }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val res = api.cancelLeaveApplication(applicationId)
                if (res.code() == 401) {
                    withContext(Dispatchers.Main) {
                        myLeaveApplications = previous
                        isCancelling = false
                    }
                    handleUnauthorized()
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    isCancelling = false
                    if (res.isSuccessful || res.code() == 404) {
                        DeviceCacheStore.default.writeAsync(myLeaveCacheKey(), myLeaveApplications)
                        fetchMyLeaveApplications(showSkeleton = false)
                    } else {
                        myLeaveApplications = previous
                        message = detailOrFallback(res.errorBody()?.string(), "Could not cancel application")
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    isCancelling = false
                    myLeaveApplications = previous
                    message = "Could not cancel application"
                }
            }
        }
    }

    // Reset State
    fun clearState() {
        myCacheKeyLoaded = null
        deptCacheKeyLoaded = null
        myLeaveApplications = emptyList()
        departmentLeaveApplications = emptyList()
        message = null
        deptMessage = null
        isLoading = false
        isSubmitting = false
        isCancelling = false
        isLoadingDept = false
        isReviewing = false
    }

    // Department Queue — disk cache prevents skeleton flash when term is already known
    fun loadDepartmentLeaveApplications(preserveMessage: Boolean = false) {
        if (!SessionManager.default.isLoggedIn) return
        val cacheKey = deptLeaveCacheKey()
        val alreadyLoadedInMemory = departmentLeaveApplications.isNotEmpty() || deptCacheKeyLoaded == cacheKey
        if (!preserveMessage) {
            deptMessage = null
        }
        viewModelScope.launch(Dispatchers.IO) {
            var shouldShowSkeleton = false
            if (!alreadyLoadedInMemory) {
                val cached = DeviceCacheStore.default.readList<LeaveApplicationResponse>(cacheKey)
                if (cached != null) {
                    withContext(Dispatchers.Main) {
                        deptCacheKeyLoaded = cacheKey
                        if (departmentLeaveApplications != cached) {
                            departmentLeaveApplications = cached
                        }
                        isLoadingDept = false
                    }
                } else {
                    shouldShowSkeleton = true
                    withContext(Dispatchers.Main) { isLoadingDept = true }
                }
            }
            try {
                val res = api.getDepartmentLeaveApplications()
                if (res.code() == 401) {
                    handleUnauthorized()
                    withContext(Dispatchers.Main) { isLoadingDept = false }
                    return@launch
                }
                if (res.isSuccessful) {
                    val remote = res.body().orEmpty()
                    DeviceCacheStore.default.write(cacheKey, remote)
                    withContext(Dispatchers.Main) {
                        deptCacheKeyLoaded = cacheKey
                        isLoadingDept = false
                        if (departmentLeaveApplications != remote) {
                            departmentLeaveApplications = remote
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        if (shouldShowSkeleton) isLoadingDept = false
                        deptMessage = detailOrFallback(res.errorBody()?.string(), "Could not load leave requests")
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (shouldShowSkeleton) isLoadingDept = false
                    if (departmentLeaveApplications.isEmpty()) {
                        deptMessage = "Could not load leave requests"
                    }
                }
            }
        }
    }

    // Review Leave — updates local queue immediately when server returns updated row
    fun reviewLeaveApplication(applicationId: String, decision: String, comment: String? = null) {
        val user = SessionManager.default.currentUser ?: return
        if (user.isSemesterPaused()) {
            deptMessage = "Semester ended — leave approvals are paused until the next semester starts."
            return
        }
        isReviewing = true
        deptMessage = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val res = api.reviewLeaveApplication(
                    applicationId,
                    LeaveReviewRequest(
                        decision = decision,
                        comment = comment?.trim()?.takeIf { it.isNotBlank() }
                    )
                )
                if (res.code() == 401) {
                    handleUnauthorized()
                    withContext(Dispatchers.Main) { isReviewing = false }
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    isReviewing = false
                    if (res.isSuccessful) {
                        deptMessage = if (decision == "APPROVED") "Leave approved" else "Leave rejected"
                        val updated = res.body()
                        if (updated != null) {
                            departmentLeaveApplications = departmentLeaveApplications.map {
                                if (it.id == updated.id) updated else it
                            }
                            DeviceCacheStore.default.writeAsync(deptLeaveCacheKey(), departmentLeaveApplications)
                        } else {
                            loadDepartmentLeaveApplications(preserveMessage = true)
                        }
                    } else {
                        deptMessage = detailOrFallback(res.errorBody()?.string(), "Could not review application")
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    isReviewing = false
                    deptMessage = "Could not review application"
                }
            }
        }
    }

    // Cache Constants
    companion object {
        private const val CACHE_KEY_MY_LEAVE = "leave_my_applications"
        private const val CACHE_KEY_DEPT_LEAVE = "leave_department_applications"
    }
}
