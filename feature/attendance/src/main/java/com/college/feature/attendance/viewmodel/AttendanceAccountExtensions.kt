package com.college.feature.attendance.viewmodel

import androidx.lifecycle.viewModelScope
import com.college.core.model.Role
import com.college.core.model.User
import com.college.core.network.DeviceCacheStore
import com.college.core.network.NetworkResult
import com.college.core.network.SessionManager
import com.college.core.network.model.RegisterRequest
import com.college.feature.attendance.network.AttendanceApiClient
import com.college.feature.attendance.network.AttendanceSessionResponse
import com.college.feature.attendance.network.CourseCreateRequest
import com.college.feature.attendance.network.CourseResponse
import com.college.feature.attendance.network.StudentHeatmapResponse
import com.college.feature.attendance.network.TeacherStudentSummaryItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.TimeZone

// Account Extensions — auth, cache hydration, courses, history, and heatmaps separated from live BLE timing

// Legacy Hydration — migrates old SharedPreferences auth tokens into SessionManager once
internal fun AttendanceViewModel.hydrateSessionFromLegacyPrefs() {
    val legacyToken = prefs.getString("auth_token", null)
    if (SessionManager.default.isLoggedIn) {
        SessionManager.default.currentUser?.rollNumber?.let { currentRollNumber = it }
        if (legacyToken != null) {
            prefs.edit().remove("auth_token").apply()
        }
        return
    }
    if (legacyToken == null) return
    val role = Role.fromBackendName(prefs.getString("user_role", null)) ?: Role.STUDENT
    val roll = prefs.getString("roll_number", null)
    SessionManager.default.startSession(
        user = User(
            id = roll ?: "legacy-user",
            name = prefs.getString("user_name", "User") ?: "User",
            email = "",
            roles = setOf(role),
            rollNumber = roll
        ),
        token = legacyToken
    )
    prefs.edit().remove("auth_token").apply()
}

// Prefs Sync
internal fun AttendanceViewModel.syncLocalSessionPrefs(roll: String?, name: String, role: String) {
    roll?.let { currentRollNumber = it }
    prefs.edit()
        .putString("user_name", name)
        .putString("user_role", role)
        .putString("roll_number", currentRollNumber)
        .apply()
}

// Login
internal fun AttendanceViewModel.performLogin(
    email: String,
    pass: String,
    onOtpRequired: (String) -> Unit,
    onComplete: (Boolean) -> Unit
) {
    isAuthLoading = true
    authErrorText = null
    viewModelScope.launch(Dispatchers.IO) {
        val result = authRepo.login(email, pass)
        withContext(Dispatchers.Main) {
            isAuthLoading = false
            when (result) {
                is NetworkResult.Success -> {
                    val body = result.data
                    val token = body.accessToken
                    val user = body.user
                    if (body.requiresOtp) {
                        onOtpRequired(body.email)
                        onComplete(true)
                    } else if (token != null && user != null) {
                        syncLocalSessionPrefs(user.rollNumber, user.name, user.role)
                        if (isTeacherMode) {
                            loadCourses()
                        }
                        onComplete(true)
                    } else {
                        onComplete(true)
                    }
                }
                is NetworkResult.Error -> {
                    authErrorText = "Login failed: ${result.message}"
                    onComplete(false)
                }
                is NetworkResult.Exception -> {
                    authErrorText = "Network error: ${result.throwable.localizedMessage ?: "Cannot reach server"}"
                    onComplete(false)
                }
            }
        }
    }
}

// Login OTP
internal fun AttendanceViewModel.performVerifyLoginOtp(
    email: String,
    otpCode: String,
    onComplete: (Boolean) -> Unit
) {
    isAuthLoading = true
    authErrorText = null
    viewModelScope.launch(Dispatchers.IO) {
        val result = authRepo.verifyLoginOtp(email, otpCode)
        withContext(Dispatchers.Main) {
            isAuthLoading = false
            when (result) {
                is NetworkResult.Success -> {
                    val user = result.data.user
                    syncLocalSessionPrefs(user.rollNumber, user.name, user.role)
                    if (isTeacherMode) {
                        loadCourses()
                    }
                    onComplete(true)
                }
                is NetworkResult.Error -> {
                    authErrorText = "Verification failed: ${result.message}"
                    onComplete(false)
                }
                is NetworkResult.Exception -> {
                    authErrorText = "Network error: ${result.throwable.localizedMessage ?: "Cannot reach server"}"
                    onComplete(false)
                }
            }
        }
    }
}

// Register
internal fun AttendanceViewModel.performRegister(
    req: RegisterRequest,
    onOtpRequired: (String) -> Unit,
    onComplete: (Boolean) -> Unit
) {
    isAuthLoading = true
    authErrorText = null
    viewModelScope.launch(Dispatchers.IO) {
        val result = authRepo.register(req)
        withContext(Dispatchers.Main) {
            isAuthLoading = false
            when (result) {
                is NetworkResult.Success -> {
                    onOtpRequired(result.data.email)
                    onComplete(true)
                }
                is NetworkResult.Error -> {
                    authErrorText = "Registration failed: ${result.message}"
                    onComplete(false)
                }
                is NetworkResult.Exception -> {
                    authErrorText = "Network error: ${result.throwable.localizedMessage ?: "Cannot reach server"}"
                    onComplete(false)
                }
            }
        }
    }
}

// Register OTP
internal fun AttendanceViewModel.performVerifyRegisterOtp(
    email: String,
    otpCode: String,
    onComplete: (Boolean) -> Unit
) {
    isAuthLoading = true
    authErrorText = null
    viewModelScope.launch(Dispatchers.IO) {
        val result = authRepo.verifyRegisterOtp(email, otpCode)
        withContext(Dispatchers.Main) {
            isAuthLoading = false
            when (result) {
                is NetworkResult.Success -> {
                    val user = result.data.user
                    if (user != null) {
                        syncLocalSessionPrefs(user.rollNumber, user.name, user.role)
                    }
                    if (isTeacherMode) {
                        loadCourses()
                    }
                    onComplete(true)
                }
                is NetworkResult.Error -> {
                    authErrorText = "Verification failed: ${result.message}"
                    onComplete(false)
                }
                is NetworkResult.Exception -> {
                    authErrorText = "Network error: ${result.throwable.localizedMessage ?: "Cannot reach server"}"
                    onComplete(false)
                }
            }
        }
    }
}

// Resend OTP
internal fun AttendanceViewModel.performResendOtp(
    email: String,
    purpose: String,
    onComplete: (Boolean) -> Unit
) {
    isAuthLoading = true
    authErrorText = null
    viewModelScope.launch(Dispatchers.IO) {
        val result = authRepo.resendOtp(email, purpose)
        withContext(Dispatchers.Main) {
            isAuthLoading = false
            when (result) {
                is NetworkResult.Success -> onComplete(true)
                is NetworkResult.Error -> {
                    authErrorText = "Resend failed: ${result.message}"
                    onComplete(false)
                }
                is NetworkResult.Exception -> {
                    authErrorText = "Network error: ${result.throwable.localizedMessage ?: "Cannot reach server"}"
                    onComplete(false)
                }
            }
        }
    }
}

// Term Reset — clears session, course, and heatmap caches across term/user switches
fun AttendanceViewModel.clearTermScopedState() {
    stopTeacherSession()
    resetStudentSession()
    backendSessionId = null
    finalizedRecords = emptyList()
    finalizedSession = null
    pastSessions = emptyList()
    teacherStudentsList = emptyList()
    teacherStudentHeatmap = null
    studentHeatmap = null
    isLoadingHeatmap = false
    heatmapError = null
    heatmapFetchJob?.cancel()
    heatmapFetchJob = null
    teacherStudentHeatmapJob?.cancel()
    teacherStudentHeatmapJob = null
    coursesLoadedKey = null
    pastSessionsLoadedKey = null
    studentHeatmapLoadedKey = null
    teacherStudentsLoadedKey = null
    teacherHeatmapLoadedKey = null
    availableCourses = emptyList()
    selectedCourse = null
    cloudStatusMessage = null
}

// Logout — revokes real JWTs non-cancellably because local session clears immediately
internal fun AttendanceViewModel.performLogout(notifyServer: Boolean) {
    if (notifyServer) {
        val token = SessionManager.default.activeToken
        val hasRealJwt = token != null && token.contains(".") && !token.contains("mock")
        if (hasRealJwt) {
            viewModelScope.launch {
                withContext(NonCancellable + Dispatchers.IO) {
                    try {
                        AttendanceApiClient.service.logout("Bearer $token")
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }
    SessionManager.default.endSession()
    clearTermScopedState()
    authErrorText = null
    currentRollNumber = defaultLocalId
    prefs.edit()
        .remove("auth_token")
        .remove("user_name")
        .remove("user_role")
        .remove("roll_number")
        .apply()
}

// Cache Keys
private const val CACHE_KEY_COURSES = "courses"
private const val CACHE_KEY_PAST_SESSIONS = "past_sessions"

private fun coursesCacheKey(user: User? = SessionManager.default.currentUser): String =
    DeviceCacheStore.termScopedKey(CACHE_KEY_COURSES, user)

private fun pastSessionsCacheKey(user: User? = SessionManager.default.currentUser): String =
    DeviceCacheStore.termScopedKey(CACHE_KEY_PAST_SESSIONS, user)

private fun teacherStudentsCacheKey(
    program: String,
    department: String,
    semester: Int,
    courseId: String?
): String = DeviceCacheStore.termScopedKey(
    "teacher_students_${program.trim().lowercase()}_${department.trim().lowercase()}_${semester}_${courseId.orEmpty().trim()}"
)

private fun teacherHeatmapCacheKey(
    studentId: String,
    program: String,
    department: String?,
    semester: Int?,
    days: Int
): String = DeviceCacheStore.termScopedKey(
    "teacher_heatmap_${studentId}_${program.trim().lowercase()}_${department.orEmpty().trim().lowercase()}_${semester ?: 0}_$days"
)

// Disk Hydration
internal fun AttendanceViewModel.hydrateAcademicCachesFromDisk() {
    val user = SessionManager.default.currentUser ?: return
    val uid = user.id
    if (!isTeacherMode) return
    viewModelScope.launch(Dispatchers.IO) {
        val cachedCourses = DeviceCacheStore.default.readList<CourseResponse>(coursesCacheKey(user), userId = uid)
        if (!cachedCourses.isNullOrEmpty()) {
            withContext(Dispatchers.Main) {
                if (availableCourses.isEmpty()) {
                    availableCourses = cachedCourses
                    if (selectedCourse == null) {
                        selectedCourse = cachedCourses.first()
                    }
                    isLoadingCourses = false
                }
            }
        }
    }
}

// Course Catalogue — throttles repeated fetches to 5s unless forced
internal fun AttendanceViewModel.fetchCourses(force: Boolean = false) {
    val coursesKey = coursesCacheKey()
    val nowMs = System.currentTimeMillis()
    if (!force) {
        if (coursesFetchJob?.isActive == true && lastCoursesFetchKey == coursesKey) return
        if (lastCoursesFetchKey == coursesKey &&
            availableCourses.isNotEmpty() &&
            nowMs - lastCoursesFetchAtMs < 5_000L
        ) {
            return
        }
    }
    coursesFetchJob?.cancel()
    lastCoursesFetchKey = coursesKey
    val alreadyLoaded = availableCourses.isNotEmpty() || coursesLoadedKey == coursesKey
    coursesFetchJob = viewModelScope.launch(Dispatchers.IO) {
        if (!alreadyLoaded) {
            val cached = DeviceCacheStore.default.readList<CourseResponse>(coursesKey)
            if (cached != null) {
                withContext(Dispatchers.Main) {
                    coursesLoadedKey = coursesKey
                    if (availableCourses != cached) {
                        availableCourses = cached
                    }
                    if (selectedCourse == null && cached.isNotEmpty()) {
                        selectedCourse = cached.first()
                    }
                    isLoadingCourses = false
                }
            } else {
                withContext(Dispatchers.Main) { isLoadingCourses = true }
            }
        }
        try {
            val res = api.listCourses()
            if (res.isSuccessful && res.body() != null) {
                val fetched = res.body()!!
                lastCoursesFetchAtMs = System.currentTimeMillis()
                DeviceCacheStore.default.write(coursesKey, fetched)
                withContext(Dispatchers.Main) {
                    coursesLoadedKey = coursesKey
                    isLoadingCourses = false
                    if (availableCourses != fetched) {
                        availableCourses = fetched
                    }
                    if (selectedCourse == null && fetched.isNotEmpty()) {
                        selectedCourse = fetched.first()
                    }
                }
            } else {
                withContext(Dispatchers.Main) {
                    isLoadingCourses = false
                    if (res.code() == 401) {
                        handleAuthExpired()
                    }
                }
            }
        } catch (_: Exception) {
            withContext(Dispatchers.Main) { isLoadingCourses = false }
        }
    }
}

// Create Course
internal fun AttendanceViewModel.submitCreateCourse(
    courseCode: String,
    courseName: String,
    onComplete: (Boolean) -> Unit
) {
    if (!SessionManager.default.isLoggedIn) return
    viewModelScope.launch(Dispatchers.IO) {
        try {
            val res = api.createCourse(
                CourseCreateRequest(courseCode.trim().uppercase(), courseName.trim())
            )
            withContext(Dispatchers.Main) {
                if (res.code() == 401) {
                    handleAuthExpired()
                    onComplete(false)
                } else if (res.isSuccessful && res.body() != null) {
                    val created = res.body()!!
                    availableCourses = availableCourses + created
                    selectedCourse = created
                    DeviceCacheStore.default.writeAsync(coursesCacheKey(), availableCourses)
                    onComplete(true)
                } else {
                    onComplete(false)
                }
            }
        } catch (_: Exception) {
            withContext(Dispatchers.Main) { onComplete(false) }
        }
    }
}

// Flagged Check
private fun AttendanceSessionResponse.mayHaveFlaggedFaces(): Boolean {
    if (sessionToken.startsWith("MAN-", ignoreCase = true) ||
        classType.equals("MANUAL", ignoreCase = true)
    ) {
        return false
    }
    val recs = records ?: return true
    return recs.any {
        it.status == "IDENTITY_MISMATCH_REVIEW" ||
            it.status == "DUPLICATE_FACE_PROXY" ||
            it.status == "UNVERIFIED" ||
            it.status == "ISOLATED_FLAGGED" ||
            it.status == "FLAGGED_WITNESSED" ||
            it.status == "NEEDS_REVIEW" ||
            it.verificationMethod == "FACE_1TO1_MISMATCH" ||
            it.verificationMethod == "FACE_BIOMETRIC_MATCH"
    }
}

// Session Details — merges list metadata into detail response when fields are omitted
internal fun AttendanceViewModel.fetchSessionDetails(session: AttendanceSessionResponse) {
    detailFetchJob?.cancel()
    detailFetchJob = null
    flaggedFacesJob?.cancel()
    flaggedFacesJob = null
    flaggedFacesInFlightId = null
    flaggedFacesLoadedId = null
    selectedSessionForDetails = session
    flaggedPairs = emptyList()
    flaggedMismatches = emptyList()
    if (session.records != null) {
        if (SessionManager.default.isLoggedIn && session.mayHaveFlaggedFaces()) {
            fetchFlaggedFacesForSession(session.id)
        }
        isLoadingSessionDetails = false
        return
    }
    if (!SessionManager.default.isLoggedIn) {
        isLoadingSessionDetails = false
        return
    }
    val detailCacheKey = "session_detail_${session.id}"
    isLoadingSessionDetails = true
    detailFetchJob = viewModelScope.launch(Dispatchers.IO) {
        val cached = DeviceCacheStore.default.readObject<AttendanceSessionResponse>(detailCacheKey)
        if (cached != null && cached.records != null) {
            withContext(Dispatchers.Main) {
                if (selectedSessionForDetails?.id == session.id) {
                    selectedSessionForDetails = cached
                }
                isLoadingSessionDetails = false
            }
            if (cached.mayHaveFlaggedFaces()) {
                withContext(Dispatchers.Main) {
                    fetchFlaggedFacesForSession(session.id)
                }
            }
        }
        try {
            val res = api.getSessionDetails(session.id)
            if (res.isSuccessful && res.body() != null) {
                val detailed = res.body()!!.let { body ->
                    body.copy(
                        courseCode = body.courseCode ?: session.courseCode,
                        courseName = body.courseName ?: session.courseName,
                        classType = body.classType ?: session.classType,
                        courseProgram = body.courseProgram ?: session.courseProgram,
                        branch = body.branch ?: session.branch,
                        semester = body.semester ?: session.semester,
                        batchType = body.batchType ?: session.batchType,
                        unit = body.unit ?: session.unit,
                        topicCovered = body.topicCovered ?: session.topicCovered,
                        subjectName = body.subjectName ?: session.subjectName,
                        eligibilityProgram = body.eligibilityProgram ?: session.eligibilityProgram,
                        eligibilityDepartment = body.eligibilityDepartment ?: session.eligibilityDepartment,
                        eligibilitySemester = body.eligibilitySemester ?: session.eligibilitySemester
                    )
                }
                if (detailed.status.equals("COMPLETED", ignoreCase = true)) {
                    DeviceCacheStore.default.write(detailCacheKey, detailed)
                }
                withContext(Dispatchers.Main) {
                    isLoadingSessionDetails = false
                    if (selectedSessionForDetails?.id == session.id) {
                        selectedSessionForDetails = detailed
                        if (detailed.mayHaveFlaggedFaces()) {
                            fetchFlaggedFacesForSession(detailed.id)
                        }
                    }
                    pastSessions = pastSessions.map { if (it.id == detailed.id) detailed else it }
                }
            } else {
                withContext(Dispatchers.Main) {
                    isLoadingSessionDetails = false
                }
            }
        } catch (_: Exception) {
            withContext(Dispatchers.Main) {
                isLoadingSessionDetails = false
            }
        }
    }
}

// Session History — treats cached empty list as truth so skeletons do not flash
internal fun AttendanceViewModel.fetchSessionHistory() {
    if (!SessionManager.default.isLoggedIn) return
    val sessionsKey = pastSessionsCacheKey()
    val alreadyLoaded = pastSessions.isNotEmpty() || pastSessionsLoadedKey == sessionsKey
    viewModelScope.launch(Dispatchers.IO) {
        if (!alreadyLoaded) {
            val cached = DeviceCacheStore.default.readList<AttendanceSessionResponse>(sessionsKey)
            if (cached != null) {
                withContext(Dispatchers.Main) {
                    pastSessionsLoadedKey = sessionsKey
                    if (pastSessions != cached) {
                        pastSessions = cached
                    }
                    isLoadingHistory = false
                }
            } else {
                withContext(Dispatchers.Main) { isLoadingHistory = true }
            }
        }
        try {
            val res = api.getSessionHistory()
            if (res.isSuccessful && res.body() != null) {
                val remote = res.body()!!
                DeviceCacheStore.default.write(sessionsKey, remote)
                withContext(Dispatchers.Main) {
                    pastSessionsLoadedKey = sessionsKey
                    isLoadingHistory = false
                    if (pastSessions != remote) {
                        pastSessions = remote
                    }
                }
            } else {
                withContext(Dispatchers.Main) {
                    isLoadingHistory = false
                }
            }
        } catch (_: Exception) {
            withContext(Dispatchers.Main) {
                isLoadingHistory = false
            }
        }
    }
}

// Student Heatmap
internal fun AttendanceViewModel.fetchStudentHeatmap(days: Int) {
    if (!SessionManager.default.isLoggedIn) return
    heatmapFetchJob?.cancel()
    val cacheKey = DeviceCacheStore.termScopedKey("student_heatmap_$days")
    val alreadyLoaded = studentHeatmap != null && studentHeatmapLoadedKey == cacheKey
    heatmapError = null
    val tz = TimeZone.getDefault()
    val offsetMinutes = tz.getOffset(System.currentTimeMillis()) / 60_000
    heatmapFetchJob = viewModelScope.launch(Dispatchers.IO) {
        if (!alreadyLoaded) {
            val cached = DeviceCacheStore.default.readObject<StudentHeatmapResponse>(cacheKey)
            if (cached != null) {
                withContext(Dispatchers.Main) {
                    studentHeatmapLoadedKey = cacheKey
                    if (studentHeatmap != cached) {
                        studentHeatmap = cached
                    }
                    isLoadingHeatmap = false
                }
            } else if (studentHeatmap == null) {
                withContext(Dispatchers.Main) { isLoadingHeatmap = true }
            }
        }
        try {
            val res = api.getStudentHeatmap(days = days, tz = tz.id, tzOffsetMinutes = offsetMinutes)
            if (res.isSuccessful && res.body() != null) {
                val fetched = res.body()!!
                DeviceCacheStore.default.write(cacheKey, fetched)
                withContext(Dispatchers.Main) {
                    studentHeatmapLoadedKey = cacheKey
                    isLoadingHeatmap = false
                    if (studentHeatmap != fetched) {
                        studentHeatmap = fetched
                    }
                    heatmapError = null
                }
            } else {
                withContext(Dispatchers.Main) {
                    isLoadingHeatmap = false
                    if (res.code() == 401) {
                        handleAuthExpired()
                    } else {
                        heatmapError = "Could not load attendance history (${res.code()})"
                    }
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            withContext(Dispatchers.Main) {
                isLoadingHeatmap = false
                if (studentHeatmap == null) {
                    heatmapError = "Could not connect to server"
                }
            }
        }
    }
}

// Class Roster
internal fun AttendanceViewModel.fetchTeacherClassStudents(
    program: String,
    department: String,
    semester: String,
    courseId: String? = null,
    force: Boolean = false
) {
    val semNum = semester.filter { it.isDigit() }.toIntOrNull()
    if (!SessionManager.default.isLoggedIn || program.isBlank() || semNum == null) {
        isLoadingTeacherStudents = false
        teacherStudentsError = "Select course and semester."
        return
    }
    val cacheKey = teacherStudentsCacheKey(program, department, semNum, courseId)
    if (!force && teacherStudentsJob?.isActive == true && teacherStudentsInFlightKey == cacheKey) {
        return
    }
    teacherStudentsJob?.cancel()
    teacherStudentsInFlightKey = cacheKey
    val alreadyLoaded = teacherStudentsLoadedKey == cacheKey && teacherStudentsList.isNotEmpty()
    teacherStudentsError = null
    val queryProgram = program.replace("-", ".")
    teacherStudentsJob = viewModelScope.launch(Dispatchers.IO) {
        if (!alreadyLoaded) {
            val cached = DeviceCacheStore.default.readList<TeacherStudentSummaryItem>(cacheKey)
            if (cached != null) {
                withContext(Dispatchers.Main) {
                    teacherStudentsLoadedKey = cacheKey
                    if (teacherStudentsList != cached) {
                        teacherStudentsList = cached
                    }
                    isLoadingTeacherStudents = false
                }
            } else if (teacherStudentsList.isEmpty()) {
                withContext(Dispatchers.Main) { isLoadingTeacherStudents = true }
            }
        }
        try {
            val res = api.getTeacherClassStudents(
                program = queryProgram,
                semester = semNum,
                department = department.takeIf { it.isNotBlank() },
                courseId = courseId?.takeIf { it.isNotBlank() }
            )
            if (res.isSuccessful) {
                val remote = res.body().orEmpty()
                DeviceCacheStore.default.write(cacheKey, remote)
                withContext(Dispatchers.Main) {
                    teacherStudentsLoadedKey = cacheKey
                    isLoadingTeacherStudents = false
                    if (teacherStudentsList != remote) {
                        teacherStudentsList = remote
                    }
                    teacherStudentsError = null
                }
            } else {
                withContext(Dispatchers.Main) {
                    isLoadingTeacherStudents = false
                    if (res.code() == 401) {
                        handleAuthExpired()
                    } else {
                        teacherStudentsError = "Could not load students (${res.code()})"
                    }
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            withContext(Dispatchers.Main) {
                isLoadingTeacherStudents = false
                if (teacherStudentsList.isEmpty()) {
                    teacherStudentsError = "Could not connect to server"
                }
            }
        } finally {
            if (teacherStudentsInFlightKey == cacheKey) {
                teacherStudentsInFlightKey = null
            }
        }
    }
}

// Student Audit
internal fun AttendanceViewModel.fetchTeacherScopedStudentHeatmap(
    student: TeacherStudentSummaryItem,
    days: Int = 180
) {
    if (!SessionManager.default.isLoggedIn) return
    teacherStudentHeatmapJob?.cancel()
    teacherStudentHeatmapError = null
    val tz = TimeZone.getDefault()
    val offsetMinutes = tz.getOffset(System.currentTimeMillis()) / 60_000
    val semNum = teacherStudentsSemester.filter { it.isDigit() }.toIntOrNull() ?: student.semester
    val queryProg = teacherStudentsProgram.takeIf { it.isNotBlank() }?.replace("-", ".") ?: student.program
    val queryDept = teacherStudentsDepartment.takeIf { it.isNotBlank() } ?: student.department
    val cacheKey = teacherHeatmapCacheKey(student.studentId, queryProg.orEmpty(), queryDept, semNum, days)
    val alreadyLoaded = teacherStudentHeatmap != null && teacherHeatmapLoadedKey == cacheKey
    teacherStudentHeatmapJob = viewModelScope.launch(Dispatchers.IO) {
        if (!alreadyLoaded) {
            val cached = DeviceCacheStore.default.readObject<StudentHeatmapResponse>(cacheKey)
            if (cached != null) {
                withContext(Dispatchers.Main) {
                    teacherHeatmapLoadedKey = cacheKey
                    if (teacherStudentHeatmap != cached) {
                        teacherStudentHeatmap = cached
                    }
                    isLoadingTeacherStudentHeatmap = false
                }
            } else if (teacherStudentHeatmap == null) {
                withContext(Dispatchers.Main) { isLoadingTeacherStudentHeatmap = true }
            }
        }
        try {
            val res = api.getTeacherStudentHeatmap(
                studentId = student.studentId,
                program = queryProg,
                department = queryDept,
                semester = semNum,
                days = days,
                tz = tz.id,
                tzOffsetMinutes = offsetMinutes
            )
            if (res.isSuccessful && res.body() != null) {
                val fetched = res.body()!!
                DeviceCacheStore.default.write(cacheKey, fetched)
                withContext(Dispatchers.Main) {
                    teacherHeatmapLoadedKey = cacheKey
                    isLoadingTeacherStudentHeatmap = false
                    if (teacherStudentHeatmap != fetched) {
                        teacherStudentHeatmap = fetched
                    }
                    teacherStudentHeatmapError = null
                }
            } else {
                withContext(Dispatchers.Main) {
                    isLoadingTeacherStudentHeatmap = false
                    if (res.code() == 401) {
                        handleAuthExpired()
                    } else {
                        teacherStudentHeatmapError = "Could not load student heatmap (${res.code()})"
                    }
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            withContext(Dispatchers.Main) {
                isLoadingTeacherStudentHeatmap = false
                if (teacherStudentHeatmap == null) {
                    teacherStudentHeatmapError = "Could not connect to server"
                }
            }
        }
    }
}
