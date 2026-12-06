package com.college.feature.attendance.viewmodel

import androidx.lifecycle.viewModelScope
import com.college.core.model.Role
import com.college.core.model.User
import com.college.core.network.NetworkResult
import com.college.core.network.SessionManager
import com.college.core.network.model.RegisterRequest
import com.college.feature.attendance.network.AttendanceApiClient
import com.college.feature.attendance.network.AttendanceSessionResponse
import com.college.feature.attendance.network.CourseCreateRequest
import com.college.feature.attendance.network.TeacherStudentSummaryItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.TimeZone

// Auth, session hydration, course catalogue, session history, and heatmap fetching extensions
// extracted from AttendanceViewModel to separate CRUD/account concerns from live BLE timing logic.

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

internal fun AttendanceViewModel.syncLocalSessionPrefs(roll: String?, name: String, role: String) {
    roll?.let { currentRollNumber = it }
    prefs.edit()
        .putString("user_name", name)
        .putString("user_role", role)
        .putString("roll_number", currentRollNumber)
        .apply()
}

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
                        // Server unreachable or token already revoked — local logout proceeds either way
                    }
                }
            }
        }
    }
    SessionManager.default.endSession()
    stopTeacherSession()
    backendSessionId = null
    finalizedRecords = emptyList()
    finalizedSession = null
    studentHeatmap = null
    isLoadingHeatmap = false
    heatmapError = null
    heatmapFetchJob?.cancel()
    heatmapFetchJob = null
    authErrorText = null
    availableCourses = emptyList()
    selectedCourse = null
    currentRollNumber = defaultLocalId
    prefs.edit()
        .remove("auth_token")
        .remove("user_name")
        .remove("user_role")
        .remove("roll_number")
        .apply()
}

internal fun AttendanceViewModel.fetchCourses() {
    isLoadingCourses = true
    viewModelScope.launch(Dispatchers.IO) {
        try {
            val res = api.listCourses()
            withContext(Dispatchers.Main) {
                isLoadingCourses = false
                if (res.code() == 401) {
                    handleAuthExpired()
                } else if (res.isSuccessful && res.body() != null) {
                    val fetched = res.body()!!
                    availableCourses = fetched
                    if (selectedCourse == null && fetched.isNotEmpty()) {
                        selectedCourse = fetched.first()
                    }
                }
            }
        } catch (_: Exception) {
            withContext(Dispatchers.Main) { isLoadingCourses = false }
        }
    }
}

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

internal fun AttendanceViewModel.fetchSessionDetails(session: AttendanceSessionResponse) {
    detailFetchJob?.cancel()
    detailFetchJob = null
    selectedSessionForDetails = session
    if (session.records != null || !SessionManager.default.isLoggedIn) {
        isLoadingSessionDetails = false
        return
    }
    isLoadingSessionDetails = true
    detailFetchJob = viewModelScope.launch(Dispatchers.IO) {
        try {
            val res = api.getSessionDetails(session.id)
            withContext(Dispatchers.Main) {
                isLoadingSessionDetails = false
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
                    if (selectedSessionForDetails?.id == session.id) {
                        selectedSessionForDetails = detailed
                    }
                    pastSessions = pastSessions.map { if (it.id == detailed.id) detailed else it }
                }
            }
        } catch (_: Exception) {
            withContext(Dispatchers.Main) {
                isLoadingSessionDetails = false
            }
        }
    }
}

internal fun AttendanceViewModel.fetchSessionHistory() {
    if (!SessionManager.default.isLoggedIn) return
    isLoadingHistory = true
    viewModelScope.launch(Dispatchers.IO) {
        try {
            val res = api.getSessionHistory()
            withContext(Dispatchers.Main) {
                isLoadingHistory = false
                if (res.isSuccessful && !res.body().isNullOrEmpty()) {
                    pastSessions = res.body()!!
                }
            }
        } catch (_: Exception) {
            withContext(Dispatchers.Main) {
                isLoadingHistory = false
            }
        }
    }
}

internal fun AttendanceViewModel.fetchStudentHeatmap(days: Int) {
    if (!SessionManager.default.isLoggedIn) return
    heatmapFetchJob?.cancel()
    isLoadingHeatmap = true
    heatmapError = null
    val tz = TimeZone.getDefault()
    val offsetMinutes = tz.getOffset(System.currentTimeMillis()) / 60_000
    heatmapFetchJob = viewModelScope.launch(Dispatchers.IO) {
        try {
            val res = api.getStudentHeatmap(days = days, tz = tz.id, tzOffsetMinutes = offsetMinutes)
            withContext(Dispatchers.Main) {
                isLoadingHeatmap = false
                when {
                    res.code() == 401 -> handleAuthExpired()
                    res.isSuccessful && res.body() != null -> {
                        studentHeatmap = res.body()
                        heatmapError = null
                    }
                    else -> heatmapError = "Could not load attendance history (${res.code()})"
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            withContext(Dispatchers.Main) {
                isLoadingHeatmap = false
                heatmapError = "Could not connect to server"
            }
        }
    }
}

internal fun AttendanceViewModel.fetchTeacherClassStudents(
    program: String,
    department: String,
    semester: String,
    courseId: String? = null
) {
    val semNum = semester.filter { it.isDigit() }.toIntOrNull()
    if (!SessionManager.default.isLoggedIn || program.isBlank() || semNum == null) {
        isLoadingTeacherStudents = false
        teacherStudentsError = "Select course and semester."
        return
    }
    teacherStudentsJob?.cancel()
    isLoadingTeacherStudents = true
    teacherStudentsError = null
    val queryProgram = program.replace("-", ".")
    teacherStudentsJob = viewModelScope.launch(Dispatchers.IO) {
        try {
            val res = api.getTeacherClassStudents(
                program = queryProgram,
                semester = semNum,
                department = department.takeIf { it.isNotBlank() },
                courseId = courseId?.takeIf { it.isNotBlank() }
            )
            withContext(Dispatchers.Main) {
                isLoadingTeacherStudents = false
                when {
                    res.code() == 401 -> handleAuthExpired()
                    res.isSuccessful -> {
                        teacherStudentsList = res.body().orEmpty()
                        teacherStudentsError = null
                    }
                    else -> teacherStudentsError = "Could not load students (${res.code()})"
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            withContext(Dispatchers.Main) {
                isLoadingTeacherStudents = false
                teacherStudentsError = "Could not connect to server"
            }
        }
    }
}

internal fun AttendanceViewModel.fetchTeacherScopedStudentHeatmap(
    student: TeacherStudentSummaryItem,
    days: Int = 180
) {
    if (!SessionManager.default.isLoggedIn) return
    teacherStudentHeatmapJob?.cancel()
    isLoadingTeacherStudentHeatmap = true
    teacherStudentHeatmapError = null
    val tz = TimeZone.getDefault()
    val offsetMinutes = tz.getOffset(System.currentTimeMillis()) / 60_000
    val semNum = teacherStudentsSemester.filter { it.isDigit() }.toIntOrNull() ?: student.semester
    val queryProg = teacherStudentsProgram.takeIf { it.isNotBlank() }?.replace("-", ".") ?: student.program
    val queryDept = teacherStudentsDepartment.takeIf { it.isNotBlank() } ?: student.department
    teacherStudentHeatmapJob = viewModelScope.launch(Dispatchers.IO) {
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
            withContext(Dispatchers.Main) {
                isLoadingTeacherStudentHeatmap = false
                when {
                    res.code() == 401 -> handleAuthExpired()
                    res.isSuccessful && res.body() != null -> {
                        teacherStudentHeatmap = res.body()
                        teacherStudentHeatmapError = null
                    }
                    else -> teacherStudentHeatmapError = "Could not load student heatmap (${res.code()})"
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            withContext(Dispatchers.Main) {
                isLoadingTeacherStudentHeatmap = false
                teacherStudentHeatmapError = "Could not connect to server"
            }
        }
    }
}
