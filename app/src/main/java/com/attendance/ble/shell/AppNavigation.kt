package com.attendance.ble.shell

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.college.core.ui.components.PauseBackgroundWhileMounted
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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
    getAttendanceViewModel: () -> AttendanceViewModel,
    isAttendanceViewModelInitialized: () -> Boolean,
    callbacks: AttendanceScreenCallbacks
) {
    val sessionState by SessionManager.default.state.collectAsState()
    if (sessionState is SessionState.Loading) {
        Box(modifier = Modifier.fillMaxSize())
        return
    }

    var destination by rememberSaveable {
        mutableStateOf(if (SessionManager.default.isLoggedIn) Destination.HOME else Destination.AUTH)
    }
    val user = (sessionState as? SessionState.Authenticated)?.user
    var lastObservedTermKey by rememberSaveable { mutableStateOf<String?>(null) }
    var lastSyncedCollegeUserId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(user?.collegeId, user?.activeTermId) {
        val currentUser = user ?: return@LaunchedEffect
        val currentKey = "${currentUser.collegeId}:${currentUser.activeTermId ?: "paused"}"
        if (currentUser.activeTermId != null &&
            lastObservedTermKey != null &&
            lastObservedTermKey != currentKey
        ) {
            // Only clear ended-term data from memory once a fresh semester starts
            if (isAttendanceViewModelInitialized()) {
                getAttendanceViewModel().clearTermScopedState()
            }
        }
        lastObservedTermKey = currentKey
    }

    // Route unauthenticated users away from feature screens, allowing home and auth navigation
    val effectiveDestination = when {
        user != null -> if (destination == Destination.AUTH) Destination.HOME else destination
        destination == Destination.ATTENDANCE ||
        destination == Destination.OLDER_SESSIONS ||
        destination == Destination.TEACHER_STUDENTS ||
        destination == Destination.MY_ATTENDANCE ||
        destination == Destination.LIBRARY ||
        destination == Destination.LEAVE ||
        destination == Destination.LEAVE_APPROVALS -> Destination.AUTH
        else -> destination
    }

    LaunchedEffect(user?.id, effectiveDestination) {
        if (user == null) {
            LibraryCatalogStore.clearCache()
            lastObservedTermKey = null
            lastSyncedCollegeUserId = null
        } else if (lastSyncedCollegeUserId != user.id || effectiveDestination == Destination.HOME) {
            val isNewUser = lastSyncedCollegeUserId != user.id
            lastSyncedCollegeUserId = user.id
            withContext(Dispatchers.IO) {
                CollegeRepository.default.refreshMyCollegeAndSyncSession(force = isNewUser)
            }
        }
    }

    // Strict non-overlapping two-phase shell transition over the persistent mesh:
    // the outgoing screen fades completely out before the incoming screen swaps in,
    // so Home content and Feature content never overlap, while reversing mid-exit
    // smoothly restores the still-visible screen with zero jump or extra layer at rest.
    var renderedDest by remember { mutableStateOf(effectiveDestination) }
    val transitionAlpha = remember { Animatable(1f) }
    val transitionScale = remember { Animatable(1f) }

    LaunchedEffect(effectiveDestination) {
        val enterEase = CubicBezierEasing(0.16f, 1.0f, 0.30f, 1.0f)
        if (renderedDest == effectiveDestination) {
            if (transitionAlpha.value < 0.999f || transitionScale.value < 0.999f) {
                coroutineScope {
                    launch { transitionAlpha.animateTo(1f, tween(durationMillis = 220, easing = enterEase)) }
                    launch { transitionScale.animateTo(1f, tween(durationMillis = 240, easing = enterEase)) }
                }
            }
            return@LaunchedEffect
        }

        val toHome = effectiveDestination == Destination.HOME
        val exitMs = if (toHome) 140 else 160
        val enterMs = if (toHome) 230 else 250
        val exitTargetScale = if (renderedDest == Destination.HOME) 0.965f else 0.955f

        if (transitionAlpha.value > 0.001f) {
            coroutineScope {
                launch { transitionAlpha.animateTo(0f, tween(durationMillis = exitMs, easing = FastOutLinearInEasing)) }
                launch { transitionScale.animateTo(exitTargetScale, tween(durationMillis = exitMs, easing = FastOutLinearInEasing)) }
            }
        }

        renderedDest = effectiveDestination
        transitionScale.snapTo(if (toHome) 0.965f else 0.955f)
        transitionAlpha.snapTo(0f)

        coroutineScope {
            launch { transitionAlpha.animateTo(1f, tween(durationMillis = enterMs, easing = enterEase)) }
            launch { transitionScale.animateTo(1f, tween(durationMillis = enterMs + 15, easing = enterEase)) }
        }
    }

    val isTransitioning by remember {
        derivedStateOf { transitionAlpha.value < 0.999f || transitionScale.value < 0.999f }
    }
    PauseBackgroundWhileMounted(active = isTransitioning)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (isTransitioning) {
                    Modifier.graphicsLayer {
                        alpha = transitionAlpha.value
                        scaleX = transitionScale.value
                        scaleY = transitionScale.value
                    }
                } else {
                    Modifier
                }
            )
    ) {
        when (renderedDest) {
                Destination.HOME -> {
                    HomeScreen(
                        user = user,
                        onNavigate = { route ->
                            destination = when {
                                route == "auth" -> Destination.AUTH
                                route.startsWith(AttendanceDashboardCard.NAV_ROUTE) -> {
                                    val viewModel = getAttendanceViewModel()
                                    when {
                                        route.contains("older") -> {
                                            viewModel.teacherViewMode = TeacherViewMode.OLDER_SESSIONS
                                            viewModel.selectedSessionForDetails = null
                                            viewModel.loadSessionHistory()
                                            Destination.OLDER_SESSIONS
                                        }
                                        route == AttendanceDashboardCard.TEACHER_STUDENTS_ROUTE -> {
                                            viewModel.teacherViewMode = TeacherViewMode.STUDENTS
                                            viewModel.selectedSessionForDetails = null
                                            viewModel.resetTeacherStudentsBrowse()
                                            viewModel.loadCourses()
                                            Destination.TEACHER_STUDENTS
                                        }
                                        else -> {
                                            viewModel.teacherViewMode = TeacherViewMode.TAKE_ATTENDANCE
                                            viewModel.selectedSessionForDetails = null
                                            Destination.ATTENDANCE
                                        }
                                    }
                                }
                                route == LibraryDashboardCard.NAV_ROUTE -> Destination.LIBRARY
                                route == AttendanceDashboardCard.MY_ATTENDANCE_ROUTE -> Destination.MY_ATTENDANCE
                                route == "leave_application" -> Destination.LEAVE
                                route == "leave_approvals" -> Destination.LEAVE_APPROVALS
                                else -> Destination.HOME
                            }
                        },
                        onRequestSignOut = { getAttendanceViewModel().logout() },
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

                Destination.ATTENDANCE,
                Destination.OLDER_SESSIONS,
                Destination.TEACHER_STUDENTS -> if (user != null) {
                    val viewModel = remember { getAttendanceViewModel() }
                    val fixedTeacherMode = when (renderedDest) {
                        Destination.OLDER_SESSIONS -> TeacherViewMode.OLDER_SESSIONS
                        Destination.TEACHER_STUDENTS -> TeacherViewMode.STUDENTS
                        else -> TeacherViewMode.TAKE_ATTENDANCE
                    }
                    // Handles back press navigation for attendance sessions and historical records
                    val handleBack = remember(user, viewModel, fixedTeacherMode) {
                        {
                            if (viewModel.selectedSessionForDetails != null) {
                                viewModel.selectedSessionForDetails = null
                            } else if (viewModel.isSessionActive) {
                                viewModel.resetSession()
                            } else if (viewModel.finalizedRecords.isNotEmpty()) {
                                // Teacher post-session attendance list: back to home.
                                destination = Destination.HOME
                            } else if (fixedTeacherMode == TeacherViewMode.STUDENTS) {
                                if (viewModel.selectedTeacherStudentForHeatmap != null) {
                                    viewModel.clearTeacherStudentHeatmap()
                                } else if (viewModel.showTeacherStudentsRoster) {
                                    viewModel.showTeacherStudentsRoster = false
                                } else {
                                    destination = Destination.HOME
                                }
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

                    BackHandler(enabled = effectiveDestination == renderedDest) {
                        handleBack()
                    }

                    AttendanceScreen(
                        user = user,
                        viewModel = viewModel,
                        callbacks = callbacks,
                        onBack = handleBack,
                        teacherViewModeOverride = fixedTeacherMode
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
                    val leaveViewModel: LeaveViewModel = composeViewModel()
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
                        onSubmit = { dates, reason, attachment ->
                            leaveViewModel.submitLeaveApplication(dates, reason, attachment)
                        },
                        onCancel = { leaveViewModel.cancelLeaveApplication(it) },
                        onBack = { destination = Destination.HOME }
                    )
                } else {
                    destination = Destination.HOME
                }

                Destination.MY_ATTENDANCE -> if (user != null) {
                    val viewModel = remember { getAttendanceViewModel() }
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
                    val leaveViewModel: LeaveViewModel = composeViewModel()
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
            }
        }
    }

private enum class Destination {
    HOME,
    AUTH,
    ATTENDANCE,
    OLDER_SESSIONS,
    TEACHER_STUDENTS,
    MY_ATTENDANCE,
    LIBRARY,
    LEAVE,
    LEAVE_APPROVALS
}
