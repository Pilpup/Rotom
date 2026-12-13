// Gesture Helpers
package com.college.core.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// Dialog Dim — sets explicit window dim and pauses background mesh ticks behind dialogs
@Composable
fun DialogDimEffect(dimAmount: Float) {
    PauseBackgroundWhileMounted()
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect {
        window?.setDimAmount(dimAmount)
    }
}

// Drag Controller — tracks drag in mutable state to avoid snapTo inside @RestrictsSuspension scopes
@Stable
class HoldDragController(
    private val scope: CoroutineScope
) {
    private var liveDrag by mutableStateOf(Offset.Zero)
    private var isLiveDragging by mutableStateOf(false)
    private val releaseAnim = Animatable(Offset.Zero, Offset.VectorConverter)

    val offset: Offset
        get() = if (isLiveDragging) liveDrag else releaseAnim.value

    // Drag Lifecycle
    fun beginDrag(initial: Offset = Offset.Zero) {
        liveDrag = initial
        isLiveDragging = true
    }

    fun updateDrag(next: Offset) {
        liveDrag = next
    }

    fun snapZeroImmediate() {
        liveDrag = Offset.Zero
        isLiveDragging = false
        scope.launch { releaseAnim.snapTo(Offset.Zero) }
    }

    // Spring Return
    suspend fun springBack(onSettled: () -> Unit = {}) {
        val start = liveDrag
        isLiveDragging = false
        liveDrag = Offset.Zero
        try {
            releaseAnim.snapTo(start)
            releaseAnim.animateTo(
                targetValue = Offset.Zero,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
        } finally {
            onSettled()
        }
    }
}

// Remember Drag
@Composable
fun rememberHoldDragController(): HoldDragController {
    val scope = rememberCoroutineScope()
    return remember(scope) { HoldDragController(scope) }
}
