// Glass Slice Tests

package com.college.core.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

// Glass Slice Tests
class GlassSliceMathTest {

    // Slice Edge Mapping
    @Test
    fun connectedSliceEdge_mapsListIndices() {
        assertEquals(GlassSliceEdge.STANDALONE, connectedSliceEdge(0, 0))
        assertEquals(GlassSliceEdge.STANDALONE, connectedSliceEdge(0, 1))
        assertEquals(GlassSliceEdge.TOP, connectedSliceEdge(0, 3))
        assertEquals(GlassSliceEdge.MIDDLE, connectedSliceEdge(1, 3))
        assertEquals(GlassSliceEdge.BOTTOM, connectedSliceEdge(2, 3))
    }

    // Seam Mask Flags
    @Test
    fun sliceMaskForEdge_controlsTopAndBottomHairlineSeam() {
        assertEquals(SliceMaskFlags(0f, 0f), sliceMaskForEdge(GlassSliceEdge.STANDALONE))
        assertEquals(SliceMaskFlags(0f, 1f), sliceMaskForEdge(GlassSliceEdge.TOP))
        assertEquals(SliceMaskFlags(1f, 1f), sliceMaskForEdge(GlassSliceEdge.MIDDLE))
        assertEquals(SliceMaskFlags(1f, 0f), sliceMaskForEdge(GlassSliceEdge.BOTTOM))
    }

    // Radius Extraction
    @Test
    fun extractGlassCornerRadii_respectsSlicesLayoutDirectionAndClamping() {
        val density = Density(2f)
        val asymmetric = RoundedCornerShape(
            topStart = 20.dp,
            topEnd = 4.dp,
            bottomEnd = 12.dp,
            bottomStart = 2.dp
        )

        val ltrStandalone = extractGlassCornerRadii(
            shape = asymmetric,
            widthPx = 200f,
            heightPx = 100f,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            sliceEdge = GlassSliceEdge.STANDALONE,
            fallbackCornerPx = 16f
        )
        assertEquals(GlassCornerRadii(40f, 8f, 24f, 4f), ltrStandalone)

        val rtlTop = extractGlassCornerRadii(
            shape = asymmetric,
            widthPx = 200f,
            heightPx = 100f,
            density = density,
            layoutDirection = LayoutDirection.Rtl,
            sliceEdge = GlassSliceEdge.TOP,
            fallbackCornerPx = 16f
        )
        assertEquals(GlassCornerRadii(8f, 40f, 0f, 0f), rtlTop)

        val middleClamped = extractGlassCornerRadii(
            shape = RoundedCornerShape(30.dp),
            widthPx = 50f,
            heightPx = 30f,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            sliceEdge = GlassSliceEdge.MIDDLE,
            fallbackCornerPx = 16f
        )
        assertEquals(GlassCornerRadii(0f, 0f, 0f, 0f), middleClamped)

        val bottomClamped = extractGlassCornerRadii(
            shape = RoundedCornerShape(30.dp),
            widthPx = 50f,
            heightPx = 30f,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            sliceEdge = GlassSliceEdge.BOTTOM,
            fallbackCornerPx = 16f
        )
        assertEquals(GlassCornerRadii(0f, 0f, 15f, 15f), bottomClamped)

        val rect = extractGlassCornerRadii(
            shape = RectangleShape,
            widthPx = 100f,
            heightPx = 100f,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            sliceEdge = GlassSliceEdge.STANDALONE,
            fallbackCornerPx = 16f
        )
        assertEquals(GlassCornerRadii(0f, 0f, 0f, 0f), rect)
    }
}
