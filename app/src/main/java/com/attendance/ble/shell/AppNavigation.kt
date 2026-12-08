package com.attendance.ble.shell

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import com.college.core.model.SessionState
import com.college.core.network.SessionManager
import com.college.core.network.repository.CollegeRepository
import com.college.feature.attendance.AttendanceDashboardCard
import com.college.feature.attendance.AttendanceScreen
import com.college.feature.attendance.AttendanceScreenCallbacks
import com.college.feature.attendance.StudentAttendanceHeatmapScreen
import com.college.feature.attendance.viewmodel.AttendanceViewModel
import com.college.feature.attendance.viewmodel.TeacherViewMode
import com.college.feature.attendance.viewmodel.clearTermScopedState
import com.college.feature.leave.HodLeavePortalScreen
import com.college.feature.leave.LeaveApplicationScreen
import com.college.feature.leave.viewmodel.LeaveViewModel
import com.college.feature.library.LibraryDashboardCard
import com.college.feature.library.LibraryScreen
import com.college.feature.library.viewmodel.LibraryCatalogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Shell navigation routing between dashboard and feature screens
@Composable
fun AppNavigation(
    viewModel: AttendanceViewModel,
    callbacks: AttendanceScreenCallbacks,
    onShareFile: (content: String, fileName: String, mimeType: String, subject: String, chooserTitle: String) -> Unit = { _, _, _, _, _ -> }
) {
    val leaveViewModel: LeaveViewModel = composeViewModel()
    var destination by rememberSaveable {
        mutableStateOf(if (SessionManager.default.isLoggedIn) Destination.HOME else Destination.AUTH)
    }
    val sessionState by SessionManager.default.state.collectAsState()
    val user = (sessionState as? SessionState.Authenticated)?.user
    var lastObservedTermId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(user?.id) {
        if (user == null) {
            leaveViewModel.clearState()
            LibraryCatalogStore.clearCache()
            lastObservedTermId = null
        } else {
            withContext(Dispatchers.IO) {
                CollegeRepository.default.refreshMyCollegeAndSyncSession()
            }
        }
    }

    LaunchedEffect(user?.activeTermId) {
        val currentTermId = user?.activeTermId
        if (user != null && currentTermId != null) {
            if (lastObservedTermId != null && lastObservedTermId != currentTermId) {
                viewModel.clearTermScopedState()
                leaveViewModel.clearState()
            }
            lastObservedTermId = currentTermId
        }
    }

    // Route unauthenticated users away from feature screens, allowing home and auth navigation
    val effectiveDestination = when {
        user != null -> if (destination == Destination.AUTH) Destination.HOME else destination
        destination == Destination.ATTENDANCE || destination == Destination.MY_ATTENDANCE ||
        destination == Destination.LIBRARY || destination == Destination.LEAVE ||
        destination == Destination.LEAVE_APPROVALS || destination == Destination.PAST_SEMESTERS -> Destination.AUTH
        else -> destination
    }

    LaunchedEffect(user?.id, effectiveDestination) {
        if (user != null && effectiveDestination == Destination.HOME) {
            withContext(Dispatchers.IO) {
                CollegeRepository.default.refreshMyCollegeAndSyncSession()
            }
        }
    }

    // Non-overlapping iOS-style span transition: outgoing screen clears completely first (90ms)
    // so Home cards never ghost over incoming feature content over the shared backdrop.
    AnimatedContent(
        targetState = effectiveDestination,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val appleOutEase = CubicBezierEasing(0.4f, 0.0f, 1.0f, 1.0f)
            val appleInEase = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
            val toHome = targetState == Destination.HOME

            val enter = if (!toHome) {
                fadeIn(tween(durationMillis = 190, delayMillis = 90, easing = appleInEase)) +
                    scaleIn(
                        initialScale = 0.91f,
                        animationSpec = tween(durationMillis = 250, delayMillis = 90, easing = appleInEase)
                    )
            } else {
                fadeIn(tween(durationMillis = 190, delayMillis = 85, easing = appleInEase)) +
                    scaleIn(
                        initialScale = 1.035f,
                        animationSpec = tween(durationMillis = 240, delayMillis = 85, easing = appleInEase)
                    )
            }

            val exit = if (!toHome) {
                fadeOut(tween(durationMillis = 85, easing = appleOutEase)) +
                    scaleOut(
                        targetScale = 0.94f,
                        animationSpec = tween(durationMillis = 85, easing = appleOutEase)
                    )
            } else {
                fadeOut(tween(durationMillis = 80, easing = appleOutEase)) +
                    scaleOut(
                        targetScale = 0.92f,
                        animationSpec = tween(durationMillis = 80, easing = appleOutEase)
                    )
            }

            (enter togetherWith exit).using(SizeTransform(clip = false))
        },
        label = "app_navigation_transition"
    ) { dest ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (dest) {
                Destination.HOME -> {
                    HomeScreen(
                        user = user,
                        onNavigate = { route ->
                            destination = when {
                                route == "auth" -> Destination.AUTH
                                route.startsWith(AttendanceDashboardCard.NAV_ROUTE) -> {
                                    when {
                                        route.contains("older") -> {
                                            viewModel.teacherViewMode = TeacherViewMode.OLDER_SESSIONS
                                            viewModel.selectedSessionForDetails = null
                                            viewModel.loadSessionHistory()
                                        }
                                        route == AttendanceDashboardCard.TEACHER_STUDENTS_ROUTE -> {
                                            viewModel.teacherViewMode = TeacherViewMode.STUDENTS
                                            viewModel.selectedSessionForDetails = null
                                            viewModel.resetTeacherStudentsBrowse()
                                            viewModel.loadCourses()
                                        }
                                        route.contains("leave") -> {
                                            viewModel.teacherViewMode = TeacherViewMode.LEAVE_REQUESTS
                                            viewModel.selectedSessionForDetails = null
                                            // Leave data lives in :feature:leave now (PR #10).
                                            leaveViewModel.loadDepartmentLeaveApplications()
                                        }
                                        else -> {
                                            viewModel.teacherViewMode = TeacherViewMode.TAKE_ATTENDANCE
                                            viewModel.selectedSessionForDetails = null
                                        }
                                    }
                                    Destination.ATTENDANCE
                                }
                                route == LibraryDashboardCard.NAV_ROUTE -> Destination.LIBRARY
                                route == AttendanceDashboardCard.MY_ATTENDANCE_ROUTE -> Destination.MY_ATTENDANCE
                                route == "leave_application" -> Destination.LEAVE
                                route == "leave_approvals" -> Destination.LEAVE_APPROVALS
                                route == "past_semesters" -> Destination.PAST_SEMESTERS
                                else -> Destination.HOME
                            }
                        },
                        onRequestSignOut = { viewModel.logout() },
                    )
                }

                Destination.AUTH -> {
                    BackHandler(enabled = effectiveDestination == Destination.AUTH) {
                        destination = Destination.HOME
                    }
                    AuthScreen(
                        onBack = { destination = Destination.HOME },
                        onAuthSuccess = { destination = Destination.HOME }
                    )
                }

                Destination.ATTENDANCE -> if (user != null) {
                    // Handles back press navigation for attendance sessions and historical records
                    val handleBack = remember(user, viewModel) {
                        {
                            if (viewModel.selectedSessionForDetails != null) {
                                viewModel.selectedSessionForDetails = null
                            } else if (viewModel.isSessionActive) {
                                viewModel.resetSession()
                            } else if (viewModel.finalizedRecords.isNotEmpty()) {
                                // Teacher post-session attendance list: back to home.
                                destination = Destination.HOME
                            } else if (viewModel.teacherViewMode == TeacherViewMode.STUDENTS) {
                                if (viewModel.selectedTeacherStudentForHeatmap != null) {
                                    viewModel.clearTeacherStudentHeatmap()
                                } else if (viewModel.showTeacherStudentsRoster) {
                                    viewModel.showTeacherStudentsRoster = false
                                } else {
                                    destination = Destination.HOME
                                }
                            } else if (viewModel.teacherViewMode == TeacherViewMode.LEAVE_REQUESTS) {
                                // Sub-view inside take-attendance; back returns to the form.
                                viewModel.teacherViewMode = TeacherViewMode.TAKE_ATTENDANCE
                            } else if (
                                user.hasRole(com.college.core.model.Role.STUDENT) &&
                                viewModel.studentPhase != com.college.feature.attendance.viewmodel.StudentPhase.STANDBY
                            ) {
                                // Student check-in/status flow: back to home.
                                destination = Destination.HOME
                            } else {
                                // OLDER_SESSIONS list and take-attendance root return home.
                                destination = Destination.HOME
                            }
                        }
                    }

                    BackHandler(enabled = effectiveDestination == Destination.ATTENDANCE) {
                        handleBack()
                    }

                    AttendanceScreen(
                        user = user,
                        viewModel = viewModel,
                        callbacks = callbacks,
                        onBack = handleBack,
                        leaveViewModel = leaveViewModel,
                        onOpenPastSemesters = { destination = Destination.PAST_SEMESTERS }
                    )
                } else {
                    destination = Destination.HOME
                }

                Destination.LIBRARY -> if (user != null) {
                    BackHandler(enabled = effectiveDestination == Destination.LIBRARY) {
                        destination = Destination.HOME
                    }
                    LibraryScreen(
                        onBack = { destination = Destination.HOME }
                    )
                } else {
                    destination = Destination.HOME
                }

                Destination.LEAVE -> if (user != null) {
                    BackHandler(enabled = effectiveDestination == Destination.LEAVE) {
                        destination = Destination.HOME
                    }
                    LeaveApplicationScreen(
                        applications = leaveViewModel.myLeaveApplications,
                        isLoading = leaveViewModel.isLoading,
                        isSubmitting = leaveViewModel.isSubmitting,
                        isCancelling = leaveViewModel.isCancelling,
                        message = leaveViewModel.message,
                        onLoad = { leaveViewModel.loadMyLeaveApplications() },
                        onSubmit = { f, t, r -> leaveViewModel.submitLeaveApplication(f, t, r) },
                        onCancel = { leaveViewModel.cancelLeaveApplication(it) },
                        onBack = { destination = Destination.HOME }
                    )
                } else {
                    destination = Destination.HOME
                }

                Destination.MY_ATTENDANCE -> if (user != null) {
                    BackHandler(enabled = effectiveDestination == Destination.MY_ATTENDANCE) {
                        destination = Destination.HOME
                    }
                    StudentAttendanceHeatmapScreen(
                        viewModel = viewModel,
                        onBack = { destination = Destination.HOME }
                    )
                } else {
                    destination = Destination.HOME
                }

                Destination.LEAVE_APPROVALS -> if (user != null) {
                    BackHandler(enabled = effectiveDestination == Destination.LEAVE_APPROVALS) {
                        destination = Destination.HOME
                    }
                    HodLeavePortalScreen(
                        applications = leaveViewModel.departmentLeaveApplications,
                        isLoading = leaveViewModel.isLoadingDept,
                        isReviewing = leaveViewModel.isReviewing,
                        message = leaveViewModel.deptMessage,
                        onLoad = { leaveViewModel.loadDepartmentLeaveApplications() },
                        onReview = { id, decision, comment ->
                            leaveViewModel.reviewLeaveApplication(id, decision, comment)
                        },
                        onBack = { destination = Destination.HOME }
                    )
                } else {
                    destination = Destination.HOME
                }

                Destination.PAST_SEMESTERS -> if (user != null) {
                    BackHandler(enabled = effectiveDestination == Destination.PAST_SEMESTERS) {
                        destination = Destination.HOME
                    }
                    PastSemestersScreen(
                        user = user,
                        onBack = { destination = Destination.HOME },
                        onShareExport = onShareFile
                    )
                } else {
                    destination = Destination.HOME
                }
            }
        }
    }
}

private enum class Destination { HOME, AUTH, ATTENDANCE, MY_ATTENDANCE, LIBRARY, LEAVE, LEAVE_APPROVALS, PAST_SEMESTERS }
