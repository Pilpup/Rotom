package com.college.core.ui.components

import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.college.core.ui.theme.AppTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Connected row position inside LazyColumn card islands so outer borders skip internal dividers.
enum class GlassSliceEdge {
    STANDALONE,
    TOP,
    MIDDLE,
    BOTTOM
}

// Enables borderless Apple Liquid Glass (ultra-soft specular bevel glints without hard frames).
val LocalBorderlessGlass = staticCompositionLocalOf { true }

// Retained for API compatibility with theme/callers.
val LocalOrbReactiveGlass = staticCompositionLocalOf { true }

private class GlassCardOrigin(
    var x: Float = 0f,
    var y: Float = 0f
)

fun connectedSliceEdge(index: Int, totalCount: Int): GlassSliceEdge = when {
    totalCount <= 1 -> GlassSliceEdge.STANDALONE
    index == 0 -> GlassSliceEdge.TOP
    index == totalCount - 1 -> GlassSliceEdge.BOTTOM
    else -> GlassSliceEdge.MIDDLE
}

// Palette-colored separator for glass islands. Reads cached palette color without string parsing.
@Composable
fun GlassDivider(modifier: Modifier = Modifier, thickness: Dp = 1.dp) {
    val colors = AppTheme.colors
    val palette = LocalProfilePalette.current
    val assets = remember(palette, colors) { GlassRenderCache.getOrBuild(palette, colors) }
    HorizontalDivider(
        color = assets.dividerColor.copy(alpha = 0.45f),
        thickness = thickness,
        modifier = modifier
    )
}

// Vibrant accent color derived from the active profile palette, falling back
// to the theme's primary purple when no profile photo is set.
@Composable
fun profileAccentColor(): Color {
    val colors = AppTheme.colors
    val palette = LocalProfilePalette.current
    return remember(palette, colors) {
        GlassRenderCache.getOrBuild(palette, colors).accentColor
    }
}

private class SliceRimPathCache {
    private var lastW = -1f
    private var lastH = -1f
    private var lastEdge: GlassSliceEdge? = null
    private var lastStroke = -1f
    private var lastRadius = -1f
    val path = Path()

    fun getPath(
        sliceEdge: GlassSliceEdge,
        w: Float,
        h: Float,
        cornerRadiusPx: Float
    ): Path {
        if (w == lastW && h == lastH && sliceEdge == lastEdge && cornerRadiusPx == lastRadius) {
            return path
        }
        lastW = w
        lastH = h
        lastEdge = sliceEdge
        lastStroke = 0f
        lastRadius = cornerRadiusPx
        val r = cornerRadiusPx.coerceAtMost(minOf(w, h) * 0.5f)
        path.reset()
        when (sliceEdge) {
            GlassSliceEdge.TOP -> {
                path.moveTo(0f, h)
                path.lineTo(0f, r)
                if (r > 0f) {
                    path.arcTo(Rect(0f, 0f, 2f * r, 2f * r), 180f, 90f, false)
                }
                path.lineTo(w - r, 0f)
                if (r > 0f) {
                    path.arcTo(Rect(w - 2f * r, 0f, w, 2f * r), 270f, 90f, false)
                }
                path.lineTo(w, h)
            }
            GlassSliceEdge.BOTTOM -> {
                path.moveTo(0f, 0f)
                path.lineTo(0f, h - r)
                if (r > 0f) {
                    path.arcTo(Rect(0f, h - 2f * r, 2f * r, h), 180f, -90f, false)
                }
                path.lineTo(w - r, h)
                if (r > 0f) {
                    path.arcTo(Rect(w - 2f * r, h - 2f * r, w, h), 90f, -90f, false)
                }
                path.lineTo(w, 0f)
            }
            else -> Unit
        }
        return path
    }
}

private fun DrawScope.drawSliceBevelStroke(
    sliceEdge: GlassSliceEdge,
    brush: Brush,
    alpha: Float,
    style: Stroke,
    cornerRadiusPx: Float,
    cache: SliceRimPathCache
) {
    val w = size.width
    val h = size.height
    when (sliceEdge) {
        GlassSliceEdge.STANDALONE -> Unit
        GlassSliceEdge.MIDDLE -> {
            drawLine(brush, Offset(0f, 0f), Offset(0f, h), strokeWidth = style.width, alpha = alpha)
            drawLine(brush, Offset(w, 0f), Offset(w, h), strokeWidth = style.width, alpha = alpha)
        }
        GlassSliceEdge.TOP,
        GlassSliceEdge.BOTTOM -> {
            val path = cache.getPath(sliceEdge, w, h, cornerRadiusPx)
            drawPath(path, brush = brush, alpha = alpha, style = style)
        }
    }
}

// Cached Crystal Liquid Glass surface over the live root BackgroundEngine mesh.
// Reproduces curved optical glass depth (5.2dp feathered bevel + corner catchlights + slice-continuous
// side fade) with pure Compose drawWithCache geometry so HWUI caches every card with zero shader/blur work.
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(26.dp),
    border: BorderStroke? = null,
    onClick: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource? = null,
    enabled: Boolean = true,
    frosted: Boolean = false,
    backdropBlur: Boolean = false,
    nested: Boolean = false,
    borderless: Boolean = LocalBorderlessGlass.current,
    orbReactive: Boolean = LocalOrbReactiveGlass.current,
    filmGrain: Boolean = !nested,
    filmGrainAlpha: Float = 0.67f,
    sliceEdge: GlassSliceEdge = GlassSliceEdge.STANDALONE,
    sliceCornerRadius: Dp = 28.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = AppTheme.colors
    val engine = LocalBackgroundEngine.current
    val palette = LocalProfilePalette.current
    val useMesh = engine != null
    val layoutDirection = LocalLayoutDirection.current

    val paletteAssets = remember(palette, colors) {
        GlassRenderCache.getOrBuild(palette, colors, includeCpuMeshes = false)
    }
    val cardOrigin = remember { GlassCardOrigin() }
    val rimWarmColor = remember(colors.isDark, paletteAssets) {
        if (colors.isDark) lerp(Color.White, paletteAssets.nodeColors[0], 0.22f) else Color.White
    }
    val rimBotColor = remember(colors.isDark, paletteAssets) {
        if (colors.isDark) lerp(Color.White, paletteAssets.nodeColors[1], 0.24f) else Color.White
    }
    val rimMidColor = remember(rimWarmColor, rimBotColor) {
        lerp(rimWarmColor, rimBotColor, 0.5f)
    }

    val rimScale = if (nested) 0.72f else 1f
    val wallAlpha = (if (colors.isDark) 0.13f else 0.30f) * rimScale
    val topPeak = (if (colors.isDark) 0.76f else 0.90f) * rimScale
    val botPeak = (if (colors.isDark) 0.60f else 0.74f) * rimScale

    val sliceContinuousRimBrush = remember(sliceEdge, rimWarmColor, rimMidColor, rimBotColor, wallAlpha, topPeak, botPeak) {
        when (sliceEdge) {
            GlassSliceEdge.STANDALONE -> Brush.verticalGradient(
                0.00f to rimWarmColor.copy(alpha = topPeak),
                0.24f to rimMidColor.copy(alpha = topPeak * 0.36f),
                0.50f to rimMidColor.copy(alpha = wallAlpha),
                0.76f to rimBotColor.copy(alpha = botPeak * 0.36f),
                1.00f to rimBotColor.copy(alpha = botPeak)
            )
            GlassSliceEdge.TOP -> Brush.verticalGradient(
                0.00f to rimWarmColor.copy(alpha = topPeak),
                0.48f to rimMidColor.copy(alpha = topPeak * 0.34f),
                1.00f to rimMidColor.copy(alpha = wallAlpha)
            )
            GlassSliceEdge.MIDDLE -> SolidColor(rimMidColor.copy(alpha = wallAlpha))
            GlassSliceEdge.BOTTOM -> Brush.verticalGradient(
                0.00f to rimMidColor.copy(alpha = wallAlpha),
                0.52f to rimBotColor.copy(alpha = botPeak * 0.34f),
                1.00f to rimBotColor.copy(alpha = botPeak)
            )
        }
    }

    // Clear glass islands stay 100% transparent so root mesh & grain shine through unobstructed;
    // frosted dialogs/menus keep a rich translucent panel veil for legibility.
    val frostedTint = remember(colors.isDark, nested, frosted, backdropBlur, useMesh) {
        when {
            backdropBlur -> if (colors.isDark) {
                Color(0xFF0A0E1A).copy(alpha = 0.88f)
            } else {
                Color(0xFFF7F9FC).copy(alpha = 0.92f)
            }
            frosted -> if (colors.isDark) {
                Color(0xFF0B0F1A).copy(alpha = 0.78f)
            } else {
                Color(0xFFF7F9FC).copy(alpha = 0.86f)
            }
            useMesh -> Color.Transparent
            colors.isDark -> (if (nested) Color(0xFF1A2033) else Color(0xFF080A12))
                .copy(alpha = if (nested) 0.72f else 0.62f)
            else -> Color.White.copy(alpha = if (nested) 0.82f else 0.72f)
        }
    }

    val fallbackBorder: BorderStroke? = when {
        border != null -> border
        borderless -> null
        sliceEdge != GlassSliceEdge.STANDALONE -> null
        else -> BorderStroke(1.dp, sliceContinuousRimBrush)
    }

    val pressInteraction = if (onClick != null) interactionSource ?: remember { MutableInteractionSource() } else null
    val latchedPress = pressInteraction?.let { rememberLatchedPressWithPos(it) }
    val isPressed = latchedPress?.isPressed ?: false
    val pressProgressState = if (pressInteraction != null) {
        animateFloatAsState(
            targetValue = if (isPressed && enabled) 1f else 0f,
            animationSpec = OneUiPressSpring,
            label = "glass_press_progress"
        )
    } else {
        null
    }

    val unitSpotBrush = if (pressProgressState != null) {
        if (colors.isDark) GlassStaticAssets.pressSpotDark else GlassStaticAssets.pressSpotLight
    } else {
        null
    }
    val drawAutoRim = border == null && !(nested && shape === CircleShape)
    val capShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        TransparentGlassCapability.isSupported &&
        TransparentGlassCapShader.isAvailable
    ) {
        TransparentGlassCapShader
    } else {
        null
    }
    val usesShaderCap = capShader != null &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        drawAutoRim
    val sliceRimCache = if (drawAutoRim && !usesShaderCap && sliceEdge != GlassSliceEdge.STANDALONE) {
        remember { SliceRimPathCache() }
    } else {
        null
    }

    Box(
        modifier = modifier
            .then(
                if (orbReactive && usesShaderCap) {
                    Modifier.onPlaced { coords ->
                        val rootPos = coords.positionInRoot()
                        cardOrigin.x = rootPos.x
                        cardOrigin.y = rootPos.y
                    }
                } else {
                    Modifier
                }
            )
            .then(
                if (pressProgressState != null) {
                    Modifier.graphicsLayer {
                        val p = pressProgressState.value
                        scaleX = 1f - 0.032f * p
                        scaleY = 1f - 0.020f * p
                    }
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .then(
                if (frostedTint.alpha > 0.001f) {
                    Modifier.background(frostedTint)
                } else {
                    Modifier
                }
            )
            .then(
                // Root background already renders film grain; only frosted modal overlays add local grain.
                if (filmGrain && (frosted || backdropBlur)) {
                    Modifier.drawBehind {
                        drawRect(brush = GlassStaticAssets.bgNoiseBrush, alpha = filmGrainAlpha.coerceIn(0f, 1f))
                    }
                } else {
                    Modifier
                }
            )
            .then(if (fallbackBorder != null) Modifier.border(fallbackBorder, shape) else Modifier)
            .then(
                if (!usesShaderCap && drawAutoRim) {
                    Modifier.drawWithCache {
                        val cornerRadiusPx = sliceCornerRadius.toPx()
                        val rimOutline = if (sliceEdge == GlassSliceEdge.STANDALONE) {
                            shape.createOutline(size, layoutDirection, this)
                        } else {
                            null
                        }
                        val bevelScale = if (nested) 0.62f else 1f
                        val strokeMidBevel = Stroke(width = (5.2f * bevelScale).dp.toPx())
                        val strokeCrystalLip = Stroke(width = (1.3f * bevelScale).dp.toPx())
                        onDrawWithContent {
                            drawContent()
                            if (rimOutline != null) {
                                drawOutline(rimOutline, brush = sliceContinuousRimBrush, alpha = 0.16f, style = strokeMidBevel)
                                drawOutline(rimOutline, brush = sliceContinuousRimBrush, alpha = 0.80f, style = strokeCrystalLip)
                            } else if (sliceRimCache != null) {
                                drawSliceBevelStroke(sliceEdge, sliceContinuousRimBrush, 0.16f, strokeMidBevel, cornerRadiusPx, sliceRimCache)
                                drawSliceBevelStroke(sliceEdge, sliceContinuousRimBrush, 0.80f, strokeCrystalLip, cornerRadiusPx, sliceRimCache)
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
            .then(
                if (pressInteraction != null && onClick != null && enabled) {
                    Modifier.clickable(
                        interactionSource = pressInteraction,
                        indication = null,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
    ) {
        if (pressProgressState != null) {
            Box(
                propagateMinConstraints = true,
                modifier = Modifier.graphicsLayer {
                    val s = 1f + 0.032f * pressProgressState.value
                    scaleX = s
                    scaleY = s
                },
                content = content
            )
        } else {
            content()
        }

        // Isolate live orb-reactive rim & press highlight in its own RenderNode so card text/icons never re-record.
        if (usesShaderCap || pressProgressState != null) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer()
                    .drawWithCache {
                        val cornerRadiusPx = sliceCornerRadius.toPx()
                        val sliceMask = sliceMaskForEdge(sliceEdge)
                        val radii = if (usesShaderCap) {
                            extractGlassCornerRadii(
                                shape = shape,
                                widthPx = size.width,
                                heightPx = size.height,
                                density = this,
                                layoutDirection = layoutDirection,
                                sliceEdge = sliceEdge,
                                fallbackCornerPx = cornerRadiusPx
                            )
                        } else {
                            null
                        }
                        onDrawBehind {
                            val spotAlpha = pressProgressState?.value?.coerceIn(0f, 1f) ?: 0f
                            if (spotAlpha > 0.005f && unitSpotBrush != null) {
                                val spotCenter = latchedPress?.lastPressPos ?: Offset(size.width * 0.5f, size.height * 0.5f)
                                val radius = (minOf(size.width, size.height) * 0.85f + maxOf(size.width, size.height) * 0.25f) *
                                    (0.72f + 0.32f * spotAlpha)
                                if (radius > 1f) {
                                    withTransform({
                                        translate(left = spotCenter.x, top = spotCenter.y)
                                        scale(scaleX = radius, scaleY = radius, pivot = Offset.Zero)
                                    }) {
                                        drawCircle(
                                            brush = unitSpotBrush,
                                            radius = 1f,
                                            center = Offset.Zero,
                                            alpha = spotAlpha
                                        )
                                    }
                                }
                            }

                            if (usesShaderCap && capShader != null && radii != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                if (orbReactive && engine != null) {
                                    engine.flow
                                    engine.sway
                                }
                                capShader.draw(
                                    drawScope = this,
                                    radii = radii,
                                    sliceMask = sliceMask,
                                    nested = nested,
                                    isDark = colors.isDark,
                                    borderless = borderless,
                                    orbReactive = orbReactive,
                                    engine = engine,
                                    orbColorsRgb = paletteAssets.orbColorsRgb,
                                    cardOriginX = cardOrigin.x,
                                    cardOriginY = cardOrigin.y
                                )
                            }
                        }
                    }
            )
        }
    }
}

// Reactive red ambient occlusion glow along the top screen edge while holding & dragging a card upward.
@Composable
fun TopDangerAmbientOverlay(
    visible: Boolean,
    pullFraction: () -> Float,
    modifier: Modifier = Modifier
) {
    val dragVisibilityState = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "top_danger_ambient_visibility"
    )
    val statusInsets = WindowInsets.statusBars
    val dangerTone = AppTheme.colors.dangerRed

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val fade = dragVisibilityState.value
                if (fade <= 0.005f) return@drawBehind
                val clampedPull = pullFraction().coerceIn(0f, 1f)
                val easedPull = clampedPull * clampedPull
                val peakAlpha = fade * (0.14f + 0.58f * easedPull)
                val spanHeight = statusInsets.getTop(this).toFloat() +
                    (52.dp + 44.dp * clampedPull).toPx()

                drawRect(
                    brush = Brush.verticalGradient(
                        0.00f to dangerTone.copy(alpha = peakAlpha),
                        0.18f to dangerTone.copy(alpha = peakAlpha * 0.70f),
                        0.38f to dangerTone.copy(alpha = peakAlpha * 0.40f),
                        0.60f to dangerTone.copy(alpha = peakAlpha * 0.16f),
                        0.82f to dangerTone.copy(alpha = peakAlpha * 0.04f),
                        1.00f to Color.Transparent,
                        startY = 0f,
                        endY = spanHeight
                    ),
                    size = Size(size.width, spanHeight)
                )

                val bloomRadius = size.width * (0.42f + 0.14f * clampedPull)
                val bloomCenterY = -bloomRadius * 0.48f
                drawCircle(
                    brush = Brush.radialGradient(
                        0.00f to Color(0xFFFF3B5C).copy(alpha = fade * (0.08f + 0.36f * easedPull)),
                        0.55f to dangerTone.copy(alpha = fade * (0.03f + 0.14f * easedPull)),
                        1.00f to Color.Transparent,
                        center = Offset(size.width * 0.5f, bloomCenterY),
                        radius = bloomRadius
                    ),
                    radius = bloomRadius,
                    center = Offset(size.width * 0.5f, bloomCenterY)
                )
            }
    )
}

internal val LiquidEaseOut = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1.00f)

val OneUiPressSpring = spring<Float>(
    dampingRatio = 0.62f,
    stiffness = 480f
)

@Stable
internal class LatchedPressState {
    var isPressed by mutableStateOf(false)
    var lastPressPos: Offset? = null
}

@Composable
internal fun rememberLatchedPressWithPos(
    interactionSource: InteractionSource,
    minPressMs: Long = 100L
): LatchedPressState {
    val state = remember(interactionSource) { LatchedPressState() }
    LaunchedEffect(interactionSource, minPressMs) {
        var pressStartMs = 0L
        var releaseJob: Job? = null
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    releaseJob?.cancel()
                    pressStartMs = SystemClock.uptimeMillis()
                    state.lastPressPos = interaction.pressPosition
                    state.isPressed = true
                }
                is PressInteraction.Release,
                is PressInteraction.Cancel -> {
                    val elapsed = SystemClock.uptimeMillis() - pressStartMs
                    val remaining = (minPressMs - elapsed).coerceAtLeast(0L)
                    if (remaining == 0L) {
                        state.isPressed = false
                    } else {
                        releaseJob?.cancel()
                        releaseJob = launch {
                            delay(remaining)
                            state.isPressed = false
                        }
                    }
                }
            }
        }
    }
    return state
}

/**
 * Latches brief taps open long enough (~100 ms) so quick presses still compress and
 * bounce with [OneUiPressSpring] instead of aborting within a couple of frames.
 */
@Composable
fun rememberLatchedPressedState(
    interactionSource: InteractionSource,
    minPressMs: Long = 100L
): State<Boolean> {
    val latchedPressed = remember(interactionSource) { mutableStateOf(false) }
    LaunchedEffect(interactionSource, minPressMs) {
        var pressStartMs = 0L
        var releaseJob: Job? = null
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    releaseJob?.cancel()
                    pressStartMs = SystemClock.uptimeMillis()
                    latchedPressed.value = true
                }
                is PressInteraction.Release,
                is PressInteraction.Cancel -> {
                    val elapsed = SystemClock.uptimeMillis() - pressStartMs
                    val remaining = (minPressMs - elapsed).coerceAtLeast(0L)
                    if (remaining == 0L) {
                        latchedPressed.value = false
                    } else {
                        releaseJob?.cancel()
                        releaseJob = launch {
                            delay(remaining)
                            latchedPressed.value = false
                        }
                    }
                }
            }
        }
    }
    return latchedPressed
}

fun Modifier.oneUiSpringClickable(
    enabled: Boolean = true,
    pressScale: Float = 0.96f,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by rememberLatchedPressedState(interactionSource)
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) pressScale else 1f,
        animationSpec = OneUiPressSpring,
        label = "one_ui_spring_click"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}

// Shared morph transition for Crystal glow button labels and loading states.
fun <S> glassButtonTransition(): AnimatedContentTransitionScope<S>.() -> ContentTransform = {
    (fadeIn(tween(180, easing = LiquidEaseOut)) +
        scaleIn(initialScale = 0.90f, animationSpec = spring(dampingRatio = 0.72f, stiffness = 440f))) togetherWith
        (fadeOut(tween(130, easing = LiquidEaseOut)) +
            scaleOut(targetScale = 0.94f, animationSpec = tween(140, easing = LiquidEaseOut)))
}

// Normal Crystal glass action button with subsurface inner glow and subtle outer halo (no film grain).
@Composable
fun GlassGlowButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fillMaxWidth: Boolean = false,
    minWidth: Dp = Dp.Unspecified,
    minHeight: Dp = 44.dp,
    glowColor: Color = profileAccentColor(),
    glowActive: Boolean = enabled,
    glowIntensity: Float = 1f,
    shape: Shape = CircleShape,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
    content: @Composable BoxScope.() -> Unit
) {
    val animatedGlow by animateColorAsState(
        targetValue = glowColor,
        animationSpec = tween(durationMillis = 280),
        label = "glass_glow_button_color"
    )
    val strength by animateFloatAsState(
        targetValue = if (glowActive) glowIntensity else 0.18f,
        animationSpec = tween(durationMillis = 220),
        label = "glass_glow_button_strength"
    )
    val widthMod = if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier

    Box(
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
        modifier = modifier
            .then(widthMod)
            .drawBehind {
                if (size.width <= 0f || size.height <= 0f) return@drawBehind
                val haloRx = size.width * 0.62f
                val haloRy = size.height * 0.85f
                withTransform({
                    translate(left = center.x, top = center.y)
                    scale(scaleX = haloRx, scaleY = haloRy, pivot = Offset.Zero)
                }) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.00f to animatedGlow.copy(alpha = (0.20f * strength).coerceIn(0f, 1f)),
                            0.65f to animatedGlow.copy(alpha = (0.06f * strength).coerceIn(0f, 1f)),
                            1.00f to Color.Transparent,
                            center = Offset.Zero,
                            radius = 1f
                        ),
                        radius = 1f,
                        center = Offset.Zero
                    )
                }
            }
    ) {
        GlassSurface(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            filmGrain = false,
            modifier = widthMod
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = widthMod
                    .defaultMinSize(minWidth = minWidth, minHeight = minHeight)
                    .drawBehind {
                        if (size.width <= 0f || size.height <= 0f) return@drawBehind
                        val rx = size.width * 0.56f
                        val ry = size.height * 0.85f
                        withTransform({
                            translate(left = size.width * 0.5f, top = size.height * 0.92f)
                            scale(scaleX = rx, scaleY = ry, pivot = Offset.Zero)
                        }) {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    0.00f to animatedGlow.copy(alpha = (0.36f * strength).coerceIn(0f, 1f)),
                                    0.55f to animatedGlow.copy(alpha = (0.14f * strength).coerceIn(0f, 1f)),
                                    1.00f to Color.Transparent,
                                    center = Offset.Zero,
                                    radius = 1f
                                ),
                                radius = 1f,
                                center = Offset.Zero
                            )
                        }
                    }
                    .padding(contentPadding),
                content = content
            )
        }
    }
}

/**
 * Draws the subtle Crystal Glass status tint wash and right-side subsurface radial bloom matching
 * My Attendance / My Applications status previews.
 */
fun Modifier.glassStatusAccent(accent: Color): Modifier = drawWithCache {
    if (size.width <= 0f || size.height <= 0f) {
        return@drawWithCache onDrawBehind {}
    }
    val tintColor = accent.copy(alpha = 0.045f)
    val bloomBrush = Brush.radialGradient(
        0.00f to accent.copy(alpha = 0.34f),
        0.55f to accent.copy(alpha = 0.14f),
        1.00f to Color.Transparent,
        center = Offset.Zero,
        radius = 1f
    )
    val centerX = size.width * 0.90f
    val centerY = size.height * 0.50f
    val scaleX = size.width * 0.78f
    val scaleY = size.height * 1.25f
    onDrawBehind {
        drawRect(color = tintColor)
        withTransform({
            translate(left = centerX, top = centerY)
            scale(scaleX = scaleX, scaleY = scaleY, pivot = Offset.Zero)
        }) {
            drawCircle(
                brush = bloomBrush,
                radius = 1f,
                center = Offset.Zero
            )
        }
    }
}
