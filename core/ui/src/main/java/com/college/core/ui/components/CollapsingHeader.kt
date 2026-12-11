package com.college.core.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.college.core.ui.theme.AppTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun computeCollapseProgress(offsetPx: Float, maxCollapsePx: Float): Float {
    if (maxCollapsePx <= 0.5f) return 0f
    return (offsetPx / maxCollapsePx).coerceIn(0f, 1f)
}

internal fun resolveFlingSnapTarget(
    progress: Float,
    velocityY: Float,
    maxCollapsePx: Float,
    velocityThreshold: Float = 280f
): Float {
    if (maxCollapsePx <= 0.5f) return 0f
    return when {
        velocityY < -velocityThreshold -> maxCollapsePx
        velocityY > velocityThreshold -> 0f
        progress >= 0.42f -> maxCollapsePx
        else -> 0f
    }
}

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

/**
 * Coordinates scroll-driven One UI header collapse across any child LazyColumn or vertically scrollable pane.
 */
@Stable
class CollapsingHeaderState(
    private val scope: CoroutineScope,
    initialExpandedHeightPx: Float,
    initialCollapsedHeightPx: Float
) {
    var expandedHeightPx by mutableFloatStateOf(initialExpandedHeightPx)
    var collapsedHeightPx by mutableFloatStateOf(initialCollapsedHeightPx)

    val maxCollapsePx: Float
        get() = (expandedHeightPx - collapsedHeightPx).coerceAtLeast(0f)

    var collapseOffsetPx by mutableFloatStateOf(0f)
        private set

    private val animatable = Animatable(0f)
    private var settleJob: Job? = null

    val progress: Float
        get() = computeCollapseProgress(collapseOffsetPx, maxCollapsePx)

    val currentHeightPx: Float
        get() = (expandedHeightPx - collapseOffsetPx).coerceAtLeast(collapsedHeightPx)

    fun updateBounds(newExpandedPx: Float, newCollapsedPx: Float) {
        val oldProgress = progress
        expandedHeightPx = newExpandedPx
        collapsedHeightPx = newCollapsedPx
        if (settleJob?.isActive != true) {
            collapseOffsetPx = (oldProgress * maxCollapsePx).coerceIn(0f, maxCollapsePx)
        }
    }

    fun resetExpanded() {
        animateTo(0f)
    }

    fun collapseIfExpanded(
        spec: SpringSpec<Float> = spring(
            stiffness = Spring.StiffnessMedium,
            dampingRatio = Spring.DampingRatioNoBouncy
        )
    ): Boolean {
        if (maxCollapsePx <= 0.5f || progress >= 0.96f) return false
        animateTo(
            targetPx = maxCollapsePx,
            spec = spec
        )
        return true
    }

    internal fun onDragDelta(deltaY: Float): Float {
        if (maxCollapsePx <= 0.5f) return 0f
        if (deltaY < 0f && collapseOffsetPx < maxCollapsePx) {
            settleJob?.cancel()
            val consumed = (-deltaY).coerceAtMost(maxCollapsePx - collapseOffsetPx)
            collapseOffsetPx = (collapseOffsetPx + consumed).coerceIn(0f, maxCollapsePx)
            return -consumed
        }
        return 0f
    }

    internal fun onPostDragDown(availableDownY: Float): Float {
        if (maxCollapsePx <= 0.5f || availableDownY <= 0f) return 0f
        if (collapseOffsetPx > 0f) {
            settleJob?.cancel()
            val consumed = availableDownY.coerceAtMost(collapseOffsetPx)
            collapseOffsetPx = (collapseOffsetPx - consumed).coerceIn(0f, maxCollapsePx)
            return consumed
        }
        return 0f
    }

    internal fun onReleaseOrFling(velocityY: Float) {
        val p = progress
        if (p > 0.005f && p < 0.995f) {
            val target = resolveFlingSnapTarget(p, velocityY, maxCollapsePx)
            animateTo(target)
        }
    }

    private fun animateTo(
        targetPx: Float,
        spec: SpringSpec<Float> = spring(
            stiffness = Spring.StiffnessMediumLow,
            dampingRatio = Spring.DampingRatioNoBouncy
        )
    ) {
        settleJob?.cancel()
        val start = collapseOffsetPx
        val clamped = targetPx.coerceIn(0f, maxCollapsePx)
        if (abs(start - clamped) < 0.5f) {
            collapseOffsetPx = clamped
            return
        }
        settleJob = scope.launch {
            animatable.snapTo(start)
            animatable.animateTo(clamped, animationSpec = spec) {
                collapseOffsetPx = value
            }
        }
    }

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.Drag) return Offset.Zero
            val consumedY = onDragDelta(available.y)
            return Offset(0f, consumedY)
        }

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource
        ): Offset {
            if (source != NestedScrollSource.Drag) return Offset.Zero
            val consumedY = onPostDragDown(available.y)
            return Offset(0f, consumedY)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            onReleaseOrFling(available.y)
            return Velocity.Zero
        }
    }
}

@Composable
fun rememberCollapsingHeaderState(
    expandedHeight: Dp,
    collapsedHeight: Dp = 56.dp
): CollapsingHeaderState {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val expandedPx = with(density) { expandedHeight.toPx() }
    val collapsedPx = with(density) { collapsedHeight.toPx() }

    val state = remember(scope) {
        CollapsingHeaderState(
            scope = scope,
            initialExpandedHeightPx = expandedPx,
            initialCollapsedHeightPx = collapsedPx
        )
    }
    SideEffect {
        state.updateBounds(expandedPx, collapsedPx)
    }
    return state
}

/**
 * Samsung One UI collapsible header container where the centered hero heading glides smoothly
 * along a curve to dock right next to the top-left Back button, with zero top background overlay.
 */
@Composable
fun CollapsingHeaderScaffold(
    title: String,
    state: CollapsingHeaderState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    collapsedHeight: Dp = 56.dp,
    topRightContent: @Composable RowScope.() -> Unit = {},
    content: @Composable (headerSpacerHeight: Dp) -> Unit
) {
    val density = LocalDensity.current
    val collapsedHeightPx = with(density) { collapsedHeight.toPx() }
    val topBarCenterY = collapsedHeightPx * 0.5f
    val collapsedLeftX = with(density) { 60.dp.toPx() }

    var heroTitleWidthPx by remember { mutableIntStateOf(0) }
    var heroTitleHeightPx by remember { mutableIntStateOf(0) }
    val dragScope = rememberCoroutineScope()
    val heroScrollDispatcher = remember { NestedScrollDispatcher() }
    val passThroughNestedConnection = remember { object : NestedScrollConnection {} }

    val heroDraggableState = rememberDraggableState { delta ->
        if (delta < 0f) {
            val consumed = state.onDragDelta(delta)
            val leftover = delta - consumed
            if (leftover < -0.5f) {
                heroScrollDispatcher.dispatchPostScroll(
                    consumed = Offset(0f, consumed),
                    available = Offset(0f, leftover),
                    source = NestedScrollSource.Drag
                )
            }
        } else {
            val consumed = state.onPostDragDown(delta)
            val leftover = delta - consumed
            if (leftover > 0.5f) {
                heroScrollDispatcher.dispatchPostScroll(
                    consumed = Offset(0f, consumed),
                    available = Offset(0f, leftover),
                    source = NestedScrollSource.Drag
                )
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val hasDragZone by remember(state, collapsedHeightPx) {
            derivedStateOf { state.currentHeightPx > collapsedHeightPx + 4f }
        }

        // Relayout-only body placement: collapses/expands height without recomposing child screens on scroll
        Box(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(state.nestedScrollConnection)
                .layout { measurable, constraints ->
                    val topPx = state.currentHeightPx.roundToInt().coerceIn(0, constraints.maxHeight)
                    val bodyHeight = (constraints.maxHeight - topPx).coerceAtLeast(0)
                    val childConstraints = if (constraints.hasBoundedHeight) {
                        constraints.copy(minHeight = 0, maxHeight = bodyHeight)
                    } else {
                        constraints
                    }
                    val placeable = measurable.measure(childConstraints)
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place(0, topPx)
                    }
                }
        ) {
            content(0.dp)
        }

        // Invisible drag catch over the expanded hero zone so swiping the header area collapses or pulls to refresh
        if (hasDragZone) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val catchHeight = (state.currentHeightPx - collapsedHeightPx).roundToInt().coerceAtLeast(0)
                        val placeable = measurable.measure(
                            constraints.copy(minHeight = catchHeight, maxHeight = catchHeight)
                        )
                        layout(placeable.width, catchHeight) {
                            placeable.place(0, collapsedHeightPx.roundToInt())
                        }
                    }
                    .nestedScroll(passThroughNestedConnection, heroScrollDispatcher)
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = heroDraggableState,
                        onDragStopped = { velocity ->
                            state.onReleaseOrFling(velocity)
                            dragScope.launch {
                                heroScrollDispatcher.dispatchPreFling(Velocity(0f, velocity))
                            }
                        }
                    )
            )
        }

        // Pure One UI Glide: compute trajectory inside graphicsLayer so scroll frames skip recomposition
        val expandedCenterX = maxWidthPx * 0.5f
        val compactScale = 20f / 30f

        AnimatedContent(
            targetState = title,
            transitionSpec = {
                (fadeIn(tween(200, delayMillis = 60, easing = FastOutSlowInEasing)) + slideInVertically(
                    animationSpec = tween(260, easing = FastOutSlowInEasing)
                ) { height -> height / 6 })
                    .togetherWith(
                        fadeOut(tween(130, easing = FastOutSlowInEasing)) + slideOutVertically(
                            animationSpec = tween(260, easing = FastOutSlowInEasing)
                        ) { height -> -height / 6 }
                    )
                    .using(
                        SizeTransform(clip = false) { _, _ ->
                            tween(260, easing = FastOutSlowInEasing)
                        }
                    )
            },
            label = "collapsing_header_title",
            modifier = Modifier
                .onSizeChanged {
                    heroTitleWidthPx = it.width
                    heroTitleHeightPx = it.height
                }
                .graphicsLayer {
                    val w = heroTitleWidthPx.toFloat()
                    val h = heroTitleHeightPx.toFloat()
                    val p = state.progress
                    val expandedCenterY = state.expandedHeightPx * 0.5f
                    val collapsedCenterX = collapsedLeftX + (w * compactScale) * 0.5f
                    val yProgress = EaseOutCubic.transform(p)
                    val xProgress = FastOutSlowInEasing.transform(p)
                    val scale = lerpFloat(1f, compactScale, p)
                    val cx = if (w > 0f) lerpFloat(expandedCenterX, collapsedCenterX, xProgress) else expandedCenterX
                    val cy = lerpFloat(expandedCenterY, topBarCenterY, yProgress)
                    alpha = if (w > 0f) 1f else 0f
                    translationX = cx - w * 0.5f
                    translationY = cy - h * 0.5f
                    scaleX = scale
                    scaleY = scale
                }
        ) { currentTitle ->
            Text(
                text = currentTitle,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4f).sp,
                color = AppTheme.colors.textPrimary,
                maxLines = 1
            )
        }

        // Fixed top action strip ("<-" on left, optional tools on right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(collapsedHeight)
                .padding(horizontal = 8.dp)
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedBackButton(onClick = onBack)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                topRightContent()
            }
        }
    }
}

/**
 * Tactile back navigation button that nudges the arrow leftward when pressed/clicked.
 */
@Composable
fun AnimatedBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconSize: Dp = 24.dp,
    tint: Color = AppTheme.colors.textPrimary
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by rememberLatchedPressedState(interactionSource, minPressMs = 120L)
    val progressState = animateFloatAsState(
        targetValue = if (isPressed && enabled) 1f else 0f,
        animationSpec = OneUiPressSpring,
        label = "back_arrow_nudge"
    )
    val travelPx = with(LocalDensity.current) { 6.dp.toPx() }

    IconButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = "Back",
            tint = tint,
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer {
                    val p = progressState.value
                    if (p > 0.001f) {
                        translationX = -travelPx * p
                        val s = 1f - 0.08f * p
                        scaleX = s
                        scaleY = s
                    }
                }
        )
    }
}

/**
 * Cached edge-only alpha-destination fade along top and bottom boundaries of a scroll viewport:
 * the unmasked middle renders straight to the framebuffer with zero offscreen FBO overhead,
 * isolating DstIn offscreen layers strictly to the narrow top/bottom crop strips.
 */
fun Modifier.verticalEdgeFade(
    topEdgeHeight: Dp = 18.dp,
    bottomEdgeHeight: Dp = 44.dp
): Modifier = this.drawWithCache {
    val topPx = topEdgeHeight.toPx().coerceAtMost(size.height * 0.45f)
    val topBrush = if (topPx > 0.5f) {
        Brush.verticalGradient(
            0.0f to Color.Transparent,
            0.45f to Color.Black.copy(alpha = 0.45f),
            0.82f to Color.Black.copy(alpha = 0.90f),
            1.0f to Color.Black,
            startY = 0f,
            endY = topPx
        )
    } else null
    val topSize = Size(size.width, topPx)

    val bottomPx = bottomEdgeHeight.toPx().coerceAtMost(size.height * 0.45f)
    val bottomStartY = (size.height - bottomPx).coerceAtLeast(topPx)
    val bottomBrush = if (bottomPx > 0.5f) {
        Brush.verticalGradient(
            0.0f to Color.Black,
            0.32f to Color.Black.copy(alpha = 0.72f),
            0.68f to Color.Black.copy(alpha = 0.24f),
            1.0f to Color.Transparent,
            startY = bottomStartY,
            endY = size.height
        )
    } else null
    val bottomTopLeft = Offset(0f, bottomStartY)
    val bottomSize = Size(size.width, size.height - bottomStartY)

    onDrawWithContent {
        val w = size.width
        val h = size.height
        val midTop = if (topBrush != null) topPx else 0f
        val midBottom = if (bottomBrush != null) bottomStartY else h
        if (midBottom > midTop) {
            clipRect(left = 0f, top = midTop, right = w, bottom = midBottom) {
                this@onDrawWithContent.drawContent()
            }
        }
        val nativeCanvas = drawContext.canvas.nativeCanvas
        if (topBrush != null) {
            val savedTop = nativeCanvas.saveLayer(0f, 0f, w, topPx, null)
            this@onDrawWithContent.drawContent()
            drawRect(brush = topBrush, topLeft = Offset.Zero, size = topSize, blendMode = BlendMode.DstIn)
            nativeCanvas.restoreToCount(savedTop)
        }
        if (bottomBrush != null && bottomSize.height > 0.5f) {
            val savedBot = nativeCanvas.saveLayer(0f, bottomStartY, w, h, null)
            this@onDrawWithContent.drawContent()
            drawRect(brush = bottomBrush, topLeft = bottomTopLeft, size = bottomSize, blendMode = BlendMode.DstIn)
            nativeCanvas.restoreToCount(savedBot)
        }
    }
}
