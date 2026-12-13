package com.college.feature.attendance

import com.college.core.ui.components.AppDivider
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassJewelBadge
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.connectedCardSliceShape
import com.college.core.ui.components.connectedSliceEdge
import com.college.core.ui.components.glassButtonTransition
import com.college.core.ui.components.glassStatusAccent
import com.college.core.ui.components.oneUiSpringClickable
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.theme.AppTheme
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import kotlin.math.pow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.college.core.model.UtcIsoDateFormat
import com.college.core.ui.components.MinimalGlassDatePickerPopup
import com.college.core.ui.components.pauseBackgroundWhileScrolling
import com.college.core.ui.components.verticalEdgeFade
import com.college.feature.attendance.network.AttendanceRecordItem
import com.college.feature.attendance.network.AttendanceSessionResponse
import com.college.feature.attendance.network.CourseResponse
import com.college.feature.attendance.network.FlaggedMismatchItem
import com.college.feature.attendance.network.FlaggedPairItem
import com.college.feature.attendance.network.RosterStudentItem
import com.college.feature.attendance.network.SavedStudentList
import com.college.feature.attendance.network.StudentHeatmapResponse
import com.college.feature.attendance.network.TeacherStudentSummaryItem
import com.college.feature.attendance.viewmodel.TeacherStudentSortOption
import com.college.feature.attendance.viewmodel.TeacherViewMode

// Determines if a student record is marked Present (via BLE consensus or manual teacher verification)
internal fun isRecordPresent(rec: AttendanceRecordItem): Boolean {
    // Two-flag era (graph engine v3.1): VERIFIED (new) / VERIFIED_PRESENT (legacy).
    if (rec.status == "VERIFIED" || rec.status == "VERIFIED_PRESENT" || rec.status.equals("PRESENT", ignoreCase = true)) return true
    if (rec.status == "ABSENT" || rec.status == "LEAVE") return false
    if (rec.verificationMethod == "MANUAL_OVERRIDE" || rec.verificationMethod == "TEACHER_MANUAL") return true
    return false
}

// Present = verified; Leave = approved leave; Absent-status = no check-in/ABSENT; Unverified = checked in but not verified.
internal fun getRecordAuditStatus(rec: AttendanceRecordItem): String {
    return when {
        isRecordPresent(rec) -> "Present"
        rec.status.equals("LEAVE", ignoreCase = true) ||
            rec.verificationMethod == "APPROVED_LEAVE" ||
            rec.verificationMethod == "LEAVE_APPROVAL" -> "Leave"
        rec.status == "ABSENT" -> "Absent"
        else -> "Unverified"
    }
}

// Extracts the last two digits of the student's roll number for avatar badge icon
internal fun getRollNumberTwoDigits(roll: String): String {
    val digits = roll.filter { it.isDigit() }
    return when {
        digits.length >= 2 -> digits.takeLast(2)
        digits.length == 1 -> "0$digits"
        roll.length >= 2 -> roll.takeLast(2).uppercase()
        roll.isNotEmpty() -> roll.uppercase()
        else -> "--"
    }
}

internal fun getDisplayRollNo(rec: AttendanceRecordItem): String {
    if (!rec.rollNumber.isNullOrBlank()) {
        return rec.rollNumber.trim()
    }
    return rec.bleDeviceId.trim().uppercase()
}

internal fun compareRollNumbers(a: String, b: String): Int {
    var aNum = 0L
    var hasADigit = false
    for (i in 0 until a.length) {
        val c = a[i]
        if (c in '0'..'9') {
            aNum = aNum * 10 + (c - '0')
            hasADigit = true
        }
    }
    var bNum = 0L
    var hasBDigit = false
    for (i in 0 until b.length) {
        val c = b[i]
        if (c in '0'..'9') {
            bNum = bNum * 10 + (c - '0')
            hasBDigit = true
        }
    }
    return if (hasADigit && hasBDigit && aNum != bNum) {
        aNum.compareTo(bNum)
    } else {
        a.compareTo(b, ignoreCase = true)
    }
}

internal fun getDisplayStudentName(rec: AttendanceRecordItem): String {
    if (!rec.studentName.isNullOrBlank()) return rec.studentName
    val roll = getDisplayRollNo(rec)
    return when (roll.takeLast(2)) {
        "01" -> "Aarav Sharma"
        "04" -> "Ananya Verma"
        "07" -> "Dev Patel"
        "11" -> "Isha Gupta"
        "15" -> "Rohan Mehta"
        "19" -> "Kabir Singh"
        "23" -> "Pooja Nair"
        "31" -> "Vikram Malhotra"
        else -> "Student ${roll.takeLast(2)}"
    }
}

// Teacher dashboard management view supporting session launch and history
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun TeacherSection(
    isSessionActive: Boolean,
    remainingSeconds: Int,
    teacherPreRollSeconds: Int = 0,
    finalizedRecords: List<AttendanceRecordItem>,
    flaggedPairs: List<FlaggedPairItem> = emptyList(),
    flaggedMismatches: List<FlaggedMismatchItem> = emptyList(),
    isCloudSyncing: Boolean,
    isCancelling: Boolean = false,
    cloudStatusMessage: String?,
    onSelectCourse: (CourseResponse) -> Unit,
    onSelectSessionMetadata: (classType: String, batchType: String, unit: String?, topicCovered: String?) -> Unit = { _, _, _, _ -> },
    onStartSession: () -> Unit,
    onOpenManualAttendance: () -> Unit = {},
    isManualMode: Boolean = false,
    manualSelectedDatesIso: List<String> = emptyList(),
    manualRoster: List<RosterStudentItem> = emptyList(),
    manualPresentIds: Set<String> = emptySet(),
    isLoadingManualRoster: Boolean = false,
    isSavingManual: Boolean = false,
    manualErrorMessage: String? = null,
    onSelectManualDates: (List<String>) -> Unit = {},
    onToggleManualStudent: (String) -> Unit = {},
    onMarkAllManualPresent: (Boolean) -> Unit = {},
    onSaveManualAttendance: () -> Unit = {},
    onResetSession: () -> Unit,
    onVerifyStudent: (AttendanceRecordItem) -> Unit,
    teacherViewMode: TeacherViewMode,
    pastSessions: List<AttendanceSessionResponse>,
    isLoadingHistory: Boolean,
    selectedSessionForDetails: AttendanceSessionResponse? = null,
    isLoadingSessionDetails: Boolean = false,
    onSelectSessionForDetails: (AttendanceSessionResponse) -> Unit = {},
    onExportAttendance: () -> Unit = {},
    availableCourses: List<CourseResponse> = emptyList(),
    onRefreshCourses: () -> Unit = {},
    onSnapHeaderUp: () -> Boolean = { false },
    // Teacher "Students" browser + scoped student heatmap
    teacherStudentsProgram: String = "",
    teacherStudentsDepartment: String = "",
    teacherStudentsSemester: String = "",
    teacherStudentsSubjectName: String = "",
    showTeacherStudentsRoster: Boolean = false,
    savedStudentLists: List<SavedStudentList> = emptyList(),
    activeSavedStudentList: SavedStudentList? = null,
    listsDragState: TeacherListsDragState? = null,
    listsDropZoneCenterY: Float = 0f,
    teacherStudentsList: List<TeacherStudentSummaryItem> = emptyList(),
    isLoadingTeacherStudents: Boolean = false,
    teacherStudentsError: String? = null,
    teacherStudentsSortOption: TeacherStudentSortOption = TeacherStudentSortOption.ROLL_ASC,
    selectedTeacherStudentForHeatmap: TeacherStudentSummaryItem? = null,
    teacherStudentHeatmap: StudentHeatmapResponse? = null,
    isLoadingTeacherStudentHeatmap: Boolean = false,
    teacherStudentHeatmapError: String? = null,
    onSelectTeacherStudentSort: (TeacherStudentSortOption) -> Unit = {},
    onLoadTeacherStudents: (program: String, department: String, semester: String, courseId: String?, subjectName: String) -> Unit = { _, _, _, _, _ -> },
    onAddSavedStudentList: (name: String, program: String, department: String, semester: String, subjectName: String?, courseId: String?) -> Unit = { _, _, _, _, _, _ -> },
    onCombineSavedStudentLists: (name: String, first: SavedStudentList, second: SavedStudentList) -> Unit = { _, _, _ -> },
    onDeleteSavedStudentList: (id: String) -> Unit = {},
    onOpenSavedStudentList: (SavedStudentList) -> Unit = {},
    onToggleSavedStudentListTick: (String) -> Unit = {},
    onToggleSavedStudentListColumnState: (columnId: String, studentId: String) -> Unit = { _, _ -> },
    onSetAllSavedStudentListTicked: (Boolean) -> Unit = {},
    onRetrySavedStudentListStudents: () -> Unit = {},
    onExportSavedList: () -> Unit = {},
    onRetryTeacherStudents: () -> Unit = {},
    onSelectTeacherStudent: (TeacherStudentSummaryItem) -> Unit = {},
    onRetryTeacherStudentHeatmap: () -> Unit = {}
) {
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    var activeFaceEvidence by remember { mutableStateOf<FaceEvidence?>(null) }

    activeFaceEvidence?.let { ev ->
        FaceEvidenceDialog(
            evidence = ev,
            allRecords = finalizedRecords,
            onVerifyStudent = onVerifyStudent,
            onDismiss = { activeFaceEvidence = null }
        )
    }

    LaunchedEffect(finalizedRecords.isNotEmpty()) {
        if (finalizedRecords.isNotEmpty()) {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    if (finalizedRecords.isNotEmpty()) {
        val (presentCount, absentCount) = remember(finalizedRecords) {
            val v = finalizedRecords.count { getRecordAuditStatus(it) == "Present" }
            val u = finalizedRecords.size - v
            Pair(v, u)
        }

        // Non-present students pinned at top (Unverified), Present in middle, Leave and Absent below
        val sortedDisplayList = remember(finalizedRecords) {
            val unverified = finalizedRecords
                .filter { getRecordAuditStatus(it) == "Unverified" }
                .sortedWith { r1, r2 -> compareRollNumbers(getDisplayRollNo(r1), getDisplayRollNo(r2)) }
            val present = finalizedRecords
                .filter { getRecordAuditStatus(it) == "Present" }
                .sortedWith { r1, r2 -> compareRollNumbers(getDisplayRollNo(r1), getDisplayRollNo(r2)) }
            val leave = finalizedRecords
                .filter { getRecordAuditStatus(it) == "Leave" }
                .sortedWith { r1, r2 -> compareRollNumbers(getDisplayRollNo(r1), getDisplayRollNo(r2)) }
            val absent = finalizedRecords
                .filter { getRecordAuditStatus(it) == "Absent" }
                .sortedWith { r1, r2 -> compareRollNumbers(getDisplayRollNo(r1), getDisplayRollNo(r2)) }
            unverified + present + leave + absent
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Metric statistics: Present and Absent
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GlassSurface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(28.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "$presentCount",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Present",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppTheme.colors.textSecondary
                        )
                    }
                }

                GlassSurface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(28.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "$absentCount",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Absent",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppTheme.colors.textSecondary
                        )
                    }
                }
            }

            // Unified attendee roster as connected One UI horizontal-shrinking glass slices
            val totalSlices = 1 + sortedDisplayList.size
            val auditListState = rememberLazyListState()
            LazyColumn(
                state = auditListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .pauseBackgroundWhileScrolling(auditListState)
                    .verticalEdgeFade(topEdgeHeight = 16.dp, bottomEdgeHeight = 44.dp),
                contentPadding = PaddingValues(top = 14.dp, bottom = 48.dp)
            ) {
                item(key = "audit_roster_header") {
                    GlassSurface(
                        shape = connectedCardSliceShape(0, totalSlices, 28.dp),
                        sliceEdge = connectedSliceEdge(0, totalSlices),
                        sliceCornerRadius = 28.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Attendance list",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppTheme.colors.textPrimary
                            )

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .oneUiSpringClickable(pressScale = 0.93f) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        onExportAttendance()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Export",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppTheme.colors.textSecondary
                                )
                            }
                        }
                    }
                }

                itemsIndexed(
                    items = sortedDisplayList,
                    key = { _, rec -> rec.id ?: rec.bleDeviceId }
                ) { index, rec ->
                    val status = getRecordAuditStatus(rec)
                    val isUnverified = status == "Unverified"
                    val faceEvidence: FaceEvidence? = remember(rec, flaggedPairs, flaggedMismatches) {
                        resolveRecordFaceEvidence(rec, flaggedPairs, flaggedMismatches)
                    }
                    val hasFaceEvidence = faceEvidence != null
                    val isFaceDuplicate = faceEvidence is FaceEvidence.DuplicatePair
                    val rowOnClick: (() -> Unit)? = when {
                        faceEvidence != null -> {
                            {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                activeFaceEvidence = faceEvidence
                            }
                        }
                        isUnverified -> {
                            {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                onVerifyStudent(rec)
                            }
                        }
                        else -> null
                    }
                    val statusColor = when (status) {
                        "Present" -> AppTheme.colors.successGreen
                        "Absent" -> AppTheme.colors.dangerRed
                        "Leave" -> AppTheme.colors.warningAmber
                        else -> AppTheme.colors.warningAmber
                    }
                    val rollNo = getDisplayRollNo(rec)
                    val twoDigitRoll = getRollNumberTwoDigits(rollNo)
                    val studentName = getDisplayStudentName(rec)
                    val sliceIndex = index + 1

                    GlassSurface(
                        shape = connectedCardSliceShape(sliceIndex, totalSlices, 28.dp),
                        sliceEdge = connectedSliceEdge(sliceIndex, totalSlices),
                        sliceCornerRadius = 28.dp,
                        onClick = rowOnClick,
                        enabled = hasFaceEvidence || isUnverified,
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItemPlacement()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            AppDivider(glass = true, startIndent = 64.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .glassStatusAccent(statusColor)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "$studentName, $status"
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                GlassJewelBadge(
                                    accent = statusColor,
                                    size = 38.dp
                                ) {
                                    Text(
                                        text = twoDigitRoll,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        color = AppTheme.colors.textPrimary
                                    )
                                }

                                Text(
                                    text = studentName,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                    color = AppTheme.colors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )

                                if (hasFaceEvidence) {
                                    MinimalFaceFlagChip(isDuplicate = isFaceDuplicate)
                                }
                            }
                        }
                    }
                }
            }
    }
} else if (isSessionActive) {
        // Active session broadcasting view and progress countdown
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.weight(0.4f))

            // Pulsing Beacon Aura & Circular Progress Countdown
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                val infiniteTransition = rememberInfiniteTransition(label = "BroadcastWave")
                val wave1ScaleState = infiniteTransition.animateFloat(
                    initialValue = 0.55f,
                    targetValue = 1.35f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(2200, easing = FastOutLinearInEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "Wave1Scale"
                )
                val wave1AlphaState = infiniteTransition.animateFloat(
                    initialValue = 0.45f,
                    targetValue = 0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(2200, easing = FastOutLinearInEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "Wave1Alpha"
                )
                val wave2ScaleState = infiniteTransition.animateFloat(
                    initialValue = 0.55f,
                    targetValue = 1.35f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(2200, delayMillis = 1100, easing = FastOutLinearInEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "Wave2Scale"
                )
                val wave2AlphaState = infiniteTransition.animateFloat(
                    initialValue = 0.45f,
                    targetValue = 0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(2200, delayMillis = 1100, easing = FastOutLinearInEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "Wave2Alpha"
                )

                val colors = AppTheme.colors
                val crystalAccent = profileAccentColor()
                val viewForHaptic = LocalView.current
                // Fast-charge clockwise 0 -> 100% during 10s warm-up (~80% in first ~3.5s),
                // then smoothly unwinds 100% -> 0% over the 30s attendance countdown.
                val dialProgress = remember { Animatable(0f) }
                LaunchedEffect(isSessionActive) {
                    if (isSessionActive) {
                        dialProgress.snapTo(0f)
                        dialProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = 10_000,
                                easing = Easing { u -> 1f - (1f - u).pow(3.7f) }
                            )
                        )
                        viewForHaptic.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        dialProgress.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(
                                durationMillis = 30_000,
                                easing = LinearEasing
                            )
                        )
                    } else {
                        dialProgress.snapTo(0f)
                    }
                }
                val trackRingColor = Color.White.copy(alpha = if (colors.isDark) 0.09f else 0.48f)
                val trackBorderColor = Color.White.copy(alpha = if (colors.isDark) 0.24f else 0.78f)
                val arcHighlightColor = Color.White.copy(alpha = if (colors.isDark) 0.85f else 0.95f)
                val innerGlowColor = crystalAccent.copy(alpha = if (colors.isDark) 0.26f else 0.18f)

                Box(
                    modifier = Modifier
                        .size(240.dp)
                        .drawWithCache {
                            val centerOffset = Offset(size.width / 2f, size.height / 2f)
                            val baseRadius = size.minDimension / 2.35f
                            val wave1Stroke = Stroke(width = 2.dp.toPx())
                            val wave2Stroke = Stroke(width = 1.5.dp.toPx())
                            val trackStroke = Stroke(width = 10.dp.toPx())
                            val borderStroke = Stroke(width = 1.dp.toPx())
                            val glowArcStroke = Stroke(width = 15.dp.toPx(), cap = StrokeCap.Round)
                            val arcStroke = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                            val arcTopLeft = Offset(centerOffset.x - baseRadius, centerOffset.y - baseRadius)
                            val arcSize = Size(baseRadius * 2f, baseRadius * 2f)
                            val sweepBrush = Brush.sweepGradient(
                                listOf(crystalAccent, arcHighlightColor, crystalAccent),
                                center = centerOffset
                            )
                            val arcGlowColor = crystalAccent.copy(alpha = 0.24f)

                            onDrawBehind {
                                drawCircle(
                                    color = crystalAccent.copy(alpha = wave1AlphaState.value * 0.85f),
                                    radius = baseRadius * wave1ScaleState.value,
                                    center = centerOffset,
                                    style = wave1Stroke
                                )
                                drawCircle(
                                    color = arcHighlightColor.copy(alpha = wave2AlphaState.value * 0.65f),
                                    radius = baseRadius * wave2ScaleState.value,
                                    center = centerOffset,
                                    style = wave2Stroke
                                )

                                drawCircle(
                                    color = trackRingColor,
                                    radius = baseRadius,
                                    center = centerOffset,
                                    style = trackStroke
                                )
                                drawCircle(
                                    color = trackBorderColor,
                                    radius = baseRadius,
                                    center = centerOffset,
                                    style = borderStroke
                                )

                                val sweepAngle = 360f * dialProgress.value
                                if (sweepAngle > 0.5f) {
                                    drawArc(
                                        color = arcGlowColor,
                                        startAngle = -90f,
                                        sweepAngle = sweepAngle,
                                        useCenter = false,
                                        topLeft = arcTopLeft,
                                        size = arcSize,
                                        style = glowArcStroke
                                    )
                                }

                                drawArc(
                                    brush = sweepBrush,
                                    startAngle = -90f,
                                    sweepAngle = sweepAngle,
                                    useCenter = false,
                                    topLeft = arcTopLeft,
                                    size = arcSize,
                                    style = arcStroke
                                )
                            }
                        }
                )

                // Clear Dew Liquid Glass center dial preserving original timer geometry
                GlassSurface(
                    shape = CircleShape,
                    modifier = Modifier.size(184.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val glowBrush = Brush.radialGradient(
                                    colors = listOf(innerGlowColor, Color.Transparent),
                                    center = Offset(size.width * 0.5f, size.height * 0.88f),
                                    radius = size.minDimension * 0.72f
                                )
                                onDrawBehind {
                                    drawCircle(brush = glowBrush)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        val isWarmup = teacherPreRollSeconds > 0
                        val displaySeconds = if (isWarmup) teacherPreRollSeconds else remainingSeconds
                        val statusCue = when {
                            isWarmup -> "STARTING IN"
                            remainingSeconds >= 17 -> "SCANNING PEERS"
                            remainingSeconds >= 9 -> "VERIFYING FACES"
                            remainingSeconds >= 3 -> "SYNCING CLASS"
                            else -> "FINALIZING"
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = "$displaySeconds",
                                fontSize = 58.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = colors.textPrimary
                            )
                            AnimatedContent(
                                targetState = statusCue,
                                transitionSpec = {
                                    fadeIn(tween(180)) togetherWith fadeOut(tween(180))
                                },
                                label = "teacher_phase_cue"
                            ) { cue ->
                                Text(
                                    text = cue,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp,
                                    color = colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Cancel session button with dynamic profile accent inner glow
            GlassGlowButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onResetSession()
                },
                enabled = !isCancelling,
                fillMaxWidth = true,
                minHeight = 52.dp,
                shape = RoundedCornerShape(28.dp),
                glowColor = profileAccentColor(),
                glowActive = true
            ) {
                AnimatedContent(
                    targetState = isCancelling,
                    transitionSpec = glassButtonTransition(),
                    label = "teacher_cancel_session"
                ) { cancelling ->
                    Text(
                        text = if (cancelling) "Cancelling…" else "Cancel",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppTheme.colors.textPrimary
                    )
                }
            }
        }
    } else if (isManualMode) {
        ManualAttendanceChecklistView(
            selectedDatesIso = manualSelectedDatesIso,
            roster = manualRoster,
            presentIds = manualPresentIds,
            isLoadingRoster = isLoadingManualRoster,
            isSaving = isSavingManual,
            errorMessage = manualErrorMessage,
            onSelectDatesIso = onSelectManualDates,
            onToggleStudent = onToggleManualStudent,
            onMarkAllPresent = onMarkAllManualPresent,
            onRetryLoad = onOpenManualAttendance,
            onSave = onSaveManualAttendance
        )
    } else if (selectedSessionForDetails != null) {
        SessionDetailScreen(
            session = selectedSessionForDetails,
            isLoadingDetails = isLoadingSessionDetails,
            flaggedPairs = flaggedPairs,
            flaggedMismatches = flaggedMismatches,
            onExportAttendance = onExportAttendance
        )
    } else {
        // Refresh course list whenever teacher dashboard or take attendance view opens
        LaunchedEffect(teacherViewMode) {
            if (teacherViewMode == TeacherViewMode.MENU || teacherViewMode == TeacherViewMode.TAKE_ATTENDANCE) {
                onRefreshCourses()
            }
        }

        val onSelectCourseWithScroll = { course: CourseResponse ->
            onSelectCourse(course)
            scope.launch { scrollState.scrollTo(0) }
            Unit
        }

        val onSelectSessionMetadataWithScroll = { cls: String, batchType: String, unit: String?, topicCovered: String? ->
            onSelectSessionMetadata(cls, batchType, unit, topicCovered)
            scope.launch { scrollState.scrollTo(0) }
            Unit
        }

        when (teacherViewMode) {
            TeacherViewMode.MENU,
            TeacherViewMode.TAKE_ATTENDANCE -> {
                // Course selection and session configuration view
                TakeAttendanceSelectionView(
                    onStartSession = onStartSession,
                    onOpenManualAttendance = onOpenManualAttendance,
                    onSelectCourse = onSelectCourseWithScroll,
                    onSelectSessionMetadata = onSelectSessionMetadataWithScroll,
                    isCloudSyncing = isCloudSyncing,
                    cloudStatusMessage = cloudStatusMessage,
                    availableCourses = availableCourses,
                    onSnapHeaderUp = onSnapHeaderUp
                )
            }

            TeacherViewMode.OLDER_SESSIONS -> {
                // Past attendance session history list view
                OlderSessionsView(
                    pastSessions = pastSessions,
                    isLoading = isLoadingHistory,
                    onSelectSession = onSelectSessionForDetails
                )
            }

            TeacherViewMode.STUDENTS -> {
                val fallbackScope = rememberCoroutineScope()
                val effectiveDragState = listsDragState ?: remember(fallbackScope) {
                    TeacherListsDragState(fallbackScope)
                }
                TeacherStudentsView(
                    availableCourses = availableCourses,
                    initialProgram = teacherStudentsProgram,
                    initialDepartment = teacherStudentsDepartment,
                    initialSemester = teacherStudentsSemester,
                    initialSubjectName = teacherStudentsSubjectName,
                    showRoster = showTeacherStudentsRoster,
                    savedLists = savedStudentLists,
                    activeSavedList = activeSavedStudentList,
                    listsDragState = effectiveDragState,
                    dropZoneCenterY = listsDropZoneCenterY,
                    students = teacherStudentsList,
                    isLoadingStudents = isLoadingTeacherStudents,
                    studentsError = teacherStudentsError,
                    sortOption = teacherStudentsSortOption,
                    selectedStudent = selectedTeacherStudentForHeatmap,
                    studentHeatmap = teacherStudentHeatmap,
                    isLoadingHeatmap = isLoadingTeacherStudentHeatmap,
                    heatmapError = teacherStudentHeatmapError,
                    onSelectSortOption = onSelectTeacherStudentSort,
                    onLoadStudents = onLoadTeacherStudents,
                    onAddSavedList = onAddSavedStudentList,
                    onCombineSavedLists = onCombineSavedStudentLists,
                    onDeleteSavedList = onDeleteSavedStudentList,
                    onOpenSavedList = onOpenSavedStudentList,
                    onToggleSavedListTick = onToggleSavedStudentListTick,
                    onToggleSavedListColumnState = onToggleSavedStudentListColumnState,
                    onRetrySavedListStudents = onRetrySavedStudentListStudents,
                    onExportSavedList = onExportSavedList,
                    onRetryStudents = onRetryTeacherStudents,
                    onSelectStudent = onSelectTeacherStudent,
                    onRetryStudentHeatmap = onRetryTeacherStudentHeatmap,
                    onSnapHeaderUp = onSnapHeaderUp
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ManualAttendanceChecklistView(
    selectedDatesIso: List<String>,
    roster: List<RosterStudentItem>,
    presentIds: Set<String>,
    isLoadingRoster: Boolean,
    isSaving: Boolean,
    errorMessage: String?,
    onSelectDatesIso: (List<String>) -> Unit,
    onToggleStudent: (String) -> Unit,
    onMarkAllPresent: (Boolean) -> Unit,
    onRetryLoad: () -> Unit,
    onSave: () -> Unit
) {
    val view = LocalView.current
    var showDatePicker by remember { mutableStateOf(false) }
    var headerWidthPx by remember { mutableIntStateOf(0) }

    val todayUtc = remember { UtcIsoDateFormat.todayUtcMidnightMillis() }
    val todayIso = remember(todayUtc) { UtcIsoDateFormat.formatMillis(todayUtc) }
    val dateDisplayLabel = remember(selectedDatesIso, todayIso) {
        when {
            selectedDatesIso.isEmpty() -> "Select date"
            selectedDatesIso.size == 1 -> {
                val iso = selectedDatesIso.first()
                if (iso == todayIso) "Select date" else UtcIsoDateFormat.prettyDate(iso)
            }
            else -> "${selectedDatesIso.size} dates"
        }
    }

    val presentCount = remember(roster, presentIds) {
        roster.count { it.studentId in presentIds }
    }
    val absentCount = (roster.size - presentCount).coerceAtLeast(0)
    val nonLeaveCount = remember(roster) { roster.count { !it.approvedLeave } }
    val allNonLeavePresent = nonLeaveCount > 0 && roster.filter { !it.approvedLeave }.all { it.studentId in presentIds }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassSurface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(28.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "$presentCount",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Present",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppTheme.colors.textSecondary
                    )
                }
            }

            GlassSurface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(28.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "$absentCount",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Absent",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppTheme.colors.textSecondary
                    )
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = errorMessage,
                        fontSize = 12.5.sp,
                        color = AppTheme.colors.accentOrange,
                        modifier = Modifier.weight(1f)
                    )
                    if (roster.isEmpty() && !isLoadingRoster) {
                        Text(
                            text = "Retry",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = profileAccentColor(),
                            modifier = Modifier
                                .clickable { onRetryLoad() }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        if (isLoadingRoster) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = profileAccentColor())
            }
        } else {
            val totalSlices = 1 + roster.size
            val manualListState = rememberLazyListState()
            LazyColumn(
                state = manualListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .pauseBackgroundWhileScrolling(manualListState)
                    .verticalEdgeFade(topEdgeHeight = 16.dp, bottomEdgeHeight = 20.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 12.dp)
            ) {
                item(key = "manual_roster_header") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { headerWidthPx = it.size.width }
                    ) {
                        GlassSurface(
                            shape = connectedCardSliceShape(0, totalSlices, 28.dp),
                            sliceEdge = connectedSliceEdge(0, totalSlices),
                            sliceCornerRadius = 28.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = dateDisplayLabel,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = profileAccentColor(),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(enabled = !isSaving) {
                                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            showDatePicker = true
                                        }
                                        .padding(vertical = 4.dp, horizontal = 2.dp)
                                )

                                if (roster.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .oneUiSpringClickable(pressScale = 0.93f) {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                onMarkAllPresent(!allNonLeavePresent)
                                            }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (allNonLeavePresent) "Clear all" else "All present",
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = AppTheme.colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }

                        if (showDatePicker) {
                            val selectedSetUtc = remember(selectedDatesIso) {
                                selectedDatesIso.mapNotNull(UtcIsoDateFormat::parseMillis).toSet()
                            }
                            MinimalGlassDatePickerPopup(
                                anchorWidthPx = headerWidthPx,
                                minDateUtcMillis = null,
                                maxDateUtcMillis = todayUtc,
                                todayUtcMillis = todayUtc,
                                selectedDateUtcMillis = selectedSetUtc.firstOrNull(),
                                selectedDatesUtcMillis = selectedSetUtc,
                                allowMultiSelect = true,
                                graySundays = true,
                                onSelectDate = { picked ->
                                    val iso = UtcIsoDateFormat.formatMillis(picked)
                                    if (iso.isNotBlank()) onSelectDatesIso(listOf(iso))
                                    showDatePicker = false
                                },
                                onConfirmDates = { pickedSet ->
                                    val sortedIsos = pickedSet.sorted().mapNotNull { ms ->
                                        UtcIsoDateFormat.formatMillis(ms).takeIf { it.isNotBlank() }
                                    }
                                    if (sortedIsos.isNotEmpty()) onSelectDatesIso(sortedIsos)
                                    showDatePicker = false
                                },
                                onDismiss = { showDatePicker = false }
                            )
                        }
                    }
                }

                itemsIndexed(
                    items = roster,
                    key = { _, student -> student.studentId }
                ) { index, student ->
                    val isPresent = student.studentId in presentIds
                    val statusColor = when {
                        isPresent -> AppTheme.colors.successGreen
                        student.approvedLeave -> AppTheme.colors.warningAmber
                        else -> AppTheme.colors.dangerRed
                    }
                    val roll = student.rollNumber?.takeIf { it.isNotBlank() } ?: student.bleDeviceId
                    val twoDigitRoll = getRollNumberTwoDigits(roll)
                    val sliceIndex = index + 1

                    GlassSurface(
                        shape = connectedCardSliceShape(sliceIndex, totalSlices, 28.dp),
                        sliceEdge = connectedSliceEdge(sliceIndex, totalSlices),
                        sliceCornerRadius = 28.dp,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onToggleStudent(student.studentId)
                        },
                        enabled = !isSaving,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            AppDivider(glass = true, startIndent = 64.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .glassStatusAccent(statusColor)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                GlassJewelBadge(
                                    accent = statusColor,
                                    size = 38.dp
                                ) {
                                    Text(
                                        text = twoDigitRoll,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        color = AppTheme.colors.textPrimary
                                    )
                                }

                                Text(
                                    text = student.name,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.5.sp,
                                    color = AppTheme.colors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )

                                Text(
                                    text = when {
                                        isPresent -> "Present"
                                        student.approvedLeave -> "Leave"
                                        else -> "Absent"
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = statusColor
                                )
                            }
                        }
                    }
                }
            }

            GlassGlowButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onSave()
                },
                enabled = roster.isNotEmpty() && !isSaving,
                fillMaxWidth = true,
                minHeight = 52.dp,
                shape = RoundedCornerShape(28.dp),
                glowColor = profileAccentColor(),
                glowActive = roster.isNotEmpty() && !isSaving
            ) {
                Text(
                    text = if (isSaving) "Saving…" else "Save Attendance",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (roster.isNotEmpty() && !isSaving) AppTheme.colors.textPrimary else AppTheme.colors.textMuted
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
