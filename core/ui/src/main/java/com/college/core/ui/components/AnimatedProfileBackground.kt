package com.college.core.ui.components

import android.content.Context
import android.graphics.Paint as AndroidPaint
import android.graphics.RuntimeShader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Surface
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import com.college.core.model.ProfilePalette
import com.college.core.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Faithful continuous floating-point implementation of the drifting 5-blob mesh + scrim.
// Per-frame blob geometry (center, invHalfExt, alpha) is precomputed on CPU once per frame
// so the GPU fragment shader evaluates zero trig/sqrt/division per pixel.
private const val LIQUID_MESH_AGSL = """
uniform float2 uSize;
uniform float4 uBgColor;
uniform float4 uScrimColor;
uniform float4 uC0;
uniform float4 uC1;
uniform float4 uC2;
uniform float4 uC3;
uniform float4 uC4;
uniform float4 uB0; // xy: center, zw: invHalfExt
uniform float4 uB1;
uniform float4 uB2;
uniform float4 uB3;
uniform float4 uB4;
uniform float4 uBAlpha03;
uniform float uBAlpha4;

float hash12(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

half3 blendBlob(
    half3 col,
    float2 fragCoord,
    float4 blobGeom,
    float alphaMul,
    half3 blobColor
) {
    float2 d = (fragCoord - blobGeom.xy) * blobGeom.zw;
    float r2 = dot(d, d);
    if (r2 >= 1.0) return col;

    // r2 in [0.3025..1.0] matches smoothstep(0.55, 1.0, sqrt(r2)) without per-pixel sqrt.
    half edgeMask = half(1.0 - smoothstep(0.3025, 1.0, r2));
    half shape = half(0.92 * exp(-3.0 * r2)) * edgeMask;
    half3 srcPremul = blobColor * (half(alphaMul) * shape);
    return srcPremul + col * (half3(1.0) - srcPremul);
}

half4 main(float2 fragCoord) {
    float2 res = max(uSize, float2(1.0, 1.0));
    float vGrad = clamp(fragCoord.y / res.y, 0.0, 1.0);

    half3 bg = half3(uBgColor.rgb);
    half3 baseTop = mix(bg, half3(uC0.rgb), half(0.17));
    half3 baseMid = mix(bg, half3(uC2.rgb), half(0.12));
    half3 baseBot = mix(bg, half3(uC1.rgb), half(0.15));
    half3 col = (vGrad < 0.5)
        ? mix(baseTop, baseMid, half(vGrad * 2.0))
        : mix(baseMid, baseBot, half((vGrad - 0.5) * 2.0));

    col = blendBlob(col, fragCoord, uB0, uBAlpha03.x, half3(uC0.rgb));
    col = blendBlob(col, fragCoord, uB1, uBAlpha03.y, half3(uC1.rgb));
    col = blendBlob(col, fragCoord, uB2, uBAlpha03.z, half3(uC2.rgb));
    col = blendBlob(col, fragCoord, uB3, uBAlpha03.w, half3(uC3.rgb));
    col = blendBlob(col, fragCoord, uB4, uBAlpha4, half3(uC4.rgb));

    half scrimAlpha = (vGrad < 0.35)
        ? half(mix(0.88, 0.0, vGrad / 0.35))
        : half(mix(0.0, 0.72, (vGrad - 0.35) / 0.65));
    col = mix(col, half3(uScrimColor.rgb), scrimAlpha);

    // Continuous GPU triangular dithering (+/- 1.2 LSB) prevents 8-bit OLED radial banding
    float dither = (hash12(fragCoord) - hash12(fragCoord + float2(17.3, 41.7))) * (1.2 / 255.0);
    return half4(clamp(col + half3(half(dither)), half3(0.0), half3(1.0)), 1.0);
}
"""

internal object LiquidMeshCapability {
    @Volatile
    private var supported: Boolean? = null

    @Volatile
    internal var sharedShaderInstance: Any? = null

    val isSupported: Boolean
        get() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
            supported?.let { return it }
            return LiquidMeshApi33.probe().also { supported = it }
        }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object LiquidMeshApi33 {
    fun probe(): Boolean = try {
        val shader = (LiquidMeshCapability.sharedShaderInstance as? RuntimeShader)
            ?: RuntimeShader(LIQUID_MESH_AGSL).also {
                LiquidMeshCapability.sharedShaderInstance = it
            }
        shader.hashCode() != 0
    } catch (_: Throwable) {
        false
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LiquidMeshRenderer {
    private val shader: RuntimeShader? =
        (LiquidMeshCapability.sharedShaderInstance as? RuntimeShader)
            ?: runCatching { RuntimeShader(LIQUID_MESH_AGSL) }.getOrNull()
                ?.also { LiquidMeshCapability.sharedShaderInstance = it }
    private val shaderPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG)
    private var lastOrbColorsRgb: FloatArray? = null
    private val blobUniforms = arrayOf("uB0", "uB1", "uB2", "uB3", "uB4")

    val isAvailable: Boolean
        get() = shader != null

    fun draw(
        drawScope: DrawScope,
        bgRgb: FloatArray,
        scrimRgb: FloatArray,
        orbColorsRgb: FloatArray,
        flow: Float,
        sway: Float,
        breath: Float,
        gx: Float,
        gy: Float
    ) {
        val active = shader ?: return
        val w = drawScope.size.width
        val h = drawScope.size.height
        if (w <= 0f || h <= 0f || orbColorsRgb.size < 15) return

        active.setFloatUniform("uSize", w, h)
        if (lastOrbColorsRgb !== orbColorsRgb) {
            lastOrbColorsRgb = orbColorsRgb
            active.setFloatUniform("uBgColor", bgRgb[0], bgRgb[1], bgRgb[2], 1f)
            active.setFloatUniform("uScrimColor", scrimRgb[0], scrimRgb[1], scrimRgb[2], 1f)
            active.setFloatUniform("uC0", orbColorsRgb[0], orbColorsRgb[1], orbColorsRgb[2], 1f)
            active.setFloatUniform("uC1", orbColorsRgb[3], orbColorsRgb[4], orbColorsRgb[5], 1f)
            active.setFloatUniform("uC2", orbColorsRgb[6], orbColorsRgb[7], orbColorsRgb[8], 1f)
            active.setFloatUniform("uC3", orbColorsRgb[9], orbColorsRgb[10], orbColorsRgb[11], 1f)
            active.setFloatUniform("uC4", orbColorsRgb[12], orbColorsRgb[13], orbColorsRgb[14], 1f)
        }

        val span = maxOf(w, h)
        val ts = (2.0 * Math.PI * sway).toFloat()
        val tb = (2.0 * Math.PI * breath).toFloat()
        val breathing = 1f + 0.18f * sin(tb)
        val baseHalfExt = (0.5f * span * 0.672f * breathing).coerceAtLeast(1f)
        val perpX = -gy
        val perpY = gx
        var a0 = 0f; var a1 = 0f; var a2 = 0f; var a3 = 0f; var a4 = 0f

        for (idx in 0 until 5) {
            val raw = flow + idx * 0.2f
            val progress = raw - floor(raw)
            val travel = (progress * 2.2f - 1.1f) * span
            val sideways = 0.10f * span * sin(ts + idx * 1.7f)
            val cx = 0.5f * w + gx * travel + perpX * sideways
            val cy = 0.5f * h + gy * travel + perpY * sideways
            val stretchX = 1f + 0.14f * sin(ts * 0.61f + idx)
            val stretchY = 1f + 0.12f * cos(ts * 0.73f + idx)
            val invHx = 1f / (baseHalfExt * stretchX).coerceAtLeast(1f)
            val invHy = 1f / (baseHalfExt * stretchY).coerceAtLeast(1f)
            active.setFloatUniform(blobUniforms[idx], cx, cy, invHx, invHy)

            val alpha = (0.42f * (0.80f + 0.20f * sin(ts + tb + idx))).coerceIn(0f, 1f)
            when (idx) {
                0 -> a0 = alpha
                1 -> a1 = alpha
                2 -> a2 = alpha
                3 -> a3 = alpha
                else -> a4 = alpha
            }
        }
        active.setFloatUniform("uBAlpha03", a0, a1, a2, a3)
        active.setFloatUniform("uBAlpha4", a4)

        shaderPaint.shader = active
        drawScope.drawContext.canvas.nativeCanvas.drawRect(0f, 0f, w, h, shaderPaint)
    }
}

// Strong low-pass: ~3 s to settle. Slow enough that spinning the phone does
// not make the nodes juggle.
private const val TILT_SMOOTHING = 0.02f
private const val BG_FRAME_INTERVAL_MS = 30L // ~33 fps background mesh cadence

// Gravity direction in screen space, sampled at UI rate. TYPE_GRAVITY is a
// fused, already-filtered sensor when present; otherwise a cheap low-pass on
// the accelerometer. No gyroscope integration needed for a tilt direction.
private class TiltTracker(context: Context) {
    private val ctx = context.applicationContext
    private val manager = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val vector = FloatArray(3)
    private var ready = false
    private var registered = false
    private var cachedRotation: Int = Surface.ROTATION_0
    var onTilt: (Float, Float, Float) -> Unit = { _, _, _ -> }

    @Suppress("DEPRECATION")
    private fun refreshRotation() {
        cachedRotation = (ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
            ?.defaultDisplay?.rotation ?: Surface.ROTATION_0
    }

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            vector[0] = TILT_SMOOTHING * event.values[0] + (1f - TILT_SMOOTHING) * vector[0]
            vector[1] = TILT_SMOOTHING * event.values[1] + (1f - TILT_SMOOTHING) * vector[1]
            ready = true
            publish()
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun publish() {
        if (!ready) return
        val gx = vector[0]
        val gy = vector[1]
        val sx: Float
        val sy: Float
        when (cachedRotation) {
            Surface.ROTATION_90 -> { sx = gy; sy = gx }
            Surface.ROTATION_180 -> { sx = gx; sy = -gy }
            Surface.ROTATION_270 -> { sx = -gy; sy = -gx }
            else -> { sx = -gx; sy = gy }
        }
        val length = sqrt(sx * sx + sy * sy)
        if (length > 0.3f) {
            val strength = (length / 9.8f).coerceIn(0f, 1f)
            onTilt(sx / length, sy / length, strength)
        }
    }

    fun start() {
        if (registered) return
        refreshRotation()
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return
        registered = manager?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI) == true
    }

    fun stop() {
        if (!registered) return
        manager?.unregisterListener(listener)
        registered = false
    }
}

private class TiltState(
    var gx: Float = 0f,
    var gy: Float = 1f,
    var strength: Float = 0f
)

// Shared phase/tilt state. The root background drives it; glass islands read
// it inside their draw lambdas so they stay in sync without child animators.
class BackgroundEngine {
    var fall by mutableFloatStateOf(0.35f)
    var sway by mutableFloatStateOf(0.25f)
    var breath by mutableFloatStateOf(0.10f)
    var gx by mutableFloatStateOf(0f)
    var gy by mutableFloatStateOf(1f)
    // Accumulated progress: advances faster as the phone tilts more.
    var flow by mutableFloatStateOf(0.35f)
    var tiltStrength by mutableFloatStateOf(0f)
    // Root viewport size, shared so glass islands draw the same mesh at the
    // same global coordinates instead of inventing blobs local to the island.
    var screenWidth by mutableFloatStateOf(0f)
    var screenHeight by mutableFloatStateOf(0f)
    // ~10 Hz signal for idle backdrop-blur consumers so static pills do not invalidate at 33 Hz.
    var blurPulseTick by mutableIntStateOf(0)

    // Pre-allocated orb coordinates (x0,y0..x4,y4) & scrim-attenuated weights updated at 33fps.
    val orbCentersXY = FloatArray(10)
    val orbWeights = FloatArray(5) { 0.8f }
    var orbRadiusPx: Float = 400f
        private set

    fun updateOrbPositions() {
        val w = screenWidth
        val h = screenHeight
        if (w <= 0f || h <= 0f) return
        val span = maxOf(w, h)
        val ts = (2.0 * Math.PI * sway).toFloat()
        val tb = (2.0 * Math.PI * breath).toFloat()
        val dirX = gx
        val dirY = gy
        val perpX = -dirY
        val perpY = dirX
        val breathing = 1f + 0.18f * sin(tb)
        orbRadiusPx = 0.5f * span * 0.672f * breathing

        for (idx in 0 until 5) {
            val raw = flow + idx * 0.2f
            val progress = raw - floor(raw)
            val travelNorm = progress * 2.2f - 1.1f
            val travel = travelNorm * span
            val sideways = 0.10f * span * sin(ts + idx * 1.7f)
            val cx = 0.5f * w + dirX * travel + perpX * sideways
            val cy = 0.5f * h + dirY * travel + perpY * sideways
            orbCentersXY[idx * 2] = cx
            orbCentersXY[idx * 2 + 1] = cy

            // Smooth wrap-around envelope ensures orbs fade to 0 before wrapping +1.1 -> -1.1.
            val entryT = ((travelNorm + 1.1f) / 0.35f).coerceIn(0f, 1f)
            val exitT = ((1.1f - travelNorm) / 0.35f).coerceIn(0f, 1f)
            val wrapFade = (entryT * entryT * (3f - 2f * entryT)) * (exitT * exitT * (3f - 2f * exitT))

            val vGrad = (cy / h).coerceIn(0f, 1f)
            val scrimAlpha = if (vGrad < 0.35f) {
                0.88f * (1f - vGrad / 0.35f)
            } else {
                0.72f * ((vGrad - 0.35f) / 0.65f)
            }
            val pulse = 0.80f + 0.20f * sin(ts + tb + idx.toFloat())
            orbWeights[idx] = ((pulse * (1f - scrimAlpha * 0.58f)).coerceIn(0.32f, 1.0f)) * wrapFade
        }
    }
}

val LocalBackgroundEngine = staticCompositionLocalOf<BackgroundEngine?> { null }

// Liquid mesh background: lifecycle-gated ~33fps coroutine ticker updates BackgroundEngine
// directly so drawBehind repaints smoothly without recomposing the composable tree.
@Composable
fun AnimatedProfileBackground(
    palette: ProfilePalette?,
    modifier: Modifier = Modifier,
    engine: BackgroundEngine? = null,
    drive: Boolean = false,
    fill: Boolean = true
) {
    val colors = AppTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val usesGpuMesh = remember {
        LiquidMeshCapability.isSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    }
    val assets = remember(palette, colors) {
        GlassRenderCache.getOrBuild(palette, colors, includeCpuMeshes = false)
    }
    val cpuAssets by produceState<PaletteMeshAssets?>(
        initialValue = if (usesGpuMesh) {
            null
        } else {
            GlassRenderCache.getCachedOnly(palette, colors, includeCpuMeshes = true)
        },
        key1 = palette,
        key2 = colors,
        key3 = usesGpuMesh
    ) {
        if (!usesGpuMesh && value == null) {
            value = withContext(Dispatchers.Default) {
                GlassRenderCache.getOrBuild(palette, colors, includeCpuMeshes = true)
            }
        }
    }
    val noiseBrush = GlassStaticAssets.bgNoiseBrush
    val activeEngine = engine ?: remember { BackgroundEngine() }
    val shouldDrive = drive || engine == null
    val tiltState = remember { TiltState() }

    if (shouldDrive) {
        DisposableEffect(context, lifecycleOwner) {
            val tracker = TiltTracker(context)
            tracker.onTilt = { x, y, strength ->
                tiltState.gx = x
                tiltState.gy = y
                tiltState.strength = strength
            }
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> tracker.start()
                    Lifecycle.Event.ON_PAUSE -> tracker.stop()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                tracker.start()
            }
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                tracker.stop()
            }
        }
    }

    val reduceMotion = remember(context) {
        try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Exception) {
            false
        }
    }

    if (shouldDrive) {
        LaunchedEffect(activeEngine, lifecycleOwner, reduceMotion) {
            if (reduceMotion) {
                activeEngine.fall = 0.35f
                activeEngine.sway = 0.25f
                activeEngine.breath = 0.10f
                activeEngine.flow = 0.35f
                activeEngine.gx = 0f
                activeEngine.gy = 1f
                activeEngine.tiltStrength = 0f
                return@LaunchedEffect
            }

            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var lastMs = SystemClock.uptimeMillis()
                var elapsedMs = 0L
                var frameCount = 0
                while (isActive) {
                    val nowMs = SystemClock.uptimeMillis()
                    val dtMs = (nowMs - lastMs).coerceIn(0L, 100L)
                    lastMs = nowMs
                    elapsedMs += dtMs

                    val fallDelta = dtMs / 30_000f
                    activeEngine.fall = (activeEngine.fall + fallDelta) % 1f
                    // Half speed across tilted angles (1.50 vs 3.00 max) with a living 0-degree drift floor.
                    activeEngine.flow += fallDelta * (0.22f + 1.28f * tiltState.strength)

                    val sCycle = (elapsedMs % 66_000L) / 33_000f
                    activeEngine.sway = if (sCycle <= 1f) sCycle else 2f - sCycle

                    val bCycle = (elapsedMs % 62_000L) / 31_000f
                    activeEngine.breath = if (bCycle <= 1f) bCycle else 2f - bCycle

                    activeEngine.gx = tiltState.gx
                    activeEngine.gy = tiltState.gy
                    activeEngine.tiltStrength = tiltState.strength
                    activeEngine.updateOrbPositions()
                    frameCount++
                    if (frameCount >= 3) {
                        frameCount = 0
                        activeEngine.blurPulseTick += 1
                    }

                    delay(BG_FRAME_INTERVAL_MS)
                }
            }
        }
    }

    val blobBaseAlpha = 0.42f
    val nodeBlend = BlendMode.Screen

    val frostedCtrl = LocalFrostedBackdropController.current
    val view = LocalView.current
    val bgWinLoc = remember { IntArray(2) }
    val sizeRecorder = if (shouldDrive) {
        Modifier.onGloballyPositioned { coords ->
            if (frostedCtrl != null && frostedCtrl.isActive) {
                view.getLocationOnScreen(bgWinLoc)
                val pos = coords.positionInWindow()
                frostedCtrl.bgScreenX = bgWinLoc[0] + pos.x
                frostedCtrl.bgScreenY = bgWinLoc[1] + pos.y
            }
            val w = coords.size.width.toFloat()
            val h = coords.size.height.toFloat()
            var changed = false
            if (w != activeEngine.screenWidth) {
                activeEngine.screenWidth = w
                changed = true
            }
            if (h != activeEngine.screenHeight) {
                activeEngine.screenHeight = h
                changed = true
            }
            if (changed) activeEngine.updateOrbPositions()
        }
    } else Modifier

    val meshRenderer = remember(usesGpuMesh) {
        if (usesGpuMesh) {
            LiquidMeshRenderer().takeIf { it.isAvailable }
        } else {
            null
        }
    }

    Box(
        modifier = (if (fill) modifier.fillMaxSize() else modifier)
            .then(sizeRecorder)
            .drawBehind {
                val activeBgNode = if (shouldDrive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    frostedCtrl?.takeIf { it.isActive }?.bgNode
                } else {
                    null
                }
                val screenCanvas = drawContext.canvas.nativeCanvas
                val iw = size.width.roundToInt().coerceAtLeast(1)
                val ih = size.height.roundToInt().coerceAtLeast(1)
                val recordingNode = if (activeBgNode != null && screenCanvas.isHardwareAccelerated) {
                    activeBgNode.setPosition(0, 0, iw, ih)
                    activeBgNode
                } else {
                    null
                }
                val prevCanvas = drawContext.canvas
                if (recordingNode != null) {
                    val rec = recordingNode.beginRecording(iw, ih)
                    drawContext.canvas = androidx.compose.ui.graphics.Canvas(rec)
                }
                try {
                    if (usesGpuMesh && meshRenderer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        meshRenderer.draw(
                            drawScope = this,
                            bgRgb = assets.bgRgb,
                            scrimRgb = assets.scrimRgb,
                            orbColorsRgb = assets.orbColorsRgb,
                            flow = activeEngine.flow,
                            sway = activeEngine.sway,
                            breath = activeEngine.breath,
                            gx = activeEngine.gx,
                            gy = activeEngine.gy
                        )
                    } else {
                        val fallback = cpuAssets
                        val rootBase = fallback?.rootBase
                        val rootBlobs = fallback?.rootBlobs
                        val scrim = fallback?.scrim
                        if (rootBase != null && rootBlobs != null && scrim != null) {
                            drawMeshLayer(
                                base = rootBase,
                                blobs = rootBlobs,
                                baseAlpha = 1f,
                                blobBaseAlpha = blobBaseAlpha,
                                nodeBlend = nodeBlend,
                                flow = activeEngine.flow,
                                sway = activeEngine.sway,
                                breath = activeEngine.breath,
                                gx = activeEngine.gx,
                                gy = activeEngine.gy,
                                viewportWidth = size.width,
                                viewportHeight = size.height,
                                offsetX = 0f,
                                offsetY = 0f
                            )

                            drawImage(
                                image = scrim,
                                dstOffset = IntOffset.Zero,
                                dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
                                filterQuality = FilterQuality.Low
                            )
                        } else {
                            drawRect(color = colors.background)
                        }
                    }

                    drawRect(
                        brush = noiseBrush,
                        alpha = 0.42f
                    )
                } finally {
                    if (recordingNode != null) {
                        drawContext.canvas = prevCanvas
                        recordingNode.endRecording()
                    }
                }
                if (recordingNode != null) {
                    screenCanvas.drawRenderNode(recordingNode)
                }
            }
    )
}
