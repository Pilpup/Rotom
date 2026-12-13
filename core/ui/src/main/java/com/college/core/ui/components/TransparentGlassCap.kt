// Transparent Glass Cap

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

// Corner Radii
internal data class GlassCornerRadii(
    val topLeft: Float,
    val topRight: Float,
    val bottomRight: Float,
    val bottomLeft: Float
)

// Slice Mask
internal data class SliceMaskFlags(
    val maskTop: Float,
    val maskBottom: Float
)

// Edge Masking
internal fun sliceMaskForEdge(edge: GlassSliceEdge): SliceMaskFlags = when (edge) {
    GlassSliceEdge.STANDALONE -> SliceMaskFlags(maskTop = 0f, maskBottom = 0f)
    GlassSliceEdge.TOP -> SliceMaskFlags(maskTop = 0f, maskBottom = 1f)
    GlassSliceEdge.MIDDLE -> SliceMaskFlags(maskTop = 1f, maskBottom = 1f)
    GlassSliceEdge.BOTTOM -> SliceMaskFlags(maskTop = 1f, maskBottom = 0f)
}

// Radius Extraction — zeroes joined edges on stacked slices and clamps to half-dimension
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

// Cap Shader — evaluates orb-reactive rim light in squared-radius space to avoid GPU sqrt
private const val DYNAMIC_GLASS_CAP_AGSL = """
uniform float4 uParams[4];   // [0]: size.xy + sliceMask.zw, [1]: radii, [2]: flags, [3]: flags2
uniform float4 uOrbs[5];     // x,y: card-local center, z: weight
uniform float4 uOrbCols[5];  // rgb: orb color

float safeLen(float2 v) {
    float m = dot(v, v);
    return (m > 1e-8) ? sqrt(max(m, 1e-8)) : 0.0;
}

float2 safeNorm(float2 v, float2 fallback) {
    float m = dot(v, v);
    return (m > 1e-8) ? (v * inversesqrt(max(m, 1e-8))) : fallback;
}

float sdRoundedBox4(float2 p, float2 b, float4 r) {
    float rx = (p.x > 0.0) ? ((p.y > 0.0) ? r.z : r.y) : ((p.y > 0.0) ? r.w : r.x);
    float2 q = abs(p) - b + rx;
    return min(max(q.x, q.y), 0.0) + safeLen(max(q, 0.0)) - rx;
}

half4 accumOrbLight(
    float2 fragCoord,
    float2 refCenter,
    float2 n,
    float rad2,
    float invRad2,
    float4 orbPosW,
    half3 orbRgb
) {
    if (orbPosW.z <= 1e-4) return half4(0.0);
    float2 toPixel = orbPosW.xy - fragCoord;
    float d2 = dot(toPixel, toPixel);
    float distNorm2 = d2 * invRad2 + 0.1764;
    if (distNorm2 >= 14.44) return half4(0.0);

    half farFade = clamp(half((14.44 - distNorm2) * 0.09578), half(0.0), half(1.0));
    farFade = farFade * (half(2.0) - farFade);
    half prox = half(orbPosW.z) * farFade / half(1.0 + 1.15 * distNorm2);

    float2 toBlob = orbPosW.xy - refCenter;
    float blobD2 = dot(toBlob, toBlob) + rad2 * 0.0625;
    float2 lightVec = toBlob * inversesqrt(max(blobD2, 1.0));

    half wrap = clamp(half((dot(n, lightVec) + 0.35) * 0.74074), half(0.0), half(1.0));
    half smoothWrap = wrap * wrap * (half(3.0) - half(2.0) * wrap);
    // Polynomial x * (0.38 + 0.62*x) matches x^1.5 without GPU sqrt.
    half facing = smoothWrap * (half(0.38) + half(0.62) * smoothWrap);

    half contrib = prox * (half(0.035) + half(1.38) * facing);
    return half4(orbRgb * contrib, contrib);
}

half4 main(float2 fragCoord) {
    float2 uSize = uParams[0].xy;
    float2 uSliceMask = uParams[0].zw;
    float4 uRadii = uParams[1];
    float4 uFlags = uParams[2];
    float4 uFlags2 = uParams[3];

    float2 halfSize = max(uSize * 0.5, float2(1.0, 1.0));
    float2 p = fragCoord - halfSize;

    float bevelPx = max(uFlags.y, 2.0);
    float hairlinePx = max(uFlags.z, 1.0);
    float slicePad = max(bevelPx * 2.2, 96.0);
    float topPad = uSliceMask.x * slicePad;
    float botPad = uSliceMask.y * slicePad;
    float2 boxHalf = float2(halfSize.x, halfSize.y + 0.5 * (topPad + botPad));
    float2 boxP = float2(p.x, p.y + 0.5 * (topPad - botPad));

    float d = sdRoundedBox4(boxP, boxHalf, uRadii);
    float distIn = max(-d, 0.0);
    if (distIn > bevelPx || d > 1.0) return half4(0.0);

    float edgeAA = 1.0 - smoothstep(-0.35, 0.75, d);

    float rxCorner = (boxP.x > 0.0) ? ((boxP.y > 0.0) ? uRadii.z : uRadii.y) : ((boxP.y > 0.0) ? uRadii.w : uRadii.x);
    float2 sgnP = float2((boxP.x >= 0.0) ? 1.0 : -1.0, (boxP.y >= 0.0) ? 1.0 : -1.0);
    float2 qGrad = abs(boxP) - boxHalf + rxCorner;
    float2 rawG = (qGrad.x > 0.0 && qGrad.y > 0.0)
        ? qGrad
        : ((qGrad.x > qGrad.y) ? float2(1.0, 0.0) : float2(0.0, 1.0));
    float2 n = sgnP * safeNorm(rawG, float2(0.0, 1.0));

    float cornerMask = smoothstep(3.0, 18.0, rxCorner);
    float nx2 = n.x * n.x;
    float ny2 = n.y * n.y;
    float sin2Sq = clamp(4.0 * nx2 * ny2, 0.0, 1.0);
    float cornerFactor = cornerMask * sin2Sq * (1.6 - 0.6 * sin2Sq);

    float lipDecay = max(hairlinePx * mix(0.70, 0.84, cornerFactor), 0.60);
    float lip = exp(-distIn / lipDecay);
    float bevelBase = 1.0 - smoothstep(0.0, bevelPx, distIn);
    float crispBevel = bevelBase * bevelBase * bevelBase;

    float rimScale = (uFlags.w > 0.5) ? 0.72 : 1.0;
    float orbEnergy;
    float3 avgOrb;

    if (uFlags2.w > 0.5) {
        float rad2 = uFlags2.y;
        float invRad2 = uFlags2.z;
        float2 refCenter = float2(halfSize.x, fragCoord.y);
        half4 acc = accumOrbLight(fragCoord, refCenter, n, rad2, invRad2, uOrbs[0], half3(uOrbCols[0].rgb))
                  + accumOrbLight(fragCoord, refCenter, n, rad2, invRad2, uOrbs[1], half3(uOrbCols[1].rgb))
                  + accumOrbLight(fragCoord, refCenter, n, rad2, invRad2, uOrbs[2], half3(uOrbCols[2].rgb))
                  + accumOrbLight(fragCoord, refCenter, n, rad2, invRad2, uOrbs[3], half3(uOrbCols[3].rgb))
                  + accumOrbLight(fragCoord, refCenter, n, rad2, invRad2, uOrbs[4], half3(uOrbCols[4].rgb));
        orbEnergy = clamp(acc.w * 1.95, 0.0, 3.6);
        if (orbEnergy <= 1e-4) return half4(0.0);
        avgOrb = clamp(acc.rgb / max(acc.w, 1e-4), 0.0, 1.0);
    } else {
        float topL = clamp(dot(n, float2(-0.34, -0.94)), 0.0, 1.0);
        float topR = clamp(dot(n, float2( 0.34, -0.94)), 0.0, 1.0);
        float botR = clamp(dot(n, float2( 0.30,  0.95)), 0.0, 1.0);
        orbEnergy = 0.22 + 0.92 * clamp(topL * topL + topR * topR * 0.8 + botR * botR * 0.6, 0.0, 1.0);
        avgOrb = uOrbCols[0].rgb;
    }

    float3 lipColor = (uFlags.x > 0.5) ? mix(float3(1.0), avgOrb, 0.24) : float3(1.0);
    float lipPart = lip * mix(0.90, 1.24, cornerFactor) * orbEnergy;
    float bevelPart = crispBevel * mix(0.36, 0.52, cornerFactor) * orbEnergy;
    float rawRim = (lipPart + bevelPart) * rimScale;
    float smoothRim = rawRim / (1.0 + 0.28 * rawRim);

    float outAlpha = clamp(smoothRim * edgeAA, 0.0, 1.0);
    if (outAlpha <= 1e-4) return half4(0.0);

    float dispersionPhase = clamp(0.5 + 0.5 * (n.x - n.y), 0.0, 1.0);
    float3 prismTint = mix(
        clamp(avgOrb * float3(0.84, 0.96, 1.12) + float3(0.06, 0.10, 0.18), 0.0, 1.0),
        clamp(avgOrb * float3(1.08, 0.90, 1.10) + float3(0.14, 0.08, 0.14), 0.0, 1.0),
        dispersionPhase
    );
    float bevelShare = clamp(bevelPart / max(lipPart + bevelPart, 1e-4), 0.0, 1.0);
    float3 outRgb = mix(lipColor, mix(lipColor, prismTint, 0.42), bevelShare);
    return half4(half3(outRgb) * half(outAlpha), half(outAlpha));
}
"""

// Shader Capability — probes and caches RuntimeShader once on API 33+
internal object TransparentGlassCapability {
    @Volatile
    private var shaderVerified: Boolean? = null

    @Volatile
    internal var sharedShaderInstance: Any? = null

    val isSupported: Boolean
        get() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
            shaderVerified?.let { return it }
            return TransparentGlassApi33.probeAndCacheShader().also { shaderVerified = it }
        }
}

// Cap Renderer
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object TransparentGlassCapShader {
    private val shader: RuntimeShader? by lazy {
        (TransparentGlassCapability.sharedShaderInstance as? RuntimeShader)
            ?: runCatching { RuntimeShader(DYNAMIC_GLASS_CAP_AGSL) }.getOrNull()
                ?.also { TransparentGlassCapability.sharedShaderInstance = it }
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paramsBuf = FloatArray(16)
    private val orbsBuf = FloatArray(20)
    private val orbColsBuf = FloatArray(20)

    private var lastOrbColorsRgb: FloatArray? = null
    private var hadFallbackColors = false

    val isAvailable: Boolean
        get() = shader != null

    // Draw Cap
    fun draw(
        drawScope: DrawScope,
        radii: GlassCornerRadii,
        sliceMask: SliceMaskFlags,
        nested: Boolean,
        isDark: Boolean,
        borderless: Boolean = true,
        orbReactive: Boolean = true,
        engine: BackgroundEngine? = null,
        orbColorsRgb: FloatArray? = null,
        cardOriginX: Float = 0f,
        cardOriginY: Float = 0f
    ) {
        val activeShader = shader ?: return
        val w = drawScope.size.width
        val h = drawScope.size.height
        if (w <= 0f || h <= 0f) return

        val bevelPx = with(drawScope) { (if (borderless) 5.5.dp else 14.dp).toPx() }.coerceAtMost(min(w, h) * 0.45f)
        val hairlinePx = with(drawScope) { (if (borderless) 1.05.dp else 1.25.dp).toPx() }
        val useOrbs = orbReactive && engine != null && engine.screenWidth > 0f &&
            orbColorsRgb != null && orbColorsRgb.size >= 15

        val rad = if (useOrbs) engine!!.orbRadiusPx.coerceAtLeast(64f) else 400f
        val rad2 = rad * rad

        // Uniform Packing
        paramsBuf[0] = w
        paramsBuf[1] = h
        paramsBuf[2] = sliceMask.maskTop
        paramsBuf[3] = sliceMask.maskBottom
        paramsBuf[4] = radii.topLeft
        paramsBuf[5] = radii.topRight
        paramsBuf[6] = radii.bottomRight
        paramsBuf[7] = radii.bottomLeft
        paramsBuf[8] = if (isDark) 1f else 0f
        paramsBuf[9] = bevelPx
        paramsBuf[10] = hairlinePx
        paramsBuf[11] = if (nested) 1f else 0f
        paramsBuf[12] = if (borderless) 1f else 0f
        paramsBuf[13] = rad2
        paramsBuf[14] = 1f / rad2
        paramsBuf[15] = if (useOrbs) 1f else 0f
        activeShader.setFloatUniform("uParams", paramsBuf)

        if (useOrbs) {
            val eng = engine!!
            val xy = eng.orbCentersXY
            val ws = eng.orbWeights
            val rgb = orbColorsRgb!!
            val colorsDirty = lastOrbColorsRgb !== rgb || hadFallbackColors
            for (idx in 0 until 5) {
                val base4 = idx * 4
                orbsBuf[base4] = xy[idx * 2] - cardOriginX
                orbsBuf[base4 + 1] = xy[idx * 2 + 1] - cardOriginY
                orbsBuf[base4 + 2] = ws[idx]
                orbsBuf[base4 + 3] = 0f
                if (colorsDirty) {
                    val cBase = idx * 3
                    orbColsBuf[base4] = rgb[cBase]
                    orbColsBuf[base4 + 1] = rgb[cBase + 1]
                    orbColsBuf[base4 + 2] = rgb[cBase + 2]
                    orbColsBuf[base4 + 3] = 1f
                }
            }
            activeShader.setFloatUniform("uOrbs", orbsBuf)
            if (colorsDirty) {
                lastOrbColorsRgb = rgb
                hadFallbackColors = false
                activeShader.setFloatUniform("uOrbCols", orbColsBuf)
            }
        } else {
            val resetFallback = !hadFallbackColors
            orbsBuf.fill(0f)
            activeShader.setFloatUniform("uOrbs", orbsBuf)
            if (resetFallback) {
                hadFallbackColors = true
                orbColsBuf.fill(1f)
                activeShader.setFloatUniform("uOrbCols", orbColsBuf)
            }
        }

        // Interior Cull — clips out guaranteed-transparent center to skip 75-85% of pixels
        paint.shader = activeShader
        val nativeCanvas = drawScope.drawContext.canvas.nativeCanvas
        val maxR = maxOf(radii.topLeft, radii.topRight, radii.bottomRight, radii.bottomLeft)
        val safeInset = 0.295f * maxR + bevelPx + 2f
        if (w > 180f && h > 180f && w > safeInset * 2f + 4f && h > safeInset * 2f + 4f) {
            nativeCanvas.save()
            nativeCanvas.clipOutRect(safeInset, safeInset, w - safeInset, h - safeInset)
            nativeCanvas.drawRect(0f, 0f, w, h, paint)
            nativeCanvas.restore()
        } else {
            nativeCanvas.drawRect(0f, 0f, w, h, paint)
        }
    }
}

// API 33 Probe
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object TransparentGlassApi33 {
    // Probe Shader
    fun probeAndCacheShader(): Boolean = try {
        val cap = (TransparentGlassCapability.sharedShaderInstance as? RuntimeShader)
            ?: RuntimeShader(DYNAMIC_GLASS_CAP_AGSL).also {
                TransparentGlassCapability.sharedShaderInstance = it
            }
        cap.hashCode() != 0
    } catch (_: Throwable) {
        false
    }
}
