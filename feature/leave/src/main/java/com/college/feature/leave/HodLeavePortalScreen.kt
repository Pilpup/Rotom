package com.college.feature.leave

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.college.core.ui.components.CollapsingHeaderScaffold
import com.college.core.ui.components.GlassPullToRefreshContainer
import com.college.core.ui.components.rememberCollapsingHeaderState
import com.college.core.ui.theme.AppTheme
import com.college.feature.leave.network.LeaveApplicationResponse

// HOD leave approval portal: department queue with approve/reject and feedback.
@Composable
fun HodLeavePortalScreen(
    applications: List<LeaveApplicationResponse>,
    isLoading: Boolean,
    isReviewing: Boolean,
    message: String?,
    onLoad: () -> Unit,
    onReview: (String, String, String?) -> Unit,
    onBack: () -> Unit
) {
    LaunchedEffect(Unit) { onLoad() }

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
            onRefresh = onLoad,
            indicatorColor = AppTheme.colors.featureLeaveApprovals,
            modifier = Modifier.fillMaxSize()
        ) {
            CollapsingHeaderScaffold(
                title = "Leave Approvals",
                state = headerState,
                onBack = onBack,
                collapsedHeight = 56.dp
            ) { headerSpacerHeight ->
                Column(modifier = Modifier.fillMaxSize()) {
                    Spacer(modifier = Modifier.height(headerSpacerHeight))

                    HodLeaveRequestsView(
                        applications = applications,
                        isLoading = isLoading,
                        isReviewing = isReviewing,
                        message = message,
                        onReview = onReview,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 16.dp)
                    )
                }
            }
        }
    }
}
