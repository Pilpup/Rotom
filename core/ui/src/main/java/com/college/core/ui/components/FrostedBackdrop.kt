package com.college.core.ui.components

import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * Lightweight compatibility controller retained for callers.
 * Live offscreen RenderNode/RenderEffect backdrop blurs are replaced by cached frosted glass
 * surfaces, avoiding full-screen display-list double-recording and GPU blur passes.
 */
@Stable
class FrostedBackdropController {
    val isActive: Boolean get() = false
    val isScrollActive: Boolean get() = false

    fun acquire() = Unit
    fun release() = Unit
    fun acquireScroll() = Unit
    fun releaseScroll() = Unit
    fun notifyScrollChanged() = Unit
}

val LocalFrostedBackdropController = staticCompositionLocalOf<FrostedBackdropController?> { null }

fun Modifier.recordFrostedScrollBackdrop(controller: FrostedBackdropController?): Modifier = this
