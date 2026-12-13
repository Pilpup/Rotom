// Collapsing Header Tests

package com.college.core.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

// Collapsing Header Tests
class CollapsingHeaderMathTest {

    // Progress Clamping
    @Test
    fun computeCollapseProgress_clampsAndHandlesZeroRange() {
        assertEquals(0f, computeCollapseProgress(50f, 0f), 0.0001f)
        assertEquals(0f, computeCollapseProgress(-20f, 200f), 0.0001f)
        assertEquals(0.5f, computeCollapseProgress(100f, 200f), 0.0001f)
        assertEquals(1f, computeCollapseProgress(350f, 200f), 0.0001f)
    }

    // Fling Snap
    @Test
    fun resolveFlingSnapTarget_respectsVelocityAndMidpointThreshold() {
        val maxPx = 240f
        assertEquals(maxPx, resolveFlingSnapTarget(progress = 0.1f, velocityY = -500f, maxCollapsePx = maxPx), 0.0001f)
        assertEquals(0f, resolveFlingSnapTarget(progress = 0.85f, velocityY = 500f, maxCollapsePx = maxPx), 0.0001f)
        assertEquals(0f, resolveFlingSnapTarget(progress = 0.35f, velocityY = 0f, maxCollapsePx = maxPx), 0.0001f)
        assertEquals(maxPx, resolveFlingSnapTarget(progress = 0.50f, velocityY = 0f, maxCollapsePx = maxPx), 0.0001f)
    }
}
