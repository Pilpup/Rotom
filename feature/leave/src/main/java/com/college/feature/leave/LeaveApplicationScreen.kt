// Leave Screen
package com.college.feature.leave

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.college.core.ui.components.CollapsingHeaderScaffold
import com.college.core.ui.components.GlassPullToRefreshContainer
import com.college.core.ui.components.TopDangerAmbientOverlay
import com.college.core.ui.components.pauseBackgroundWhileScrolling
import com.college.core.ui.components.rememberCollapsingHeaderState
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import com.college.feature.leave.network.LeaveApplicationResponse
import com.college.feature.leave.network.LeaveAttachmentDraft

// Application Screen
@Composable
fun LeaveApplicationScreen(
    applications: List<LeaveApplicationResponse>,
    isLoading: Boolean,
    isSubmitting: Boolean,
    isCancelling: Boolean,
    message: String?,
    onLoad: () -> Unit,
    onSubmit: (selectedDatesIso: List<String>, reason: String, attachment: LeaveAttachmentDraft?) -> Unit,
    onCancel: (String) -> Unit,
    onBack: () -> Unit
) {
    LaunchedEffect(Unit) { onLoad() }

    val scope = rememberCoroutineScope()
    val dragState = remember(scope) { LeaveHistoryDragState(scope) }
    val density = LocalDensity.current
    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0
    var rootOriginInRoot by remember { mutableStateOf(Offset.Zero) }

    // Drag Coordinates — tracks root origin so floating card aligns across insets
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords -> rootOriginInRoot = coords.positionInRoot() }
    ) {
        val dropZoneCenterY = with(density) {
            rootOriginInRoot.y + statusBarTopPx +
                (constraints.maxHeight * 0.11f).coerceAtLeast(64.dp.toPx())
        }

        // Main Scaffold
        GlassPullToRefreshContainer(
            isRefreshing = isLoading,
            onRefresh = onLoad,
            indicatorColor = AppTheme.colors.featureLeaveApplication,
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
        ) {
            // Drag Coordinates — tracks root origin so floating card aligns across insets
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val viewingAreaHeight = (maxHeight * 0.28f).coerceIn(180.dp, 250.dp)
                val headerState = rememberCollapsingHeaderState(
                    expandedHeight = viewingAreaHeight,
                    collapsedHeight = 56.dp
                )
                val formScrollState = rememberScrollState()

                LaunchedEffect(isImeVisible) {
                    if (isImeVisible) {
                        headerState.collapseIfExpanded()
                    }
                }

                CollapsingHeaderScaffold(
                    title = "Leave Application",
                    state = headerState,
                    onBack = onBack,
                    collapsedHeight = 56.dp
                ) { headerSpacerHeight ->
                    Column(modifier = Modifier.fillMaxSize()) {
                        Spacer(modifier = Modifier.height(headerSpacerHeight))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalEdgeFade(topEdgeHeight = 18.dp, bottomEdgeHeight = 44.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pauseBackgroundWhileScrolling(formScrollState)
                                    .verticalScroll(formScrollState)
                                    .padding(horizontal = 16.dp)
                            ) {
                                Spacer(modifier = Modifier.height(18.dp))

                                LeaveApplicationForm(
                                    applications = applications,
                                    isSubmitting = isSubmitting,
                                    message = message,
                                    onReasonFocused = { headerState.collapseIfExpanded() },
                                    onSubmit = onSubmit
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                LeaveHistoryTracker(
                                    applications = applications,
                                    isLoading = isLoading,
                                    isCancelling = isCancelling,
                                    onCancel = onCancel,
                                    dragState = dragState,
                                    dropZoneCenterY = dropZoneCenterY
                                )

                                Spacer(modifier = Modifier.height(48.dp))
                            }
                        }
                    }
                }
            }
        }

        // Danger Overlay
        TopDangerAmbientOverlay(
            visible = dragState.isDraggingCard,
            pullFraction = {
                val startCenterY = dragState.cardTopLeftInRoot.y + dragState.cardSize.height * 0.5f
                val minTravel = with(density) { 80.dp.toPx() }
                val travelNeeded = (startCenterY - dropZoneCenterY).coerceAtLeast(minTravel)
                ((-dragState.dragController.offset.y) / travelNeeded).coerceIn(0f, 1f)
            }
        )

        // Floating Card — renders dragged item above scroll container
        val floatingApp = dragState.floatingApp
        if (floatingApp != null && dragState.cardSize.width > 0 && dragState.cardSize.height > 0) {
            val floatingScale by animateFloatAsState(
                targetValue = when {
                    dragState.isDraggingCard && dragState.inDropZone -> 0.92f
                    dragState.isDraggingCard -> 1.04f
                    else -> 1f
                },
                animationSpec = tween(durationMillis = 140),
                label = "leave_card_drag_scale"
            )
            val dismissP = dragState.dismissProgress.value
            val dismissScale = 1f - 0.24f * dismissP
            val dismissLiftPx = with(density) { (30.dp * dismissP).toPx() }
            val dismissAlpha = (1f - dismissP).coerceIn(0f, 1f)
            val widthDp = with(density) { dragState.cardSize.width.toDp() }
            val heightDp = with(density) { dragState.cardSize.height.toDp() }

            Box(
                modifier = Modifier
                    .size(width = widthDp, height = heightDp)
                    .graphicsLayer {
                        translationX = dragState.cardTopLeftInRoot.x - rootOriginInRoot.x + dragState.dragController.offset.x
                        translationY = dragState.cardTopLeftInRoot.y - rootOriginInRoot.y + dragState.dragController.offset.y - dismissLiftPx
                        scaleX = floatingScale * dismissScale
                        scaleY = floatingScale * dismissScale
                        alpha = dismissAlpha
                        rotationZ = (dragState.dragController.offset.x / 42f).coerceIn(-6f, 6f)
                    }
            ) {
                LeaveHistoryCardContent(app = floatingApp, interactive = false)
            }
        }
    }
}
