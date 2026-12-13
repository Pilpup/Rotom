package com.college.feature.attendance

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.annotation.RequiresApi
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.college.core.ui.components.CollapsingHeaderScaffold
import com.college.core.ui.components.GlassDivider
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.glassButtonTransition
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.components.rememberCollapsingHeaderState
import com.college.core.ui.components.verticalEdgeFade
import com.college.core.ui.theme.AppTheme
import com.college.feature.attendance.camera.PassiveFaceCaptureManager
import com.college.feature.attendance.game.ChimpEasterEggGame
import com.college.feature.attendance.game.ChimpGridGame
import com.college.feature.attendance.viewmodel.StudentPhase
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val GLASS_SHATTER_AGSL = """
uniform shader content;
uniform float2 uSize;
uniform float2 uImpact;
uniform float uProgress;

// Rotated orthonormal lattice basis (~29 deg) prevents horizontal/vertical grid cuts.
float2 rotToLattice(float2 p) {
    return float2(p.x * 0.8746 + p.y * 0.4848, -p.x * 0.4848 + p.y * 0.8746);
}

float2 rotFromLattice(float2 u) {
    return float2(u.x * 0.8746 - u.y * 0.4848, u.x * 0.4848 + u.y * 0.8746);
}

float2 hash22(float2 p) {
    float3 p3 = fract(float3(p.xyx) * float3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

float2 voronoiSite(int ix, int iy, float cellSize) {
    float2 cell = float2(float(ix), float(iy));
    float2 jitter = (hash22(cell + float2(13.7, 29.3)) - 0.5) * 0.86;
    return rotFromLattice((cell + 0.5 + jitter) * cellSize);
}

half4 main(float2 fragCoord) {
    float p = clamp(uProgress, 0.0, 1.0);
    if (p <= 0.001) {
        return content.eval(fragCoord);
    }

    float2 res = max(uSize, float2(1.0, 1.0));
    float cellSize = min(res.x, res.y) * 0.30;
    float maxRadiusSq = (cellSize * 0.88) * (cellSize * 0.88);

    // Snappy poppy glass shatter + fast 120fps gravity drop
    float crackFlash = exp(-pow((p - 0.04) * 28.0, 2.0));
    float flyRaw = clamp((p - 0.03) / 0.97, 0.0, 1.0);
    float popEase = 1.0 - pow(1.0 - flyRaw, 5.2);
    float spinEase = 1.0 - pow(1.0 - flyRaw, 2.2);
    float fade = clamp(1.0 - smoothstep(0.68, 1.0, p), 0.0, 1.0);

    // Center 3x3 Voronoi search around mean gravity drop for fast 120fps execution
    float fallCurve = flyRaw * flyRaw;
    float meanDrop = 2150.0 * fallCurve;
    float2 latCoord = rotToLattice(fragCoord - float2(0.0, meanDrop));
    int baseIx = int(floor(latCoord.x / cellSize));
    int baseIy = int(floor(latCoord.y / cellSize));

    half4 outCol = half4(0.0);
    float bestZ = -1.0;

    for (int cy = -1; cy <= 1; cy++) {
        for (int cx = -1; cx <= 1; cx++) {
            int sxIdx = baseIx + cx;
            int syIdx = baseIy + cy;
            float2 site = voronoiSite(sxIdx, syIdx, cellSize);
            float2 h = hash22(float2(float(sxIdx), float(syIdx)) + float2(7.1, 41.9));

            float2 fromImp = site - uImpact;
            float impDist = max(length(fromImp), 1.0);
            float2 dir = fromImp / impDist;

            // Strong radial pop on impact + fast accelerating downward fall
            float edgeSafeX = smoothstep(0.0, 110.0, min(site.x, res.x - site.x));
            float push = (48.0 + 110.0 * exp(-impDist / (cellSize * 1.9)) + 36.0 * h.x) * popEase;
            float shiftX = clamp((dir.x * push + (h.x - 0.5) * 28.0 * popEase) * (0.28 + 0.72 * edgeSafeX), -56.0, 56.0);
            float shiftY = dir.y * push * 0.75 + meanDrop + (h.y - 0.5) * 180.0 * fallCurve;
            float2 shift = float2(shiftX, shiftY);

            float angle = ((h.y - 0.5) * 1.45) * spinEase;
            float sc = (1.0 + 0.045 * crackFlash) - (0.14 + 0.12 * h.x) * popEase;

            float2 rel = (fragCoord - (site + shift)) / max(sc, 0.35);
            float cs = cos(-angle);
            float sn = sin(-angle);
            float2 q = site + float2(rel.x * cs - rel.y * sn, rel.x * sn + rel.y * cs);

            if (q.x < 0.0 || q.x >= res.x || q.y < 0.0 || q.y >= res.y) {
                continue;
            }

            float2 dSelfVec = q - site;
            float dSelfSq = dot(dSelfVec, dSelfVec);
            if (dSelfSq > maxRadiusSq) {
                continue;
            }
            bool owned = true;
            float edgeDist = 1e4;

            for (int ny = -1; ny <= 1; ny++) {
                for (int nx = -1; nx <= 1; nx++) {
                    if (nx == 0 && ny == 0) continue;
                    float2 nSite = voronoiSite(sxIdx + nx, syIdx + ny, cellSize);
                    float2 diff = nSite - site;
                    float distOtherSq = dot(q - nSite, q - nSite);
                    if (distOtherSq < dSelfSq) {
                        owned = false;
                        break;
                    }
                    float sep = max(length(diff), 1e-3);
                    float bisectorDist = dot(0.5 * (site + nSite) - q, diff / sep);
                    edgeDist = min(edgeDist, bisectorDist);
                }
                if (!owned) break;
            }

            if (owned && h.x > bestZ) {
                half4 sampleCol = content.eval(q);
                float baseA = float(sampleCol.a);
                if (baseA > 0.01) {
                    // Sharp luminous crystal bevel & specular sheen independent of dark glass interior alpha
                    float bevel = 1.0 - smoothstep(0.0, 2.8 * sc, edgeDist);
                    float innerFacet = 1.0 - smoothstep(2.8 * sc, 9.0 * sc, edgeDist);
                    float flash = crackFlash * (1.0 - smoothstep(0.0, 4.2, edgeDist));
                    float glossSweep = max(0.0, sin(angle * 6.0 + (q.x - q.y) * 0.009)) * popEase;

                    float specAlpha = (bevel * 0.72 + innerFacet * 0.14 + flash * 0.90 + glossSweep * 0.24) * smoothstep(0.01, 0.07, baseA);
                    float outAlpha = clamp(max(baseA, specAlpha * 0.92), 0.0, 1.0) * fade;
                    half3 outRgb = clamp(
                        sampleCol.rgb * half(fade) + half3(half(specAlpha * fade)),
                        half3(0.0),
                        half3(outAlpha)
                    );
                    outCol = half4(outRgb, half(outAlpha));
                    bestZ = h.x;
                }
            }
        }
    }

    return outCol;
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createShatterShader(): RuntimeShader? = runCatching {
    RuntimeShader(GLASS_SHATTER_AGSL)
}.getOrNull()

// Student attendance portal displaying instructions, probing, and completion
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudentSection(
    studentPhase: StudentPhase,
    detectedSessionId: String,
    sessionSalt: String = "",
    studentId: String = "",
    studentStatusMessage: String? = null,
    chimpStartDelayMs: Long = 0L,
    gameStartsAtMs: Long? = null,
    serverTimeOffsetMs: Long = 0L,
    onChimpScore: ((Int) -> Unit)? = null,
    onChimpChallengeActive: ((Boolean) -> Unit)? = null,
    earlyFaceVerified: Boolean = false,
    onEarlyFaceCaptured: (ByteArray) -> Unit,
    onFaceCaptured: (String, ByteArray?, String?) -> Unit = { _, _, _ -> },
    onStartScanning: () -> Unit,
    onStopScanning: () -> Unit,
    onNext: () -> Unit = {},
    onDone: () -> Unit = {},
) {
    // Passive face capture — headless front camera, sharpest frame
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val faceCaptureManager = remember { PassiveFaceCaptureManager(context, lifecycleOwner) }
    val gameScope = rememberCoroutineScope()
    var gameCaptureWindowStarted by remember { mutableStateOf(false) }
    var gameCaptureWindowEnded by remember { mutableStateOf(false) }
    var pendingCaptureEncode by remember { mutableStateOf<Deferred<PassiveFaceCaptureManager.FaceCapturePair?>?>(null) }

    fun startGameCameraIfActive() {
        val hasCamera = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCamera &&
            studentPhase == StudentPhase.PROBING_NEIGHBORS &&
            gameCaptureWindowStarted &&
            !gameCaptureWindowEnded
        ) {
            faceCaptureManager.startCapture(null)
        }
    }

    fun endGameCameraAndEncodeOnce() {
        if (gameCaptureWindowEnded) return
        gameCaptureWindowEnded = true
        if (earlyFaceVerified) {
            faceCaptureManager.stopCamera()
            pendingCaptureEncode = null
            return
        }
        val lockedCandidates = faceCaptureManager.stopCameraAndTakeCandidates()
        if (lockedCandidates.isNotEmpty()) {
            val job = gameScope.async(Dispatchers.Default) {
                faceCaptureManager.encodeCandidatesResult(lockedCandidates)
            }
            job.invokeOnCompletion {
                for (c in lockedCandidates) {
                    if (!c.bitmap.isRecycled) {
                        c.bitmap.recycle()
                    }
                }
            }
            pendingCaptureEncode = job
        }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms[Manifest.permission.CAMERA] == true) {
            startGameCameraIfActive()
        }
    }

    DisposableEffect(studentPhase) {
        if (studentPhase == StudentPhase.PROBING_NEIGHBORS) {
            gameCaptureWindowStarted = false
            gameCaptureWindowEnded = false
            pendingCaptureEncode = null
            val hasCamera = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasCamera) {
                permissionsLauncher.launch(arrayOf(Manifest.permission.CAMERA))
            }
        }
        onDispose {
            gameCaptureWindowStarted = false
            gameCaptureWindowEnded = true
            pendingCaptureEncode?.cancel()
            pendingCaptureEncode = null
            faceCaptureManager.release()
        }
    }

    val isScanning = studentPhase == StudentPhase.LISTENING_FOR_TEACHER ||
            studentPhase == StudentPhase.PROBING_NEIGHBORS

    val isVerified = studentPhase == StudentPhase.VERIFIED_PRESENT
    val isUnverified = studentPhase == StudentPhase.UNVERIFIED_FLAGGED
    val needsDoubleTapBack = studentPhase != StudentPhase.STANDBY && !isVerified && !isUnverified
    var lastGameScore by remember { mutableStateOf<Int?>(null) }

    // Rules glass-breaking easter egg: 20 silent vibrating presses trigger a two-beat Voronoi shatter.
    val view = LocalView.current
    var confirmBackPending by remember { mutableStateOf(false) }
    var shatterBoxSize by remember { mutableStateOf(Size.Zero) }
    var shatterBoxRootOrigin by remember { mutableStateOf(Offset.Zero) }
    var cardRootOrigin by remember { mutableStateOf(Offset.Zero) }
    var pressCount by remember { mutableIntStateOf(0) }
    var lastTapOffset by remember { mutableStateOf<Offset?>(null) }
    var isShattering by remember { mutableStateOf(false) }
    var easterEggActive by remember { mutableStateOf(false) }
    var easterEggBestScore by rememberSaveable { mutableIntStateOf(0) }
    val shatterProgress = remember { Animatable(0f) }
    val shatterShader = if (isShattering && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        remember { createShatterShader() }
    } else {
        null
    }

    LaunchedEffect(confirmBackPending, needsDoubleTapBack) {
        if (!needsDoubleTapBack) {
            confirmBackPending = false
        } else if (confirmBackPending) {
            delay(2000L)
            confirmBackPending = false
        }
    }

    LaunchedEffect(isVerified) {
        if (isVerified) {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    LaunchedEffect(studentPhase) {
        if (studentPhase == StudentPhase.STANDBY || studentPhase == StudentPhase.LISTENING_FOR_TEACHER) {
            lastGameScore = null
        }
        if (studentPhase != StudentPhase.STANDBY) {
            pressCount = 0
            lastTapOffset = null
            isShattering = false
            easterEggActive = false
        }
    }

    LaunchedEffect(pressCount, isShattering) {
        if (pressCount in 1 until RULES_GLASS_BREAK_TAPS && !isShattering) {
            delay(5000L)
            pressCount = 0
        }
    }

    LaunchedEffect(isShattering) {
        if (isShattering) {
            shatterProgress.snapTo(0f)
            shatterProgress.animateTo(
                1f,
                tween(durationMillis = 1375, easing = LinearEasing)
            )
            easterEggActive = true
            isShattering = false
            pressCount = 0
            lastTapOffset = null
        }
    }

    val handleStudentBack = {
        if (easterEggActive) {
            easterEggActive = false
        } else if (needsDoubleTapBack && !confirmBackPending) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            confirmBackPending = true
        } else {
            confirmBackPending = false
            onStopScanning()
            onDone()
        }
    }

    BackHandler(enabled = true) {
        handleStudentBack()
    }

    DisposableEffect(studentPhase) {
        if (studentPhase == StudentPhase.PROBING_NEIGHBORS) {
            onChimpChallengeActive?.invoke(true)
        }
        onDispose {
            if (studentPhase == StudentPhase.PROBING_NEIGHBORS) {
                onChimpChallengeActive?.invoke(false)
            }
        }
    }

    // Main screen container using CollapsingHeaderScaffold to match Rotom & feature alignment.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
    ) {
        val viewingAreaHeight = (maxHeight * 0.28f).coerceIn(180.dp, 250.dp)
        val headerState = rememberCollapsingHeaderState(
            expandedHeight = viewingAreaHeight,
            collapsedHeight = 56.dp
        )
        val isInGame = studentPhase == StudentPhase.PROBING_NEIGHBORS ||
            (easterEggActive && studentPhase == StudentPhase.STANDBY)
        LaunchedEffect(isInGame) {
            if (isInGame) {
                headerState.collapseIfExpanded()
            } else {
                headerState.resetExpanded()
            }
        }

        CollapsingHeaderScaffold(
            title = if (easterEggActive && studentPhase == StudentPhase.STANDBY) "Chimp Game" else "Attendance",
            state = headerState,
            onBack = handleStudentBack,
            collapsedHeight = 56.dp
        ) { headerSpacerHeight ->
            Column(modifier = Modifier.fillMaxSize()) {
                Spacer(modifier = Modifier.height(headerSpacerHeight))

        when {
            // Probing: chimp memory challenge, then capture face and advance
            studentPhase == StudentPhase.PROBING_NEIGHBORS -> {
                ChimpGridGame(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    seed = "$detectedSessionId:$sessionSalt:$studentId".hashCode(),
                    startDelayMs = chimpStartDelayMs,
                    gameStartsAtMs = gameStartsAtMs,
                    serverTimeOffsetMs = serverTimeOffsetMs,
                    onCaptureStart = {
                        gameCaptureWindowStarted = true
                        startGameCameraIfActive()
                    },
                    onCapturePaused = { paused ->
                        faceCaptureManager.setPaused(paused)
                    },
                    onRound3Timeout = {
                        val earlyCandidate = faceCaptureManager.takeSnapshotCandidateAndResetForEarlyUpload()
                        if (earlyCandidate != null) {
                            gameScope.launch(Dispatchers.Default) {
                                try {
                                    val encoded = faceCaptureManager.encodeCandidateResult(earlyCandidate)
                                    if (encoded != null) {
                                        withContext(Dispatchers.Main) {
                                            onEarlyFaceCaptured(encoded.bytes)
                                        }
                                    }
                                } catch (t: Throwable) {
                                    if (t is kotlinx.coroutines.CancellationException) throw t
                                    android.util.Log.w(
                                        "EarlyFaceTrace",
                                        "onRound3Timeout encode/dispatch error: ${t::class.java.simpleName}: ${t.message}",
                                        t
                                    )
                                }
                            }
                        }
                    },
                    onCaptureEnd = {
                        endGameCameraAndEncodeOnce()
                    },
                    onFinished = { score ->
                        lastGameScore = score
                        onChimpScore?.invoke(score)
                        endGameCameraAndEncodeOnce()
                        val encodeDeferred = pendingCaptureEncode
                        gameScope.launch {
                            val facePair = encodeDeferred?.await()
                            withContext(Dispatchers.Main) {
                                // Drop challenge active guard AFTER camera capture + encode complete
                                onChimpChallengeActive?.invoke(false)
                                if (facePair != null) {
                                    onFaceCaptured(facePair.primary.base64, facePair.primary.bytes, facePair.backup?.base64)
                                }
                                onNext()
                            }
                        }
                    }
                )
            }

            // Waiting for teacher confirmation / final states
            studentPhase == StudentPhase.DISCOVERY_COMPLETE ||
                studentPhase == StudentPhase.WAITING_FOR_AUDIT ||
                isVerified ||
                isUnverified -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (lastGameScore != null) {
                            Text(
                                text = "Score ${lastGameScore}",
                                fontSize = 36.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = AppTheme.colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        if (isVerified) {
                            VerifiedStatusAnimation()
                        } else if (isUnverified) {
                            UnverifiedStatusAnimation()
                        } else {
                            AnimatedEllipsisText(
                                prefix = "Waiting for teacher",
                                fontSize = 19.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppTheme.colors.textPrimary
                            )
                        }

                        if (isUnverified && !studentStatusMessage.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = studentStatusMessage,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppTheme.colors.textSecondary
                            )
                        }
                    }
                }
            }

            // Standby, scanning rules view, and easter egg game starting after 2s shatter
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    if (easterEggActive && studentPhase == StudentPhase.STANDBY) {
                        ChimpEasterEggGame(
                            bestScore = easterEggBestScore,
                            onBestScoreChange = { easterEggBestScore = it },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    } else {
                        // Full middle viewport acts as the shatter canvas so falling shards never clip
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .onGloballyPositioned { coords ->
                                    shatterBoxSize = Size(coords.size.width.toFloat(), coords.size.height.toFloat())
                                    shatterBoxRootOrigin = coords.positionInRoot()
                                }
                                .graphicsLayer {
                                    if (isShattering) {
                                        val shader = shatterShader
                                        if (shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                            shatterBoxSize.width > 0f && shatterBoxSize.height > 0f
                                        ) {
                                            val relCard = cardRootOrigin - shatterBoxRootOrigin
                                            val impX = lastTapOffset?.let { relCard.x + it.x } ?: (shatterBoxSize.width * 0.5f)
                                            val impY = lastTapOffset?.let { relCard.y + it.y } ?: (shatterBoxSize.height * 0.5f)
                                            shader.setFloatUniform("uSize", shatterBoxSize.width, shatterBoxSize.height)
                                            shader.setFloatUniform("uImpact", impX, impY)
                                            shader.setFloatUniform("uProgress", shatterProgress.value)
                                            renderEffect = AndroidRenderEffect
                                                .createRuntimeShaderEffect(shader, "content")
                                                .asComposeRenderEffect()
                                        } else {
                                            val p = shatterProgress.value
                                            val s = 1f - 0.14f * p
                                            scaleX = s
                                            scaleY = s
                                            alpha = (1f - p).coerceIn(0f, 1f)
                                        }
                                    }
                                },
                            contentAlignment = Alignment.TopCenter
                        ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalEdgeFade(topEdgeHeight = 14.dp, bottomEdgeHeight = 44.dp)
                                .verticalScroll(rememberScrollState(), enabled = !isShattering)
                                .padding(bottom = 88.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Spacer(modifier = Modifier.height(14.dp))

                            if (!studentStatusMessage.isNullOrBlank()) {
                                Text(
                                    text = studentStatusMessage,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppTheme.colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                                )
                            }

                            val rulesShape = RoundedCornerShape(28.dp)
                            GlassSurface(
                                shape = rulesShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp)
                                    .onGloballyPositioned { coords ->
                                        cardRootOrigin = coords.positionInRoot()
                                    }
                                    .then(
                                        if (studentPhase == StudentPhase.STANDBY && !isShattering) {
                                            Modifier.pointerInput(Unit) {
                                                detectTapGestures { offset ->
                                                    lastTapOffset = offset
                                                    val next = pressCount + 1
                                                    if (next >= RULES_GLASS_BREAK_TAPS) {
                                                        pressCount = RULES_GLASS_BREAK_TAPS
                                                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                        isShattering = true
                                                    } else {
                                                        pressCount = next
                                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                    }
                                                }
                                            }
                                        } else Modifier
                                    )
                            ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 20.dp)
                        ) {
                            // Step 1
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "1.",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppTheme.colors.accentOrange,
                                    modifier = Modifier.width(26.dp)
                                )
                                Text(
                                    text = "Hold your phone firmly with two hands.",
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppTheme.colors.textPrimary,
                                    lineHeight = 22.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            GlassDivider(modifier = Modifier.padding(start = 26.dp, top = 14.dp, bottom = 14.dp))

                            // Step 2
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "2.",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppTheme.colors.accentOrange,
                                    modifier = Modifier.width(26.dp)
                                )
                                Text(
                                    text = "Numbers flash on the grid — memorize their positions. When they hide, tap the squares in sequence",
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppTheme.colors.textPrimary,
                                    lineHeight = 22.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            GlassDivider(modifier = Modifier.padding(start = 26.dp, top = 14.dp, bottom = 14.dp))

                            // Step 3
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "3.",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppTheme.colors.accentOrange,
                                    modifier = Modifier.width(26.dp)
                                )
                                Text(
                                    text = "Keep your face visible to the camera while checking in.",
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppTheme.colors.textPrimary,
                                    lineHeight = 22.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            GlassDivider(modifier = Modifier.padding(start = 26.dp, top = 14.dp, bottom = 14.dp))

                            // Step 4
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "4.",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppTheme.colors.accentOrange,
                                    modifier = Modifier.width(26.dp)
                                )
                                Text(
                                    text = "One student, one device. Do not use someone else's phone or check in for anyone else.",
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppTheme.colors.textPrimary,
                                    lineHeight = 22.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                        }
                    }
                    }

                    if (!(easterEggActive && studentPhase == StudentPhase.STANDBY)) {
                        StudentReadyButton(
                            isScanning = isScanning,
                            onClick = {
                                view.performHapticFeedback(
                                    if (isScanning) HapticFeedbackConstants.CLOCK_TICK
                                    else HapticFeedbackConstants.LONG_PRESS
                                )
                                if (isScanning) onStopScanning() else onStartScanning()
                            },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 24.dp)
                                .graphicsLayer {
                                    if (isShattering) {
                                        alpha = (1f - shatterProgress.value * 4.5f).coerceIn(0f, 1f)
                                    }
                                }
                        )
                    }
                }
            }
        }
            }
        }
    }
}

// Crystal glass pill with subsurface inner glow and generous fixed width so both states fit cleanly.
@Composable
private fun StudentReadyButton(
    isScanning: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = profileAccentColor()
    GlassGlowButton(
        onClick = onClick,
        glowColor = if (isScanning) AppTheme.colors.accentOrange else accent,
        glowIntensity = if (isScanning) 1.18f else 1f,
        shape = CircleShape,
        minWidth = 200.dp,
        minHeight = 50.dp,
        contentPadding = PaddingValues(horizontal = 32.dp, vertical = 12.dp),
        modifier = modifier
    ) {
        // Anchor width to the longest state ("Checking in...") so the pill never resizes.
        Text(
            text = "Checking in...",
            fontSize = 16.5.sp,
            fontWeight = FontWeight.Bold,
            color = Color.Transparent
        )
        AnimatedContent(
            targetState = isScanning,
            transitionSpec = glassButtonTransition(),
            label = "ready_state_text"
        ) { scanning ->
            if (scanning) {
                Box(contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = "Checking in...",
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Transparent
                    )
                    AnimatedEllipsisText(
                        prefix = "Checking in",
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppTheme.colors.textPrimary
                    )
                }
            } else {
                Text(
                    text = "Ready",
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.colors.textPrimary
                )
            }
        }
    }
}

// Scoped waiting/scanning ellipsis updating at 400ms steps so parent StudentSection never recomposes at 120Hz.
@Composable
private fun AnimatedEllipsisText(
    prefix: String,
    fontSize: TextUnit,
    fontWeight: FontWeight,
    color: Color
) {
    var dotCount by remember { mutableIntStateOf(1) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(400L)
            dotCount = (dotCount % 3) + 1
        }
    }
    Text(
        text = "$prefix${".".repeat(dotCount)}",
        fontSize = fontSize,
        fontWeight = fontWeight,
        color = color
    )
}

// Animated verified presentation with the sunglasses thumbs-up meme emoji
@Composable
private fun VerifiedStatusAnimation(key: Any? = null) {
    val scale = remember(key) { Animatable(0.2f) }
    val rotation = remember(key) { Animatable(-8f) }
    val textAlpha = remember(key) { Animatable(0f) }
    val textOffsetY = remember(key) { Animatable(8f) }

    val verifiedColor = AppTheme.colors.primaryPurple

    // Entrance: bouncy spring pop with swagger tilt settle
    LaunchedEffect(key) {
        launch {
            scale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
        launch {
            rotation.animateTo(
                targetValue = 4f,
                animationSpec = tween(180, easing = FastOutSlowInEasing)
            )
            rotation.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy)
            )
        }
        launch {
            delay(120L)
            launch { textAlpha.animateTo(1f, animationSpec = tween(240)) }
            launch { textOffsetY.animateTo(0f, animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy)) }
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            rotationZ = rotation.value
        }
    ) {
        Box(
            contentAlignment = Alignment.Center
        ) {
            // Soft ambient glow halo contained behind meme (cached once per color/size)
            Box(
                modifier = Modifier
                    .size(170.dp)
                    .drawWithCache {
                        val halo = Brush.radialGradient(
                            colors = listOf(
                                verifiedColor.copy(alpha = 0.32f),
                                verifiedColor.copy(alpha = 0.08f),
                                Color.Transparent
                            )
                        )
                        onDrawBehind {
                            drawCircle(brush = halo)
                        }
                    }
            )

            Image(
                painter = painterResource(id = R.drawable.meme_verified),
                contentDescription = "Verified Meme",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .height(150.dp)
                    .wrapContentWidth()
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Clean bold verification typography
        Text(
            text = "Verified",
            fontSize = 40.sp,
            fontWeight = FontWeight.Black,
            color = verifiedColor,
            letterSpacing = (-0.5).sp,
            modifier = Modifier.graphicsLayer {
                alpha = textAlpha.value
                translationY = textOffsetY.value
            }
        )
    }
}

// Animated unverified presentation with the angry clenched-fists meme emoji
@Composable
private fun UnverifiedStatusAnimation(key: Any? = null) {
    val scale = remember(key) { Animatable(0.4f) }
    val shakeOffset = remember(key) { Animatable(0f) }
    val textAlpha = remember(key) { Animatable(0f) }
    val textOffsetY = remember(key) { Animatable(8f) }

    val unverifiedColor = AppTheme.colors.accentOrange

    // Entrance: punch-in impact followed by angry shake
    LaunchedEffect(key) {
        launch {
            scale.animateTo(1f, animationSpec = tween(180, easing = FastOutSlowInEasing))
        }

        delay(120L)
        launch {
            shakeOffset.animateTo(-16f, tween(35))
            shakeOffset.animateTo(14f, tween(35))
            shakeOffset.animateTo(-10f, tween(35))
            shakeOffset.animateTo(8f, tween(35))
            shakeOffset.animateTo(-4f, tween(35))
            shakeOffset.animateTo(0f, tween(35))
        }

        launch {
            textAlpha.animateTo(1f, animationSpec = tween(240))
            textOffsetY.animateTo(0f, animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy))
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            translationX = shakeOffset.value
        }
    ) {
        Box(
            contentAlignment = Alignment.Center
        ) {
            // Soft ambient glow halo contained behind meme (cached once per color/size)
            Box(
                modifier = Modifier
                    .size(170.dp)
                    .drawWithCache {
                        val halo = Brush.radialGradient(
                            colors = listOf(
                                unverifiedColor.copy(alpha = 0.32f),
                                unverifiedColor.copy(alpha = 0.08f),
                                Color.Transparent
                            )
                        )
                        onDrawBehind {
                            drawCircle(brush = halo)
                        }
                    }
            )

            Image(
                painter = painterResource(id = R.drawable.meme_unverified),
                contentDescription = "Unverified Meme",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .height(150.dp)
                    .wrapContentWidth()
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Clean bold unverified typography
        Text(
            text = "Unverified",
            fontSize = 40.sp,
            fontWeight = FontWeight.Black,
            color = unverifiedColor,
            letterSpacing = (-0.5).sp,
            modifier = Modifier.graphicsLayer {
                alpha = textAlpha.value
                translationY = textOffsetY.value
            }
        )
    }
}

private const val RULES_GLASS_BREAK_TAPS = 20
