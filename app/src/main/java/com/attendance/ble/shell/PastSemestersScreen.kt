package com.attendance.ble.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.college.core.model.AcademicTermInfo
import com.college.core.model.User
import com.college.core.network.NetworkResult
import com.college.core.network.model.ArchivedCourseDto
import com.college.core.network.model.ArchivedLeaveDto
import com.college.core.network.model.ArchivedSessionDto
import com.college.core.network.model.TermArchiveResponseDto
import com.college.core.network.repository.CollegeRepository
import com.college.core.ui.components.AppDivider
import com.college.core.ui.components.CollapsingHeaderScaffold
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassPullToRefreshContainer
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.connectedCardSliceShape
import com.college.core.ui.components.connectedSliceEdge
import com.college.core.ui.components.rememberCollapsingHeaderState
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun PastSemestersScreen(
    user: User,
    onBack: () -> Unit,
    onShareExport: (content: String, fileName: String, mimeType: String, subject: String, chooserTitle: String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val repo = CollegeRepository.default

    var terms by remember(user.id, user.collegeId) { mutableStateOf(repo.cachedTerms()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var selectedTerm by remember { mutableStateOf<AcademicTermInfo?>(null) }
    var archiveDetail by remember { mutableStateOf<TermArchiveResponseDto?>(null) }
    var isLoadingArchive by remember { mutableStateOf(false) }
    var exportingFormat by remember { mutableStateOf<String?>(null) }
    var selectedDetailTab by remember { mutableIntStateOf(0) } // 0 = Sessions, 1 = Courses, 2 = Leaves

    fun loadTerms(forceRefresh: Boolean = true) {
        if (forceRefresh) isRefreshing = true
        errorMessage = null
        scope.launch(Dispatchers.IO) {
            repo.refreshMyCollegeAndSyncSession()
            val res = repo.fetchTerms()
            withContext(Dispatchers.Main) {
                isRefreshing = false
                when (res) {
                    is NetworkResult.Success -> terms = res.data
                    is NetworkResult.Error -> if (terms.isEmpty()) errorMessage = res.message
                    is NetworkResult.Exception -> if (terms.isEmpty()) {
                        errorMessage = res.throwable.localizedMessage ?: "Could not load semesters"
                    }
                }
            }
        }
    }

    fun openTerm(term: AcademicTermInfo) {
        selectedTerm = term
        selectedDetailTab = 0
        errorMessage = null
        archiveDetail = repo.cachedTermArchive(term.id)
        isLoadingArchive = archiveDetail == null
        scope.launch(Dispatchers.IO) {
            val res = repo.fetchTermArchive(term.id)
            withContext(Dispatchers.Main) {
                isLoadingArchive = false
                when (res) {
                    is NetworkResult.Success -> archiveDetail = res.data
                    is NetworkResult.Error -> if (archiveDetail == null) errorMessage = res.message
                    is NetworkResult.Exception -> if (archiveDetail == null) {
                        errorMessage = res.throwable.localizedMessage ?: "Could not load archive"
                    }
                }
            }
        }
    }

    fun exportTerm(term: AcademicTermInfo, format: String) {
        if (exportingFormat != null) return
        exportingFormat = format
        errorMessage = null
        scope.launch(Dispatchers.IO) {
            val res = repo.exportTerm(term.id, format = format)
            withContext(Dispatchers.Main) {
                exportingFormat = null
                when (res) {
                    is NetworkResult.Success -> {
                        val safeCode = term.code.lowercase(Locale.US).replace(Regex("[^a-z0-9_-]+"), "_")
                        val safeCollege = (user.collegeCode ?: "college").lowercase(Locale.US)
                        val ext = if (format == "json") "json" else "csv"
                        val mime = if (format == "json") "application/json" else "text/csv"
                        onShareExport(
                            res.data,
                            "${safeCollege}_${safeCode}.$ext",
                            mime,
                            "${user.collegeName ?: "College"} - ${term.name}",
                            "Export ${term.name} ($format)"
                        )
                    }
                    is NetworkResult.Error -> errorMessage = res.message
                    is NetworkResult.Exception -> {
                        errorMessage = res.throwable.localizedMessage ?: "Export failed"
                    }
                }
            }
        }
    }

    LaunchedEffect(user.id, user.collegeId) {
        loadTerms(forceRefresh = true)
    }

    val handleTopBack: () -> Unit = {
        if (selectedTerm != null) {
            selectedTerm = null
            archiveDetail = null
            errorMessage = null
        } else {
            onBack()
        }
    }

    BackHandler(enabled = selectedTerm != null) {
        handleTopBack()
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

        LaunchedEffect(selectedTerm?.id) {
            headerState.resetExpanded()
        }

        GlassPullToRefreshContainer(
            isRefreshing = if (selectedTerm == null) isRefreshing else isLoadingArchive,
            onRefresh = {
                val activeSelected = selectedTerm
                if (activeSelected == null) loadTerms(forceRefresh = true) else openTerm(activeSelected)
            },
            indicatorColor = AppTheme.colors.featureOlderSessions,
            modifier = Modifier.fillMaxSize()
        ) {
            CollapsingHeaderScaffold(
                title = selectedTerm?.name ?: "Past Semesters",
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
                        val currentTerm = selectedTerm
                        if (currentTerm == null) {
                            TermsListContent(
                                user = user,
                                terms = terms,
                                isRefreshing = isRefreshing,
                                exportingFormat = exportingFormat,
                                errorMessage = errorMessage,
                                onSelectTerm = ::openTerm,
                                onExportTerm = ::exportTerm
                            )
                        } else {
                            TermArchiveDetailContent(
                                term = currentTerm,
                                archive = archiveDetail,
                                isLoading = isLoadingArchive,
                                exportingFormat = exportingFormat,
                                errorMessage = errorMessage,
                                selectedTab = selectedDetailTab,
                                onSelectTab = { selectedDetailTab = it },
                                onExport = { fmt -> exportTerm(currentTerm, fmt) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TermsListContent(
    user: User,
    terms: List<AcademicTermInfo>,
    isRefreshing: Boolean,
    exportingFormat: String?,
    errorMessage: String?,
    onSelectTerm: (AcademicTermInfo) -> Unit,
    onExportTerm: (AcademicTermInfo, String) -> Unit
) {
    val colors = AppTheme.colors
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .verticalEdgeFade(topEdgeHeight = 18.dp, bottomEdgeHeight = 44.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "college_banner") {
            GlassSurface(
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = user.collegeName ?: user.collegeCode ?: "College Profile",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    val statusDesc = if (user.isSemesterPaused()) {
                        "${user.activeTermName ?: "Semester"} ended • Attendance & leaves paused"
                    } else {
                        "Active: ${user.activeTermName ?: "Current Semester"}"
                    }
                    Text(
                        text = statusDesc,
                        fontSize = 13.sp,
                        color = if (user.isSemesterPaused()) colors.warningAmber else colors.textSecondary
                    )
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            item(key = "terms_error") {
                ErrorBanner(errorMessage)
            }
        }

        if (terms.isEmpty() && !isRefreshing) {
            item(key = "terms_empty") {
                GlassSurface(
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No semester records found for this college yet.",
                        fontSize = 14.sp,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else {
            itemsIndexed(items = terms, key = { _, t -> t.id }) { idx, term ->
                GlassSurface(
                    shape = connectedCardSliceShape(idx, terms.size, 22.dp),
                    sliceEdge = connectedSliceEdge(idx, terms.size),
                    sliceCornerRadius = 22.dp,
                    onClick = { onSelectTerm(term) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (idx > 0) AppDivider(glass = true)
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = term.name,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = "${term.code} • Started ${formatIsoDateShort(term.startedAt)}" +
                                            (term.endedAt?.let { " • Ended ${formatIsoDateShort(it)}" } ?: ""),
                                        fontSize = 12.sp,
                                        color = colors.textSecondary
                                    )
                                }
                                TermStatusBadge(status = term.status)
                            }

                            term.archiveSummary?.let { summary ->
                                Text(
                                    text = "${summary.totalCourses} courses • ${summary.totalSessions} sessions • " +
                                        "${String.format(Locale.US, "%.1f", summary.averageAttendancePct)}% avg • " +
                                        "${summary.totalLeaveApplications} leaves",
                                    fontSize = 12.5.sp,
                                    color = colors.textSecondary
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SmallExportPill(
                                    label = if (exportingFormat == "csv") "Exporting…" else "Export CSV",
                                    accent = colors.featureOlderSessions,
                                    onClick = { onExportTerm(term, "csv") }
                                )
                                SmallExportPill(
                                    label = if (exportingFormat == "json") "Exporting…" else "Export JSON",
                                    accent = colors.primaryPurple,
                                    onClick = { onExportTerm(term, "json") }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TermArchiveDetailContent(
    term: AcademicTermInfo,
    archive: TermArchiveResponseDto?,
    isLoading: Boolean,
    exportingFormat: String?,
    errorMessage: String?,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onExport: (String) -> Unit
) {
    val colors = AppTheme.colors
    val sessions = archive?.sessions.orEmpty()
    val courses = archive?.courses.orEmpty()
    val leaves = archive?.leaves.orEmpty()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .verticalEdgeFade(topEdgeHeight = 18.dp, bottomEdgeHeight = 44.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "archive_header") {
            GlassSurface(
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${term.name} (${term.code})",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Started ${formatIsoDateShort(term.startedAt)}" +
                                    (term.endedAt?.let { " • Ended ${formatIsoDateShort(it)}" } ?: ""),
                                fontSize = 12.sp,
                                color = colors.textSecondary
                            )
                        }
                        TermStatusBadge(status = term.status)
                    }

                    (archive?.term?.archiveSummary?.toDomain() ?: term.archiveSummary)?.let { s ->
                        Text(
                            text = "${s.totalCourses} courses • ${s.completedSessions}/${s.totalSessions} sessions completed • " +
                                "${String.format(Locale.US, "%.1f", s.averageAttendancePct)}% avg • " +
                                "${s.approvedLeaves}/${s.totalLeaveApplications} leaves approved",
                            fontSize = 12.5.sp,
                            color = colors.textSecondary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GlassGlowButton(
                            onClick = { onExport("csv") },
                            enabled = exportingFormat == null,
                            modifier = Modifier.weight(1f),
                            minHeight = 42.dp,
                            shape = RoundedCornerShape(18.dp),
                            glowColor = colors.featureOlderSessions
                        ) {
                            Text(
                                text = if (exportingFormat == "csv") "Exporting…" else "Export CSV",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                        }
                        GlassGlowButton(
                            onClick = { onExport("json") },
                            enabled = exportingFormat == null,
                            modifier = Modifier.weight(1f),
                            minHeight = 42.dp,
                            shape = RoundedCornerShape(18.dp),
                            glowColor = colors.primaryPurple
                        ) {
                            Text(
                                text = if (exportingFormat == "json") "Exporting…" else "Export JSON",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            item(key = "archive_err") { ErrorBanner(errorMessage) }
        }

        item(key = "archive_tabs") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    0 to "Sessions (${sessions.size})",
                    1 to "Courses (${courses.size})",
                    2 to "Leaves (${leaves.size})"
                ).forEach { (idx, label) ->
                    val selected = selectedTab == idx
                    GlassSurface(
                        shape = RoundedCornerShape(18.dp),
                        onClick = { onSelectTab(idx) },
                        border = if (selected) BorderStroke(1.dp, colors.featureOlderSessions.copy(alpha = 0.6f)) else null
                    ) {
                        Box(
                            modifier = Modifier
                                .then(
                                    if (selected) Modifier.background(colors.featureOlderSessions.copy(alpha = 0.16f))
                                    else Modifier
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) colors.textPrimary else colors.textSecondary
                            )
                        }
                    }
                }
            }
        }

        if (isLoading && archive == null) {
            item(key = "archive_loading") {
                GlassSurface(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Loading semester archive…",
                        fontSize = 14.sp,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            when (selectedTab) {
                0 -> {
                    if (sessions.isEmpty()) {
                        item(key = "empty_sessions") { EmptyArchiveCard("No attendance sessions in this semester.") }
                    } else {
                        itemsIndexed(sessions, key = { _, s -> s.id }) { idx, session ->
                            ArchivedSessionRow(session = session, idx = idx, total = sessions.size)
                        }
                    }
                }
                1 -> {
                    if (courses.isEmpty()) {
                        item(key = "empty_courses") { EmptyArchiveCard("No courses recorded in this semester.") }
                    } else {
                        itemsIndexed(courses, key = { _, c -> c.id }) { idx, course ->
                            ArchivedCourseRow(course = course, idx = idx, total = courses.size)
                        }
                    }
                }
                else -> {
                    if (leaves.isEmpty()) {
                        item(key = "empty_leaves") { EmptyArchiveCard("No leave applications in this semester.") }
                    } else {
                        itemsIndexed(leaves, key = { _, l -> l.id }) { idx, leave ->
                            ArchivedLeaveRow(leave = leave, idx = idx, total = leaves.size)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchivedSessionRow(session: ArchivedSessionDto, idx: Int, total: Int) {
    val colors = AppTheme.colors
    GlassSurface(
        shape = connectedCardSliceShape(idx, total, 22.dp),
        sliceEdge = connectedSliceEdge(idx, total),
        sliceCornerRadius = 22.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (idx > 0) AppDivider(glass = true)
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${session.courseCode ?: ""} ${session.courseName ?: "Session"}".trim(),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    val statusLabel = session.studentStatus ?: "${session.totalVerified}/${session.totalEnrolled}"
                    val statusColor = when (session.studentStatus?.uppercase(Locale.US)) {
                        "VERIFIED", "PRESENT", "MANUAL_OVERRIDE" -> colors.successGreen
                        "UNVERIFIED" -> colors.warningAmber
                        "ABSENT" -> colors.dangerRed
                        else -> colors.textSecondary
                    }
                    Text(
                        text = statusLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = statusColor
                    )
                }
                Text(
                    text = listOfNotNull(
                        formatIsoDateShort(session.startedAt),
                        session.teacherName,
                        session.classType,
                        session.unit
                    ).filter { it.isNotBlank() }.joinToString(" • "),
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun ArchivedCourseRow(course: ArchivedCourseDto, idx: Int, total: Int) {
    val colors = AppTheme.colors
    GlassSurface(
        shape = connectedCardSliceShape(idx, total, 22.dp),
        sliceEdge = connectedSliceEdge(idx, total),
        sliceCornerRadius = 22.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (idx > 0) AppDivider(glass = true)
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "${course.courseCode} • ${course.courseName}",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
                Text(
                    text = listOfNotNull(
                        course.program,
                        course.department,
                        course.semester?.let { "Sem $it" }
                    ).joinToString(" • ").ifBlank { "General" },
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun ArchivedLeaveRow(leave: ArchivedLeaveDto, idx: Int, total: Int) {
    val colors = AppTheme.colors
    GlassSurface(
        shape = connectedCardSliceShape(idx, total, 22.dp),
        sliceEdge = connectedSliceEdge(idx, total),
        sliceCornerRadius = 22.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (idx > 0) AppDivider(glass = true)
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = leave.studentName ?: leave.rollNumber ?: "Student",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = leave.status,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = when (leave.status.uppercase(Locale.US)) {
                            "APPROVED" -> colors.successGreen
                            "REJECTED" -> colors.dangerRed
                            else -> colors.warningAmber
                        }
                    )
                }
                Text(
                    text = "${leave.fromDate} → ${leave.toDate} • ${leave.department}",
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
                Text(
                    text = leave.reason,
                    fontSize = 12.5.sp,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun TermStatusBadge(status: String) {
    val colors = AppTheme.colors
    val upper = status.uppercase(Locale.US)
    val tone = when (upper) {
        "ACTIVE" -> colors.successGreen
        "ENDED", "PAUSED" -> colors.warningAmber
        else -> colors.featureOlderSessions
    }
    GlassSurface(
        shape = RoundedCornerShape(12.dp),
        nested = true,
        border = BorderStroke(1.dp, tone.copy(alpha = 0.45f))
    ) {
        Text(
            text = upper,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = tone,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun SmallExportPill(label: String, accent: Color, onClick: () -> Unit) {
    GlassSurface(
        shape = RoundedCornerShape(14.dp),
        nested = true,
        onClick = onClick,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = AppTheme.colors.textPrimary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun EmptyArchiveCard(text: String) {
    GlassSurface(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            text = text,
            fontSize = 13.5.sp,
            color = AppTheme.colors.textSecondary,
            modifier = Modifier.padding(18.dp)
        )
    }
}

@Composable
private fun ErrorBanner(message: String) {
    GlassSurface(
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, AppTheme.colors.dangerRed.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            fontSize = 13.sp,
            color = AppTheme.colors.dangerRed,
            modifier = Modifier.padding(14.dp)
        )
    }
}

private fun formatIsoDateShort(iso: String): String {
    return iso.take(10).ifBlank { iso }
}
