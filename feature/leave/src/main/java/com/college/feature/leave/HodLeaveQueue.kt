package com.college.feature.leave

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.college.core.model.SessionState
import com.college.core.network.SessionManager
import com.college.core.ui.components.AppDivider
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.connectedCardSliceShape
import com.college.core.ui.components.connectedSliceEdge
import com.college.core.ui.components.glassStatusAccent
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import com.college.feature.leave.network.LeaveApplicationResponse
import java.util.Locale

// HOD department leave queue: minimal preview rows (student name + status) in connected
// glass slices; tapping any row opens the formatted leave application letter for review.
@Composable
fun HodLeaveRequestsView(
    applications: List<LeaveApplicationResponse>,
    isLoading: Boolean,
    isReviewing: Boolean,
    message: String?,
    onReview: (String, String, String?) -> Unit,
    modifier: Modifier = Modifier,
    headerContent: (@Composable () -> Unit)? = null
) {
    var reviewTarget by remember { mutableStateOf<LeaveApplicationResponse?>(null) }
    var showPendingOnly by remember { mutableStateOf(false) }

    val pendingCount = remember(applications) {
        applications.count { it.status.equals("PENDING", ignoreCase = true) }
    }
    val visibleApplications = remember(applications, showPendingOnly) {
        if (showPendingOnly) {
            applications.filter { it.status.equals("PENDING", ignoreCase = true) }
        } else {
            applications
        }
    }
    val sessionState by SessionManager.default.state.collectAsState()
    val currentUser = (sessionState as? SessionState.Authenticated)?.user
    val isSemesterPaused = currentUser?.isSemesterPaused() == true
    val accent = AppTheme.colors.featureLeaveApprovals

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (headerContent == null) {
                    Modifier.verticalEdgeFade(topEdgeHeight = 18.dp, bottomEdgeHeight = 44.dp)
                } else {
                    Modifier
                }
            ),
        contentPadding = PaddingValues(
            top = if (headerContent == null) 18.dp else 0.dp,
            bottom = 48.dp
        )
    ) {
        if (headerContent != null) {
            item(key = "hod_leave_header") {
                headerContent()
            }
        }

        if (isSemesterPaused) {
            item(key = "hod_leave_paused") {
                GlassSurface(
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, AppTheme.colors.warningAmber.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    Text(
                        text = "${currentUser?.activeTermName ?: "Semester"} has ended. Leave reviews are paused until the next semester starts.",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppTheme.colors.warningAmber,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }
        }

        if (applications.isNotEmpty()) {
            item(key = "hod_leave_filters") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val chips = listOf(
                        false to "All (${applications.size})",
                        true to "Pending ($pendingCount)"
                    )
                    chips.forEach { (pendingOnly, label) ->
                        val selected = showPendingOnly == pendingOnly
                        GlassSurface(
                            shape = RoundedCornerShape(20.dp),
                            onClick = { showPendingOnly = pendingOnly },
                            border = if (selected) BorderStroke(1.dp, accent.copy(alpha = 0.55f)) else null
                        ) {
                            Box(
                                modifier = Modifier
                                    .then(
                                        if (selected) Modifier.background(accent.copy(alpha = 0.18f))
                                        else Modifier
                                    )
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!message.isNullOrBlank()) {
            item(key = "hod_leave_msg") {
                val ok = message.contains("approved", true) || message.contains("rejected", true)
                val tone = if (ok) AppTheme.colors.successGreen else AppTheme.colors.dangerRed
                GlassSurface(
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, tone.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    Text(
                        text = message,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = tone,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }
        }

        if (isLoading && applications.isEmpty()) {
            items(count = 3, key = { "hod_skeleton_$it" }) { index ->
                HodLeaveSkeletonRow(index = index, totalCount = 3)
            }
        } else if (visibleApplications.isEmpty()) {
            item(key = "hod_leave_empty") {
                GlassSurface(
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (showPendingOnly && applications.isNotEmpty()) {
                                "No pending leave applications"
                            } else {
                                "No leave applications for your department"
                            },
                            fontSize = 13.sp,
                            color = AppTheme.colors.textSecondary
                        )
                    }
                }
            }
        } else {
            itemsIndexed(
                items = visibleApplications,
                key = { _, app -> app.id }
            ) { index, app ->
                DepartmentLeavePreviewRow(
                    app = app,
                    index = index,
                    totalCount = visibleApplications.size,
                    onClick = { reviewTarget = app }
                )
            }
        }
    }

    reviewTarget?.let { target ->
        LeaveReviewDialog(
            app = target,
            isReviewing = isReviewing,
            onDismiss = { reviewTarget = null },
            onConfirm = { decision, comment ->
                onReview(target.id, decision, comment)
                reviewTarget = null
            }
        )
    }
}

@Composable
private fun HodLeaveSkeletonRow(index: Int, totalCount: Int) {
    val transition = rememberInfiniteTransition(label = "hod_leave_skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.30f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "hod_skeleton_alpha"
    )
    GlassSurface(
        shape = connectedCardSliceShape(index, totalCount, 22.dp),
        sliceEdge = connectedSliceEdge(index, totalCount),
        sliceCornerRadius = 22.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (index > 0) AppDivider(glass = true, startIndent = 18.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.52f)
                        .height(15.dp)
                        .alpha(pulse)
                        .background(AppTheme.colors.textSecondary.copy(alpha = 0.25f), RoundedCornerShape(7.dp))
                )
            }
        }
    }
}

@Composable
private fun DepartmentLeavePreviewRow(
    app: LeaveApplicationResponse,
    index: Int,
    totalCount: Int,
    onClick: () -> Unit
) {
    val studentName = app.studentName?.takeIf { it.isNotBlank() } ?: "Student"
    val statusUpper = app.status.uppercase(Locale.US)
    val statusAccent = when (statusUpper) {
        "APPROVED" -> AppTheme.colors.successGreen
        "REJECTED" -> AppTheme.colors.dangerRed
        else -> AppTheme.colors.warningAmber
    }

    GlassSurface(
        shape = connectedCardSliceShape(index, totalCount, 22.dp),
        sliceEdge = connectedSliceEdge(index, totalCount),
        sliceCornerRadius = 22.dp,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (index > 0) AppDivider(glass = true, startIndent = 18.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassStatusAccent(statusAccent)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "$studentName, ${statusUpper.lowercase(Locale.US)}"
                    }
                    .padding(horizontal = 18.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = studentName,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
