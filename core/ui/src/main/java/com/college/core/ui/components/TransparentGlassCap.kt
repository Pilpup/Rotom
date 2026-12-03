package com.college.core.ui.components

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.min

internal data class GlassCornerRadii(
    val topLeft: Float,
    val topRight: Float,
    val bottomRight: Float,
    val bottomLeft: Float
)

internal data class SliceMaskFlags(
    val maskTop: Float,
    val maskBottom: Float
)

internal fun sliceMaskForEdge(edge: GlassSliceEdge): SliceMaskFlags = when (edge) {
    GlassSliceEdge.STANDALONE -> SliceMaskFlags(maskTop = 0f, maskBottom = 0f)
    GlassSliceEdge.TOP -> SliceMaskFlags(maskTop = 0f, maskBottom = 1f)
    GlassSliceEdge.MIDDLE -> SliceMaskFlags(maskTop = 1f, maskBottom = 1f)
    GlassSliceEdge.BOTTOM -> SliceMaskFlags(maskTop = 1f, maskBottom = 0f)
}

internal fun extractGlassCornerRadii(
    shape: Shape,
    widthPx: Float,
    heightPx: Float,
    density: Density,
    layoutDirection: LayoutDirection,
    sliceEdge: GlassSliceEdge,
    fallbackCornerPx: Float
): GlassCornerRadii {
    val maxR = (min(widthPx, heightPx) * 0.5f).coerceAtLeast(0f)
    val base = when {
        shape is CornerBasedShape && widthPx > 0f && heightPx > 0f -> {
            val s = Size(widthPx, heightPx)
            val ts = shape.topStart.toPx(s, density)
            val te = shape.topEnd.toPx(s, density)
            val be = shape.bottomEnd.toPx(s, density)
            val bs = shape.bottomStart.toPx(s, density)
            if (layoutDirection == LayoutDirection.Ltr) {
                GlassCornerRadii(ts, te, be, bs)
            } else {
                GlassCornerRadii(te, ts, bs, be)
            }
        }
        shape === RectangleShape -> GlassCornerRadii(0f, 0f, 0f, 0f)
        else -> {
            val r = fallbackCornerPx.coerceAtLeast(0f)
            GlassCornerRadii(r, r, r, r)
        }
    }

    val tl = if (sliceEdge == GlassSliceEdge.MIDDLE || sliceEdge == GlassSliceEdge.BOTTOM) 0f else base.topLeft
    val tr = if (sliceEdge == GlassSliceEdge.MIDDLE || sliceEdge == GlassSliceEdge.BOTTOM) 0f else base.topRight
    val br = if (sliceEdge == GlassSliceEdge.MIDDLE || sliceEdge == GlassSliceEdge.TOP) 0f else base.bottomRight
    val bl = if (sliceEdge == GlassSliceEdge.MIDDLE || sliceEdge == GlassSliceEdge.TOP) 0f else base.bottomLeft

    return GlassCornerRadii(
        topLeft = tl.coerceIn(0f, maxR),
        topRight = tr.coerceIn(0f, maxR),
        bottomRight = br.coerceIn(0f, maxR),
        bottomLeft = bl.coerceIn(0f, maxR)
    )
}

// 100% transparent AGSL Liquid Glass cap: hairline bevel rim + top specular sheen.
private const val TRANSPARENT_GLASS_CAP_AGSL = """
uniform float2 uSize;
uniform float4 uRadii;
uniform float2 uSliceMask;
uniform float2 uTilt;
uniform float4 uFlags; // x: isDark (1/0), y: bevelPx, z: hairlinePx, w: nested (1/0)

float sdRoundedBox4(float2 p, float2 b, float4 r) {
    float rx = (p.x > 0.0) ? ((p.y > 0.0) ? r.z : r.y) : ((p.y > 0.0) ? r.w : r.x);
    float2 q = abs(p) - b + rx;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - rx;
}

half4 main(float2 fragCoord) {
    float2 halfSize = max(uSize * 0.5, float2(1.0, 1.0));
    float2 p = fragCoord - halfSize;

    float topPad = uSliceMask.x * 48.0;
    float botPad = uSliceMask.y * 48.0;
    float2 boxHalf = float2(halfSize.x, halfSize.y + 0.5 * (topPad + botPad));
    float2 boxP = float2(p.x, p.y + 0.5 * (topPad - botPad));

    float d = sdRoundedBox4(boxP, boxHalf, uRadii);
    float distIn = max(-d, 0.0);
    float bevelPx = max(uFlags.y, 2.0);

    float nx = sdRoundedBox4(boxP + float2(1.5, 0.0), boxHalf, uRadii) - d;
    float ny = sdRoundedBox4(boxP + float2(0.0, 1.5), boxHalf, uRadii) - d;
    float2 n = float2(nx, ny);
    n = (length(n) > 1e-4) ? normalize(n) : float2(0.0, -1.0);

    float2 rawLight = float2(-uTilt.x * 0.60, -uTilt.y * 0.50 - 0.85);
    float2 lightDir = rawLight / max(length(rawLight), 1e-4);
    float specAlign = pow(clamp(abs(dot(n, lightDir)), 0.0, 1.0), 2.2);

    float hairlinePx = max(uFlags.z, 1.0);
    float edgeStroke = 1.0 - smoothstep(0.0, hairlinePx * 1.25, distIn);
    float fresnelBand = pow(1.0 - smoothstep(0.0, bevelPx, distIn), 2.3);
    float crease = smoothstep(hairlinePx * 4.2, hairlinePx * 1.5, distIn) *
                   smoothstep(0.0, hairlinePx * 1.2, distIn);

    float isDark = uFlags.x;
    float rimScale = (uFlags.w > 0.5) ? 0.72 : 1.0;
    float whiteAlpha = ((isDark > 0.5)
        ? (edgeStroke * (0.28 + 0.52 * specAlign) + fresnelBand * (0.10 + 0.22 * specAlign))
        : (edgeStroke * (0.48 + 0.44 * specAlign) + fresnelBand * (0.14 + 0.22 * specAlign))) * rimScale;

    float yNorm = clamp(fragCoord.y / max(uSize.y, 1.0), 0.0, 1.0);
    float topOpen = 1.0 - uSliceMask.x;
    float topSheen = topOpen * (1.0 - smoothstep(0.0, 0.26, yNorm)) * ((isDark > 0.5) ? 0.05 : 0.14) * rimScale;

    float shadowAlpha = crease * ((isDark > 0.5) ? 0.14 : 0.08) * rimScale;
    float lightAlpha = clamp(whiteAlpha + topSheen, 0.0, 1.0);
    float outAlpha = clamp(max(lightAlpha, shadowAlpha), 0.0, 1.0);

    half3 litColor = mix(half3(0.0), half3(1.0), half(clamp(lightAlpha / max(outAlpha, 1e-4), 0.0, 1.0)));
    return half4(litColor * half(outAlpha), half(outAlpha));
}
"""

internal object TransparentGlassCapability {
    @Volatile
    private var shaderVerified: Boolean? = null

    val isSupported: Boolean
        get() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
            shaderVerified?.let { return it }
            return TransparentGlassApi33.probeShader().also { shaderVerified = it }
        }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class TransparentGlassCapShader {
    private val shader = runCatching { RuntimeShader(TRANSPARENT_GLASS_CAP_AGSL) }.getOrNull()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    val isAvailable: Boolean
        get() = shader != null

    fun draw(
        drawScope: DrawScope,
        radii: GlassCornerRadii,
        sliceMask: SliceMaskFlags,
        tiltX: Float,
        tiltY: Float,
        nested: Boolean,
        isDark: Boolean
    ) {
        val activeShader = shader ?: return
        val w = drawScope.size.width
        val h = drawScope.size.height
        if (w <= 0f || h <= 0f) return

        val bevelPx = with(drawScope) { 18.dp.toPx() }.coerceAtMost(min(w, h) * 0.45f)
        val hairlinePx = with(drawScope) { 1.25.dp.toPx() }

        activeShader.setFloatUniform("uSize", w, h)
        activeShader.setFloatUniform("uRadii", radii.topLeft, radii.topRight, radii.bottomRight, radii.bottomLeft)
        activeShader.setFloatUniform("uSliceMask", sliceMask.maskTop, sliceMask.maskBottom)
        activeShader.setFloatUniform("uTilt", tiltX, tiltY)
        activeShader.setFloatUniform("uFlags", if (isDark) 1f else 0f, bevelPx, hairlinePx, if (nested) 1f else 0f)

        paint.shader = activeShader
        drawScope.drawContext.canvas.nativeCanvas.drawRect(0f, 0f, w, h, paint)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object TransparentGlassApi33 {
    fun probeShader(): Boolean = try {
        val cap = RuntimeShader(TRANSPARENT_GLASS_CAP_AGSL)
        cap.hashCode() != 0
    } catch (_: Throwable) {
        false
    }
}
