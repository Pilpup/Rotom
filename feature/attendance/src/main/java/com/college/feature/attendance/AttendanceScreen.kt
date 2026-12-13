package com.college.feature.attendance

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.college.core.model.Role
import com.college.core.model.User
import com.college.core.ui.components.CollapsingHeaderScaffold
import com.college.core.ui.components.GlassPullToRefreshContainer
import com.college.core.ui.components.SemesterEndedIsland
import com.college.core.ui.components.TopDangerAmbientOverlay
import com.college.core.ui.components.rememberCollapsingHeaderState
import com.college.core.ui.theme.AppTheme
import com.college.feature.attendance.viewmodel.AttendanceViewModel
import com.college.feature.attendance.viewmodel.StudentPhase
import com.college.feature.attendance.viewmodel.TeacherViewMode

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
    teacherViewModeOverride: TeacherViewMode? = null
) {
    val isTeacherPrivileged = user.canTakeAttendance()
    val effectiveTeacherViewMode = teacherViewModeOverride ?: viewModel.teacherViewMode

    // Student attendance portal
    if (user.hasRole(Role.STUDENT) && !user.canTakeAttendance()) {
        if (user.isSemesterPaused()) {
            SemesterPausedAttendanceView(
                onBack = onBack
            )
            return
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
            earlyFaceVerified = viewModel.earlyFaceVerified,
            onEarlyFaceCaptured = { bytes -> viewModel.submitEarlyPrimaryFace(bytes) },
            onFaceCaptured = { b64, bytes, backupB64 -> viewModel.recordFaceCapture(b64, bytes, backupB64) },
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
                effectiveTeacherViewMode == TeacherViewMode.STUDENTS &&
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
                effectiveTeacherViewMode == TeacherViewMode.STUDENTS &&
                viewModel.selectedTeacherStudentForHeatmap != null -> {
                viewModel.clearTeacherStudentHeatmap()
            }
            isTeacherPrivileged &&
                effectiveTeacherViewMode == TeacherViewMode.STUDENTS &&
                viewModel.activeSavedStudentList != null -> {
                viewModel.closeSavedStudentList()
            }
            isTeacherPrivileged &&
                effectiveTeacherViewMode == TeacherViewMode.STUDENTS &&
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
            when (effectiveTeacherViewMode) {
                TeacherViewMode.OLDER_SESSIONS -> "Older Sessions"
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
            effectiveTeacherViewMode,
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
            } else if (user.canTakeAttendance() && effectiveTeacherViewMode == TeacherViewMode.STUDENTS) {
                when {
                    viewModel.selectedTeacherStudentForHeatmap != null -> viewModel.clearTeacherStudentHeatmap()
                    viewModel.activeSavedStudentList != null -> viewModel.closeSavedStudentList()
                    viewModel.showTeacherStudentsRoster -> viewModel.resetTeacherStudentsBrowse()
                    else -> onBack()
                }
            } else if (user.canTakeAttendance() && effectiveTeacherViewMode == TeacherViewMode.OLDER_SESSIONS) {
                onBack()
            } else {
                onBack()
            }
        }

        val isOlderSessionsList = isTeacherPrivileged &&
            effectiveTeacherViewMode == TeacherViewMode.OLDER_SESSIONS &&
            viewModel.selectedSessionForDetails == null &&
            !viewModel.isSessionActive &&
            viewModel.finalizedRecords.isEmpty()

        val isStudentsBrowse = isTeacherPrivileged &&
            effectiveTeacherViewMode == TeacherViewMode.STUDENTS &&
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
                    isStudentsRoster -> viewModel.refreshTeacherStudents(force = true)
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
                isTeacherPrivileged && user.isSemesterPaused() &&
                    effectiveTeacherViewMode == TeacherViewMode.TAKE_ATTENDANCE -> {
                    SemesterEndedIsland(modifier = Modifier.padding(top = 12.dp))
                }

                isTeacherPrivileged -> {
                    // Refresh courses whenever entering teacher view
                    LaunchedEffect(Unit) {
                        viewModel.loadCourses()
                    }

                    TeacherSection(
                        isSessionActive = viewModel.isSessionActive,
                        remainingSeconds = viewModel.remainingSeconds,
                        teacherPreRollSeconds = viewModel.teacherPreRollSeconds,
                        finalizedRecords = viewModel.finalizedRecords,
                        flaggedPairs = viewModel.flaggedPairs,
                        flaggedMismatches = viewModel.flaggedMismatches,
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
                        teacherViewMode = effectiveTeacherViewMode,
                        pastSessions = viewModel.pastSessions,
                        isLoadingHistory = viewModel.isLoadingHistory,
                        selectedSessionForDetails = viewModel.selectedSessionForDetails,
                        isLoadingSessionDetails = viewModel.isLoadingSessionDetails,
                        onSelectSessionForDetails = { viewModel.selectSessionForDetails(it) },
                        onExportAttendance = callbacks.onShareAttendance,
                        availableCourses = viewModel.availableCourses,
                        onRefreshCourses = { viewModel.loadCourses(force = true) },
                        onSnapHeaderUp = { headerState.collapseIfExpanded() },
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
                        onRetrySavedStudentListStudents = { viewModel.refreshSavedListStudents() },
                        onExportSavedList = callbacks.onShareSavedList,
                        onRetryTeacherStudents = { viewModel.refreshTeacherStudents(force = true) },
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
                    earlyFaceVerified = viewModel.earlyFaceVerified,
                    onEarlyFaceCaptured = { bytes -> viewModel.submitEarlyPrimaryFace(bytes) },
                    onFaceCaptured = { b64, bytes, backupB64 -> viewModel.recordFaceCapture(b64, bytes, backupB64) },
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

@Composable
private fun SemesterPausedAttendanceView(
    onBack: () -> Unit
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
                SemesterEndedIsland(modifier = Modifier.padding(top = 12.dp))
            }
        }
    }
}
