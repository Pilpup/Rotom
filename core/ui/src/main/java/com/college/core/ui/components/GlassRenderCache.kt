// Glass Cache
package com.college.core.ui.components

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.college.core.model.DefaultProfilePalette
import com.college.core.model.ProfilePalette
import com.college.core.ui.theme.AppColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val ROOT_BLOB_PIXELS = 128
private const val NOISE_PIXELS = 128
private const val GRADIENT_WIDTH = 16
private const val SCRIM_PIXELS = 256
private const val MAX_PALETTE_CACHE_ENTRIES = 2

// Color Parse
internal fun paletteColor(value: String?): Color? = try {
    if (value.isNullOrBlank()) null else Color(android.graphics.Color.parseColor(value))
} catch (_: Exception) {
    null
}

// Channel Mix — uses sRGB instead of Oklab lerp to avoid negative-channel throws near zero alpha
internal fun mixArgb(from: Int, to: Int, fraction: Float): Int {
    val t = fraction.coerceIn(0f, 1f)
    fun channel(a: Int, b: Int): Int =
        (a + (b - a) * t).roundToInt().coerceIn(0, 255)
    return android.graphics.Color.argb(
        channel(android.graphics.Color.alpha(from), android.graphics.Color.alpha(to)),
        channel(android.graphics.Color.red(from), android.graphics.Color.red(to)),
        channel(android.graphics.Color.green(from), android.graphics.Color.green(to)),
        channel(android.graphics.Color.blue(from), android.graphics.Color.blue(to))
    )
}

// Hex Parse
internal fun parseHex(value: String?, fallback: Color): Color = try {
    if (value.isNullOrBlank()) fallback else Color(android.graphics.Color.parseColor(value))
} catch (_: Exception) {
    fallback
}

// Glow Boost — saturates muted extracted palettes so mesh orbs glow clearly
private fun vivid(color: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color.toArgb(), hsv)
    hsv[1] = (hsv[1] * 1.45f).coerceAtMost(1f)
    hsv[2] = max(0.55f, (hsv[2] * 1.30f).coerceAtMost(1f))
    return Color(android.graphics.Color.HSVToColor(hsv))
}

// Triangular Dither — breaks up 8-bit gradient banding
private fun triDither(x: Int, y: Int): Float {
    var h1 = (x * 374761393) xor (y * 668265263)
    h1 = (h1 xor (h1 ushr 13)) * 1274126177
    val n1 = ((h1 xor (h1 ushr 16)) and 0xFFFF) / 65535f

    var h2 = ((x + 31) * 374761393) xor ((y + 17) * 668265263)
    h2 = (h2 xor (h2 ushr 13)) * 1274126177
    val n2 = ((h2 xor (h2 ushr 16)) and 0xFFFF) / 65535f
    return (n1 - n2) * 0.5f
}

// Gaussian Blob
private fun buildGaussianBlob(
    color: Color,
    sizePx: Int,
    falloff: Float,
    peakAlpha: Float
): ImageBitmap {
    val pixels = IntArray(sizePx * sizePx)
    val argb = color.toArgb()
    val rCol = android.graphics.Color.red(argb)
    val gCol = android.graphics.Color.green(argb)
    val bCol = android.graphics.Color.blue(argb)
    val half = (sizePx - 1) * 0.5f
    val invHalf = if (half > 0f) 1f / half else 1f

    for (y in 0 until sizePx) {
        val dy = (y - half) * invHalf
        val rowOffset = y * sizePx
        for (x in 0 until sizePx) {
            val dx = (x - half) * invHalf
            val r2 = dx * dx + dy * dy
            if (r2 >= 1f) continue

            val dist = sqrt(r2)
            // Edge Taper — smooths outer rim to zero to prevent cutoff rings
            val edgeT = ((dist - 0.55f) / 0.45f).coerceIn(0f, 1f)
            val edgeMask = 1f - edgeT * edgeT * (3f - 2f * edgeT)
            val gaussian = exp(-falloff * r2) * edgeMask
            val aFloat = (peakAlpha * gaussian * 255f + triDither(x, y) * 1.4f).coerceIn(0f, 255f)
            val alpha = aFloat.roundToInt()
            if (alpha > 0) {
                pixels[rowOffset + x] = (alpha shl 24) or (rCol shl 16) or (gCol shl 8) or bCol
            }
        }
    }
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    return bitmap.asImageBitmap()
}

// Float Mix
private fun floatChannelMix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

// Gradient Base
private fun buildGradientBase(palette: List<Color>, background: Color): ImageBitmap {
    val width = GRADIENT_WIDTH
    val height = SCRIM_PIXELS
    val pixels = IntArray(width * height)
    val bg = background.toArgb()
    val top = mixArgb(bg, palette[0].toArgb(), 0.17f)
    val middle = mixArgb(bg, palette[2].toArgb(), 0.12f)
    val bottom = mixArgb(bg, palette[1].toArgb(), 0.15f)

    fun ch(c: Int): FloatArray = floatArrayOf(
        android.graphics.Color.alpha(c).toFloat(),
        android.graphics.Color.red(c).toFloat(),
        android.graphics.Color.green(c).toFloat(),
        android.graphics.Color.blue(c).toFloat()
    )
    val cTop = ch(top)
    val cMid = ch(middle)
    val cBot = ch(bottom)

    for (y in 0 until height) {
        val t = y / (height - 1).toFloat()
        val (from, to, localT) = if (t < 0.5f) Triple(cTop, cMid, t * 2f) else Triple(cMid, cBot, (t - 0.5f) * 2f)
        val aBase = floatChannelMix(from[0], to[0], localT)
        val rBase = floatChannelMix(from[1], to[1], localT)
        val gBase = floatChannelMix(from[2], to[2], localT)
        val bBase = floatChannelMix(from[3], to[3], localT)
        val row = y * width
        for (x in 0 until width) {
            val d = triDither(x, y) * 1.4f
            val a = (aBase).roundToInt().coerceIn(0, 255)
            val r = (rBase + d).roundToInt().coerceIn(0, 255)
            val g = (gBase + d).roundToInt().coerceIn(0, 255)
            val b = (bBase + d).roundToInt().coerceIn(0, 255)
            pixels[row + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    return bitmap.asImageBitmap()
}

// Scrim Bitmap
private fun buildScrim(background: Color): ImageBitmap {
    val width = GRADIENT_WIDTH
    val height = SCRIM_PIXELS
    val pixels = IntArray(width * height)
    val bgArgb = background.toArgb()
    val rCol = android.graphics.Color.red(bgArgb)
    val gCol = android.graphics.Color.green(bgArgb)
    val bCol = android.graphics.Color.blue(bgArgb)

    for (y in 0 until height) {
        val t = y / (height - 1).toFloat()
        val alphaFloat = if (t < 0.35f) {
            floatChannelMix(0.88f, 0f, t / 0.35f)
        } else {
            floatChannelMix(0f, 0.72f, (t - 0.35f) / 0.65f)
        }
        val aBase = alphaFloat * 255f
        val row = y * width
        for (x in 0 until width) {
            val a = (aBase + triDither(x, y) * 1.4f).roundToInt().coerceIn(0, 255)
            pixels[row + x] = (a shl 24) or (rCol shl 16) or (gCol shl 8) or bCol
        }
    }
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    return bitmap.asImageBitmap()
}

// Grain Bitmap
private fun buildGrain(maxAlphaByte: Int, seed: Int): ImageBitmap {
    val pixels = IntArray(NOISE_PIXELS * NOISE_PIXELS)
    val random = Random(seed)
    for (i in pixels.indices) {
        val value = random.nextInt(256)
        val alpha = random.nextInt(maxAlphaByte)
        pixels[i] = (alpha shl 24) or (value shl 16) or (value shl 8) or value
    }
    val bitmap = Bitmap.createBitmap(NOISE_PIXELS, NOISE_PIXELS, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, NOISE_PIXELS, 0, 0, NOISE_PIXELS, NOISE_PIXELS)
    return bitmap.asImageBitmap()
}

// Static Assets — retained for process lifetime so ShaderBrushes never reference evicted bitmaps
internal object GlassStaticAssets {
    val bgNoiseBrush: ShaderBrush by lazy {
        ShaderBrush(ImageShader(buildGrain(20, 1337), TileMode.Repeated, TileMode.Repeated))
    }

    val pressSpotDark: Brush by lazy { buildUnitSpotBrush(isDark = true) }
    val pressSpotLight: Brush by lazy { buildUnitSpotBrush(isDark = false) }

    private fun buildUnitSpotBrush(isDark: Boolean): Brush = Brush.radialGradient(
        0.00f to Color.White.copy(alpha = if (isDark) 0.11f else 0.18f),
        0.45f to Color.White.copy(alpha = if (isDark) 0.04f else 0.07f),
        1.00f to Color.Transparent,
        center = Offset.Zero,
        radius = 1f
    )
}

// Cache Key
internal data class MeshCacheKey(
    val primary: String?,
    val secondary: String?,
    val tertiary: String?,
    val backgroundArgb: Int,
    val surfaceArgb: Int,
    val includeCpuMeshes: Boolean
)

// Palette Assets
internal class PaletteMeshAssets(
    val nodeColors: List<Color>,
    val orbColorsRgb: FloatArray,
    val scrimRgb: FloatArray,
    val bgRgb: FloatArray,
    val scrimColor: Color,
    val rootBlobs: List<ImageBitmap>?,
    val rootBase: ImageBitmap?,
    val scrim: ImageBitmap?,
    val dividerColor: Color,
    val accentColor: Color
)

// RGB Writer
private fun Color.writeRgbTo(out: FloatArray, offset: Int) {
    val argb = this.toArgb()
    out[offset] = android.graphics.Color.red(argb) / 255f
    out[offset + 1] = android.graphics.Color.green(argb) / 255f
    out[offset + 2] = android.graphics.Color.blue(argb) / 255f
}

// Render Cache — caps active palette bundles at 2 to prevent bitmap churn and memory growth
internal object GlassRenderCache {
    private val cache = object : LinkedHashMap<MeshCacheKey, PaletteMeshAssets>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MeshCacheKey, PaletteMeshAssets>?): Boolean {
            return size > MAX_PALETTE_CACHE_ENTRIES
        }
    }

    private fun makeKey(
        palette: ProfilePalette?,
        colors: AppColors,
        includeCpuMeshes: Boolean
    ): MeshCacheKey {
        val activePalette = palette ?: DefaultProfilePalette
        return MeshCacheKey(
            primary = activePalette.primary,
            secondary = activePalette.secondary,
            tertiary = activePalette.tertiary,
            backgroundArgb = colors.background.toArgb(),
            surfaceArgb = colors.surface.toArgb(),
            includeCpuMeshes = includeCpuMeshes
        )
    }

    @Synchronized
    fun getCachedOnly(
        palette: ProfilePalette?,
        colors: AppColors,
        includeCpuMeshes: Boolean = false
    ): PaletteMeshAssets? = cache[makeKey(palette, colors, includeCpuMeshes)]

    fun getOrBuild(
        palette: ProfilePalette?,
        colors: AppColors,
        includeCpuMeshes: Boolean = false
    ): PaletteMeshAssets {
        val activePalette = palette ?: DefaultProfilePalette
        val key = makeKey(activePalette, colors, includeCpuMeshes)
        synchronized(this) {
            cache[key]?.let { return it }
            if (!includeCpuMeshes) {
                // Reuse Entry — avoids rebuilding palette assets when CPU meshes are already cached
                cache[key.copy(includeCpuMeshes = true)]?.let { return it }
            }
        }

        val first = vivid(parseHex(activePalette.primary, colors.primaryPurple))
        val second = vivid(parseHex(activePalette.secondary, colors.accentOrange))
        val third = vivid(parseHex(activePalette.tertiary, colors.infoBlue))
        val nodeColors = listOf(
            first,
            second,
            third,
            Color(mixArgb(first.toArgb(), second.toArgb(), 0.5f)),
            Color(mixArgb(second.toArgb(), third.toArgb(), 0.5f))
        )

        val scrimBase = Color(
            mixArgb(
                colors.background.toArgb(),
                nodeColors[1].toArgb(),
                0.10f
            )
        )
        val rawPrimary = paletteColor(activePalette.primary)
        val dividerColor = rawPrimary ?: colors.surfaceBorder
        val accentColor = if (rawPrimary != null) {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(rawPrimary.toArgb(), hsv)
            hsv[1] = (hsv[1] * 1.25f).coerceAtMost(1f)
            hsv[2] = maxOf(0.70f, hsv[2])
            Color(android.graphics.Color.HSVToColor(hsv))
        } else {
            colors.primaryPurple
        }

        val orbColorsRgb = FloatArray(15)
        for (idx in 0 until 5) {
            nodeColors[idx % nodeColors.size].writeRgbTo(orbColorsRgb, idx * 3)
        }
        val scrimRgb = FloatArray(3).also { scrimBase.writeRgbTo(it, 0) }
        val bgRgb = FloatArray(3).also { colors.background.writeRgbTo(it, 0) }

        val built = PaletteMeshAssets(
            nodeColors = nodeColors,
            orbColorsRgb = orbColorsRgb,
            scrimRgb = scrimRgb,
            bgRgb = bgRgb,
            scrimColor = scrimBase,
            rootBlobs = if (includeCpuMeshes) {
                nodeColors.map { buildGaussianBlob(it, ROOT_BLOB_PIXELS, falloff = 3.0f, peakAlpha = 0.92f) }
            } else null,
            rootBase = if (includeCpuMeshes) buildGradientBase(nodeColors, colors.background) else null,
            scrim = if (includeCpuMeshes) buildScrim(scrimBase) else null,
            dividerColor = dividerColor,
            accentColor = accentColor
        )
        synchronized(this) {
            cache[key] = built
        }
        return built
    }

    @Synchronized
    fun clear() {
        cache.clear()
    }
}

// Cache Reset
fun clearGlassCache() {
    GlassRenderCache.clear()
}

// Asset Warmup — preloads grain texture and shader probes off the hot first-frame path
fun warmUpGlassAssets() {
    GlassStaticAssets.bgNoiseBrush
    LiquidMeshCapability.isSupported
    TransparentGlassCapability.isSupported
}

// CPU Mesh
internal fun DrawScope.drawMeshLayer(
    base: ImageBitmap,
    blobs: List<ImageBitmap>,
    baseAlpha: Float,
    blobBaseAlpha: Float,
    nodeBlend: BlendMode,
    flow: Float,
    sway: Float,
    breath: Float,
    gx: Float,
    gy: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    offsetX: Float,
    offsetY: Float,
    nodeScale: Float = 0.672f
) {
    val w = size.width
    val h = size.height
    drawImage(
        image = base,
        dstOffset = IntOffset.Zero,
        dstSize = IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
        alpha = baseAlpha,
        filterQuality = FilterQuality.Low
    )

    val vw = if (viewportWidth > 0f) viewportWidth else w
    val vh = if (viewportHeight > 0f) viewportHeight else h
    val span = max(vw, vh)
    val ts = 2f * PI.toFloat() * sway
    val tb = 2f * PI.toFloat() * breath
    val px = -gy
    val py = gx
    val breathing = 1f + 0.18f * sin(tb)

    for (index in blobs.indices) {
        val raw = flow + index / blobs.size.toFloat()
        val progress = raw - floor(raw)
        val travel = (progress * 2.2f - 1.1f) * span
        val sideways = 0.10f * span * sin(ts + index * 1.7f)
        val cx = vw * 0.5f + gx * travel + px * sideways
        val cy = vh * 0.5f + gy * travel + py * sideways

        val stretchX = 1f + 0.14f * sin(ts * 0.61f + index)
        val stretchY = 1f + 0.12f * cos(ts * 0.73f + index)
        val nodeW = span * nodeScale * breathing * stretchX
        val nodeH = span * nodeScale * breathing * stretchY
        drawImage(
            image = blobs[index],
            dstOffset = IntOffset(
                (cx - nodeW / 2f - offsetX).toInt(),
                (cy - nodeH / 2f - offsetY).toInt()
            ),
            dstSize = IntSize(nodeW.toInt().coerceAtLeast(1), nodeH.toInt().coerceAtLeast(1)),
            alpha = (blobBaseAlpha * (0.80f + 0.20f * sin(ts + tb + index))).coerceIn(0f, 1f),
            blendMode = nodeBlend,
            filterQuality = FilterQuality.Low
        )
    }
}
