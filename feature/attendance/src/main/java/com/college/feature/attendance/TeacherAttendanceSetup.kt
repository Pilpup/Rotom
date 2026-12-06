package com.college.feature.attendance

import com.college.core.ui.components.GlassDropdownField
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.glassButtonTransition
import com.college.core.ui.components.oneUiSpringClickable
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.college.feature.attendance.network.AttendanceRecordItem
import com.college.feature.attendance.network.AttendanceSessionResponse
import com.college.feature.attendance.network.CourseResponse
import com.college.feature.leave.HodLeaveRequestsView
import com.college.feature.leave.network.LeaveApplicationResponse
import com.college.feature.attendance.ui.theme.*
import com.college.feature.attendance.viewmodel.TeacherViewMode
import com.college.core.ui.components.AppSearchPill
import com.college.core.ui.components.AppTextField
import com.college.core.ui.components.appTextFieldColors

// Course selection and session configuration form
@Composable
internal fun TakeAttendanceSelectionView(
    onStartSession: () -> Unit,
    onOpenManualAttendance: () -> Unit = {},
    onSelectCourse: (CourseResponse) -> Unit,
    onSelectSessionMetadata: (classType: String, batchType: String, unit: String?, topicCovered: String?) -> Unit = { _, _, _, _ -> },
    isCloudSyncing: Boolean,
    cloudStatusMessage: String?,
    availableCourses: List<CourseResponse> = emptyList(),
    onSnapHeaderUp: () -> Boolean = { false }
) {
    val view = LocalView.current
    var classType by remember { mutableStateOf("Regular") }
    var courseProgram by remember { mutableStateOf("") }
    var branch by remember { mutableStateOf("") }
    var semester by remember { mutableStateOf("") }
    var batchType by remember { mutableStateOf("Lecture") }
    var subjectName by remember { mutableStateOf("NONE") }
    var selectedUnit by remember { mutableStateOf("NONE") }
    var topicCovered by remember { mutableStateOf("NONE") }

    val programOptions = remember(availableCourses) {
        availableCourses.mapNotNull { it.program?.replace(".", "-")?.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }

    val branchOptions = remember(availableCourses, courseProgram) {
        availableCourses
            .filter { courseProgram.isBlank() || it.program?.replace(".", "-").equals(courseProgram.replace(".", "-"), ignoreCase = true) }
            .mapNotNull { it.department?.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }

    val semesterOptions = remember(availableCourses, courseProgram, branch) {
        availableCourses
            .filter { courseProgram.isBlank() || it.program?.replace(".", "-").equals(courseProgram.replace(".", "-"), ignoreCase = true) }
            .filter { branch.isBlank() || it.department.equals(branch, ignoreCase = true) }
            .mapNotNull { course ->
                val raw = course.semester?.trim().orEmpty()
                val num = raw.filter { it.isDigit() }.toIntOrNull()
                when {
                    num != null -> "Semester $num"
                    raw.isNotBlank() -> raw
                    else -> null
                }
            }
            .distinct()
            .sortedBy { it.filter { c -> c.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE }
    }

    LaunchedEffect(programOptions) {
        if (courseProgram !in programOptions) courseProgram = programOptions.firstOrNull().orEmpty()
    }
    LaunchedEffect(branchOptions) {
        if (branch !in branchOptions) branch = branchOptions.firstOrNull().orEmpty()
    }
    LaunchedEffect(semesterOptions) {
        if (semester !in semesterOptions) semester = semesterOptions.firstOrNull().orEmpty()
    }

    val dbMatchingCourses = remember(availableCourses, courseProgram, branch, semester) {
        val semNum = semester.filter { it.isDigit() }.toIntOrNull()
        availableCourses.filter { course ->
            val progMatches = courseProgram.isBlank() || course.program?.replace(".", "-").equals(courseProgram.replace(".", "-"), ignoreCase = true)
            val branchMatches = branch.isBlank() || course.department.equals(branch, ignoreCase = true)
            val semMatches = semNum == null || (course.semester?.filter { it.isDigit() }?.toIntOrNull() == semNum)
            progMatches && branchMatches && semMatches
        }
    }

    val currentSubjects = remember(dbMatchingCourses) {
        dbMatchingCourses.map { it.courseName }.filter { it.isNotBlank() }.distinct()
    }

    val selectedCourseObj = remember(dbMatchingCourses, subjectName) {
        dbMatchingCourses.firstOrNull { it.courseName.equals(subjectName, ignoreCase = true) }
    }

    val unitOptions = remember(selectedCourseObj) {
        selectedCourseObj?.units
            ?.sortedBy { it.unitNumber }
            ?.map { u -> "Unit ${u.unitNumber}" }
            ?: emptyList()
    }

    fun unitNumberFromLabel(label: String): Int? =
        Regex("""Unit\s*(\d+)""", RegexOption.IGNORE_CASE).find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: label.filter { it.isDigit() }.toIntOrNull()

    val availableTopics = remember(selectedCourseObj, selectedUnit) {
        val unitNum = unitNumberFromLabel(selectedUnit) ?: return@remember emptyList<String>()
        selectedCourseObj?.units
            ?.firstOrNull { it.unitNumber == unitNum }
            ?.topics
            ?.sortedBy { it.topicOrder }
            ?.mapNotNull { it.topicName.takeIf(String::isNotBlank) }
            ?: emptyList()
    }

    LaunchedEffect(currentSubjects) {
        if (subjectName !in currentSubjects) {
            subjectName = currentSubjects.firstOrNull() ?: "NONE"
            selectedUnit = "NONE"
            topicCovered = "NONE"
        }
    }

    LaunchedEffect(subjectName, selectedCourseObj) {
        if (subjectName == "NONE" || selectedCourseObj == null) {
            selectedUnit = "NONE"
            topicCovered = "NONE"
            return@LaunchedEffect
        }
        if (selectedUnit !in unitOptions) {
            selectedUnit = unitOptions.firstOrNull() ?: "NONE"
            topicCovered = "NONE"
        }
        val isLab = subjectName.contains("Lab", ignoreCase = true) || subjectName.contains("Project", ignoreCase = true)
        batchType = if (isLab) "Lab" else if (batchType == "Lab") "Lecture" else batchType
    }

    LaunchedEffect(selectedUnit, availableTopics) {
        if (selectedUnit == "NONE") {
            topicCovered = "NONE"
        } else if (topicCovered !in availableTopics) {
            topicCovered = availableTopics.firstOrNull() ?: "NONE"
        }
    }

    LaunchedEffect(classType, batchType, subjectName, selectedUnit, topicCovered, selectedCourseObj) {
        val course = selectedCourseObj ?: return@LaunchedEffect
        if (subjectName == "NONE") return@LaunchedEffect
        onSelectCourse(course)
        onSelectSessionMetadata(
            classType,
            batchType,
            selectedUnit.takeUnless { it.isBlank() || it == "NONE" },
            topicCovered.takeUnless { it.isBlank() || it == "NONE" }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalEdgeFade(topEdgeHeight = 18.dp, bottomEdgeHeight = 44.dp)
            .verticalScroll(rememberScrollState())
            .padding(top = 18.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val batchOptions = listOf("Lecture", "Lab", "Tutorial")

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassDropdownField(
                label = "Class Type",
                selectedValue = classType,
                options = listOf("Regular", "Extra", "Adjustment"),
                onSelect = { classType = it },
                placeholder = "Select Class Type",
                modifier = Modifier.weight(1f),
                scrollable = false
            )
            GlassDropdownField(
                label = "Program",
                selectedValue = courseProgram,
                options = programOptions,
                onSelect = { courseProgram = it },
                placeholder = "Select Program",
                modifier = Modifier.weight(1f),
                scrollable = false
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassDropdownField(
                label = "Branch",
                selectedValue = branch,
                options = branchOptions,
                onSelect = { branch = it },
                placeholder = "Select Branch",
                modifier = Modifier.weight(1f),
                scrollable = false
            )
            GlassDropdownField(
                label = "Semester",
                selectedValue = semester,
                options = semesterOptions,
                onSelect = { semester = it },
                placeholder = "Select Semester",
                modifier = Modifier.weight(1f),
                scrollable = false
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassDropdownField(
                label = "Batch",
                selectedValue = batchType,
                options = batchOptions,
                onSelect = { batchType = it },
                placeholder = "Select Batch",
                modifier = Modifier.weight(1f),
                scrollable = false,
                onBeforeExpand = onSnapHeaderUp
            )
            GlassDropdownField(
                label = "Unit",
                selectedValue = selectedUnit,
                options = unitOptions,
                onSelect = { selectedUnit = it },
                placeholder = "Select Unit",
                modifier = Modifier.weight(1f),
                scrollable = false,
                onBeforeExpand = onSnapHeaderUp
            )
        }

        GlassDropdownField(
            label = "Subject Name",
            selectedValue = subjectName,
            options = currentSubjects,
            onSelect = { subjectName = it },
            placeholder = "Select Subject",
            modifier = Modifier.fillMaxWidth(),
            scrollable = true,
            onBeforeExpand = onSnapHeaderUp
        )

        GlassDropdownField(
            label = "Topic Covered",
            selectedValue = topicCovered,
            options = availableTopics,
            onSelect = { topicCovered = it },
            placeholder = "Select Topic Covered",
            modifier = Modifier.fillMaxWidth(),
            scrollable = false,
            onBeforeExpand = onSnapHeaderUp
        )

        // Cloud sync and audit status banner
        if (cloudStatusMessage != null || isCloudSyncing) {
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isCloudSyncing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AppTheme.colors.accentOrange)
                    }
                    Text(
                        text = cloudStatusMessage ?: "Auditing attendance...",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppTheme.colors.accentOrange
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Start button + plain-text Manual attendance action (no island on manual trigger)
        val canStart = selectedCourseObj != null &&
            subjectName != "NONE" &&
            selectedUnit != "NONE" &&
            (availableTopics.isEmpty() || topicCovered != "NONE")
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val manualInteraction = remember { MutableInteractionSource() }
            Text(
                text = "Manual attendance",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (canStart) AppTheme.colors.textPrimary else AppTheme.colors.textMuted.copy(alpha = 0.55f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (canStart) {
                            Modifier.clickable(
                                interactionSource = manualInteraction,
                                indication = null
                            ) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onOpenManualAttendance()
                            }
                        } else {
                            Modifier
                        }
                    )
                    .padding(vertical = 14.dp, horizontal = 4.dp)
            )

            GlassGlowButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onStartSession()
                },
                enabled = canStart,
                fillMaxWidth = true,
                minHeight = 52.dp,
                shape = RoundedCornerShape(22.dp),
                glowColor = profileAccentColor(),
                glowActive = canStart,
                modifier = Modifier.weight(1f)
            ) {
                AnimatedContent(
                    targetState = canStart,
                    transitionSpec = glassButtonTransition(),
                    label = "start_attendance_state"
                ) { ready ->
                    Text(
                        text = "Start",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (ready) AppTheme.colors.textPrimary else AppTheme.colors.textMuted
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

// Formats session start timestamp into clean date and time
