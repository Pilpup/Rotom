package com.college.core.ui.components

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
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

// 100% transparent AGSL Liquid Glass cap:
// - Standard mode: hairline bevel rim + top specular sheen.
// - Borderless optical mode (uFlags2.x > 0.5): 100% clear transparent interior
//   with zero perimeter border stroke — only soft feathered optical bevel refraction
//   and tilt-reactive directional specular highlight.
private const val TRANSPARENT_GLASS_CAP_AGSL = """
uniform float2 uSize;
uniform float4 uRadii;
uniform float2 uSliceMask;
uniform float2 uTilt;
uniform float4 uFlags;  // x: unused (dark-only), y: bevelPx, z: hairlinePx, w: nested (1/0)
uniform float4 uFlags2; // x: borderless (1/0), y: orbRadiusPx, z: orbReactive (1/0)
uniform float4 uOrb0;   // x,y: local center, z: scrim/pulse weight
uniform float4 uOrb1;
uniform float4 uOrb2;
uniform float4 uOrb3;
uniform float4 uOrb4;
uniform float3 uOrbC0;
uniform float3 uOrbC1;
uniform float3 uOrbC2;
uniform float3 uOrbC3;
uniform float3 uOrbC4;

float safeLen(float2 v) {
    float m = dot(v, v);
    return (m > 1e-8) ? sqrt(max(m, 1e-8)) : 0.0;
}

float2 safeNorm(float2 v, float2 fallback) {
    float m = dot(v, v);
    return (m > 1e-8) ? (v / sqrt(max(m, 1e-8))) : fallback;
}

float sdRoundedBox4(float2 p, float2 b, float4 r) {
    float rx = (p.x > 0.0) ? ((p.y > 0.0) ? r.z : r.y) : ((p.y > 0.0) ? r.w : r.x);
    float2 q = abs(p) - b + rx;
    return min(max(q.x, q.y), 0.0) + safeLen(max(q, 0.0)) - rx;
}

float safePow(float x, float p) {
    float c = clamp(x, 0.0, 1.0);
    return (c > 1e-4) ? pow(max(c, 1e-4), p) : 0.0;
}

// Each background blob is treated as a single huge spherical light source relative to the card axis
// (halfSize.x, fragCoord.y) so only the border(s) facing the blob illuminate based on light angle & distance.
half4 accumOrbLight(
    float2 fragCoord,
    float2 refCenter,
    float2 n,
    float rad,
    float4 orbPosW,
    half3 orbRgb
) {
    if (orbPosW.z <= 1e-4) return half4(0.0);
    float2 toPixel = orbPosW.xy - fragCoord;
    float d2 = dot(toPixel, toPixel);
    // Distance attenuation fades out to 0 at distNorm == 3.8; skip expensive sqrts & pow beyond radius.
    float maxDist2 = rad * rad * 14.44;
    if (d2 >= maxDist2) return half4(0.0);

    float zDepth = rad * 0.42;
    float d3 = sqrt(max(d2 + zDepth * zDepth, 1e-4));
    float distNorm = d3 / max(rad, 1.0);

    float farFade = 1.0 - smoothstep(2.0, 3.8, distNorm);
    float prox = orbPosW.z * farFade / (1.0 + 1.15 * distNorm * distNorm);

    float2 toBlob = orbPosW.xy - refCenter;
    float blobDepth = rad * 0.25;
    float blobDist = sqrt(max(dot(toBlob, toBlob) + blobDepth * blobDepth, 1e-4));
    float2 lightVec = toBlob / max(blobDist, 1.0);

    float dn = dot(n, lightVec);
    float wrap = clamp((dn + 0.35) / 1.35, 0.0, 1.0);
    float smoothWrap = wrap * wrap * (3.0 - 2.0 * wrap);
    float facing = safePow(smoothWrap, 1.55);

    half contrib = half(prox * (0.035 + 1.38 * facing));
    return half4(orbRgb * contrib, contrib);
}

half4 main(float2 fragCoord) {
    float2 halfSize = max(uSize * 0.5, float2(1.0, 1.0));
    float2 p = fragCoord - halfSize;

    float bevelPx = max(uFlags.y, 2.0);
    float hairlinePx = max(uFlags.z, 1.0);
    // Keep virtual slice seam padding well beyond bevelPx at all screen densities (prevents row seam bleed).
    float slicePad = max(bevelPx * 2.2, 96.0);
    float topPad = uSliceMask.x * slicePad;
    float botPad = uSliceMask.y * slicePad;
    float2 boxHalf = float2(halfSize.x, halfSize.y + 0.5 * (topPad + botPad));
    float2 boxP = float2(p.x, p.y + 0.5 * (topPad - botPad));

    float d = sdRoundedBox4(boxP, boxHalf, uRadii);
    float distIn = max(-d, 0.0);

    // Exact analytical gradient of sdRoundedBox4 eliminates finite-difference tangent seams on corners.
    float rxCorner = (boxP.x > 0.0) ? ((boxP.y > 0.0) ? uRadii.z : uRadii.y) : ((boxP.y > 0.0) ? uRadii.w : uRadii.x);
    float2 sgnP = float2((boxP.x >= 0.0) ? 1.0 : -1.0, (boxP.y >= 0.0) ? 1.0 : -1.0);
    float2 qGrad = abs(boxP) - boxHalf + rxCorner;
    float2 rawG = (qGrad.x > 0.0 && qGrad.y > 0.0)
        ? qGrad
        : ((qGrad.x > qGrad.y) ? float2(1.0, 0.0) : float2(0.0, 1.0));
    float2 n = sgnP * safeNorm(rawG, float2(0.0, 1.0));

    float2 orbFallDir = safeNorm(uTilt, float2(0.0, 1.0));
    float2 leadDir = -orbFallDir;
    float2 leftOfLead = float2(leadDir.y, -leadDir.x);

    float isNested = uFlags.w;
    float isBorderless = uFlags2.x;
    float2 lightDir = safeNorm(leadDir * 0.88 + leftOfLead * 0.47, float2(0.0, -1.0));
    float yNorm = clamp(fragCoord.y / max(uSize.y, 1.0), 0.0, 1.0);
    float topOpen = 1.0 - uSliceMask.x;

    if (isBorderless > 0.5) {
        float rimScale = (isNested > 0.5) ? 0.72 : 1.0;

        if (uFlags2.z > 0.5) {
            if (distIn > bevelPx || d > 1.0) return half4(0.0);

            // Outer AA feather eliminates 1px edge aliasing flashes on rounded corners.
            float edgeAA = 1.0 - smoothstep(-0.35, 0.75, d);
            // C1-continuous corner sensitivity (zero slope at side tangents so corners blend seamlessly without bulging).
            float cornerMask = smoothstep(3.0, 18.0, rxCorner);
            float nx2 = n.x * n.x;
            float ny2 = n.y * n.y;
            float sin2Sq = clamp(4.0 * nx2 * ny2, 0.0, 1.0);
            float cornerFactor = cornerMask * sin2Sq * (1.6 - 0.6 * sin2Sq);

            // Laser-crisp outer crystal lip + tight optical bevel, gently enriched at curved corners without thickening.
            float lipDecay = max(hairlinePx * mix(0.70, 0.84, cornerFactor), 0.60);
            float lip = exp(-distIn / lipDecay);
            float crispBevel = safePow(1.0 - smoothstep(0.0, bevelPx, distIn), mix(3.15, 2.55, cornerFactor));

            float rad = max(uFlags2.y, 64.0);
            float2 refCenter = float2(halfSize.x, fragCoord.y);

            half4 acc = accumOrbLight(fragCoord, refCenter, n, rad, uOrb0, half3(uOrbC0))
                      + accumOrbLight(fragCoord, refCenter, n, rad, uOrb1, half3(uOrbC1))
                      + accumOrbLight(fragCoord, refCenter, n, rad, uOrb2, half3(uOrbC2))
                      + accumOrbLight(fragCoord, refCenter, n, rad, uOrb3, half3(uOrbC3))
                      + accumOrbLight(fragCoord, refCenter, n, rad, uOrb4, half3(uOrbC4));

            float orbEnergy = clamp(acc.w * 1.95, 0.0, 3.6);
            if (orbEnergy <= 1e-4) return half4(0.0);

            float3 avgOrb = (acc.w > 1e-4) ? clamp(acc.rgb / max(acc.w, 1e-4), 0.0, 1.0) : float3(1.0);
            float3 lipColor = mix(float3(1.0), avgOrb, 0.24);

            float lipGain = mix(0.90, 1.24, cornerFactor) * orbEnergy;
            float bevelGain = mix(0.36, 0.52, cornerFactor) * orbEnergy;
            float lipPart = lip * lipGain;
            float bevelPart = crispBevel * bevelGain;
            float rawRim = (lipPart + bevelPart) * rimScale;
            // Soft highlight roll-off prevents hard clamping plateaus and keeps transitions silky smooth.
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

        // Static fallback only when no BackgroundEngine orb source is available.
        float glossCurve = 1.0 - smoothstep(0.0, 0.22, yNorm);
        float topGloss = topOpen * (glossCurve * glossCurve) * 0.042 * rimScale;
        if (distIn > bevelPx) {
            if (topGloss <= 1e-4) return half4(0.0);
            return half4(half3(1.0) * half(topGloss), half(topGloss));
        }
        float lip = exp(-distIn / max(hairlinePx * 0.65, 0.55));
        float crispBevel = safePow(1.0 - smoothstep(0.0, bevelPx, distIn), 3.6);
        float smoothCorner = clamp(2.0 * abs(n.x * n.y), 0.0, 1.0);
        float cornerLipBoost = mix(0.86, 1.20, smoothCorner);
        float sideBias = clamp(dot(n, lightDir), 0.0, 1.0);
        float backBias = clamp(-dot(n, lightDir), 0.0, 1.0);
        float backGlint = safePow(backBias, 2.2);
        float facing = mix(0.14, 1.0, 0.30 * safePow(sideBias, 1.5) + 0.70 * safePow(sideBias, 2.8));
        float rimAlpha = (lip * (0.50 * facing + 0.22 * backGlint) * cornerLipBoost
                        + crispBevel * (0.15 * facing + 0.065 * backGlint)) * rimScale;
        float outAlpha = clamp(rimAlpha + topGloss, 0.0, 1.0);
        if (outAlpha <= 1e-4) return half4(0.0);
        float3 prismWhite = mix(float3(0.92, 0.97, 1.0), float3(1.0), clamp(facing * 1.4, 0.0, 1.0));
        float3 outRgb = mix(float3(1.0), prismWhite, clamp(rimAlpha / max(outAlpha, 1e-4), 0.0, 1.0));
        return half4(half3(outRgb) * half(outAlpha), half(outAlpha));
    }

    float specAlign = safePow(clamp(abs(dot(n, lightDir)), 0.0, 1.0), 2.2);
    float edgeStroke = 1.0 - smoothstep(0.0, hairlinePx * 1.25, distIn);
    float fresnelBand = safePow(1.0 - smoothstep(0.0, bevelPx, distIn), 2.3);
    float crease = (1.0 - smoothstep(hairlinePx * 1.5, hairlinePx * 4.2, distIn)) *
                   smoothstep(0.0, hairlinePx * 1.2, distIn);

    float rimScaleStd = (isNested > 0.5) ? 0.72 : 1.0;
    float whiteAlpha = (edgeStroke * (0.28 + 0.52 * specAlign) + fresnelBand * (0.10 + 0.22 * specAlign)) * rimScaleStd;
    float topSheen = topOpen * (1.0 - smoothstep(0.0, 0.26, yNorm)) * 0.05 * rimScaleStd;

    float shadowAlpha = crease * 0.14 * rimScaleStd;
    float lightAlpha = clamp(whiteAlpha + topSheen, 0.0, 1.0);
    float outAlpha = clamp(max(lightAlpha, shadowAlpha), 0.0, 1.0);
    if (outAlpha <= 1e-4) return half4(0.0);

    half3 litColor = mix(half3(0.0), half3(1.0), half(clamp(lightAlpha / max(outAlpha, 1e-4), 0.0, 1.0)));
    return half4(litColor * half(outAlpha), half(outAlpha));
}
"""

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

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object TransparentGlassCapShader {
    private val shader: RuntimeShader? by lazy {
        (TransparentGlassCapability.sharedShaderInstance as? RuntimeShader)
            ?: runCatching { RuntimeShader(TRANSPARENT_GLASS_CAP_AGSL) }.getOrNull()
                ?.also { TransparentGlassCapability.sharedShaderInstance = it }
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ORB_POS_UNIFORMS = arrayOf("uOrb0", "uOrb1", "uOrb2", "uOrb3", "uOrb4")
    private val ORB_COL_UNIFORMS = arrayOf("uOrbC0", "uOrbC1", "uOrbC2", "uOrbC3", "uOrbC4")

    private var lastOrbColorsRgb: FloatArray? = null
    private var hadFallbackColors = false

    val isAvailable: Boolean
        get() = shader != null

    fun draw(
        drawScope: DrawScope,
        radii: GlassCornerRadii,
        sliceMask: SliceMaskFlags,
        tiltX: Float,
        tiltY: Float,
        nested: Boolean,
        isDark: Boolean,
        borderless: Boolean = false,
        orbReactive: Boolean = false,
        engine: BackgroundEngine? = null,
        orbColorsRgb: FloatArray? = null,
        cardOriginX: Float = 0f,
        cardOriginY: Float = 0f
    ) {
        val activeShader = shader ?: return
        val w = drawScope.size.width
        val h = drawScope.size.height
        if (w <= 0f || h <= 0f) return

        val bevelPx = with(drawScope) { (if (borderless) 5.5.dp else 18.dp).toPx() }.coerceAtMost(min(w, h) * 0.45f)
        val hairlinePx = with(drawScope) { (if (borderless) 1.05.dp else 1.25.dp).toPx() }
        val useOrbs = borderless && orbReactive && engine != null && engine.screenWidth > 0f &&
            orbColorsRgb != null && orbColorsRgb.size >= 15

        activeShader.setFloatUniform("uSize", w, h)
        activeShader.setFloatUniform("uRadii", radii.topLeft, radii.topRight, radii.bottomRight, radii.bottomLeft)
        activeShader.setFloatUniform("uSliceMask", sliceMask.maskTop, sliceMask.maskBottom)
        activeShader.setFloatUniform("uTilt", tiltX, tiltY)
        activeShader.setFloatUniform("uFlags", if (isDark) 1f else 0f, bevelPx, hairlinePx, if (nested) 1f else 0f)
        activeShader.setFloatUniform(
            "uFlags2",
            if (borderless) 1f else 0f,
            if (useOrbs) engine!!.orbRadiusPx else 400f,
            if (useOrbs) 1f else 0f,
            0f
        )

        if (useOrbs) {
            val eng = engine!!
            val xy = eng.orbCentersXY
            val ws = eng.orbWeights
            val rgb = orbColorsRgb!!
            val colorsDirty = lastOrbColorsRgb !== rgb || hadFallbackColors
            if (colorsDirty) {
                lastOrbColorsRgb = rgb
                hadFallbackColors = false
            }
            for (idx in 0 until 5) {
                val lx = xy[idx * 2] - cardOriginX
                val ly = xy[idx * 2 + 1] - cardOriginY
                activeShader.setFloatUniform(ORB_POS_UNIFORMS[idx], lx, ly, ws[idx], 0f)
                if (colorsDirty) {
                    val cBase = idx * 3
                    activeShader.setFloatUniform(ORB_COL_UNIFORMS[idx], rgb[cBase], rgb[cBase + 1], rgb[cBase + 2])
                }
            }
        } else {
            val resetFallback = !hadFallbackColors
            if (resetFallback) hadFallbackColors = true
            for (idx in 0 until 5) {
                activeShader.setFloatUniform(ORB_POS_UNIFORMS[idx], 0f, 0f, 0f, 0f)
                if (resetFallback) {
                    activeShader.setFloatUniform(ORB_COL_UNIFORMS[idx], 1f, 1f, 1f)
                }
            }
        }

        paint.shader = activeShader
        val nativeCanvas = drawScope.drawContext.canvas.nativeCanvas
        if (borderless && useOrbs) {
            // Borderless orb-reactive shader outputs transparent 0.0 everywhere with distIn > bevelPx;
            // clipping out the guaranteed interior skips 50-85% of fragment shader work per card.
            val maxR = maxOf(radii.topLeft, radii.topRight, radii.bottomRight, radii.bottomLeft)
            val safeInset = 0.295f * maxR + bevelPx + 2f
            if (w > safeInset * 2f + 4f && h > safeInset * 2f + 4f) {
                nativeCanvas.save()
                nativeCanvas.clipOutRect(safeInset, safeInset, w - safeInset, h - safeInset)
                nativeCanvas.drawRect(0f, 0f, w, h, paint)
                nativeCanvas.restore()
                return
            }
        }
        nativeCanvas.drawRect(0f, 0f, w, h, paint)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object TransparentGlassApi33 {
    fun probeAndCacheShader(): Boolean = try {
        val cap = (TransparentGlassCapability.sharedShaderInstance as? RuntimeShader)
            ?: RuntimeShader(TRANSPARENT_GLASS_CAP_AGSL).also {
                TransparentGlassCapability.sharedShaderInstance = it
            }
        cap.hashCode() != 0
    } catch (_: Throwable) {
        false
    }
}
