package com.college.feature.attendance

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.college.core.ui.components.AppDivider
import com.college.core.ui.components.AppSearchPill
import com.college.core.ui.components.GlassDropdownField
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.OneUiPressSpring
import com.college.core.ui.components.appTextFieldColors
import com.college.core.ui.components.connectedCardSliceShape
import com.college.core.ui.components.connectedSliceEdge
import com.college.core.ui.components.rememberLatchedPressedState
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import com.college.feature.attendance.network.CourseResponse
import com.college.feature.attendance.network.SavedStudentList
import com.college.feature.attendance.network.StudentHeatmapResponse
import com.college.feature.attendance.network.TeacherStudentSummaryItem
import com.college.feature.attendance.viewmodel.TeacherStudentSortOption
import com.college.feature.attendance.viewmodel.sortTeacherStudents
import kotlin.math.roundToInt

private enum class TeacherStudentsStage {
    PICKER,
    CHECKLIST,
    ROSTER,
    HEATMAP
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

@Composable
internal fun TeacherStudentsView(
    availableCourses: List<CourseResponse>,
    initialProgram: String,
    initialDepartment: String,
    initialSemester: String,
    showRoster: Boolean,
    savedLists: List<SavedStudentList>,
    activeSavedList: SavedStudentList?,
    students: List<TeacherStudentSummaryItem>,
    isLoadingStudents: Boolean,
    studentsError: String?,
    sortOption: TeacherStudentSortOption,
    selectedStudent: TeacherStudentSummaryItem?,
    studentHeatmap: StudentHeatmapResponse?,
    isLoadingHeatmap: Boolean,
    heatmapError: String?,
    onSelectSortOption: (TeacherStudentSortOption) -> Unit,
    onLoadStudents: (program: String, department: String, semester: String) -> Unit,
    onAddSavedList: (name: String, program: String, department: String, semester: String) -> Unit,
    onDeleteSavedList: (id: String) -> Unit,
    onOpenSavedList: (SavedStudentList) -> Unit,
    onToggleSavedListTick: (String) -> Unit,
    onSetAllSavedListTicked: (Boolean) -> Unit,
    onRetrySavedListStudents: () -> Unit,
    onRetryStudents: () -> Unit,
    onSelectStudent: (TeacherStudentSummaryItem) -> Unit,
    onRetryStudentHeatmap: () -> Unit,
    onSnapHeaderUp: () -> Boolean = { false }
) {
    val accent = AppTheme.colors.featureStudents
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
                        accent = accent,
                        onToggleStudentTick = onToggleSavedListTick,
                        onSetAllTicked = onSetAllSavedListTicked,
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
                    accent = accent,
                    onViewStudents = onLoadStudents,
                    onOpenSavedList = onOpenSavedList,
                    onAddSavedList = onAddSavedList,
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
    accent: Color,
    onViewStudents: (program: String, department: String, semester: String) -> Unit,
    onOpenSavedList: (SavedStudentList) -> Unit,
    onAddSavedList: (name: String, program: String, department: String, semester: String) -> Unit,
    onDeleteSavedList: (id: String) -> Unit,
    onSnapHeaderUp: () -> Boolean
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val colors = AppTheme.colors

    var program by remember { mutableStateOf(initialProgram) }
    var branch by remember { mutableStateOf(initialDepartment) }
    var semester by remember { mutableStateOf(initialSemester) }
    var showAddListDialog by remember { mutableStateOf(false) }

    // Hold-and-drag-to-top delete state for "My lists"
    var containerRootTopY by remember { mutableFloatStateOf(0f) }
    var draggedList by remember { mutableStateOf<SavedStudentList?>(null) }
    var dragCurrentTopInContainerPx by remember { mutableFloatStateOf(0f) }
    var draggedWidthPx by remember { mutableIntStateOf(0) }
    var isOverDeleteZone by remember { mutableStateOf(false) }
    val dropZoneThresholdPx = with(density) { 84.dp.toPx() }
    val latestDeleteList by rememberUpdatedState(onDeleteSavedList)

    val programOptions = remember(availableCourses) {
        availableCourses.mapNotNull { it.program?.replace(".", "-")?.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }
    val branchOptions = remember(availableCourses, program) {
        availableCourses
            .filter { c ->
                program.isBlank() || c.program?.replace(".", "-").equals(program.replace(".", "-"), ignoreCase = true)
            }
            .mapNotNull { it.department?.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }
    val semesterOptions = remember(availableCourses, program, branch) {
        availableCourses
            .filter { c ->
                val progMatches = program.isBlank() || c.program?.replace(".", "-").equals(program.replace(".", "-"), ignoreCase = true)
                val branchMatches = branch.isBlank() || c.department.equals(branch, ignoreCase = true)
                progMatches && branchMatches
            }
            .mapNotNull { c -> c.semester?.filter { it.isDigit() }?.toIntOrNull()?.let { "Semester $it" } }
            .distinct()
            .sortedBy { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 99 }
    }

    LaunchedEffect(programOptions) {
        if (program !in programOptions) program = programOptions.firstOrNull().orEmpty()
    }
    LaunchedEffect(branchOptions) {
        if (branch !in branchOptions) branch = branchOptions.firstOrNull().orEmpty()
    }
    LaunchedEffect(semesterOptions) {
        if (semester !in semesterOptions) semester = semesterOptions.firstOrNull().orEmpty()
    }

    val canProceed = program.isNotBlank() && semester.isNotBlank()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                containerRootTopY = coords.positionInRoot().y
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            GlassDropdownField(
                label = "Course",
                selectedValue = program,
                options = programOptions,
                onSelect = { program = it },
                placeholder = if (programOptions.isEmpty()) "Loading courses…" else "Select Course",
                modifier = Modifier.fillMaxWidth(),
                scrollable = false
            )

            GlassDropdownField(
                label = "Branch",
                selectedValue = branch,
                options = branchOptions,
                onSelect = { branch = it },
                placeholder = if (branchOptions.isEmpty()) "Select Course First" else "Select Branch",
                modifier = Modifier.fillMaxWidth(),
                scrollable = false
            )

            GlassDropdownField(
                label = "Semester",
                selectedValue = semester,
                options = semesterOptions,
                onSelect = { semester = it },
                placeholder = if (semesterOptions.isEmpty()) "Select Branch First" else "Select Semester",
                modifier = Modifier.fillMaxWidth(),
                scrollable = semesterOptions.size > 4,
                onBeforeExpand = onSnapHeaderUp
            )

            Spacer(modifier = Modifier.height(6.dp))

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
                        onViewStudents(program, branch, semester)
                    },
                    enabled = canProceed,
                    fillMaxWidth = true,
                    minHeight = 52.dp,
                    shape = RoundedCornerShape(22.dp),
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

            // "My lists" saved shortcuts section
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
                Column(modifier = Modifier.fillMaxWidth()) {
                    savedLists.forEachIndexed { index, listItem ->
                        var itemRootTopY by remember { mutableFloatStateOf(0f) }
                        var itemWidthPx by remember { mutableIntStateOf(0) }
                        val latestItemTop by rememberUpdatedState(itemRootTopY)
                        val latestContainerTop by rememberUpdatedState(containerRootTopY)
                        val latestItemWidth by rememberUpdatedState(itemWidthPx)

                        val isBeingDragged = draggedList?.id == listItem.id
                        val checkedCount = listItem.checkedIdSet().size
                        val classTag = formatTeacherStudentsClassHeading(
                            program = listItem.program,
                            department = listItem.department,
                            semester = listItem.semester
                        )
                        val listSubtitle = if (checkedCount > 0 && classTag.isNotBlank()) {
                            "$checkedCount ticked · $classTag"
                        } else if (checkedCount > 0) {
                            "$checkedCount ticked"
                        } else {
                            classTag
                        }

                        GlassSurface(
                            shape = connectedCardSliceShape(index, savedLists.size, 22.dp),
                            sliceEdge = connectedSliceEdge(index, savedLists.size),
                            sliceCornerRadius = 22.dp,
                            onClick = {
                                if (draggedList == null) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onOpenSavedList(listItem)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (isBeingDragged) 0.25f else 1f)
                                .onGloballyPositioned { coords ->
                                    itemRootTopY = coords.positionInRoot().y
                                    itemWidthPx = coords.size.width
                                }
                                .pointerInput(listItem.id) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                            val startTop = latestItemTop - latestContainerTop
                                            draggedList = listItem
                                            dragCurrentTopInContainerPx = startTop
                                            draggedWidthPx = latestItemWidth
                                            isOverDeleteZone = startTop <= dropZoneThresholdPx
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragCurrentTopInContainerPx += dragAmount.y
                                            val nowOver = dragCurrentTopInContainerPx <= dropZoneThresholdPx
                                            if (nowOver != isOverDeleteZone) {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                isOverDeleteZone = nowOver
                                            }
                                        },
                                        onDragEnd = {
                                            val shouldDelete = isOverDeleteZone
                                            val target = draggedList
                                            draggedList = null
                                            isOverDeleteZone = false
                                            if (shouldDelete && target != null) {
                                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                latestDeleteList(target.id)
                                            }
                                        },
                                        onDragCancel = {
                                            draggedList = null
                                            isOverDeleteZone = false
                                        }
                                    )
                                }
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (index > 0) AppDivider(glass = true, startIndent = 16.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 13.dp),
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
                                        if (listSubtitle.isNotBlank()) {
                                            Text(
                                                text = listSubtitle,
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
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }

        // Floating top delete drop zone shown while dragging a saved list
        AnimatedVisibility(
            visible = draggedList != null,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
        ) {
            val danger = colors.dangerRed
            GlassSurface(
                shape = RoundedCornerShape(22.dp),
                frosted = true,
                backdropBlur = true,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isOverDeleteZone) danger.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.25f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .then(
                            if (isOverDeleteZone) Modifier.background(danger.copy(alpha = 0.22f))
                            else Modifier
                        )
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete",
                        tint = if (isOverDeleteZone) danger else colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (isOverDeleteZone) "Release to delete" else "Drag to top to delete",
                        fontSize = 13.sp,
                        fontWeight = if (isOverDeleteZone) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (isOverDeleteZone) danger else colors.textPrimary
                    )
                }
            }
        }

        // Floating dragged copy of the held saved list
        val floatingItem = draggedList
        if (floatingItem != null) {
            val itemWidthDp = with(density) { draggedWidthPx.toDp() }
            val danger = colors.dangerRed
            GlassSurface(
                shape = RoundedCornerShape(22.dp),
                frosted = true,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isOverDeleteZone) danger.copy(alpha = 0.85f) else accent.copy(alpha = 0.65f)
                ),
                modifier = Modifier
                    .then(if (draggedWidthPx > 0) Modifier.width(itemWidthDp) else Modifier.fillMaxWidth())
                    .offset { IntOffset(0, dragCurrentTopInContainerPx.roundToInt()) }
                    .graphicsLayer {
                        scaleX = 1.03f
                        scaleY = 1.03f
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isOverDeleteZone) Modifier.background(danger.copy(alpha = 0.16f))
                            else Modifier
                        )
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = floatingItem.name,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isOverDeleteZone) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = null,
                            tint = danger,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    if (showAddListDialog) {
        AddStudentListDialog(
            accent = accent,
            onSave = { listName ->
                onAddSavedList(listName, program, branch, semester)
                showAddListDialog = false
            },
            onDismiss = { showAddListDialog = false }
        )
    }
}

@Composable
private fun AddStudentListDialog(
    accent: Color,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = AppTheme.colors
    var listName by remember { mutableStateOf("") }
    val trimmed = listName.trim()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0.28f)
        }

        GlassSurface(
            shape = RoundedCornerShape(26.dp),
            frosted = true,
            backdropBlur = true,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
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
                    text = "Add list",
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

@Composable
private fun TeacherStudentChecklistView(
    savedList: SavedStudentList,
    students: List<TeacherStudentSummaryItem>,
    isLoading: Boolean,
    errorMessage: String?,
    accent: Color,
    onToggleStudentTick: (String) -> Unit,
    onSetAllTicked: (Boolean) -> Unit,
    onRetry: () -> Unit
) {
    val view = LocalView.current
    val colors = AppTheme.colors
    var searchQuery by remember { mutableStateOf("") }

    val checkedIds = remember(savedList.checkedStudentIds) { savedList.checkedIdSet() }
    val orderedStudents = remember(students, searchQuery) {
        val sorted = sortTeacherStudents(students, TeacherStudentSortOption.ROLL_ASC)
        val q = searchQuery.trim()
        if (q.isEmpty()) sorted
        else sorted.filter { st ->
            st.name.contains(q, ignoreCase = true) ||
                (st.rollNumber?.contains(q, ignoreCase = true) == true)
        }
    }
    val tickedCount = remember(students, checkedIds) {
        students.count { it.studentId in checkedIds }
    }
    val allTicked = students.isNotEmpty() && tickedCount == students.size

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .verticalEdgeFade(topEdgeHeight = 16.dp, bottomEdgeHeight = 56.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 84.dp)
        ) {
            if (students.isNotEmpty()) {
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
                            text = "$tickedCount / ${students.size} ticked",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textSecondary
                        )

                        val toggleAllInteraction = remember { MutableInteractionSource() }
                        Text(
                            text = if (allTicked) "Clear all" else "Tick all",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (allTicked) colors.textSecondary else accent,
                            modifier = Modifier
                                .clickable(
                                    interactionSource = toggleAllInteraction,
                                    indication = null
                                ) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onSetAllTicked(!allTicked)
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (isLoading && students.isEmpty()) {
                item(key = "checklist_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = accent)
                    }
                }
            } else if (!errorMessage.isNullOrBlank() && students.isEmpty()) {
                item(key = "checklist_error") {
                    GlassSurface(
                        shape = RoundedCornerShape(22.dp),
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
                        shape = RoundedCornerShape(22.dp),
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
                    val isTicked = student.studentId in checkedIds

                    GlassSurface(
                        shape = connectedCardSliceShape(index, orderedStudents.size, 22.dp),
                        sliceEdge = connectedSliceEdge(index, orderedStudents.size),
                        sliceCornerRadius = 22.dp,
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
                                    color = if (isTicked) colors.textPrimary else colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )

                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .background(
                                            color = if (isTicked) accent.copy(alpha = 0.24f) else Color.Transparent,
                                            shape = CircleShape
                                        )
                                        .border(
                                            width = 1.5.dp,
                                            color = if (isTicked) accent else colors.textMuted.copy(alpha = 0.45f),
                                            shape = CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isTicked) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Ticked",
                                            tint = accent,
                                            modifier = Modifier.size(15.dp)
                                        )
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

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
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
                    GlassSurface(
                        shape = RoundedCornerShape(20.dp),
                        onClick = { showSortDialog = true },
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
                                text = "Sort",
                                fontSize = 12.5.sp,
                                fontWeight = if (isSortActive) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (isSortActive) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary
                            )
                        }
                    }
                }
            }

            if (isLoading && students.isEmpty()) {
                item(key = "students_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = accent)
                    }
                }
            } else if (!errorMessage.isNullOrBlank() && students.isEmpty()) {
                item(key = "students_error") {
                    GlassSurface(
                        shape = RoundedCornerShape(22.dp),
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
                        shape = RoundedCornerShape(22.dp),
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
                        shape = connectedCardSliceShape(index, filteredSorted.size, 22.dp),
                        sliceEdge = connectedSliceEdge(index, filteredSorted.size),
                        sliceCornerRadius = 22.dp,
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
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0.28f)
        }

        GlassSurface(
            shape = RoundedCornerShape(26.dp),
            frosted = true,
            backdropBlur = true,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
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
                            shape = connectedCardSliceShape(index, options.size, 22.dp),
                            sliceEdge = connectedSliceEdge(index, options.size),
                            sliceCornerRadius = 22.dp,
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
