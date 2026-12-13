// Student Heatmap

package com.college.feature.attendance

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.college.core.model.UtcIsoDateFormat
import com.college.core.ui.components.AppDivider
import com.college.core.ui.components.CollapsingHeaderScaffold
import com.college.core.ui.components.DialogDimEffect
import com.college.core.ui.components.GlassDivider
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassPullToRefreshContainer
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.connectedCardSliceShape
import com.college.core.ui.components.connectedSliceEdge
import com.college.core.ui.components.glassStatusAccent
import com.college.core.ui.components.pauseBackgroundWhileScrolling
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.components.rememberCollapsingHeaderState
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import com.college.feature.attendance.network.StudentHeatmapCourseItem
import com.college.feature.attendance.network.StudentHeatmapResponse
import com.college.feature.attendance.network.StudentHeatmapSessionItem
import com.college.feature.attendance.network.StudentHeatmapSummary
import com.college.feature.attendance.viewmodel.AttendanceViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

// Day Snapshot
internal data class HeatmapDaySnapshot(
    val date: String,
    val presentCount: Int,
    val absentCount: Int,
    val leaveCount: Int,
    val totalSessionsCount: Int,
    val level: Int
)

// Week Column
internal data class HeatmapWeekColumn(
    val weekIndex: Int,
    val monthLabel: String?,
    val days: List<String?>
)

// Month Block
internal data class HeatmapMonthBlock(
    val monthLabel: String,
    val columns: List<HeatmapWeekColumn>
)

// Selection State
internal data class HeatmapSelectionState(
    val summary: StudentHeatmapSummary,
    val daySnapshotsByDate: Map<String, HeatmapDaySnapshot>,
    val sessionsByDate: Map<String, List<StudentHeatmapSessionItem>>
)

// Date Formatting — ThreadLocal avoids recreating SimpleDateFormat across recompositions
private val HEATMAP_UTC: TimeZone = UtcIsoDateFormat.UTC_ZONE
private val HEATMAP_MONTH_LABELS = arrayOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
)
private val HEATMAP_PRETTY_DAY = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat =
        SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault()).apply { timeZone = HEATMAP_UTC }
}

// ISO Parsing
private fun parseIsoYmd(raw: String): IntArray? {
    val s = raw.trim()
    if (s.length != 10 || s[4] != '-' || s[7] != '-') return null
    val y = s.substring(0, 4).toIntOrNull() ?: return null
    val m = s.substring(5, 7).toIntOrNull() ?: return null
    val d = s.substring(8, 10).toIntOrNull() ?: return null
    if (m !in 1..12 || d !in 1..31) return null
    return intArrayOf(y, m, d)
}

// Epoch Math — Howard Hinnant civil-to-epoch conversion avoids java.time allocation
private fun daysFromCivil(year: Int, month: Int, day: Int): Int {
    val y = year - if (month <= 2) 1 else 0
    val era = if (y >= 0) y / 400 else (y - 399) / 400
    val yoe = y - era * 400
    val mAdjusted = month + if (month > 2) -3 else 9
    val doy = (153 * mAdjusted + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097 + doe - 719468
}

// Month Length
private fun daysInMonth(year: Int, month: Int): Int = when (month) {
    1, 3, 5, 7, 8, 10, 12 -> 31
    4, 6, 9, 11 -> 30
    2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
    else -> 30
}

// ISO Formatting
private fun formatCivilYmd(year: Int, month: Int, day: Int): String = buildString(10) {
    append(year)
    append('-')
    if (month < 10) append('0')
    append(month)
    append('-')
    if (day < 10) append('0')
    append(day)
}

// Month Blocks — pure integer Gregorian math avoids java.time allocation per cell
internal fun buildHeatmapMonthBlocks(startDate: String, endDate: String): List<HeatmapMonthBlock> {
    val startYmd = parseIsoYmd(startDate) ?: return emptyList()
    val endYmd = parseIsoYmd(endDate) ?: return emptyList()
    val startEpoch = daysFromCivil(startYmd[0], startYmd[1], startYmd[2])
    val endEpoch = daysFromCivil(endYmd[0], endYmd[1], endYmd[2])
    if (startEpoch > endEpoch) return emptyList()

    var curYear = startYmd[0]
    var curMonth = startYmd[1]
    val endYear = endYmd[0]
    val endMonth = endYmd[1]
    val blocks = ArrayList<HeatmapMonthBlock>(8)
    var globalWeekIndex = 0

    while (curYear < endYear || (curYear == endYear && curMonth <= endMonth)) {
        val monthDaysCount = daysInMonth(curYear, curMonth)
        val effStartDay = if (curYear == startYmd[0] && curMonth == startYmd[1]) startYmd[2] else 1
        val effEndDay = if (curYear == endYear && curMonth == endMonth) endYmd[2] else monthDaysCount
        if (effStartDay <= effEndDay) {
            val effStartEpoch = daysFromCivil(curYear, curMonth, effStartDay)
            // Weekday Offset — 1970-01-01 was Thursday (index 3 in Mon=0..Sun=6)
            val startDowMonZero = Math.floorMod(effStartEpoch + 3, 7)
            val monthLabel = HEATMAP_MONTH_LABELS[curMonth - 1]
            val monthColumns = ArrayList<HeatmapWeekColumn>(6)
            var slot = -startDowMonZero
            val lastSlot = effEndDay - effStartDay
            var firstInMonth = true

            while (slot <= lastSlot) {
                val weekDays = ArrayList<String?>(7)
                for (dow in 0 until 7) {
                    val dayOffset = slot + dow
                    if (dayOffset in 0..lastSlot) {
                        weekDays.add(formatCivilYmd(curYear, curMonth, effStartDay + dayOffset))
                    } else {
                        weekDays.add(null)
                    }
                }
                monthColumns.add(
                    HeatmapWeekColumn(
                        weekIndex = globalWeekIndex++,
                        monthLabel = if (firstInMonth) monthLabel else null,
                        days = weekDays
                    )
                )
                firstInMonth = false
                slot += 7
            }

            if (monthColumns.isNotEmpty()) {
                blocks.add(HeatmapMonthBlock(monthLabel = monthLabel, columns = monthColumns))
            }
        }
        if (curMonth == 12) {
            curYear += 1
            curMonth = 1
        } else {
            curMonth += 1
        }
    }
    return blocks
}

// Calendar Columns
internal fun buildHeatmapCalendarColumns(startDate: String, endDate: String): List<HeatmapWeekColumn> =
    buildHeatmapMonthBlocks(startDate, endDate).flatMap { it.columns }

// Selection Resolver — uses backend day levels and summaries without recomputing client-side
internal fun resolveHeatmapSelection(
    response: StudentHeatmapResponse,
    selectedCourseCode: String?
): HeatmapSelectionState {
    if (selectedCourseCode.isNullOrBlank()) {
        val snapshots = LinkedHashMap<String, HeatmapDaySnapshot>(response.days.size)
        val sessions = LinkedHashMap<String, List<StudentHeatmapSessionItem>>(response.days.size)
        for (day in response.days) {
            snapshots[day.date] = HeatmapDaySnapshot(
                date = day.date,
                presentCount = day.presentCount,
                absentCount = day.absentCount,
                leaveCount = day.leaveCount,
                totalSessionsCount = day.totalSessionsCount,
                level = day.level
            )
            sessions[day.date] = day.sessions
        }
        return HeatmapSelectionState(
            summary = response.summary,
            daySnapshotsByDate = snapshots,
            sessionsByDate = sessions
        )
    }

    val courseView = response.courseViews[selectedCourseCode]
        ?: return HeatmapSelectionState(
            summary = StudentHeatmapSummary(),
            daySnapshotsByDate = emptyMap(),
            sessionsByDate = emptyMap()
        )

    val snapshots = LinkedHashMap<String, HeatmapDaySnapshot>(courseView.days.size)
    for (day in courseView.days) {
        snapshots[day.date] = HeatmapDaySnapshot(
            date = day.date,
            presentCount = day.presentCount,
            absentCount = day.absentCount,
            leaveCount = day.leaveCount,
            totalSessionsCount = day.totalSessionsCount,
            level = day.level
        )
    }

    val sessions = LinkedHashMap<String, List<StudentHeatmapSessionItem>>(courseView.days.size)
    for (day in response.days) {
        val matching = day.sessions.filter { it.courseCode == selectedCourseCode }
        if (matching.isNotEmpty()) {
            sessions[day.date] = matching
        }
    }

    return HeatmapSelectionState(
        summary = courseView.summary,
        daySnapshotsByDate = snapshots,
        sessionsByDate = sessions
    )
}

// Header Formatting
internal fun formatPrettyDayHeader(dateStr: String): String {
    val out = HEATMAP_PRETTY_DAY.get() ?: return dateStr
    val parsed = UtcIsoDateFormat.parseDate(dateStr) ?: return dateStr
    return out.format(parsed)
}

// Heatmap Screen
@Composable
fun StudentAttendanceHeatmapScreen(
    viewModel: AttendanceViewModel,
    onBack: () -> Unit
) {
    LaunchedEffect(Unit) {
        viewModel.loadStudentHeatmap()
    }

    val heatmap = viewModel.studentHeatmap
    val isLoading = viewModel.isLoadingHeatmap
    val errorMsg = viewModel.heatmapError
    val colors = AppTheme.colors
    val accent = colors.featureMyAttendance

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

        GlassPullToRefreshContainer(
            isRefreshing = isLoading,
            onRefresh = { viewModel.loadStudentHeatmap() },
            indicatorColor = accent,
            modifier = Modifier.fillMaxSize()
        ) {
            CollapsingHeaderScaffold(
                title = "My Attendance",
                state = headerState,
                onBack = onBack,
                collapsedHeight = 56.dp
            ) { headerSpacerHeight ->
                Column(modifier = Modifier.fillMaxSize()) {
                    Spacer(modifier = Modifier.height(headerSpacerHeight))

                    AttendanceHeatmapBody(
                        heatmap = heatmap,
                        isLoading = isLoading,
                        errorMsg = errorMsg,
                        accent = accent,
                        emptySessionsText = "No finalized attendance sessions in the last 6 months yet.",
                        onRetry = { viewModel.loadStudentHeatmap() },
                        contentHorizontalPadding = 16.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}

// Heatmap Body
@Composable
internal fun AttendanceHeatmapBody(
    heatmap: StudentHeatmapResponse?,
    isLoading: Boolean,
    errorMsg: String?,
    accent: Color,
    emptySessionsText: String = "No attendance sessions recorded yet.",
    alwaysShowStats: Boolean = false,
    onRetry: () -> Unit,
    contentHorizontalPadding: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    val colors = AppTheme.colors
    var selectedCourseCode by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedDate by rememberSaveable { mutableStateOf<String?>(null) }
    var isStatsExpanded by rememberSaveable { mutableStateOf(alwaysShowStats) }
    var showFilterDialog by remember { mutableStateOf(false) }

    val selection = remember(heatmap, selectedCourseCode) {
        heatmap?.let { resolveHeatmapSelection(it, selectedCourseCode) }
    }

    // Course Reset — clears stale filter when refreshed payload omits that course
    LaunchedEffect(heatmap) {
        if (selectedCourseCode != null && heatmap != null && !heatmap.courseViews.containsKey(selectedCourseCode)) {
            selectedCourseCode = null
        }
    }

    // Initial Day — defaults to today or latest active day when data loads or filter changes
    LaunchedEffect(selection, heatmap?.startDate, heatmap?.endDate) {
        if (heatmap == null || selection == null) return@LaunchedEffect
        val cur = selectedDate
        val validRange = cur != null && cur >= heatmap.startDate && cur <= heatmap.endDate
        if (!validRange || (selectedCourseCode != null && !selection.daySnapshotsByDate.containsKey(cur))) {
            selectedDate = when {
                selection.daySnapshotsByDate.containsKey(heatmap.endDate) -> heatmap.endDate
                selection.daySnapshotsByDate.isNotEmpty() -> selection.daySnapshotsByDate.keys.max()
                else -> heatmap.endDate
            }
        }
    }

    Box(
        modifier = modifier
            .verticalEdgeFade(topEdgeHeight = 18.dp, bottomEdgeHeight = 44.dp)
    ) {
        when {
            // Loading State
            heatmap == null && isLoading -> {
                HeatmapSkeletonBody(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 18.dp, bottom = 48.dp)
                )
            }

            // Error State
            heatmap == null && errorMsg != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 18.dp, bottom = 48.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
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
                                    text = errorMsg,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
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
                }
            }

            // Content List
            heatmap != null && selection != null -> {
                val monthBlocks = remember(heatmap.startDate, heatmap.endDate) {
                    buildHeatmapMonthBlocks(heatmap.startDate, heatmap.endDate)
                }
                val activeDay = selectedDate ?: heatmap.endDate
                val daySessions = selection.sessionsByDate[activeDay].orEmpty()
                val listState = rememberLazyListState()
                val scope = rememberCoroutineScope()

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .pauseBackgroundWhileScrolling(listState),
                    contentPadding = PaddingValues(start = contentHorizontalPadding, end = contentHorizontalPadding, top = 18.dp, bottom = 48.dp)
                ) {
                    if (errorMsg != null) {
                        item(key = "heatmap_banner_err") {
                            Text(
                                text = errorMsg,
                                fontSize = 12.5.sp,
                                color = colors.dangerRed,
                                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp)
                            )
                        }
                    }

                    // Filter Bar
                    if (heatmap.courses.isNotEmpty()) {
                        item(key = "course_filter_bar") {
                            HeatmapFilterBar(
                                hasActiveFilter = selectedCourseCode != null,
                                accent = accent,
                                onOpenFilter = { showFilterDialog = true },
                                onSelectAll = { selectedCourseCode = null },
                                modifier = Modifier.padding(bottom = 12.dp)
                            )
                        }
                    }

                    // Heatmap Card
                    item(key = "heatmap_grid") {
                        val effectiveStatsExpanded = alwaysShowStats || isStatsExpanded
                        HeatmapGridCard(
                            monthBlocks = monthBlocks,
                            snapshotsByDate = selection.daySnapshotsByDate,
                            selectedDate = activeDay,
                            summary = selection.summary,
                            isStatsExpanded = effectiveStatsExpanded,
                            showStatsToggle = !alwaysShowStats,
                            onToggleStats = {
                                if (!alwaysShowStats) isStatsExpanded = !isStatsExpanded
                            },
                            accent = accent,
                            onSelectDate = { tappedDate ->
                                selectedDate = tappedDate
                                val dayHeaderIndex = (if (errorMsg != null) 1 else 0) +
                                    (if (heatmap.courses.isNotEmpty()) 1 else 0) + 1
                                val headerVisible = listState.layoutInfo.visibleItemsInfo.any {
                                    it.index == dayHeaderIndex
                                }
                                if (!headerVisible) {
                                    scope.launch { listState.animateScrollToItem(dayHeaderIndex) }
                                }
                            },
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                    }

                    // Day Header
                    item(key = "day_details_header") {
                        AnimatedContent(
                            targetState = activeDay,
                            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                            label = "day_header_transition"
                        ) { dayKey ->
                            Text(
                                text = formatPrettyDayHeader(dayKey),
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 10.dp)
                            )
                        }
                    }

                    // Session List
                    if (daySessions.isEmpty()) {
                        item(key = "day_sessions_empty") {
                            GlassSurface(
                                shape = RoundedCornerShape(28.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 28.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (heatmap.summary.totalSessions == 0) {
                                            emptySessionsText
                                        } else {
                                            "No classes recorded."
                                        },
                                        fontSize = 13.5.sp,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = daySessions,
                            key = { _, item -> "${activeDay}_${item.sessionId}" }
                        ) { index, session ->
                            HeatmapSessionRow(
                                session = session,
                                index = index,
                                totalCount = daySessions.size
                            )
                        }
                    }
                }
            }
        }
    }

    if (showFilterDialog && heatmap != null) {
        HeatmapCourseFilterDialog(
            courses = heatmap.courses,
            selectedCourseCode = selectedCourseCode,
            onApply = { selectedCourseCode = it },
            onDismiss = { showFilterDialog = false }
        )
    }
}

// Summary Stats
@Composable
private fun HeatmapSummaryContent(
    summary: StudentHeatmapSummary,
    accent: Color
) {
    val colors = AppTheme.colors
    val countable = summary.presentCount + summary.absentCount
    val pctText = summary.attendancePercentage?.let { pct ->
        if (pct % 1.0 == 0.0) "${pct.toInt()}%" else "${pct}%"
    } ?: "—"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
    ) {
        GlassDivider(modifier = Modifier.fillMaxWidth())

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Attendance",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textSecondary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = pctText,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (summary.attendancePercentage != null) accent else colors.textPrimary
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Attended",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textSecondary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${summary.presentCount} / $countable",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                if (summary.leaveCount > 0) {
                    Text(
                        text = "${summary.leaveCount} leave",
                        fontSize = 11.sp,
                        color = colors.infoBlue
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = "Streak",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textSecondary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${summary.currentStreakDays}d",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
            }
        }
    }
}

// Filter Bar
@Composable
private fun HeatmapFilterBar(
    hasActiveFilter: Boolean,
    accent: Color,
    onOpenFilter: () -> Unit,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = AppTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GlassSurface(
            shape = RoundedCornerShape(20.dp),
            onClick = onOpenFilter,
            border = if (hasActiveFilter) BorderStroke(1.dp, accent.copy(alpha = 0.55f)) else null
        ) {
            Row(
                modifier = Modifier
                    .then(
                        if (hasActiveFilter) Modifier.background(accent.copy(alpha = 0.18f))
                        else Modifier
                    )
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FilterList,
                    contentDescription = "Filter",
                    tint = if (hasActiveFilter) colors.textPrimary else colors.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (hasActiveFilter) "Filter (1)" else "Filter",
                    fontSize = 12.5.sp,
                    fontWeight = if (hasActiveFilter) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (hasActiveFilter) colors.textPrimary else colors.textSecondary
                )
            }
        }

        val isAllSelected = !hasActiveFilter
        GlassSurface(
            shape = RoundedCornerShape(20.dp),
            onClick = onSelectAll,
            border = if (isAllSelected) BorderStroke(1.dp, accent.copy(alpha = 0.55f)) else null
        ) {
            Box(
                modifier = Modifier
                    .then(
                        if (isAllSelected) Modifier.background(accent.copy(alpha = 0.18f))
                        else Modifier
                    )
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "All",
                    fontSize = 12.5.sp,
                    fontWeight = if (isAllSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isAllSelected) colors.textPrimary else colors.textSecondary
                )
            }
        }
    }
}

// Filter Dialog
@Composable
private fun HeatmapCourseFilterDialog(
    courses: List<StudentHeatmapCourseItem>,
    selectedCourseCode: String?,
    onApply: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    var pendingCourse by remember { mutableStateOf(selectedCourseCode) }
    val colors = AppTheme.colors
    val accent = colors.featureMyAttendance

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        DialogDimEffect(0.28f)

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
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Filter",
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    color = colors.textPrimary
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    courses.forEach { course ->
                        val isSel = pendingCourse == course.courseCode
                        GlassSurface(
                            shape = RoundedCornerShape(22.dp),
                            nested = true,
                            onClick = { pendingCourse = if (isSel) null else course.courseCode },
                            border = BorderStroke(
                                1.dp,
                                if (isSel) accent.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.14f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (isSel) Modifier.background(accent.copy(alpha = 0.28f))
                                        else Modifier
                                    )
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = course.courseName,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                    color = colors.textPrimary
                                )
                            }
                        }
                    }
                }

                GlassDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = {
                        pendingCourse = null
                        onApply(null)
                        onDismiss()
                    }) {
                        Text("Reset", color = colors.textSecondary, fontWeight = FontWeight.Medium)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    GlassGlowButton(
                        onClick = {
                            onApply(pendingCourse)
                            onDismiss()
                        },
                        minHeight = 40.dp,
                        shape = CircleShape,
                        glowColor = profileAccentColor(),
                        glowActive = true,
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = "Apply",
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

// Heatmap Grid
@Composable
private fun HeatmapGridCard(
    monthBlocks: List<HeatmapMonthBlock>,
    snapshotsByDate: Map<String, HeatmapDaySnapshot>,
    selectedDate: String,
    summary: StudentHeatmapSummary,
    isStatsExpanded: Boolean,
    showStatsToggle: Boolean = true,
    onToggleStats: () -> Unit,
    accent: Color,
    onSelectDate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val scrollState = rememberScrollState()

    // Auto Scroll — lands on the newest month column after initial layout
    LaunchedEffect(monthBlocks.size) {
        if (monthBlocks.isNotEmpty()) {
            scrollState.scrollTo(scrollState.maxValue)
        }
    }

    val cellSize = 15.dp
    val cellGap = 4.dp
    val monthBlockGap = 10.dp
    val monthHeaderHeight = 18.dp
    val monthGridGap = 6.dp
    val dayAxisLabels = remember { listOf("M", "T", "W", "T", "F", "S", "S") }
    val monthLabelStyle = remember(colors.textSecondary) {
        TextStyle(
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            color = colors.textSecondary.copy(alpha = 0.85f),
            platformStyle = PlatformTextStyle(includeFontPadding = false)
        )
    }
    val dayAxisTextStyle = remember(colors.textSecondary) {
        TextStyle(
            fontSize = 9.5.sp,
            lineHeight = 10.sp,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.Center,
            color = colors.textSecondary.copy(alpha = 0.72f),
            platformStyle = PlatformTextStyle(includeFontPadding = false)
        )
    }

    GlassSurface(
        onClick = if (showStatsToggle) {
            {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggleStats()
            }
        } else null,
        shape = RoundedCornerShape(28.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                // Weekday Axis — aligned to month grid row offsets
                Column(modifier = Modifier.padding(end = 8.dp)) {
                    Box(modifier = Modifier.height(monthHeaderHeight))
                    Spacer(modifier = Modifier.height(monthGridGap))
                    Column(verticalArrangement = Arrangement.spacedBy(cellGap)) {
                        dayAxisLabels.forEach { label ->
                            Box(
                                modifier = Modifier.size(width = 14.dp, height = cellSize),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = dayAxisTextStyle
                                )
                            }
                        }
                    }
                }

                // Month Canvas — single Canvas avoids ~200 nested cell composables
                val density = LocalDensity.current
                val textMeasurer = rememberTextMeasurer()
                val cellPx = with(density) { cellSize.toPx() }
                val cellGapPx = with(density) { cellGap.toPx() }
                val monthGapPx = with(density) { monthBlockGap.toPx() }
                val headerPx = with(density) { monthHeaderHeight.toPx() }
                val headerGridGapPx = with(density) { monthGridGap.toPx() }
                val tileRadiusPx = with(density) { 4.dp.toPx() }
                val selectionStrokePx = with(density) { 1.5.dp.toPx() }
                val stepPx = cellPx + cellGapPx

                val monthOffsetsPx = remember(monthBlocks, cellPx, cellGapPx, monthGapPx) {
                    val offsets = FloatArray(monthBlocks.size)
                    var cursor = 0f
                    monthBlocks.forEachIndexed { idx, block ->
                        offsets[idx] = cursor
                        val blockW = if (block.columns.isEmpty()) 0f else {
                            block.columns.size * cellPx + (block.columns.size - 1) * cellGapPx
                        }
                        cursor += blockW + if (idx < monthBlocks.lastIndex) monthGapPx else 0f
                    }
                    offsets to cursor
                }
                val blockStartXs = monthOffsetsPx.first
                val monthLayouts = remember(monthBlocks, monthLabelStyle, textMeasurer) {
                    monthBlocks.map { block ->
                        textMeasurer.measure(
                            text = block.monthLabel,
                            style = monthLabelStyle
                        )
                    }
                }
                val totalCanvasWidthDp = with(density) { monthOffsetsPx.second.coerceAtLeast(1f).toDp() }
                val totalCanvasHeightDp = monthHeaderHeight + monthGridGap + cellSize * 7 + cellGap * 6
                val latestBlocks by rememberUpdatedState(monthBlocks)
                val latestOnSelectDate by rememberUpdatedState(onSelectDate)
                val latestHaptic by rememberUpdatedState(haptic)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(scrollState)
                ) {
                    Canvas(
                        modifier = Modifier
                            .size(width = totalCanvasWidthDp, height = totalCanvasHeightDp)
                            .semantics {
                                contentDescription = buildCellDescription(selectedDate, snapshotsByDate[selectedDate])
                            }
                            .pointerInput(cellPx, cellGapPx, monthGapPx, headerPx, headerGridGapPx) {
                                detectTapGestures { offset ->
                                    val gridTop = headerPx + headerGridGapPx
                                    if (offset.y < gridTop) return@detectTapGestures
                                    val row = ((offset.y - gridTop) / stepPx).toInt()
                                    if (row !in 0 until 7) return@detectTapGestures
                                    val inRowY = (offset.y - gridTop) - row * stepPx
                                    if (inRowY > cellPx) return@detectTapGestures

                                    val blocks = latestBlocks
                                    for (bIdx in blocks.indices) {
                                        val block = blocks[bIdx]
                                        val startX = blockStartXs.getOrNull(bIdx) ?: continue
                                        val blockW = if (block.columns.isEmpty()) 0f else {
                                            block.columns.size * cellPx + (block.columns.size - 1) * cellGapPx
                                        }
                                        if (offset.x < startX || offset.x > startX + blockW) continue
                                        val localX = offset.x - startX
                                        val colIdx = (localX / stepPx).toInt()
                                        if (colIdx !in block.columns.indices) break
                                        if (localX - colIdx * stepPx > cellPx) break
                                        val tappedDate = block.columns[colIdx].days.getOrNull(row) ?: break
                                        latestHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        latestOnSelectDate(tappedDate)
                                        break
                                    }
                                }
                            }
                    ) {
                        val corner = CornerRadius(tileRadiusPx, tileRadiusPx)
                        val tileSize = Size(cellPx, cellPx)
                        val strokeStyle = Stroke(width = selectionStrokePx)
                        val selTileSize = Size(cellPx - selectionStrokePx, cellPx - selectionStrokePx)
                        val halfStroke = selectionStrokePx * 0.5f
                        val gridTop = headerPx + headerGridGapPx
                        val selectedColor = colors.textPrimary.copy(alpha = 0.90f)

                        monthBlocks.forEachIndexed { bIdx, block ->
                            val blockX = blockStartXs[bIdx]
                            val blockW = if (block.columns.isEmpty()) 0f else {
                                block.columns.size * cellPx + (block.columns.size - 1) * cellGapPx
                            }
                            val layoutResult = monthLayouts[bIdx]
                            val labelX = (blockX + (blockW - layoutResult.size.width) * 0.5f)
                                .coerceIn(0f, (size.width - layoutResult.size.width).coerceAtLeast(0f))
                            val labelY = ((headerPx - layoutResult.size.height) * 0.5f).coerceAtLeast(0f)
                            drawText(
                                textLayoutResult = layoutResult,
                                topLeft = Offset(labelX, labelY)
                            )

                            block.columns.forEachIndexed { cIdx, col ->
                                val x = blockX + cIdx * stepPx
                                for (row in 0 until 7) {
                                    val dateStr = col.days[row] ?: continue
                                    val y = gridTop + row * stepPx
                                    val snap = snapshotsByDate[dateStr]
                                    val fill = heatmapCellFillColor(snap)
                                    drawRoundRect(
                                        color = fill,
                                        topLeft = Offset(x, y),
                                        size = tileSize,
                                        cornerRadius = corner
                                    )
                                    if (dateStr == selectedDate) {
                                        drawRoundRect(
                                            color = selectedColor,
                                            topLeft = Offset(x + halfStroke, y + halfStroke),
                                            size = selTileSize,
                                            cornerRadius = corner,
                                            style = strokeStyle
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Legend Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (showStatsToggle) Arrangement.SpaceBetween else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showStatsToggle) {
                    val chevronRotation by animateFloatAsState(
                        targetValue = if (isStatsExpanded) 180f else 0f,
                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                        label = "heatmap_stats_chevron"
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = if (isStatsExpanded) "Collapse stats" else "Expand stats",
                        tint = colors.textSecondary.copy(alpha = 0.65f),
                        modifier = Modifier
                            .size(16.dp)
                            .rotate(chevronRotation)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Less",
                        fontSize = 10.sp,
                        color = colors.textSecondary.copy(alpha = 0.78f),
                        modifier = Modifier.padding(end = 2.dp)
                    )
                    (listOf(HEATMAP_EMPTY_TILE_COLOR) + GITHUB_HEAT_GREENS).forEach { fill ->
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(fill)
                        )
                    }
                    Text(
                        text = "More",
                        fontSize = 10.sp,
                        color = colors.textSecondary.copy(alpha = 0.78f),
                        modifier = Modifier.padding(start = 2.dp)
                    )
                }
            }

            // Expandable Summary
            AnimatedVisibility(
                visible = isStatsExpanded,
                enter = expandVertically(
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    expandFrom = Alignment.Top
                ) + fadeIn(animationSpec = tween(durationMillis = 180)),
                exit = shrinkVertically(
                    animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                    shrinkTowards = Alignment.Top
                ) + fadeOut(animationSpec = tween(durationMillis = 140))
            ) {
                HeatmapSummaryContent(
                    summary = summary,
                    accent = accent
                )
            }
        }
    }
}

// Tile Colors
private val HEATMAP_EMPTY_TILE_COLOR = Color.Black.copy(alpha = 0.42f)
private val HEATMAP_MISSED_TILE_COLOR = Color(0xFF451A1E)

private val GITHUB_HEAT_GREENS = listOf(
    Color(0xFF0E4429),
    Color(0xFF006D32),
    Color(0xFF26A641),
    Color(0xFF39D353)
)

private fun heatmapCellFillColor(snapshot: HeatmapDaySnapshot?): Color {
    if (snapshot == null || snapshot.totalSessionsCount == 0) {
        return HEATMAP_EMPTY_TILE_COLOR
    }
    if (snapshot.presentCount == 0) {
        return HEATMAP_MISSED_TILE_COLOR
    }
    return GITHUB_HEAT_GREENS[(snapshot.level - 1).coerceIn(0, GITHUB_HEAT_GREENS.lastIndex)]
}

// Cell Accessibility
private fun buildCellDescription(dateStr: String, snapshot: HeatmapDaySnapshot?): String {
    if (snapshot == null || snapshot.totalSessionsCount == 0) return "$dateStr: No sessions"
    return "$dateStr: ${snapshot.presentCount} present, ${snapshot.absentCount} absent, ${snapshot.leaveCount} leave"
}

// Session Row
@Composable
private fun HeatmapSessionRow(
    session: StudentHeatmapSessionItem,
    index: Int,
    totalCount: Int
) {
    val colors = AppTheme.colors
    val normalizedStatus = session.status.uppercase()
    val statusLabel: String
    val statusColor: Color

    when (normalizedStatus) {
        "PRESENT" -> {
            statusLabel = "Present"
            statusColor = colors.successGreen
        }
        "LEAVE" -> {
            statusLabel = "Leave"
            statusColor = colors.infoBlue
        }
        else -> {
            statusLabel = "Absent"
            statusColor = colors.dangerRed
        }
    }

    val title = session.subjectName?.takeIf { it.isNotBlank() }
        ?: session.courseName?.takeIf { it.isNotBlank() }
        ?: session.courseCode?.takeIf { it.isNotBlank() }
        ?: "Class Session"

    GlassSurface(
        shape = connectedCardSliceShape(index, totalCount, 28.dp),
        sliceEdge = connectedSliceEdge(index, totalCount),
        sliceCornerRadius = 28.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (index > 0) {
                AppDivider(glass = true, startIndent = 18.dp)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassStatusAccent(statusColor)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "$title, $statusLabel"
                    }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

// Skeleton Loader
@Composable
private fun HeatmapSkeletonBody(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "heatmap_skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.62f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "heatmap_skeleton_alpha"
    )
    val barColor = AppTheme.colors.textSecondary.copy(alpha = 0.22f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassSurface(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .padding(18.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.7f)
                        .height(18.dp)
                        .alpha(pulse)
                        .background(barColor, RoundedCornerShape(8.dp))
                )
            }
        }
        GlassSurface(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .padding(18.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(pulse)
                        .background(barColor.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                )
            }
        }
        GlassSurface(shape = RoundedCornerShape(26.dp), modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.55f)
                        .height(16.dp)
                        .alpha(pulse)
                        .background(barColor, RoundedCornerShape(8.dp))
                )
                Box(
                    modifier = Modifier
                        .width(60.dp)
                        .height(24.dp)
                        .alpha(pulse)
                        .background(barColor, CircleShape)
                )
            }
        }
    }
}
