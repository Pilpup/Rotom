package com.college.feature.attendance

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.college.core.ui.components.connectedCardSliceShape
import com.college.core.ui.components.connectedSliceEdge
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import com.college.feature.attendance.network.CourseResponse
import com.college.feature.attendance.network.StudentHeatmapResponse
import com.college.feature.attendance.network.TeacherStudentSummaryItem
import com.college.feature.attendance.viewmodel.TeacherStudentSortOption
import com.college.feature.attendance.viewmodel.sortTeacherStudents

@Composable
internal fun TeacherStudentsView(
    availableCourses: List<CourseResponse>,
    initialProgram: String,
    initialDepartment: String,
    initialSemester: String,
    showRoster: Boolean,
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
    onRetryStudents: () -> Unit,
    onBackToClassPicker: () -> Unit,
    onSelectStudent: (TeacherStudentSummaryItem) -> Unit,
    onRetryStudentHeatmap: () -> Unit,
    onSnapHeaderUp: () -> Boolean = { false }
) {
    val accent = AppTheme.colors.featureStudents

    if (selectedStudent != null) {
        AttendanceHeatmapBody(
            heatmap = studentHeatmap,
            isLoading = isLoadingHeatmap,
            errorMsg = heatmapError,
            accent = accent,
            emptySessionsText = "No attendance recorded under your subjects for this class yet.",
            onRetry = onRetryStudentHeatmap,
            modifier = Modifier.fillMaxSize()
        )
        return
    }

    if (!showRoster) {
        TeacherStudentClassPicker(
            availableCourses = availableCourses,
            initialProgram = initialProgram,
            initialDepartment = initialDepartment,
            initialSemester = initialSemester,
            accent = accent,
            onViewStudents = onLoadStudents,
            onSnapHeaderUp = onSnapHeaderUp
        )
        return
    }

    TeacherStudentRosterList(
        students = students,
        isLoading = isLoadingStudents,
        errorMessage = studentsError,
        programLabel = initialProgram,
        semesterLabel = initialSemester,
        sortOption = sortOption,
        accent = accent,
        onSelectSortOption = onSelectSortOption,
        onBackToClassPicker = onBackToClassPicker,
        onRetry = onRetryStudents,
        onSelectStudent = onSelectStudent
    )
}

@Composable
private fun TeacherStudentClassPicker(
    availableCourses: List<CourseResponse>,
    initialProgram: String,
    initialDepartment: String,
    initialSemester: String,
    accent: Color,
    onViewStudents: (program: String, department: String, semester: String) -> Unit,
    onSnapHeaderUp: () -> Boolean
) {
    val view = LocalView.current
    var program by remember { mutableStateOf(initialProgram) }
    var branch by remember { mutableStateOf(initialDepartment) }
    var semester by remember { mutableStateOf(initialSemester) }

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        GlassDropdownField(
            label = "Course Program",
            selectedValue = program,
            options = programOptions,
            onSelect = { program = it },
            placeholder = if (programOptions.isEmpty()) "Loading courses…" else "Select Program",
            modifier = Modifier.fillMaxWidth(),
            scrollable = false,
            onBeforeExpand = onSnapHeaderUp
        )

        GlassDropdownField(
            label = "Branch",
            selectedValue = branch,
            options = branchOptions,
            onSelect = { branch = it },
            placeholder = if (branchOptions.isEmpty()) "Select Program First" else "Select Branch",
            modifier = Modifier.fillMaxWidth(),
            scrollable = false,
            onBeforeExpand = onSnapHeaderUp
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
            glowActive = canProceed
        ) {
            Text(
                text = "View Students",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = if (canProceed) AppTheme.colors.textPrimary else AppTheme.colors.textMuted
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun TeacherStudentRosterList(
    students: List<TeacherStudentSummaryItem>,
    isLoading: Boolean,
    errorMessage: String?,
    programLabel: String,
    semesterLabel: String,
    sortOption: TeacherStudentSortOption,
    accent: Color,
    onSelectSortOption: (TeacherStudentSortOption) -> Unit,
    onBackToClassPicker: () -> Unit,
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

    val semShort = semesterLabel.filter { it.isDigit() }.let { if (it.isNotBlank()) "Sem $it" else semesterLabel }
    val classPillLabel = listOf(programLabel, semShort).filter { it.isNotBlank() }.joinToString(" · ")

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
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassSurface(
                        shape = RoundedCornerShape(20.dp),
                        onClick = { showSortDialog = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwapVert,
                                contentDescription = "Sort",
                                tint = accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Sort: ${sortOption.label}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppTheme.colors.textPrimary
                            )
                        }
                    }

                    GlassSurface(
                        shape = RoundedCornerShape(20.dp),
                        onClick = onBackToClassPicker
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Change class",
                                tint = AppTheme.colors.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = classPillLabel.ifBlank { "Class" },
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppTheme.colors.textSecondary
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
                    val countable = student.presentCount + student.absentCount
                    val pct = student.attendancePercentage
                    val pctText = pct?.let {
                        if (it % 1.0 == 0.0) "${it.toInt()}%" else "${it}%"
                    } ?: "—"
                    val pctColor = when {
                        pct == null -> AppTheme.colors.textMuted
                        pct >= 75.0 -> AppTheme.colors.successGreen
                        pct >= 60.0 -> AppTheme.colors.warningAmber
                        else -> AppTheme.colors.dangerRed
                    }
                    val subLine = buildString {
                        append("${student.presentCount}/$countable classes")
                        if (student.leaveCount > 0) {
                            append(" · ${student.leaveCount} leave")
                        }
                    }

                    GlassSurface(
                        shape = connectedCardSliceShape(index, filteredSorted.size, 22.dp),
                        sliceEdge = connectedSliceEdge(index, filteredSorted.size),
                        sliceCornerRadius = 22.dp,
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
                                            color = AppTheme.colors.textPrimary
                                        )
                                    }
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = student.name,
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AppTheme.colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = subLine,
                                        fontSize = 12.sp,
                                        color = AppTheme.colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Text(
                                    text = pctText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = pctColor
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
