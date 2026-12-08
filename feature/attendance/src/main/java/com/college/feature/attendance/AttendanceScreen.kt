package com.college.feature.attendance

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.college.core.model.Role
import com.college.core.model.User
import com.college.core.network.model.RegisterRequest
import com.college.core.ui.components.CollapsingHeaderScaffold
import com.college.core.ui.components.GlassDivider
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassPullToRefreshContainer
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.TopDangerAmbientOverlay
import com.college.core.ui.components.rememberCollapsingHeaderState
import com.college.core.ui.theme.AppTheme
import com.college.feature.attendance.ui.theme.*
import com.college.feature.attendance.viewmodel.AttendanceViewModel
import com.college.feature.attendance.viewmodel.StudentPhase
import com.college.feature.attendance.viewmodel.TeacherViewMode
import com.college.feature.leave.viewmodel.LeaveViewModel

@Immutable
data class AttendanceScreenCallbacks(
    val onStartTeacherSession: () -> Unit,
    val onShareAttendance: () -> Unit,
    val onShareSavedList: () -> Unit = {},
    val onResetSession: () -> Unit,
    val onStartStudentScanning: () -> Unit,
    val onStopStudentScanning: () -> Unit,
    val onUpdateRollNumber: (String) -> Unit,
    val onRequestPermissions: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttendanceScreen(
    user: User,
    viewModel: AttendanceViewModel,
    callbacks: AttendanceScreenCallbacks,
    onBack: () -> Unit,
    leaveViewModel: LeaveViewModel? = null,
    onOpenPastSemesters: (() -> Unit)? = null
) {
    val isTeacherPrivileged = user.canTakeAttendance()

    // Student attendance portal
    if (user.hasRole(Role.STUDENT) && !user.canTakeAttendance()) {
        if (user.isSemesterPaused()) {
            SemesterPausedAttendanceView(
                user = user,
                onBack = onBack,
                onOpenPastSemesters = onOpenPastSemesters
            )
            return
        }
        if (viewModel.showAuthDialog) {
            AuthServerDialog(
                isLoggedIn = viewModel.isLoggedIn,
                userName = viewModel.currentUserName,
                userRole = viewModel.currentUserRole,
                rollNumber = viewModel.studentId,
                isAuthLoading = viewModel.isAuthLoading,
                authErrorText = viewModel.authErrorText,
                onDismiss = { viewModel.showAuthDialog = false },
                onLogin = { email, pass -> viewModel.login(email, pass) },
                onRegister = { viewModel.register(it) },
                onLogout = { viewModel.logout() },
                onUpdateRollNumber = callbacks.onUpdateRollNumber
            )
        }
        StudentSection(
            studentPhase = viewModel.studentPhase,
            detectedSessionId = viewModel.detectedSessionId,
            sessionSalt = viewModel.detectedSessionSalt,
            studentId = viewModel.studentShortId,
            studentStatusMessage = viewModel.studentStatusMessage,
            chimpStartDelayMs = viewModel.chimpStartDelayMs,
            gameStartsAtMs = viewModel.gameStartsAtMsValue(),
            serverTimeOffsetMs = viewModel.currentServerTimeOffsetMs(),
            onChimpScore = { viewModel.recordChimpChallengeScore(it) },
            onChimpChallengeActive = { viewModel.updateChimpChallengeActive(it) },
            onFaceCaptured = { b64, bytes -> viewModel.recordFaceCapture(b64, bytes) },
            onStartScanning = callbacks.onStartStudentScanning,
            onStopScanning = callbacks.onStopStudentScanning,
            onNext = { viewModel.proceedStudentToNext() },
            onDone = {
                callbacks.onStopStudentScanning()
                onBack()
            }
        )
        return
    }

    if (viewModel.showAuthDialog) {
        AuthServerDialog(
            isLoggedIn = viewModel.isLoggedIn,
            userName = viewModel.currentUserName,
            userRole = viewModel.currentUserRole,
            rollNumber = viewModel.studentId,
            isAuthLoading = viewModel.isAuthLoading,
            authErrorText = viewModel.authErrorText,
            onDismiss = { viewModel.showAuthDialog = false },
            onLogin = { email, pass -> viewModel.login(email, pass) },
            onRegister = { viewModel.register(it) },
            onLogout = { viewModel.logout() },
            onUpdateRollNumber = callbacks.onUpdateRollNumber
        )
    }

    val view = LocalView.current
    var confirmTeacherBackPending by remember { mutableStateOf(false) }
    LaunchedEffect(confirmTeacherBackPending, viewModel.isSessionActive) {
        if (!viewModel.isSessionActive) {
            confirmTeacherBackPending = false
        } else if (confirmTeacherBackPending) {
            delay(2000L)
            confirmTeacherBackPending = false
        }
    }

    val guardActiveSessionExit: (() -> Unit) -> Unit = { performExit ->
        if (viewModel.isSessionActive && !confirmTeacherBackPending) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            confirmTeacherBackPending = true
        } else {
            confirmTeacherBackPending = false
            performExit()
        }
    }

    // Hardware/gesture back press resets student or teacher active session or inner browse steps
    BackHandler(
        enabled = (user.hasRole(Role.STUDENT) && viewModel.studentPhase != StudentPhase.STANDBY) ||
            viewModel.isSessionActive ||
            viewModel.isManualMode ||
            (isTeacherPrivileged && viewModel.finalizedRecords.isNotEmpty()) ||
            (isTeacherPrivileged &&
                viewModel.teacherViewMode == TeacherViewMode.STUDENTS &&
                (viewModel.selectedTeacherStudentForHeatmap != null ||
                    viewModel.activeSavedStudentList != null ||
                    viewModel.showTeacherStudentsRoster))
    ) {
        when {
            viewModel.isManualMode -> viewModel.closeManualAttendance()
            viewModel.isSessionActive -> guardActiveSessionExit { viewModel.resetSession() }
            isTeacherPrivileged && viewModel.finalizedRecords.isNotEmpty() -> {
                // Leaving Audit Results clears teacher state so re-entry is fresh
                viewModel.clearTeacherResults()
                onBack()
            }
            isTeacherPrivileged &&
                viewModel.teacherViewMode == TeacherViewMode.STUDENTS &&
                viewModel.selectedTeacherStudentForHeatmap != null -> {
                viewModel.clearTeacherStudentHeatmap()
            }
            isTeacherPrivileged &&
                viewModel.teacherViewMode == TeacherViewMode.STUDENTS &&
                viewModel.activeSavedStudentList != null -> {
                viewModel.closeSavedStudentList()
            }
            isTeacherPrivileged &&
                viewModel.teacherViewMode == TeacherViewMode.STUDENTS &&
                viewModel.showTeacherStudentsRoster -> {
                viewModel.resetTeacherStudentsBrowse()
            }
            else -> viewModel.resetStudentSession()
        }
    }

    val screenTitle = when {
        viewModel.selectedSessionForDetails != null -> "Session Details"
        viewModel.isManualMode -> "Manual Attendance"
        viewModel.finalizedRecords.isNotEmpty() -> "Audit Results"
        user.canTakeAttendance() -> {
            when (viewModel.teacherViewMode) {
                TeacherViewMode.OLDER_SESSIONS -> "Older Sessions"
                TeacherViewMode.LEAVE_REQUESTS -> "Leave Requests"
                TeacherViewMode.STUDENTS -> when {
                    viewModel.selectedTeacherStudentForHeatmap != null ->
                        viewModel.selectedTeacherStudentForHeatmap?.name ?: "Students"
                    viewModel.activeSavedStudentList != null ->
                        if (viewModel.activeSavedStudentList?.isCombinedList() == true) "Combined List"
                        else viewModel.activeSavedStudentList?.name ?: "List"
                    viewModel.showTeacherStudentsRoster ->
                        formatTeacherStudentsClassHeading(
                            program = viewModel.teacherStudentsProgram,
                            department = viewModel.teacherStudentsDepartment,
                            semester = viewModel.teacherStudentsSemester
                        )
                    else -> "Students"
                }
                else -> "Attendance"
            }
        }
        else -> "Attendance"
    }

    val dragScope = rememberCoroutineScope()
    val listsDragState = remember(dragScope) { TeacherListsDragState(dragScope) }
    val density = LocalDensity.current
    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    var rootOriginInRoot by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords -> rootOriginInRoot = coords.positionInRoot() }
    ) {
        val listsDropZoneCenterY = with(density) {
            rootOriginInRoot.y + statusBarTopPx +
                (constraints.maxHeight * 0.11f).coerceAtLeast(64.dp.toPx())
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
        ) {
            val viewingAreaHeight = (maxHeight * 0.28f).coerceIn(180.dp, 250.dp)
            val headerState = rememberCollapsingHeaderState(
                expandedHeight = viewingAreaHeight,
                collapsedHeight = 56.dp
            )

        LaunchedEffect(
            screenTitle,
            viewModel.teacherViewMode,
            viewModel.showTeacherStudentsRoster,
            viewModel.activeSavedStudentList?.id,
            viewModel.selectedTeacherStudentForHeatmap?.studentId
        ) {
            headerState.resetExpanded()
        }

        val handleTopBack: () -> Unit = {
            if (viewModel.selectedSessionForDetails != null) {
                viewModel.selectedSessionForDetails = null
            } else if (viewModel.isManualMode) {
                viewModel.closeManualAttendance()
            } else if (viewModel.isSessionActive) {
                guardActiveSessionExit { viewModel.resetSession() }
            } else if (viewModel.finalizedRecords.isNotEmpty()) {
                viewModel.clearTeacherResults()
                onBack()
            } else if (user.hasRole(Role.STUDENT) && viewModel.studentPhase != StudentPhase.STANDBY) {
                viewModel.resetStudentSession()
            } else if (user.canTakeAttendance() && viewModel.teacherViewMode == TeacherViewMode.LEAVE_REQUESTS) {
                viewModel.teacherViewMode = TeacherViewMode.TAKE_ATTENDANCE
            } else if (user.canTakeAttendance() && viewModel.teacherViewMode == TeacherViewMode.STUDENTS) {
                when {
                    viewModel.selectedTeacherStudentForHeatmap != null -> viewModel.clearTeacherStudentHeatmap()
                    viewModel.activeSavedStudentList != null -> viewModel.closeSavedStudentList()
                    viewModel.showTeacherStudentsRoster -> viewModel.resetTeacherStudentsBrowse()
                    else -> onBack()
                }
            } else if (user.canTakeAttendance() && viewModel.teacherViewMode == TeacherViewMode.OLDER_SESSIONS) {
                onBack()
            } else {
                onBack()
            }
        }

        val isOlderSessionsList = isTeacherPrivileged &&
            viewModel.teacherViewMode == TeacherViewMode.OLDER_SESSIONS &&
            viewModel.selectedSessionForDetails == null &&
            !viewModel.isSessionActive &&
            viewModel.finalizedRecords.isEmpty()

        val isStudentsBrowse = isTeacherPrivileged &&
            viewModel.teacherViewMode == TeacherViewMode.STUDENTS &&
            !viewModel.isSessionActive &&
            viewModel.finalizedRecords.isEmpty()
        val isStudentsHeatmap = isStudentsBrowse && viewModel.selectedTeacherStudentForHeatmap != null
        val isStudentsChecklist = isStudentsBrowse && viewModel.activeSavedStudentList != null && !isStudentsHeatmap
        val isStudentsRoster = isStudentsBrowse && viewModel.showTeacherStudentsRoster && !isStudentsHeatmap && !isStudentsChecklist

        GlassPullToRefreshContainer(
            isRefreshing = when {
                isOlderSessionsList -> viewModel.isLoadingHistory
                isStudentsHeatmap -> viewModel.isLoadingTeacherStudentHeatmap
                isStudentsChecklist || isStudentsRoster -> viewModel.isLoadingTeacherStudents
                else -> false
            },
            onRefresh = {
                when {
                    isOlderSessionsList -> viewModel.loadSessionHistory()
                    isStudentsHeatmap -> viewModel.refreshTeacherStudentHeatmap()
                    isStudentsChecklist -> viewModel.refreshSavedListStudents()
                    isStudentsRoster -> viewModel.refreshTeacherStudents()
                }
            },
            enabled = isOlderSessionsList || isStudentsHeatmap || isStudentsChecklist || isStudentsRoster,
            indicatorColor = if (isStudentsBrowse) AppTheme.colors.featureStudents else AppTheme.colors.featureOlderSessions,
            modifier = Modifier.fillMaxSize()
        ) {
            CollapsingHeaderScaffold(
                title = screenTitle,
                state = headerState,
                onBack = handleTopBack,
                collapsedHeight = 56.dp
            ) { headerSpacerHeight ->
                Column(modifier = Modifier.fillMaxSize()) {
                    Spacer(modifier = Modifier.height(headerSpacerHeight))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 16.dp)
                    ) {
            when {
                isTeacherPrivileged && user.isSemesterPaused() && viewModel.teacherViewMode == TeacherViewMode.TAKE_ATTENDANCE -> {
                    SemesterPausedCardContent(
                        user = user,
                        onOpenPastSemesters = onOpenPastSemesters,
                        onOpenOlderSessions = {
                            viewModel.teacherViewMode = TeacherViewMode.OLDER_SESSIONS
                            viewModel.loadSessionHistory()
                        }
                    )
                }

                isTeacherPrivileged -> {
                    // Refresh courses whenever entering teacher view
                    LaunchedEffect(Unit) {
                        viewModel.loadCourses()
                    }

                    TeacherSection(
                        isSessionActive = viewModel.isSessionActive,
                        remainingSeconds = viewModel.remainingSeconds,
                        finalizedRecords = viewModel.finalizedRecords,
                        isCloudSyncing = viewModel.isCloudSyncing,
                        isCancelling = viewModel.isCancelling,
                        cloudStatusMessage = viewModel.cloudStatusMessage,
                        onSelectCourse = { viewModel.selectedCourse = it },
                        onSelectSessionMetadata = { cls, batch, unit, topic ->
                            viewModel.selectedClassType = cls
                            viewModel.selectedBatchType = batch
                            viewModel.selectedUnit = unit
                            viewModel.selectedTopicCovered = topic
                        },
                        onStartSession = callbacks.onStartTeacherSession,
                        onOpenManualAttendance = { viewModel.openManualAttendance() },
                        isManualMode = viewModel.isManualMode,
                        manualSelectedDatesIso = viewModel.manualSelectedDatesIso,
                        manualRoster = viewModel.manualRoster,
                        manualPresentIds = viewModel.manualPresentIds,
                        isLoadingManualRoster = viewModel.isLoadingManualRoster,
                        isSavingManual = viewModel.isSavingManual,
                        manualErrorMessage = viewModel.manualErrorMessage,
                        onSelectManualDates = { viewModel.updateManualDates(it) },
                        onToggleManualStudent = { viewModel.toggleManualStudent(it) },
                        onMarkAllManualPresent = { viewModel.markAllManualPresent(it) },
                        onSaveManualAttendance = { viewModel.saveManualAttendance() },
                        onResetSession = callbacks.onResetSession,
                        onVerifyStudent = { rec -> viewModel.markStudentVerified(rec.id ?: rec.bleDeviceId) },
                        teacherViewMode = viewModel.teacherViewMode,
                        pastSessions = viewModel.pastSessions,
                        isLoadingHistory = viewModel.isLoadingHistory,
                        selectedSessionForDetails = viewModel.selectedSessionForDetails,
                        isLoadingSessionDetails = viewModel.isLoadingSessionDetails,
                        onSelectSessionForDetails = { viewModel.selectSessionForDetails(it) },
                        onExportAttendance = callbacks.onShareAttendance,
                        availableCourses = viewModel.availableCourses,
                        onRefreshCourses = { viewModel.loadCourses() },
                        onSnapHeaderUp = { headerState.collapseIfExpanded() },
                        departmentLeaveApplications = leaveViewModel?.departmentLeaveApplications ?: emptyList(),
                        isLoadingDeptLeave = leaveViewModel?.isLoadingDept ?: false,
                        isReviewingLeave = leaveViewModel?.isReviewing ?: false,
                        deptLeaveMessage = leaveViewModel?.deptMessage,
                        onLoadDeptLeave = { leaveViewModel?.loadDepartmentLeaveApplications() },
                        onReviewLeave = { id, decision, comment ->
                            leaveViewModel?.reviewLeaveApplication(id, decision, comment)
                        },
                        teacherStudentsProgram = viewModel.teacherStudentsProgram,
                        teacherStudentsDepartment = viewModel.teacherStudentsDepartment,
                        teacherStudentsSemester = viewModel.teacherStudentsSemester,
                        teacherStudentsSubjectName = viewModel.teacherStudentsSubjectName,
                        showTeacherStudentsRoster = viewModel.showTeacherStudentsRoster,
                        savedStudentLists = viewModel.savedStudentLists,
                        activeSavedStudentList = viewModel.activeSavedStudentList,
                        listsDragState = listsDragState,
                        listsDropZoneCenterY = listsDropZoneCenterY,
                        teacherStudentsList = viewModel.teacherStudentsList,
                        isLoadingTeacherStudents = viewModel.isLoadingTeacherStudents,
                        teacherStudentsError = viewModel.teacherStudentsError,
                        teacherStudentsSortOption = viewModel.teacherStudentsSortOption,
                        selectedTeacherStudentForHeatmap = viewModel.selectedTeacherStudentForHeatmap,
                        teacherStudentHeatmap = viewModel.teacherStudentHeatmap,
                        isLoadingTeacherStudentHeatmap = viewModel.isLoadingTeacherStudentHeatmap,
                        teacherStudentHeatmapError = viewModel.teacherStudentHeatmapError,
                        onSelectTeacherStudentSort = { viewModel.teacherStudentsSortOption = it },
                        onLoadTeacherStudents = { prog, dept, sem, courseId, subj ->
                            viewModel.loadTeacherStudents(prog, dept, sem, courseId, subj)
                        },
                        onAddSavedStudentList = { name, prog, dept, sem, subj, courseId ->
                            viewModel.addSavedStudentList(name, prog, dept, sem, subj, courseId)
                        },
                        onCombineSavedStudentLists = { name, first, second ->
                            viewModel.combineSavedStudentLists(name, first, second)
                        },
                        onDeleteSavedStudentList = { id ->
                            viewModel.deleteSavedStudentList(id)
                        },
                        onOpenSavedStudentList = { list ->
                            viewModel.openSavedStudentList(list)
                        },
                        onToggleSavedStudentListTick = { studentId ->
                            viewModel.toggleSavedListStudentTick(studentId)
                        },
                        onToggleSavedStudentListColumnState = { columnId, studentId ->
                            viewModel.toggleSavedListColumnStudentState(columnId, studentId)
                        },
                        onSetAllSavedStudentListTicked = { ticked ->
                            viewModel.setAllSavedListStudentsTicked(ticked)
                        },
                        onRetrySavedStudentListStudents = { viewModel.refreshSavedListStudents() },
                        onExportSavedList = callbacks.onShareSavedList,
                        onRetryTeacherStudents = { viewModel.refreshTeacherStudents() },
                        onSelectTeacherStudent = { viewModel.openTeacherStudentHeatmap(it) },
                        onRetryTeacherStudentHeatmap = { viewModel.refreshTeacherStudentHeatmap() }
                    )
                }

                user.hasRole(Role.STUDENT) -> StudentSection(
                    studentPhase = viewModel.studentPhase,
                    detectedSessionId = viewModel.detectedSessionId,
                    sessionSalt = viewModel.detectedSessionSalt,
                    studentId = viewModel.studentShortId,
                    studentStatusMessage = viewModel.studentStatusMessage,
                    chimpStartDelayMs = viewModel.chimpStartDelayMs,
                    gameStartsAtMs = viewModel.gameStartsAtMsValue(),
                    serverTimeOffsetMs = viewModel.currentServerTimeOffsetMs(),
                    onChimpScore = { viewModel.recordChimpChallengeScore(it) },
                    onChimpChallengeActive = { viewModel.updateChimpChallengeActive(it) },
                    onFaceCaptured = { b64, bytes -> viewModel.recordFaceCapture(b64, bytes) },
                    onStartScanning = callbacks.onStartStudentScanning,
                    onStopScanning = callbacks.onStopStudentScanning,
                    onNext = { viewModel.proceedStudentToNext() },
                    onDone = onBack
                )

                else -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(AppTheme.colors.surface, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Attendance is available for students and teachers.",
                        color = AppTheme.colors.textMuted,
                        fontSize = 14.sp
                    )
                }
            }
            }
            }
        }
        }
        }

        // Top ambient red danger wash + lifted floating list card (matching LeaveApplicationScreen)
        TopDangerAmbientOverlay(
            visible = listsDragState.isDraggingCard,
            pullFraction = {
                val startCenterY = listsDragState.cardTopLeftInRoot.y + listsDragState.cardSize.height * 0.5f
                val minTravel = with(density) { 80.dp.toPx() }
                val travelNeeded = (startCenterY - listsDropZoneCenterY).coerceAtLeast(minTravel)
                ((-listsDragState.dragOffset.value.y) / travelNeeded).coerceIn(0f, 1f)
            }
        )

        val floatingList = listsDragState.floatingList
        if (floatingList != null && listsDragState.cardSize.width > 0 && listsDragState.cardSize.height > 0) {
            val floatingScale by animateFloatAsState(
                targetValue = when {
                    listsDragState.isDraggingCard && listsDragState.inDropZone -> 0.92f
                    listsDragState.isDraggingCard && listsDragState.mergeTargetList != null -> 0.96f
                    listsDragState.isDraggingCard -> 1.04f
                    else -> 1f
                },
                animationSpec = tween(durationMillis = 140),
                label = "saved_list_drag_scale"
            )
            val dismissP = listsDragState.dismissProgress.value
            val dismissScale = 1f - 0.24f * dismissP
            val dismissLiftPx = with(density) { (30.dp * dismissP).toPx() }
            val dismissAlpha = (1f - dismissP).coerceIn(0f, 1f)
            val widthDp = with(density) { listsDragState.cardSize.width.toDp() }
            val heightDp = with(density) { listsDragState.cardSize.height.toDp() }

            Box(
                modifier = Modifier
                    .size(width = widthDp, height = heightDp)
                    .graphicsLayer {
                        translationX = listsDragState.cardTopLeftInRoot.x - rootOriginInRoot.x + listsDragState.dragOffset.value.x
                        translationY = listsDragState.cardTopLeftInRoot.y - rootOriginInRoot.y + listsDragState.dragOffset.value.y - dismissLiftPx
                        scaleX = floatingScale * dismissScale
                        scaleY = floatingScale * dismissScale
                        alpha = dismissAlpha
                        rotationZ = (listsDragState.dragOffset.value.x / 42f).coerceIn(-6f, 6f)
                    }
            ) {
                SavedListCardContent(
                    listItem = floatingList,
                    interactive = false
                )
            }
        }
    }
}


// Authentication and backend connection configuration dialog
@Composable
private fun AuthServerDialog(
    isLoggedIn: Boolean,
    userName: String,
    userRole: String,
    rollNumber: String,
    isAuthLoading: Boolean,
    authErrorText: String?,
    onDismiss: () -> Unit,
    onLogin: (String, String) -> Unit,
    onRegister: (RegisterRequest) -> Unit,
    onLogout: () -> Unit,
    onUpdateRollNumber: (String) -> Unit
) {
    var isRegisterMode by remember { mutableStateOf(false) }
    var emailInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    var roleInput by remember { mutableStateOf("STUDENT") }
    var rollNumberInput by remember { mutableStateOf(rollNumber) }
    var departmentInput by remember { mutableStateOf("CSE") }
    var facultyCodeInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cardBg,
        titleContentColor = textPrimary,
        textContentColor = textSecondary,
        title = {
            Text(
                text = if (isLoggedIn) "Account & Settings" else if (isRegisterMode) "Register" else "Sign In",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("STUDENT ROLL NUMBER", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = rollNumberInput,
                        onValueChange = { rollNumberInput = it },
                        label = { Text("Roll Number") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = primaryBlue,
                            unfocusedBorderColor = cardBorder,
                            focusedTextColor = textPrimary,
                            unfocusedTextColor = textPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onUpdateRollNumber(rollNumberInput) },
                        enabled = rollNumberInput.isNotBlank() && rollNumberInput.trim().uppercase() != rollNumber,
                        colors = ButtonDefaults.buttonColors(containerColor = primaryBlue)
                    ) {
                        Text("Save")
                    }
                }

                GlassDivider()

                if (isLoggedIn) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = primaryBlueBg)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("User: $userName", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = primaryBlue)
                            Text("Role: $userRole", fontSize = 12.sp, color = textSecondary)
                            Text("Roll: $rollNumber", fontSize = 12.sp, color = textSecondary)
                        }
                    }
                } else {
                    TabRow(
                        selectedTabIndex = if (isRegisterMode) 1 else 0,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)),
                        containerColor = logBg,
                        divider = {}
                    ) {
                        Tab(
                            selected = !isRegisterMode,
                            onClick = { isRegisterMode = false },
                            text = { Text("Sign In", fontWeight = FontWeight.SemiBold, fontSize = 12.sp) }
                        )
                        Tab(
                            selected = isRegisterMode,
                            onClick = { isRegisterMode = true },
                            text = { Text("Register", fontWeight = FontWeight.SemiBold, fontSize = 12.sp) }
                        )
                    }

                    if (isRegisterMode) {
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it },
                            label = { Text("Full Name") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = primaryBlue,
                                unfocusedBorderColor = cardBorder,
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = emailInput,
                            onValueChange = { emailInput = it },
                            label = { Text("Email") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = primaryBlue,
                                unfocusedBorderColor = cardBorder,
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text("Password (min 6 chars)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = primaryBlue,
                                unfocusedBorderColor = cardBorder,
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = roleInput == "STUDENT",
                                onClick = { roleInput = "STUDENT" },
                                label = { Text("Student") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = primaryBlueBg,
                                    selectedLabelColor = primaryBlue
                                )
                            )
                            FilterChip(
                                selected = roleInput == "TEACHER",
                                onClick = { roleInput = "TEACHER" },
                                label = { Text("Teacher") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = primaryBlueBg,
                                    selectedLabelColor = primaryBlue
                                )
                            )
                        }

                        OutlinedTextField(
                            value = departmentInput,
                            onValueChange = { departmentInput = it },
                            label = { Text("Department (e.g. CSE)") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = primaryBlue,
                                unfocusedBorderColor = cardBorder,
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (roleInput == "TEACHER") {
                            OutlinedTextField(
                                value = facultyCodeInput,
                                onValueChange = { facultyCodeInput = it },
                                label = { Text("Faculty Signup Passcode") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = primaryBlue,
                                    unfocusedBorderColor = cardBorder,
                                    focusedTextColor = textPrimary,
                                    unfocusedTextColor = textPrimary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    } else {
                        OutlinedTextField(
                            value = emailInput,
                            onValueChange = { emailInput = it },
                            label = { Text("Email") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = primaryBlue,
                                unfocusedBorderColor = cardBorder,
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text("Password") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = primaryBlue,
                                unfocusedBorderColor = cardBorder,
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (authErrorText != null) {
                        Text(authErrorText, color = alertRed, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isLoggedIn) {
                    Button(
                        onClick = {
                            onLogout()
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = alertRed)
                    ) {
                        Text("Log Out")
                    }
                } else if (isRegisterMode) {
                    Button(
                        onClick = {
                            onRegister(
                                RegisterRequest(
                                    name = nameInput,
                                    email = emailInput,
                                    password = passwordInput,
                                    role = roleInput,
                                    rollNumber = rollNumberInput,
                                    department = departmentInput,
                                    facultyCode = if (roleInput == "TEACHER") facultyCodeInput else null
                                )
                            )
                        },
                        enabled = !isAuthLoading && nameInput.isNotBlank() && emailInput.isNotBlank() && passwordInput.length >= 6,
                        colors = ButtonDefaults.buttonColors(containerColor = primaryBlue)
                    ) {
                        if (isAuthLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White)
                        } else {
                            Text("Register")
                        }
                    }
                } else {
                    Button(
                        onClick = {
                            onLogin(emailInput, passwordInput)
                        },
                        enabled = !isAuthLoading && emailInput.isNotBlank() && passwordInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = primaryBlue)
                    ) {
                        if (isAuthLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White)
                        } else {
                            Text("Sign In")
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = textSecondary)
            }
        }
    )
}

@Composable
private fun SemesterPausedAttendanceView(
    user: User,
    onBack: () -> Unit,
    onOpenPastSemesters: (() -> Unit)?
) {
    BackHandler { onBack() }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
    ) {
        val viewingAreaHeight = (maxHeight * 0.28f).coerceIn(180.dp, 250.dp)
        val headerState = rememberCollapsingHeaderState(
            expandedHeight = viewingAreaHeight,
            collapsedHeight = 56.dp
        )
        CollapsingHeaderScaffold(
            title = "Attendance",
            state = headerState,
            onBack = onBack,
            collapsedHeight = 56.dp
        ) { headerSpacerHeight ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
            ) {
                Spacer(modifier = Modifier.height(headerSpacerHeight))
                SemesterPausedCardContent(
                    user = user,
                    onOpenPastSemesters = onOpenPastSemesters,
                    onOpenOlderSessions = null
                )
            }
        }
    }
}

@Composable
private fun SemesterPausedCardContent(
    user: User,
    onOpenPastSemesters: (() -> Unit)?,
    onOpenOlderSessions: (() -> Unit)?
) {
    val colors = AppTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassSurface(
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, colors.warningAmber.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Semester Break",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.warningAmber
                )
                Text(
                    text = "${user.activeTermName ?: "The active semester"} at ${user.collegeName ?: "your college"} has ended. Taking and submitting attendance is paused until your college starts the next semester.",
                    fontSize = 14.sp,
                    color = colors.textPrimary,
                    lineHeight = 20.sp
                )
                Text(
                    text = "Previous semester records remain safely archived and exportable in Past Semesters.",
                    fontSize = 13.sp,
                    color = colors.textSecondary,
                    lineHeight = 18.sp
                )
            }
        }
        if (onOpenPastSemesters != null) {
            GlassGlowButton(
                onClick = onOpenPastSemesters,
                fillMaxWidth = true,
                minHeight = 46.dp,
                shape = RoundedCornerShape(22.dp),
                glowColor = colors.featureOlderSessions
            ) {
                Text(
                    text = "Open Past Semesters",
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
            }
        }
        if (onOpenOlderSessions != null) {
            GlassGlowButton(
                onClick = onOpenOlderSessions,
                fillMaxWidth = true,
                minHeight = 44.dp,
                shape = RoundedCornerShape(22.dp),
                glowColor = colors.primaryPurple
            ) {
                Text(
                    text = "Browse Ended Term Sessions",
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary
                )
            }
        }
    }
}
