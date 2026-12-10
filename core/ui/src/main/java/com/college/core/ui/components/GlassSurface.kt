package com.college.core.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Rect as AndroidRect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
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
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.college.core.ui.theme.AppTheme

// Connected row position inside LazyColumn card islands so outer borders skip internal dividers.
enum class GlassSliceEdge {
    STANDALONE,
    TOP,
    MIDDLE,
    BOTTOM
}

// Enables borderless Apple Liquid Glass (zero perimeter outline stroke; pure interior
// transparency + directional bevel glints) across the app by default.
val LocalBorderlessGlass = staticCompositionLocalOf { true }

// Enables background orb-directed border light reflection/transmission on glass surfaces.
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
        strokeWidthPx: Float,
        cornerRadiusPx: Float
    ): Path {
        if (w == lastW && h == lastH && sliceEdge == lastEdge &&
            strokeWidthPx == lastStroke && cornerRadiusPx == lastRadius
        ) {
            return path
        }
        lastW = w
        lastH = h
        lastEdge = sliceEdge
        lastStroke = strokeWidthPx
        lastRadius = cornerRadiusPx
        val inset = strokeWidthPx * 0.5f
        val r = cornerRadiusPx.coerceAtMost(minOf(w, h) * 0.5f)
        path.reset()
        when (sliceEdge) {
            GlassSliceEdge.TOP -> {
                path.moveTo(inset, h)
                path.lineTo(inset, inset + r)
                if (r > 0f) {
                    path.arcTo(Rect(inset, inset, inset + 2f * r, inset + 2f * r), 180f, 90f, false)
                }
                path.lineTo(w - inset - r, inset)
                if (r > 0f) {
                    path.arcTo(Rect(w - inset - 2f * r, inset, w - inset, inset + 2f * r), 270f, 90f, false)
                }
                path.lineTo(w - inset, h)
            }
            GlassSliceEdge.BOTTOM -> {
                path.moveTo(inset, 0f)
                path.lineTo(inset, h - inset - r)
                if (r > 0f) {
                    path.arcTo(Rect(inset, h - inset - 2f * r, inset + 2f * r, h - inset), 180f, -90f, false)
                }
                path.lineTo(w - inset - r, h - inset)
                if (r > 0f) {
                    path.arcTo(Rect(w - inset - 2f * r, h - inset - 2f * r, w - inset, h - inset), 90f, -90f, false)
                }
                path.lineTo(w - inset, 0f)
            }
            else -> Unit
        }
        return path
    }
}

private fun DrawScope.drawSliceRim(
    sliceEdge: GlassSliceEdge,
    brush: Brush,
    strokeWidthPx: Float,
    cornerRadiusPx: Float,
    cache: SliceRimPathCache
) {
    val w = size.width
    val h = size.height
    val inset = strokeWidthPx * 0.5f
    val style = Stroke(width = strokeWidthPx)

    when (sliceEdge) {
        GlassSliceEdge.STANDALONE -> Unit
        GlassSliceEdge.MIDDLE -> {
            drawLine(brush, Offset(inset, 0f), Offset(inset, h), strokeWidth = strokeWidthPx)
            drawLine(brush, Offset(w - inset, 0f), Offset(w - inset, h), strokeWidth = strokeWidthPx)
        }
        GlassSliceEdge.TOP,
        GlassSliceEdge.BOTTOM -> {
            val path = cache.getPath(sliceEdge, w, h, strokeWidthPx, cornerRadiusPx)
            drawPath(path, brush = brush, style = style)
        }
    }
}

// 100% transparent Liquid Glass surface drawn over the live root BackgroundEngine mesh.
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
    val layoutDirection = LocalLayoutDirection.current
    val useMesh = engine != null
    val orbColorsRgb = remember(palette, colors) {
        GlassRenderCache.getOrBuild(palette, colors, includeCpuMeshes = false).orbColorsRgb
    }
    val cardOrigin = remember { GlassCardOrigin() }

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
        !(nested && shape === CircleShape)

    val rimBrush = GlassStaticAssets.rimBrush(colors.isDark, nested)
    val topGlossBrush = GlassStaticAssets.topGlossBrush(colors.isDark, nested)

    // Floating dialogs/menus keep a dark/frosted veil for legibility; standard islands stay 100% clear.
    val frostedTint = remember(colors.isDark, nested, frosted, backdropBlur, useMesh) {
        if (backdropBlur) {
            Color.Transparent
        } else if (!frosted && useMesh) {
            Color.Transparent
        } else if (colors.isDark) {
            val base = when {
                frosted -> Color(0xFF0B0F1A)
                nested -> Color(0xFF1A2033)
                else -> Color(0xFF080A12)
            }
            base.copy(alpha = if (frosted) 0.78f else if (nested) 0.72f else 0.62f)
        } else {
            val base = if (frosted) Color(0xFFF7F9FC) else Color.White
            base.copy(alpha = if (frosted) 0.86f else if (nested) 0.82f else 0.72f)
        }
    }

    val context = LocalContext.current
    val popupView = LocalView.current
    var captureSrcRect by remember { mutableStateOf<AndroidRect?>(null) }
    var capturedBackdrop by remember { mutableStateOf<ImageBitmap?>(null) }

    val backdropScope = if (backdropBlur) rememberCoroutineScope() else null

    if (backdropBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        LaunchedEffect(captureSrcRect) {
            val rect = captureSrcRect ?: return@LaunchedEffect
            // Initial frame captures immediately; re-captures (e.g. during animated dialog resize)
            // wait until bounds settle so animations never drop frames allocating PixelCopy bitmaps.
            if (capturedBackdrop != null) {
                delay(90)
            }
            val activity = context.findActivity() ?: return@LaunchedEffect
            val window = activity.window ?: return@LaunchedEffect
            val scaleDown = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 3 else 6
            val bmpW = (rect.width() / scaleDown).coerceAtLeast(16)
            val bmpH = (rect.height() / scaleDown).coerceAtLeast(16)
            val destBitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            try {
                PixelCopy.request(
                    window,
                    rect,
                    destBitmap,
                    { result ->
                        if (result == PixelCopy.SUCCESS) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                capturedBackdrop = destBitmap.asImageBitmap()
                            } else {
                                backdropScope?.launch {
                                    val blurred = withContext(Dispatchers.Default) {
                                        boxBlurBitmap(destBitmap, passes = 2)
                                    }
                                    capturedBackdrop = blurred.asImageBitmap()
                                } ?: destBitmap.recycle()
                            }
                        } else {
                            destBitmap.recycle()
                        }
                    },
                    Handler(Looper.getMainLooper())
                )
            } catch (_: Exception) {
                destBitmap.recycle()
            }
        }
    }

    val standaloneBorder: BorderStroke? = when {
        border != null -> border
        borderless -> null
        usesShaderCap -> null
        sliceEdge != GlassSliceEdge.STANDALONE -> null
        else -> BorderStroke(1.dp, rimBrush)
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
                if (backdropBlur) {
                    Modifier.onGloballyPositioned { coords ->
                        val decor = context.findActivity()?.window?.decorView ?: return@onGloballyPositioned
                        val decorW = decor.width
                        val decorH = decor.height
                        if (decorW <= 0 || decorH <= 0 || coords.size.width <= 0 || coords.size.height <= 0) {
                            return@onGloballyPositioned
                        }
                        val popupLoc = IntArray(2)
                        val decorLoc = IntArray(2)
                        popupView.getLocationOnScreen(popupLoc)
                        decor.getLocationOnScreen(decorLoc)
                        val pos = coords.positionInWindow()
                        val left = (popupLoc[0] + pos.x.roundToInt() - decorLoc[0]).coerceIn(0, decorW - 1)
                        val top = (popupLoc[1] + pos.y.roundToInt() - decorLoc[1]).coerceIn(0, decorH - 1)
                        val right = (left + coords.size.width).coerceIn(left + 1, decorW)
                        val bottom = (top + coords.size.height).coerceIn(top + 1, decorH)
                        val nextRect = AndroidRect(left, top, right, bottom)
                        if (captureSrcRect != nextRect) {
                            captureSrcRect = nextRect
                        }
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
                if (filmGrain) {
                    Modifier.drawBehind {
                        drawRect(brush = GlassStaticAssets.bgNoiseBrush, alpha = filmGrainAlpha.coerceIn(0f, 1f))
                    }
                } else {
                    Modifier
                }
            )
            .then(if (standaloneBorder != null) Modifier.border(standaloneBorder, shape) else Modifier)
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
        if (backdropBlur) {
            val tintOverlay = if (colors.isDark) {
                Color(0xFF0A0E1A).copy(alpha = if (capturedBackdrop != null) 0.32f else 0.62f)
            } else {
                Color(0xFFF7F9FC).copy(alpha = if (capturedBackdrop != null) 0.42f else 0.70f)
            }
            val backdrop = capturedBackdrop
            if (backdrop != null) {
                Image(
                    bitmap = backdrop,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier
                        .matchParentSize()
                        .then(
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Modifier.blur(20.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
                            } else {
                                Modifier
                            }
                        )
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(tintOverlay)
            )
        }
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

        val unitSpotBrush = if (pressProgressState != null) {
            if (colors.isDark) GlassStaticAssets.pressSpotDark else GlassStaticAssets.pressSpotLight
        } else {
            null
        }
        val sliceRimCache = if (!usesShaderCap && !borderless && sliceEdge != GlassSliceEdge.STANDALONE && border == null) {
            remember { SliceRimPathCache() }
        } else {
            null
        }

        // Isolate 33 Hz tilt-specular & press-tint overlay in its own graphicsLayer RenderNode
        // so card text, icons, dividers, and filmGrain never re-record at 33fps.
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer()
                .drawBehind {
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

                    if (usesShaderCap && capShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val radii = extractGlassCornerRadii(
                            shape = shape,
                            widthPx = size.width,
                            heightPx = size.height,
                            density = this,
                            layoutDirection = layoutDirection,
                            sliceEdge = sliceEdge,
                            fallbackCornerPx = sliceCornerRadius.toPx()
                        )
                        if (orbReactive && engine != null) {
                            // Subscribe only this leaf draw node to 33fps orb drift even while phone sits still.
                            engine.flow
                            engine.sway
                        }
                        capShader.draw(
                            drawScope = this,
                            radii = radii,
                            sliceMask = sliceMaskForEdge(sliceEdge),
                            tiltX = engine?.gx ?: 0f,
                            tiltY = engine?.gy ?: 1f,
                            nested = nested,
                            isDark = colors.isDark,
                            borderless = borderless,
                            orbReactive = orbReactive,
                            engine = engine,
                            orbColorsRgb = orbColorsRgb,
                            cardOriginX = cardOrigin.x,
                            cardOriginY = cardOrigin.y
                        )
                    } else {
                        if (sliceEdge == GlassSliceEdge.STANDALONE || sliceEdge == GlassSliceEdge.TOP) {
                            drawRect(brush = topGlossBrush)
                        }
                        if (sliceRimCache != null) {
                            drawSliceRim(
                                sliceEdge = sliceEdge,
                                brush = rimBrush,
                                strokeWidthPx = 1.dp.toPx(),
                                cornerRadiusPx = sliceCornerRadius.toPx(),
                                cache = sliceRimCache
                            )
                        }
                    }
                }
        )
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

// Lightweight multi-pass 3x3 box blur for pre-Android 12 downsampled popup backdrops.
private fun boxBlurBitmap(src: Bitmap, passes: Int): Bitmap {
    val w = src.width
    val h = src.height
    if (w < 3 || h < 3) return src
    var pixels = IntArray(w * h)
    src.getPixels(pixels, 0, w, 0, 0, w, h)
    var next = IntArray(w * h)
    repeat(passes) {
        for (y in 0 until h) {
            val yPrev = (y - 1).coerceAtLeast(0) * w
            val yCur = y * w
            val yNext = (y + 1).coerceAtMost(h - 1) * w
            for (x in 0 until w) {
                val xPrev = (x - 1).coerceAtLeast(0)
                val xNext = (x + 1).coerceAtMost(w - 1)
                val c0 = pixels[yPrev + xPrev]
                val c1 = pixels[yPrev + x]
                val c2 = pixels[yPrev + xNext]
                val c3 = pixels[yCur + xPrev]
                val c4 = pixels[yCur + x]
                val c5 = pixels[yCur + xNext]
                val c6 = pixels[yNext + xPrev]
                val c7 = pixels[yNext + x]
                val c8 = pixels[yNext + xNext]
                val r = ((c0 ushr 16) and 0xFF) + ((c1 ushr 16) and 0xFF) + ((c2 ushr 16) and 0xFF) +
                    ((c3 ushr 16) and 0xFF) + ((c4 ushr 16) and 0xFF) + ((c5 ushr 16) and 0xFF) +
                    ((c6 ushr 16) and 0xFF) + ((c7 ushr 16) and 0xFF) + ((c8 ushr 16) and 0xFF)
                val g = ((c0 ushr 8) and 0xFF) + ((c1 ushr 8) and 0xFF) + ((c2 ushr 8) and 0xFF) +
                    ((c3 ushr 8) and 0xFF) + ((c4 ushr 8) and 0xFF) + ((c5 ushr 8) and 0xFF) +
                    ((c6 ushr 8) and 0xFF) + ((c7 ushr 8) and 0xFF) + ((c8 ushr 8) and 0xFF)
                val b = (c0 and 0xFF) + (c1 and 0xFF) + (c2 and 0xFF) +
                    (c3 and 0xFF) + (c4 and 0xFF) + (c5 and 0xFF) +
                    (c6 and 0xFF) + (c7 and 0xFF) + (c8 and 0xFF)
                next[yCur + x] = (0xFF shl 24) or ((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9)
            }
        }
        val tmp = pixels
        pixels = next
        next = tmp
    }
    src.setPixels(pixels, 0, w, 0, 0, w, h)
    return src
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
