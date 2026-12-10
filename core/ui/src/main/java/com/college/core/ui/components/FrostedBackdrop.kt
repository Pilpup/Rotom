package com.college.core.ui.components

import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Coordinates hardware RenderNode snapshots of the root animated background and optional
 * scrollable screen content so floating frosted search pills blur the live UI behind them.
 */
@Stable
class FrostedBackdropController {
    internal val bgNode: RenderNode? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        RenderNode("RotomFrostedBg").apply { clipToBounds = true }
    } else {
        null
    }
    internal val scrollNode: RenderNode? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        RenderNode("RotomFrostedScroll").apply { clipToBounds = true }
    } else {
        null
    }

    internal var bgScreenX: Float = 0f
    internal var bgScreenY: Float = 0f
    internal var scrollScreenX: Float = 0f
    internal var scrollScreenY: Float = 0f

    internal var scrollSignal by mutableIntStateOf(0)
        private set

    private var activeConsumers by mutableIntStateOf(0)
    private var scrollConsumers by mutableIntStateOf(0)

    val isActive: Boolean get() = activeConsumers > 0
    val isScrollActive: Boolean get() = scrollConsumers > 0

    fun acquire() {
        activeConsumers += 1
    }

    fun release() {
        activeConsumers = (activeConsumers - 1).coerceAtLeast(0)
    }

    fun acquireScroll() {
        scrollConsumers += 1
    }

    fun releaseScroll() {
        scrollConsumers = (scrollConsumers - 1).coerceAtLeast(0)
        if (scrollConsumers == 0) {
            scrollNode?.discardDisplayList()
        }
    }

    fun notifyScrollChanged() {
        scrollSignal += 1
    }
}

val LocalFrostedBackdropController = staticCompositionLocalOf<FrostedBackdropController?> { null }

@RequiresApi(Build.VERSION_CODES.S)
internal class FrostedPillBlurRenderer {
    // Blur node is padded by blurRadius on all sides so edge blur kernels sample real adjacent
    // backdrop pixels rather than clamping against the pill bounds.
    private val blurNode = RenderNode("RotomFrostedPillBlur").apply {
        clipToBounds = true
    }
    private var lastRadiusPx = -1f
    private var cachedBlur: RenderEffect? = null
    private var lastScrollSignal = Int.MIN_VALUE
    private var lastScreenX = Float.NaN
    private var lastScreenY = Float.NaN
    private var lastBw = -1
    private var lastBh = -1
    private var lastBgBlurMs = 0L

    fun draw(
        drawScope: DrawScope,
        controller: FrostedBackdropController,
        screenX: Float,
        screenY: Float,
        scrollSignal: Int,
        blurRadius: Dp = 18.dp
    ): Boolean {
        val nativeCanvas = drawScope.drawContext.canvas.nativeCanvas
        if (!nativeCanvas.isHardwareAccelerated) return false

        val bgNode = controller.bgNode ?: return false
        if (!bgNode.hasDisplayList()) return false

        val w = drawScope.size.width
        val h = drawScope.size.height
        val iw = w.roundToInt()
        val ih = h.roundToInt()
        if (iw <= 0 || ih <= 0) return false

        // Blur at 0.5x resolution (4x fewer pixels, 2x smaller kernel taps) and upscale 2x bilinearly.
        val halfRadiusPx = (with(drawScope) { blurRadius.toPx() } * 0.5f).coerceAtLeast(1f)
        val pad = halfRadiusPx.roundToInt().coerceAtLeast(1)
        val sw = (iw * 0.5f).roundToInt().coerceAtLeast(1)
        val sh = (ih * 0.5f).roundToInt().coerceAtLeast(1)
        val bw = sw + pad * 2
        val bh = sh + pad * 2

        val nowMs = SystemClock.uptimeMillis()
        val layoutOrScrollChanged = scrollSignal != lastScrollSignal ||
            screenX != lastScreenX ||
            screenY != lastScreenY ||
            bw != lastBw ||
            bh != lastBh ||
            halfRadiusPx != lastRadiusPx ||
            !blurNode.hasDisplayList()

        // Re-blur immediately on scroll/layout changes; throttle static ambient-drift re-blurs to ~10 Hz.
        if (layoutOrScrollChanged || (nowMs - lastBgBlurMs) >= 100L) {
            lastScrollSignal = scrollSignal
            lastScreenX = screenX
            lastScreenY = screenY
            lastBw = bw
            lastBh = bh
            lastBgBlurMs = nowMs

            blurNode.setPosition(0, 0, bw, bh)
            val rec = blurNode.beginRecording(bw, bh)
            try {
                rec.save()
                rec.scale(0.5f, 0.5f)
                rec.translate(controller.bgScreenX - screenX + pad * 2f, controller.bgScreenY - screenY + pad * 2f)
                rec.drawRenderNode(bgNode)
                rec.restore()

                if (controller.isScrollActive) {
                    val sNode = controller.scrollNode
                    if (sNode != null && sNode.hasDisplayList()) {
                        rec.save()
                        rec.scale(0.5f, 0.5f)
                        rec.translate(controller.scrollScreenX - screenX + pad * 2f, controller.scrollScreenY - screenY + pad * 2f)
                        rec.drawRenderNode(sNode)
                        rec.restore()
                    }
                }
            } finally {
                blurNode.endRecording()
            }

            val blur = cachedBlur?.takeIf { halfRadiusPx == lastRadiusPx }
                ?: RenderEffect.createBlurEffect(halfRadiusPx, halfRadiusPx, Shader.TileMode.CLAMP).also {
                    cachedBlur = it
                    lastRadiusPx = halfRadiusPx
                }
            blurNode.setRenderEffect(blur)
        }

        nativeCanvas.save()
        nativeCanvas.scale(2f, 2f)
        nativeCanvas.translate(-pad.toFloat(), -pad.toFloat())
        nativeCanvas.drawRenderNode(blurNode)
        nativeCanvas.restore()
        return true
    }
}

fun Modifier.recordFrostedScrollBackdrop(controller: FrostedBackdropController?): Modifier {
    if (controller == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
    return composed {
        DisposableEffect(controller) {
            controller.acquireScroll()
            onDispose { controller.releaseScroll() }
        }
        val view = LocalView.current
        val winLoc = remember { IntArray(2) }
        this
            .onGloballyPositioned { coords ->
                if (!controller.isActive) return@onGloballyPositioned
                view.getLocationOnScreen(winLoc)
                val pos = coords.positionInWindow()
                controller.scrollScreenX = winLoc[0] + pos.x
                controller.scrollScreenY = winLoc[1] + pos.y
            }
            .drawWithContent {
                val sNode = if (controller.isActive) controller.scrollNode else null
                val nativeCanvas = drawContext.canvas.nativeCanvas
                if (sNode == null || !nativeCanvas.isHardwareAccelerated) {
                    drawContent()
                    return@drawWithContent
                }
                val iw = size.width.roundToInt()
                val ih = size.height.roundToInt()
                if (iw <= 0 || ih <= 0) {
                    drawContent()
                    return@drawWithContent
                }
                sNode.setPosition(0, 0, iw, ih)
                val rec = sNode.beginRecording(iw, ih)
                val prevCanvas = drawContext.canvas
                try {
                    drawContext.canvas = Canvas(rec)
                    drawContent()
                } finally {
                    drawContext.canvas = prevCanvas
                    sNode.endRecording()
                }
                nativeCanvas.drawRenderNode(sNode)
            }
    }
}
