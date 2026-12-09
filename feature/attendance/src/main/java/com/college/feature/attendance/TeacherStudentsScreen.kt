package com.college.feature.attendance

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.college.core.ui.components.AppDivider
import com.college.core.ui.components.AppSearchPill
import com.college.core.ui.components.GlassDropdownField
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.LocalFrostedBackdropController
import com.college.core.ui.components.OneUiPressSpring
import com.college.core.ui.components.appTextFieldColors
import com.college.core.ui.components.connectedCardSliceShape
import com.college.core.ui.components.connectedSliceEdge
import com.college.core.ui.components.glassStatusAccent
import com.college.core.ui.components.oneUiSpringClickable
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.components.recordFrostedScrollBackdrop
import com.college.core.ui.components.rememberLatchedPressedState
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import com.college.feature.attendance.network.ChecklistMarkState
import com.college.feature.attendance.network.CourseResponse
import com.college.feature.attendance.network.SavedStudentList
import com.college.feature.attendance.network.StudentHeatmapResponse
import com.college.feature.attendance.network.TeacherStudentSummaryItem
import com.college.feature.attendance.viewmodel.TeacherStudentSortOption
import com.college.feature.attendance.viewmodel.sortTeacherStudents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class TeacherStudentsStage {
    PICKER,
    CHECKLIST,
    ROSTER,
    HEATMAP
}

internal class SavedListLayoutBounds {
    var posInRoot: Offset = Offset.Zero
    var size: IntSize = IntSize.Zero

    fun containsPoint(pt: Offset): Boolean {
        if (size.width <= 0 || size.height <= 0) return false
        return Rect(
            left = posInRoot.x,
            top = posInRoot.y,
            right = posInRoot.x + size.width,
            bottom = posInRoot.y + size.height
        ).contains(pt)
    }
}

@Stable
internal class TeacherListsDragState(
    val overlayScope: CoroutineScope
) {
    var floatingList by mutableStateOf<SavedStudentList?>(null)
    var isDraggingCard by mutableStateOf(false)
    var inDropZone by mutableStateOf(false)
    var mergeTargetList by mutableStateOf<SavedStudentList?>(null)
    var cardTopLeftInRoot by mutableStateOf(Offset.Zero)
    var cardSize by mutableStateOf(IntSize.Zero)
    val dragOffset: Animatable<Offset, AnimationVector2D> = Animatable(Offset.Zero, Offset.VectorConverter)
    val dismissProgress: Animatable<Float, AnimationVector1D> = Animatable(0f)
    var dismissedCardIds by mutableStateOf<Set<String>>(emptySet())
    val itemBounds = mutableStateMapOf<String, SavedListLayoutBounds>()
    val itemSnapshotById = mutableStateMapOf<String, SavedStudentList>()
}

internal fun shortBranchLabel(department: String): String {
    val trimmed = department.trim()
    if (trimmed.isEmpty()) return ""
    val lower = trimmed.lowercase()
    return when {
        "cyber" in lower && "computer" in lower -> "CSE (Cyber)"
        "computer science" in lower || lower == "cse" || lower == "cs" -> "CSE"
        "electronics" in lower || lower == "ece" -> "ECE"
        "electrical" in lower || lower == "ee" || lower == "eee" -> "EE"
        "mechanical" in lower || lower == "me" -> "ME"
        "civil" in lower || lower == "ce" -> "CE"
        "information technology" in lower || lower == "it" -> "IT"
        "artificial intelligence" in lower || ("ai" in lower && "ml" in lower) -> "AI & ML"
        trimmed.length <= 12 -> trimmed
        else -> trimmed.split(" ", "&")
            .mapNotNull { it.trim().firstOrNull()?.uppercaseChar() }
            .joinToString("")
            .take(6)
            .ifBlank { trimmed.take(10) }
    }
}

internal fun formatTeacherStudentsClassHeading(
    program: String,
    department: String,
    semester: String
): String {
    val branch = shortBranchLabel(department).ifBlank { program.trim() }
    val semDigits = semester.filter { it.isDigit() }
    val semPart = if (semDigits.isNotBlank()) "Sem $semDigits" else semester.trim()
    return listOf(branch, semPart)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
        .ifBlank { "Students" }
}

internal fun formatSavedListSubtitle(listItem: SavedStudentList): String {
    val coursePart = listItem.program.trim()
    val branchPart = shortBranchLabel(listItem.department)
    val semDigits = listItem.semester.filter { it.isDigit() }
    val semPart = if (semDigits.isNotBlank()) "Sem $semDigits" else listItem.semester.trim()
    return listOf(coursePart, branchPart, semPart)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
}

@Composable
internal fun TeacherStudentsView(
    availableCourses: List<CourseResponse>,
    initialProgram: String,
    initialDepartment: String,
    initialSemester: String,
    initialSubjectName: String,
    showRoster: Boolean,
    savedLists: List<SavedStudentList>,
    activeSavedList: SavedStudentList?,
    listsDragState: TeacherListsDragState,
    dropZoneCenterY: Float,
    students: List<TeacherStudentSummaryItem>,
    isLoadingStudents: Boolean,
    studentsError: String?,
    sortOption: TeacherStudentSortOption,
    selectedStudent: TeacherStudentSummaryItem?,
    studentHeatmap: StudentHeatmapResponse?,
    isLoadingHeatmap: Boolean,
    heatmapError: String?,
    onSelectSortOption: (TeacherStudentSortOption) -> Unit,
    onLoadStudents: (program: String, department: String, semester: String, courseId: String?, subjectName: String) -> Unit,
    onAddSavedList: (name: String, program: String, department: String, semester: String, subjectName: String?, courseId: String?) -> Unit,
    onCombineSavedLists: (name: String, firstList: SavedStudentList, secondList: SavedStudentList) -> Unit,
    onDeleteSavedList: (id: String) -> Unit,
    onOpenSavedList: (SavedStudentList) -> Unit,
    onToggleSavedListTick: (String) -> Unit,
    onToggleSavedListColumnState: (columnId: String, studentId: String) -> Unit,
    onRetrySavedListStudents: () -> Unit,
    onExportSavedList: () -> Unit,
    onRetryStudents: () -> Unit,
    onSelectStudent: (TeacherStudentSummaryItem) -> Unit,
    onRetryStudentHeatmap: () -> Unit,
    onSnapHeaderUp: () -> Boolean = { false }
) {
    val accent = profileAccentColor()
    val stage = when {
        selectedStudent != null -> TeacherStudentsStage.HEATMAP
        activeSavedList != null -> TeacherStudentsStage.CHECKLIST
        showRoster -> TeacherStudentsStage.ROSTER
        else -> TeacherStudentsStage.PICKER
    }

    // Keep last loaded heatmap briefly during backward exit fade so no skeleton flashes for 80ms.
    var lastHeatmapForExit by remember { mutableStateOf<StudentHeatmapResponse?>(null) }
    LaunchedEffect(selectedStudent, studentHeatmap) {
        if (selectedStudent == null) {
            lastHeatmapForExit = null
        } else if (studentHeatmap != null) {
            lastHeatmapForExit = studentHeatmap
        }
    }

    var lastSavedListForExit by remember { mutableStateOf<SavedStudentList?>(null) }
    LaunchedEffect(activeSavedList) {
        if (activeSavedList != null) {
            lastSavedListForExit = activeSavedList
        }
    }

    AnimatedContent(
        targetState = stage,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val appleOutEase = CubicBezierEasing(0.4f, 0.0f, 1.0f, 1.0f)
            val appleInEase = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
            val isForward = targetState.ordinal > initialState.ordinal

            val enter = if (isForward) {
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

            val exit = if (isForward) {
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
        label = "teacher_students_stage_transition"
    ) { activeStage ->
        when (activeStage) {
            TeacherStudentsStage.HEATMAP -> {
                AttendanceHeatmapBody(
                    heatmap = studentHeatmap ?: lastHeatmapForExit,
                    isLoading = isLoadingHeatmap,
                    errorMsg = heatmapError,
                    accent = accent,
                    emptySessionsText = "No attendance recorded under your subjects for this class yet.",
                    alwaysShowStats = true,
                    onRetry = onRetryStudentHeatmap,
                    modifier = Modifier.fillMaxSize()
                )
            }

            TeacherStudentsStage.CHECKLIST -> {
                val checklist = activeSavedList ?: lastSavedListForExit
                if (checklist != null) {
                    TeacherStudentChecklistView(
                        savedList = checklist,
                        students = students,
                        isLoading = isLoadingStudents,
                        errorMessage = studentsError,
                        sortOption = sortOption,
                        accent = accent,
                        onSelectSortOption = onSelectSortOption,
                        onToggleStudentTick = onToggleSavedListTick,
                        onToggleColumnState = onToggleSavedListColumnState,
                        onExportList = onExportSavedList,
                        onRetry = onRetrySavedListStudents
                    )
                }
            }

            TeacherStudentsStage.ROSTER -> {
                TeacherStudentRosterList(
                    students = students,
                    isLoading = isLoadingStudents,
                    errorMessage = studentsError,
                    sortOption = sortOption,
                    accent = accent,
                    onSelectSortOption = onSelectSortOption,
                    onRetry = onRetryStudents,
                    onSelectStudent = onSelectStudent
                )
            }

            TeacherStudentsStage.PICKER -> {
                TeacherStudentClassPicker(
                    availableCourses = availableCourses,
                    initialProgram = initialProgram,
                    initialDepartment = initialDepartment,
                    initialSemester = initialSemester,
                    savedLists = savedLists,
                    dragState = listsDragState,
                    dropZoneCenterY = dropZoneCenterY,
                    accent = accent,
                    onViewStudents = onLoadStudents,
                    onOpenSavedList = onOpenSavedList,
                    onAddSavedList = onAddSavedList,
                    onCombineSavedLists = onCombineSavedLists,
                    onDeleteSavedList = onDeleteSavedList,
                    onSnapHeaderUp = onSnapHeaderUp
                )
            }
        }
    }
}

@Composable
private fun TeacherStudentClassPicker(
    availableCourses: List<CourseResponse>,
    initialProgram: String,
    initialDepartment: String,
    initialSemester: String,
    savedLists: List<SavedStudentList>,
    dragState: TeacherListsDragState,
    dropZoneCenterY: Float,
    accent: Color,
    onViewStudents: (program: String, department: String, semester: String, courseId: String?, subjectName: String) -> Unit,
    onOpenSavedList: (SavedStudentList) -> Unit,
    onAddSavedList: (name: String, program: String, department: String, semester: String, subjectName: String?, courseId: String?) -> Unit,
    onCombineSavedLists: (name: String, firstList: SavedStudentList, secondList: SavedStudentList) -> Unit,
    onDeleteSavedList: (id: String) -> Unit,
    onSnapHeaderUp: () -> Boolean
) {
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    val colors = AppTheme.colors

    var program by remember { mutableStateOf(initialProgram) }
    var branchShort by remember { mutableStateOf(shortBranchLabel(initialDepartment)) }
    var semester by remember {
        val d = initialSemester.filter { it.isDigit() }
        mutableStateOf(if (d.isNotBlank()) "Semester $d" else initialSemester)
    }
    var showAddListDialog by remember { mutableStateOf(false) }
    var pendingCombinePair by remember { mutableStateOf<Pair<SavedStudentList, SavedStudentList>?>(null) }

    val latestDeleteList by rememberUpdatedState(onDeleteSavedList)

    val programOptions = remember(availableCourses) {
        availableCourses.mapNotNull { it.program?.replace(".", "-")?.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }
    val rawBranchOptions = remember(availableCourses, program) {
        availableCourses
            .filter { c ->
                program.isBlank() || c.program?.replace(".", "-").equals(program.replace(".", "-"), ignoreCase = true)
            }
            .mapNotNull { it.department?.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { shortBranchLabel(it) }
            .sortedBy { shortBranchLabel(it) }
    }
    val branchShortOptions = remember(rawBranchOptions) {
        rawBranchOptions.map(::shortBranchLabel)
    }
    val resolvedDepartment = remember(rawBranchOptions, branchShort) {
        rawBranchOptions.firstOrNull { shortBranchLabel(it) == branchShort } ?: branchShort
    }
    val semesterOptions = remember(availableCourses, program, branchShort) {
        availableCourses
            .filter { c ->
                val progMatches = program.isBlank() || c.program?.replace(".", "-").equals(program.replace(".", "-"), ignoreCase = true)
                val branchMatches = branchShort.isBlank() || shortBranchLabel(c.department.orEmpty()).equals(branchShort, ignoreCase = true)
                progMatches && branchMatches
            }
            .mapNotNull { c -> c.semester?.filter { it.isDigit() }?.toIntOrNull()?.let { "Semester $it" } }
            .distinct()
            .sortedBy { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 99 }
    }

    LaunchedEffect(programOptions) {
        if (program !in programOptions) program = programOptions.firstOrNull().orEmpty()
    }
    LaunchedEffect(branchShortOptions) {
        if (branchShort !in branchShortOptions) branchShort = branchShortOptions.firstOrNull().orEmpty()
    }
    LaunchedEffect(semesterOptions) {
        if (semester !in semesterOptions) semester = semesterOptions.firstOrNull().orEmpty()
    }

    // Keep drag bounds map in sync with current savedLists
    LaunchedEffect(savedLists) {
        val validIds = savedLists.map { it.id }.toSet()
        dragState.itemBounds.keys.retainAll(validIds)
        dragState.itemSnapshotById.keys.retainAll(validIds)
        savedLists.forEach { dragState.itemSnapshotById[it.id] = it }
    }

    val canProceed = program.isNotBlank() && semester.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassDropdownField(
                label = "Course",
                selectedValue = program,
                options = programOptions,
                onSelect = { program = it },
                placeholder = if (programOptions.isEmpty()) "Loading…" else "Course",
                modifier = Modifier.weight(1f),
                scrollable = false
            )

            GlassDropdownField(
                label = "Branch",
                selectedValue = branchShort,
                options = branchShortOptions,
                onSelect = { branchShort = it },
                placeholder = if (branchShortOptions.isEmpty()) "Branch" else "Select Branch",
                modifier = Modifier.weight(1f),
                scrollable = false
            )
        }

        GlassDropdownField(
            label = "Semester",
            selectedValue = semester,
            options = semesterOptions,
            onSelect = { semester = it },
            placeholder = if (semesterOptions.isEmpty()) "Select Branch First" else "Select Semester",
            modifier = Modifier.fillMaxWidth(),
            scrollable = semesterOptions.size > 5,
            maxDropdownHeight = 232.dp
        )

        // Plain "Add list" trigger to the left of the "View Students" pill (matching Manual + Start Attendance)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val addInteraction = remember { MutableInteractionSource() }
            Text(
                text = "Add list",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (canProceed) colors.textPrimary else colors.textMuted.copy(alpha = 0.55f),
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .then(
                        if (canProceed) {
                            Modifier.clickable(
                                interactionSource = addInteraction,
                                indication = null
                            ) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                showAddListDialog = true
                            }
                        } else {
                            Modifier
                        }
                    )
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            )

            GlassGlowButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onViewStudents(
                        program,
                        resolvedDepartment,
                        semester,
                        null,
                        ""
                    )
                },
                enabled = canProceed,
                fillMaxWidth = true,
                minHeight = 52.dp,
                shape = RoundedCornerShape(28.dp),
                glowColor = accent,
                glowActive = canProceed,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "View Students",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (canProceed) colors.textPrimary else colors.textMuted
                )
            }
        }

        // "My lists" saved shortcuts / checklists section
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "My lists",
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        if (savedLists.isEmpty()) {
            Text(
                text = "No saved lists yet",
                fontSize = 13.sp,
                color = colors.textMuted,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                savedLists.forEach { listItem ->
                    val isDetached = dragState.floatingList?.id == listItem.id ||
                        listItem.id in dragState.dismissedCardIds
                    val isMergeTarget = dragState.isDraggingCard &&
                        dragState.mergeTargetList?.id == listItem.id
                    val bounds = remember(listItem.id) {
                        dragState.itemBounds.getOrPut(listItem.id) { SavedListLayoutBounds() }
                    }

                    val targetScale by animateFloatAsState(
                        targetValue = if (isMergeTarget) 1.03f else 1f,
                        animationSpec = tween(durationMillis = 120),
                        label = "saved_list_merge_target_scale"
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = targetScale
                                scaleY = targetScale
                            }
                            .onGloballyPositioned { coords ->
                                bounds.posInRoot = coords.positionInRoot()
                                bounds.size = coords.size
                            }
                            .pointerInput(listItem.id, dropZoneCenterY) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(
                                        requireUnconsumed = false,
                                        pass = PointerEventPass.Initial
                                    )
                                    if (dragState.floatingList != null) return@awaitEachGesture

                                    val holdMs = 260L
                                    val maxPreHoldSlopPx = 12.dp.toPx()
                                    val minUpwardTravelPx = 48.dp.toPx()
                                    val startTimeMs = System.currentTimeMillis()
                                    var aborted = false

                                    while (System.currentTimeMillis() - startTimeMs < holdMs) {
                                        val remainingMs = (holdMs - (System.currentTimeMillis() - startTimeMs)).coerceAtLeast(1L)
                                        val event = withTimeoutOrNull(remainingMs) {
                                            awaitPointerEvent(PointerEventPass.Initial)
                                        } ?: break
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change == null || !change.pressed) {
                                            aborted = true
                                            break
                                        }
                                        if ((change.position - down.position).getDistance() > maxPreHoldSlopPx) {
                                            aborted = true
                                            break
                                        }
                                    }

                                    if (aborted || dragState.floatingList != null) return@awaitEachGesture

                                    down.consume()
                                    dragState.cardTopLeftInRoot = bounds.posInRoot
                                    dragState.cardSize = bounds.size
                                    dragState.floatingList = listItem
                                    dragState.isDraggingCard = true
                                    dragState.inDropZone = false
                                    dragState.mergeTargetList = null
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)

                                    var currentDrag = Offset.Zero
                                    val startCenterX = bounds.posInRoot.x + bounds.size.width * 0.5f
                                    val startCenterY = bounds.posInRoot.y + bounds.size.height * 0.5f

                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) {
                                                change.consume()
                                                break
                                            }
                                            val delta = change.positionChange()
                                            change.consume()
                                            if (delta != Offset.Zero) {
                                                currentDrag = Offset(
                                                    x = (currentDrag.x + delta.x).coerceIn(-180f, 180f),
                                                    y = currentDrag.y + delta.y
                                                )
                                                val targetDrag = currentDrag
                                                dragState.overlayScope.launch {
                                                    dragState.dragOffset.snapTo(targetDrag)
                                                }

                                                val currentCenter = Offset(
                                                    x = startCenterX + targetDrag.x,
                                                    y = startCenterY + targetDrag.y
                                                )
                                                val insideDelete = currentCenter.y <= dropZoneCenterY &&
                                                    targetDrag.y <= -minUpwardTravelPx

                                                val candidateMerge = if (!insideDelete) {
                                                    dragState.itemBounds.entries
                                                        .firstOrNull { (otherId, otherBounds) ->
                                                            otherId != listItem.id && otherBounds.containsPoint(currentCenter)
                                                        }
                                                        ?.key
                                                        ?.let { dragState.itemSnapshotById[it] }
                                                } else {
                                                    null
                                                }

                                                if (insideDelete != dragState.inDropZone ||
                                                    candidateMerge?.id != dragState.mergeTargetList?.id
                                                ) {
                                                    dragState.inDropZone = insideDelete
                                                    dragState.mergeTargetList = candidateMerge
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                            }
                                        }
                                    } finally {
                                        val shouldDelete = dragState.inDropZone
                                        val mergeTarget = dragState.mergeTargetList
                                        dragState.isDraggingCard = false
                                        dragState.inDropZone = false
                                        dragState.mergeTargetList = null

                                        if (shouldDelete) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            dragState.dismissedCardIds = dragState.dismissedCardIds + listItem.id
                                            latestDeleteList(listItem.id)
                                            dragState.overlayScope.launch {
                                                try {
                                                    dragState.dismissProgress.snapTo(0f)
                                                    dragState.dismissProgress.animateTo(
                                                        targetValue = 1f,
                                                        animationSpec = tween(
                                                            durationMillis = 220,
                                                            easing = FastOutSlowInEasing
                                                        )
                                                    )
                                                } finally {
                                                    if (dragState.floatingList?.id == listItem.id) {
                                                        dragState.floatingList = null
                                                        dragState.dragOffset.snapTo(Offset.Zero)
                                                        dragState.dismissProgress.snapTo(0f)
                                                    }
                                                    delay(100L)
                                                    dragState.dismissedCardIds = dragState.dismissedCardIds - listItem.id
                                                }
                                            }
                                        } else {
                                            if (mergeTarget != null) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                pendingCombinePair = listItem to mergeTarget
                                            }
                                            dragState.overlayScope.launch {
                                                try {
                                                    dragState.dragOffset.animateTo(
                                                        targetValue = Offset.Zero,
                                                        animationSpec = spring(
                                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                                            stiffness = Spring.StiffnessMedium
                                                        )
                                                    )
                                                } finally {
                                                    if (dragState.floatingList?.id == listItem.id) {
                                                        dragState.floatingList = null
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            .alpha(if (isDetached) 0f else 1f)
                    ) {
                        SavedListCardContent(
                            listItem = listItem,
                            interactive = dragState.floatingList == null,
                            isMergeTarget = isMergeTarget,
                            accent = accent,
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onOpenSavedList(listItem)
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showAddListDialog) {
        StudentListNameDialog(
            title = "Add list",
            initialName = "",
            accent = accent,
            onSave = { listName ->
                onAddSavedList(
                    listName,
                    program,
                    resolvedDepartment,
                    semester,
                    null,
                    null
                )
                showAddListDialog = false
            },
            onDismiss = { showAddListDialog = false }
        )
    }

    val mergePair = pendingCombinePair
    if (mergePair != null) {
        val (first, second) = mergePair
        StudentListNameDialog(
            title = "Combine lists",
            initialName = "${first.name} + ${second.name}",
            accent = accent,
            onSave = { combinedName ->
                onCombineSavedLists(combinedName, first, second)
                pendingCombinePair = null
            },
            onDismiss = { pendingCombinePair = null }
        )
    }
}

@Composable
internal fun SavedListCardContent(
    listItem: SavedStudentList,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    isMergeTarget: Boolean = false,
    accent: Color = AppTheme.colors.featureStudents,
    onClick: (() -> Unit)? = null
) {
    val colors = AppTheme.colors
    val subtitle = formatSavedListSubtitle(listItem)

    GlassSurface(
        shape = RoundedCornerShape(28.dp),
        border = if (isMergeTarget) BorderStroke(1.5.dp, accent.copy(alpha = 0.85f)) else null,
        onClick = if (interactive) onClick else null,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isMergeTarget) Modifier.background(accent.copy(alpha = 0.14f))
                    else Modifier
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = listItem.name,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 12.sp,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textMuted.copy(alpha = 0.6f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun StudentListNameDialog(
    title: String,
    initialName: String,
    accent: Color,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = AppTheme.colors
    var listName by remember(initialName) { mutableStateOf(initialName) }
    val trimmed = listName.trim()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        com.college.core.ui.components.DialogDimEffect(0.28f)

        GlassSurface(
            shape = RoundedCornerShape(28.dp),
            frosted = true,
            backdropBlur = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )

                OutlinedTextField(
                    value = listName,
                    onValueChange = { listName = it },
                    singleLine = true,
                    placeholder = { Text("Enter list name", fontSize = 14.sp) },
                    shape = RoundedCornerShape(18.dp),
                    colors = appTextFieldColors(
                        glass = true,
                        focusedBorderColor = accent.copy(alpha = 0.70f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = colors.textSecondary)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    GlassGlowButton(
                        onClick = { if (trimmed.isNotEmpty()) onSave(trimmed) },
                        enabled = trimmed.isNotEmpty(),
                        minHeight = 40.dp,
                        shape = CircleShape,
                        glowColor = accent,
                        glowActive = trimmed.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = "Save",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (trimmed.isNotEmpty()) colors.textPrimary else colors.textMuted
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeacherStudentChecklistView(
    savedList: SavedStudentList,
    students: List<TeacherStudentSummaryItem>,
    isLoading: Boolean,
    errorMessage: String?,
    sortOption: TeacherStudentSortOption,
    accent: Color,
    onSelectSortOption: (TeacherStudentSortOption) -> Unit,
    onToggleStudentTick: (String) -> Unit,
    onToggleColumnState: (columnId: String, studentId: String) -> Unit,
    onExportList: () -> Unit,
    onRetry: () -> Unit
) {
    val view = LocalView.current
    val colors = AppTheme.colors
    var searchQuery by remember { mutableStateOf("") }
    var showSortDialog by remember { mutableStateOf(false) }

    val isCombined = savedList.isCombinedList()
    val columns = remember(savedList) { savedList.effectiveColumns() }
    val activeSortOption = if (isCombined) sortOption else TeacherStudentSortOption.ROLL_ASC

    val orderedStudents = remember(students, searchQuery, activeSortOption) {
        val sorted = sortTeacherStudents(students, activeSortOption)
        val q = searchQuery.trim()
        if (q.isEmpty()) sorted
        else sorted.filter { st ->
            st.name.contains(q, ignoreCase = true) ||
                (st.rollNumber?.contains(q, ignoreCase = true) == true)
        }
    }

    val tickedCount = remember(students, savedList.checkedStudentIds) {
        val set = savedList.checkedIdSet()
        students.count { it.studentId in set }
    }
    val isSortActive = sortOption != TeacherStudentSortOption.ROLL_ASC
    val skeletonPulse = if (isLoading && students.isEmpty()) rememberStudentSkeletonPulse() else 0f
    val frostedCtrl = LocalFrostedBackdropController.current
    val checklistListState = rememberLazyListState()
    LaunchedEffect(checklistListState, frostedCtrl) {
        if (frostedCtrl == null) return@LaunchedEffect
        snapshotFlow { checklistListState.firstVisibleItemIndex to checklistListState.firstVisibleItemScrollOffset }.collect {
            frostedCtrl.notifyScrollChanged()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = checklistListState,
            modifier = Modifier
                .fillMaxSize()
                .recordFrostedScrollBackdrop(frostedCtrl)
                .verticalEdgeFade(topEdgeHeight = 16.dp, bottomEdgeHeight = 56.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 84.dp)
        ) {
            if (isCombined) {
                item(key = "checklist_sort_bar") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TeacherStudentSortPill(
                            isSortActive = isSortActive,
                            accent = accent,
                            onClick = { showSortDialog = true }
                        )
                        if (students.isNotEmpty()) {
                            Text(
                                text = "Export",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textSecondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .oneUiSpringClickable(pressScale = 0.93f) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        onExportList()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            } else if (students.isNotEmpty()) {
                item(key = "checklist_header_bar") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$tickedCount / ${students.size}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textSecondary
                        )

                        Text(
                            text = "Export",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .oneUiSpringClickable(pressScale = 0.93f) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onExportList()
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (isLoading && students.isEmpty()) {
                val skeletonCount = 7
                items(skeletonCount, key = { "checklist_skel_$it" }) { idx ->
                    TeacherStudentSkeletonRow(
                        index = idx,
                        totalCount = skeletonCount,
                        pulse = skeletonPulse,
                        showChipPlaceholders = isCombined
                    )
                }
            } else if (!errorMessage.isNullOrBlank() && students.isEmpty()) {
                item(key = "checklist_error") {
                    GlassSurface(
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = errorMessage,
                                fontSize = 14.sp,
                                color = colors.textSecondary
                            )
                            GlassGlowButton(
                                onClick = onRetry,
                                glowColor = accent
                            ) {
                                Text(
                                    text = "Retry",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                            }
                        }
                    }
                }
            } else if (orderedStudents.isEmpty()) {
                item(key = "checklist_empty") {
                    GlassSurface(
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp, horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (students.isEmpty()) {
                                    "No enrolled students found for this class."
                                } else {
                                    "No students match \"$searchQuery\""
                                },
                                fontSize = 14.sp,
                                color = colors.textSecondary
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = orderedStudents,
                    key = { _, st -> st.studentId }
                ) { index, student ->
                    val roll = student.rollNumber?.takeIf { it.isNotBlank() } ?: student.bleDeviceId
                    val shortRoll = getRollNumberTwoDigits(roll)

                    if (!isCombined) {
                        val markState = savedList.stateFor(student.studentId)
                        val statusColor = when (markState) {
                            ChecklistMarkState.TICKED -> colors.successGreen
                            ChecklistMarkState.MARKED -> colors.dangerRed
                            ChecklistMarkState.UNMARKED -> null
                        }

                        GlassSurface(
                            shape = connectedCardSliceShape(index, orderedStudents.size, 28.dp),
                            sliceEdge = connectedSliceEdge(index, orderedStudents.size),
                            sliceCornerRadius = 28.dp,
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onToggleStudentTick(student.studentId)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (index > 0) {
                                    AppDivider(glass = true, startIndent = 64.dp)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (statusColor != null) Modifier.glassStatusAccent(statusColor)
                                            else Modifier
                                        )
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    GlassSurface(
                                        shape = CircleShape,
                                        nested = true,
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = shortRoll,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                color = colors.textPrimary
                                            )
                                        }
                                    }

                                    Text(
                                        text = student.name,
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )

                                    when (markState) {
                                        ChecklistMarkState.TICKED -> {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "Ticked",
                                                tint = colors.successGreen,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                        ChecklistMarkState.MARKED -> {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Marked",
                                                tint = colors.dangerRed,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                        ChecklistMarkState.UNMARKED -> Unit
                                    }
                                }
                            }
                        }
                    } else {
                        GlassSurface(
                            shape = connectedCardSliceShape(index, orderedStudents.size, 28.dp),
                            sliceEdge = connectedSliceEdge(index, orderedStudents.size),
                            sliceCornerRadius = 28.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (index > 0) {
                                    AppDivider(glass = true, startIndent = 64.dp)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    GlassSurface(
                                        shape = CircleShape,
                                        nested = true,
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = shortRoll,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                color = colors.textPrimary
                                            )
                                        }
                                    }

                                    Text(
                                        text = student.name,
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                FlowRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 64.dp, end = 14.dp, bottom = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    columns.forEach { col ->
                                        val colState = col.stateFor(student.studentId)
                                        val colStatusColor = when (colState) {
                                            ChecklistMarkState.TICKED -> colors.successGreen
                                            ChecklistMarkState.MARKED -> colors.dangerRed
                                            ChecklistMarkState.UNMARKED -> null
                                        }

                                        GlassSurface(
                                            shape = RoundedCornerShape(14.dp),
                                            nested = true,
                                            border = colStatusColor?.let { BorderStroke(1.dp, it.copy(alpha = 0.65f)) },
                                            onClick = {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                onToggleColumnState(col.id, student.studentId)
                                            }
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .then(
                                                        colStatusColor?.let {
                                                            Modifier
                                                                .background(it.copy(alpha = 0.16f))
                                                                .glassStatusAccent(it)
                                                        } ?: Modifier
                                                    )
                                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = col.name,
                                                    fontSize = 12.sp,
                                                    fontWeight = if (colState != ChecklistMarkState.UNMARKED) {
                                                        FontWeight.SemiBold
                                                    } else {
                                                        FontWeight.Medium
                                                    },
                                                    color = when (colState) {
                                                        ChecklistMarkState.TICKED -> colors.textPrimary
                                                        ChecklistMarkState.MARKED -> colors.dangerRed
                                                        ChecklistMarkState.UNMARKED -> colors.textSecondary
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        AppSearchPill(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = "Search students",
            modifier = Modifier.align(Alignment.BottomCenter),
            glass = true
        )
    }

    if (showSortDialog) {
        TeacherStudentSortDialog(
            selectedOption = sortOption,
            accent = accent,
            onSelect = {
                onSelectSortOption(it)
                showSortDialog = false
            },
            onDismiss = { showSortDialog = false }
        )
    }
}

@Composable
private fun TeacherStudentRosterList(
    students: List<TeacherStudentSummaryItem>,
    isLoading: Boolean,
    errorMessage: String?,
    sortOption: TeacherStudentSortOption,
    accent: Color,
    onSelectSortOption: (TeacherStudentSortOption) -> Unit,
    onRetry: () -> Unit,
    onSelectStudent: (TeacherStudentSummaryItem) -> Unit
) {
    val view = LocalView.current
    var searchQuery by remember { mutableStateOf("") }
    var showSortDialog by remember { mutableStateOf(false) }

    val filteredSorted = remember(students, searchQuery, sortOption) {
        val q = searchQuery.trim()
        val filtered = if (q.isEmpty()) {
            students
        } else {
            students.filter { st ->
                st.name.contains(q, ignoreCase = true) ||
                    (st.rollNumber?.contains(q, ignoreCase = true) == true)
            }
        }
        sortTeacherStudents(filtered, sortOption)
    }

    val isSortActive = sortOption != TeacherStudentSortOption.ROLL_ASC
    val skeletonPulse = if (isLoading && students.isEmpty()) rememberStudentSkeletonPulse() else 0f
    val frostedCtrl = LocalFrostedBackdropController.current
    val rosterListState = rememberLazyListState()
    LaunchedEffect(rosterListState, frostedCtrl) {
        if (frostedCtrl == null) return@LaunchedEffect
        snapshotFlow { rosterListState.firstVisibleItemIndex to rosterListState.firstVisibleItemScrollOffset }.collect {
            frostedCtrl.notifyScrollChanged()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = rosterListState,
            modifier = Modifier
                .fillMaxSize()
                .recordFrostedScrollBackdrop(frostedCtrl)
                .verticalEdgeFade(topEdgeHeight = 16.dp, bottomEdgeHeight = 56.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 84.dp)
        ) {
            item(key = "students_controls_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TeacherStudentSortPill(
                        isSortActive = isSortActive,
                        accent = accent,
                        onClick = { showSortDialog = true }
                    )
                }
            }

            if (isLoading && students.isEmpty()) {
                val skeletonCount = 7
                items(skeletonCount, key = { "students_skel_$it" }) { idx ->
                    TeacherStudentSkeletonRow(
                        index = idx,
                        totalCount = skeletonCount,
                        pulse = skeletonPulse,
                        showChipPlaceholders = false
                    )
                }
            } else if (!errorMessage.isNullOrBlank() && students.isEmpty()) {
                item(key = "students_error") {
                    GlassSurface(
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = errorMessage,
                                fontSize = 14.sp,
                                color = AppTheme.colors.textSecondary
                            )
                            GlassGlowButton(
                                onClick = onRetry,
                                glowColor = accent
                            ) {
                                Text(
                                    text = "Retry",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppTheme.colors.textPrimary
                                )
                            }
                        }
                    }
                }
            } else if (filteredSorted.isEmpty()) {
                item(key = "students_empty") {
                    GlassSurface(
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp, horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (students.isEmpty()) {
                                    "No enrolled students found for this class."
                                } else {
                                    "No students match \"$searchQuery\""
                                },
                                fontSize = 14.sp,
                                color = AppTheme.colors.textSecondary
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = filteredSorted,
                    key = { _, st -> st.studentId }
                ) { index, student ->
                    val roll = student.rollNumber?.takeIf { it.isNotBlank() } ?: student.bleDeviceId
                    val shortRoll = getRollNumberTwoDigits(roll)

                    val rowInteraction = remember { MutableInteractionSource() }
                    val rowPressed by rememberLatchedPressedState(rowInteraction)
                    val badgeScale by animateFloatAsState(
                        targetValue = if (rowPressed) 1.10f else 1f,
                        animationSpec = OneUiPressSpring,
                        label = "student_row_badge_scale"
                    )

                    GlassSurface(
                        shape = connectedCardSliceShape(index, filteredSorted.size, 28.dp),
                        sliceEdge = connectedSliceEdge(index, filteredSorted.size),
                        sliceCornerRadius = 28.dp,
                        interactionSource = rowInteraction,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSelectStudent(student)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (index > 0) {
                                AppDivider(glass = true, startIndent = 64.dp)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                GlassSurface(
                                    shape = CircleShape,
                                    nested = true,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .graphicsLayer {
                                            scaleX = badgeScale
                                            scaleY = badgeScale
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = shortRoll,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            color = AppTheme.colors.textPrimary
                                        )
                                    }
                                }

                                Text(
                                    text = student.name,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )

                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = AppTheme.colors.textMuted.copy(alpha = 0.6f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        AppSearchPill(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = "Search students",
            modifier = Modifier.align(Alignment.BottomCenter),
            glass = true
        )
    }

    if (showSortDialog) {
        TeacherStudentSortDialog(
            selectedOption = sortOption,
            accent = accent,
            onSelect = {
                onSelectSortOption(it)
                showSortDialog = false
            },
            onDismiss = { showSortDialog = false }
        )
    }
}

@Composable
private fun TeacherStudentSortPill(
    isSortActive: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    GlassSurface(
        shape = RoundedCornerShape(20.dp),
        onClick = onClick,
        border = if (isSortActive) BorderStroke(1.dp, accent.copy(alpha = 0.68f)) else null
    ) {
        Box(
            modifier = Modifier
                .then(
                    if (isSortActive) {
                        Modifier
                            .background(accent.copy(alpha = 0.22f))
                            .drawBehind {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(accent.copy(alpha = 0.35f), Color.Transparent),
                                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                                        radius = size.maxDimension * 0.85f
                                    )
                                )
                            }
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 16.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Sort by:",
                fontSize = 12.5.sp,
                fontWeight = if (isSortActive) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isSortActive) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary
            )
        }
    }
}

@Composable
private fun rememberStudentSkeletonPulse(): Float {
    val transition = rememberInfiniteTransition(label = "students_list_skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.30f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "students_list_skeleton_alpha"
    )
    return pulse
}

@Composable
private fun TeacherStudentSkeletonRow(
    index: Int,
    totalCount: Int,
    pulse: Float,
    showChipPlaceholders: Boolean
) {
    val nameFraction = when (index % 3) {
        0 -> 0.62f
        1 -> 0.48f
        else -> 0.56f
    }
    GlassSurface(
        shape = connectedCardSliceShape(index, totalCount, 28.dp),
        sliceEdge = connectedSliceEdge(index, totalCount),
        sliceCornerRadius = 28.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (index > 0) {
                AppDivider(glass = true, startIndent = 64.dp)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .alpha(pulse)
                        .background(
                            AppTheme.colors.textSecondary.copy(alpha = 0.22f),
                            CircleShape
                        )
                )
                Box(
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(nameFraction)
                            .height(14.dp)
                            .alpha(pulse)
                            .background(
                                AppTheme.colors.textSecondary.copy(alpha = 0.25f),
                                RoundedCornerShape(7.dp)
                            )
                    )
                }
            }
            if (showChipPlaceholders) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 64.dp, end = 14.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    repeat(2) { chipIdx ->
                        Box(
                            modifier = Modifier
                                .width(if (chipIdx == 0) 74.dp else 64.dp)
                                .height(24.dp)
                                .alpha(pulse)
                                .background(
                                    AppTheme.colors.textSecondary.copy(alpha = 0.18f),
                                    RoundedCornerShape(12.dp)
                                )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TeacherStudentSortDialog(
    selectedOption: TeacherStudentSortOption,
    accent: Color,
    onSelect: (TeacherStudentSortOption) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = AppTheme.colors
    val options = remember { TeacherStudentSortOption.entries }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        com.college.core.ui.components.DialogDimEffect(0.28f)

        GlassSurface(
            shape = RoundedCornerShape(28.dp),
            frosted = true,
            backdropBlur = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Sort students",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    options.forEachIndexed { index, opt ->
                        val isActive = opt == selectedOption
                        GlassSurface(
                            shape = connectedCardSliceShape(index, options.size, 28.dp),
                            sliceEdge = connectedSliceEdge(index, options.size),
                            sliceCornerRadius = 28.dp,
                            nested = true,
                            onClick = { onSelect(opt) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (index > 0) AppDivider(glass = true, startIndent = 16.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (isActive) Modifier.background(accent.copy(alpha = 0.16f))
                                            else Modifier
                                        )
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = opt.label,
                                        fontSize = 14.5.sp,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isActive) accent else colors.textPrimary
                                    )
                                    if (isActive) {
                                        Text(
                                            text = "✓",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = accent
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = colors.textSecondary)
                    }
                }
            }
        }
    }
}
