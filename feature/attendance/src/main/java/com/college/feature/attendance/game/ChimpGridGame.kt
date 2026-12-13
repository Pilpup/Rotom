package com.college.feature.attendance.game

import androidx.compose.animation.Animatable as ColorAnimatable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.theme.AppTheme
import com.college.feature.attendance.R
import kotlinx.coroutines.delay
import kotlin.random.Random

// 4x4 grid packed in one 64-bit Long: 16 cells * 4 bits (nibble) = 64 bits.
// Nibble value 0 = empty, 1..15 = number shown in that cell.
private const val GRID = 4
private const val CELLS = 16
private const val MASK4 = 0xFL

// Hard per-round schedule (view + tap, fixed for EVERY student — round
// boundaries are synchronized class-wide, so no mid-game desync exists):
//   r1: 1.5 s view + 2.0 s tap | r2: 2.0 + 2.5 | r3: 3.0 + 3.0 | r4: 4.5 + 3.5
// Total 22.0 s exactly (R3 ends at +14.0 s -> early Frame 1 upload).
internal const val GRID_R1_VIEW = 1500L
internal const val GRID_R1_TAP = 2000L
internal const val GRID_R2_VIEW = 2000L
internal const val GRID_R2_TAP = 2500L
internal const val GRID_R3_VIEW = 3000L
internal const val GRID_R3_TAP = 3000L
internal const val GRID_R4_VIEW = 4500L
internal const val GRID_R4_TAP = 3500L
internal const val GRID_R3_CUMULATIVE_END_MS =
    GRID_R1_VIEW + GRID_R1_TAP + GRID_R2_VIEW + GRID_R2_TAP + GRID_R3_VIEW + GRID_R3_TAP
internal const val GRID_TOTAL_DURATION_MS =
    GRID_R3_CUMULATIVE_END_MS + GRID_R4_VIEW + GRID_R4_TAP

private fun nibble(board: Long, idx: Int): Int = ((board ushr (idx * 4)) and MASK4).toInt()
private fun withNibble(board: Long, idx: Int, value: Int): Long {
    val shift = idx * 4
    return (board and (MASK4 shl shift).inv()) or ((value.toLong() and MASK4) shl shift)
}

private fun countForRound(round: Int): Int = when (round) {
    1 -> 5
    2 -> 6
    3 -> 7
    else -> 8
}

private fun viewWindowMs(n: Int): Long = when (n) {
    5 -> GRID_R1_VIEW
    6 -> GRID_R2_VIEW
    7 -> GRID_R3_VIEW
    else -> GRID_R4_VIEW
}

private fun tapWindowMs(n: Int): Long = when (n) {
    5 -> GRID_R1_TAP
    6 -> GRID_R2_TAP
    7 -> GRID_R3_TAP
    else -> GRID_R4_TAP
}

private fun arcadeCountForRound(round: Int): Int = (4 + round).coerceAtMost(15)

private fun arcadeViewWindowMs(n: Int): Long =
    if (n <= 8) viewWindowMs(n) else GRID_R4_VIEW + (n - 8) * 600L

private fun arcadeTapWindowMs(n: Int): Long =
    if (n <= 8) tapWindowMs(n) else GRID_R4_TAP + (n - 8) * 900L

// ---------------------------------------------------------------------------
// Presentation-only round palettes: every round repaints the board (empty /
// hidden / shown cells, borders, accent). Correct-tap green and mistake red
// stay FIXED across rounds — they are semantic feedback, not decoration.
// Round 1 reproduces the original colors exactly; rounds 2-4 rotate hue.
// ---------------------------------------------------------------------------
private data class RoundPalette(
    val emptyCell: Color,   // board cell with no number
    val emptyCellAlt: Color,// number cell whose reveal is exhausted (residual)
    val hiddenCell: Color,  // number present but hidden (tap phase)
    val shownCell: Color,   // number visible (view phase)
    val border: Color,      // 1 dp grid lines
    val accent: Color,      // HUD score + mascot glow
)

private val ROUND_PALETTES = listOf(
    // Round 1 — deep indigo (original look)
    RoundPalette(
        emptyCell = Color(0xFF0B1220), emptyCellAlt = Color(0xFF111827),
        hiddenCell = Color(0xFF243447), shownCell = Color(0xFF172554),
        border = Color(0xFF334155), accent = Color(0xFF60A5FA),
    ),
    // Round 2 — violet
    RoundPalette(
        emptyCell = Color(0xFF130B20), emptyCellAlt = Color(0xFF1A1130),
        hiddenCell = Color(0xFF3A2C55), shownCell = Color(0xFF2A1657),
        border = Color(0xFF5B4B8A), accent = Color(0xFFA78BFA),
    ),
    // Round 3 — teal
    RoundPalette(
        emptyCell = Color(0xFF071A18), emptyCellAlt = Color(0xFF0D2622),
        hiddenCell = Color(0xFF1D4E48), shownCell = Color(0xFF0F3D3A),
        border = Color(0xFF2F6B62), accent = Color(0xFF2DD4BF),
    ),
    // Round 4 — amber ember
    RoundPalette(
        emptyCell = Color(0xFF1C130A), emptyCellAlt = Color(0xFF271B10),
        hiddenCell = Color(0xFF4E3517), shownCell = Color(0xFF3D2A10),
        border = Color(0xFF6B5230), accent = Color(0xFFFBBF24),
    ),
)

private fun dealBoard(count: Int, rng: Random): Pair<Long, Int> {
    val cells = IntArray(CELLS) { it }
    for (i in 0 until CELLS) {
        val j = i + rng.nextInt(CELLS - i)
        val tmp = cells[i]
        cells[i] = cells[j]
        cells[j] = tmp
    }
    var b = 0L
    var mask = 0
    for (v in 1..count) {
        val idx = cells[v - 1]
        b = withNibble(b, idx, v)
        mask = mask or (1 shl idx)
    }
    return b to mask
}

private data class AnimatedRoundColors(
    val accent: Color
)

@Composable
private fun rememberAnimatedRoundColors(round: Int): AnimatedRoundColors {
    val palIdx = (round - 1).coerceIn(0, ROUND_PALETTES.lastIndex)
    val cellAccent = remember { ColorAnimatable(ROUND_PALETTES[palIdx].accent) }
    LaunchedEffect(round) {
        val target = ROUND_PALETTES[(round - 1).coerceIn(0, ROUND_PALETTES.lastIndex)]
        cellAccent.animateTo(target.accent, tween(600))
    }
    return AnimatedRoundColors(accent = cellAccent.value)
}

private val CHIMP_TILE_RADIUS = 20.dp
private val CHIMP_TILE_SHAPE = RoundedCornerShape(CHIMP_TILE_RADIUS)
private val CHIMP_GRAYSCALE_FILTER = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

@Composable
private fun ChimpBoardPanel(
    side: Dp,
    board: Long,
    shownMask: Int,
    tappedMask: Int,
    wrongCell: Int,
    phaseShow: Boolean,
    interactive: Boolean,
    round: Int,
    timerFractionProvider: () -> Float,
    palette: AnimatedRoundColors,
    onCellTap: (idx: Int, value: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val boardPop = remember { Animatable(0.94f) }
    LaunchedEffect(round) {
        boardPop.snapTo(0.94f)
        boardPop.animateTo(
            1f,
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
        )
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        GlassSurface(
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .width(side)
                .height(side)
                .graphicsLayer {
                    scaleX = boardPop.value
                    scaleY = boardPop.value
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                for (row in 0 until GRID) {
                    Row(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        for (col in 0 until GRID) {
                            val idx = row * GRID + col
                            val value = nibble(board, idx)
                            val hasNumber = value != 0
                            val active = hasNumber && ((shownMask and (1 shl idx)) != 0)
                            val isTapped = (tappedMask and (1 shl idx)) != 0
                            val isWrong = wrongCell == idx

                            val tilePop = if (isTapped || isWrong) {
                                val anim = remember(idx) { Animatable(1f) }
                                LaunchedEffect(isTapped, isWrong) {
                                    anim.snapTo(1.10f)
                                    anim.animateTo(
                                        1f,
                                        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
                                    )
                                }
                                anim.value
                            } else {
                                1f
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxSize()
                                    .then(
                                        if (tilePop != 1f) {
                                            Modifier.graphicsLayer {
                                                scaleX = tilePop
                                                scaleY = tilePop
                                            }
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clip(CHIMP_TILE_SHAPE)
                                    .drawBehind {
                                        val corner = CornerRadius(CHIMP_TILE_RADIUS.toPx(), CHIMP_TILE_RADIUS.toPx())
                                        val fill: Color
                                        val rim: Color?
                                        when {
                                            isWrong -> {
                                                fill = Color(0xFFEF4444).copy(alpha = 0.38f)
                                                rim = Color(0xFFF87171).copy(alpha = 0.55f)
                                            }
                                            isTapped -> {
                                                fill = Color(0xFF10B981).copy(alpha = 0.34f)
                                                rim = Color(0xFF34D399).copy(alpha = 0.55f)
                                            }
                                            phaseShow && active -> {
                                                fill = palette.accent.copy(alpha = 0.22f)
                                                rim = palette.accent.copy(alpha = 0.45f)
                                            }
                                            active && !phaseShow -> {
                                                fill = Color.White.copy(alpha = 0.14f)
                                                rim = Color.White.copy(alpha = 0.20f)
                                            }
                                            else -> {
                                                fill = Color.Black.copy(alpha = 0.20f)
                                                rim = null
                                            }
                                        }

                                        drawRoundRect(color = fill, cornerRadius = corner)
                                        if (rim != null) {
                                            val strokePx = 0.85.dp.toPx()
                                            drawRoundRect(
                                                color = rim,
                                                topLeft = Offset(strokePx * 0.5f, strokePx * 0.5f),
                                                size = Size(size.width - strokePx, size.height - strokePx),
                                                cornerRadius = corner,
                                                style = Stroke(width = strokePx)
                                            )
                                        }
                                    }
                                    .then(
                                        if (interactive && active) {
                                            Modifier.clickable { onCellTap(idx, value) }
                                        } else Modifier
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (hasNumber && (phaseShow || isTapped || isWrong)) {
                                    Text(
                                        text = value.toString(),
                                        color = Color.White,
                                        fontSize = 32.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Minimal 2.5dp hairline phase timer below the board — draw-only read isolates 33Hz ticks
        val barColor = if (phaseShow) palette.accent.copy(alpha = 0.78f) else palette.accent.copy(alpha = 0.44f)
        Box(
            modifier = Modifier
                .width(side * 0.74f)
                .height(2.5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f))
                .drawBehind {
                    val f = timerFractionProvider().coerceIn(0f, 1f)
                    if (f > 0f) {
                        drawRect(
                            color = barColor,
                            size = Size(size.width * f, size.height)
                        )
                    }
                }
        )
    }
}

@Composable
private fun ChimpBoardGrid(
    board: Long,
    shownMask: Int,
    tappedMask: Int,
    wrongCell: Int,
    phaseShow: Boolean,
    interactive: Boolean,
    round: Int,
    timerFractionProvider: () -> Float,
    palette: AnimatedRoundColors,
    onCellTap: (idx: Int, value: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val side = minOf(maxWidth * 0.96f, maxHeight - 138.dp).coerceAtLeast(220.dp)
        ChimpBoardPanel(
            side = side,
            board = board,
            shownMask = shownMask,
            tappedMask = tappedMask,
            wrongCell = wrongCell,
            phaseShow = phaseShow,
            interactive = interactive,
            round = round,
            timerFractionProvider = timerFractionProvider,
            palette = palette,
            onCellTap = onCellTap
        )
    }
}

@Composable
fun ChimpGridGame(
    modifier: Modifier = Modifier,
    seed: Int = 0,
    // Legacy local delay (fallback). Prefer server schedule below.
    startDelayMs: Long = 0L,
    // 40s server schedule (10s warm-up + 22s game + 8s tail): round 1 starts at gameStartsAt.
    gameStartsAtMs: Long? = null,
    serverTimeOffsetMs: Long = 0L,
    onCaptureStart: () -> Unit = {},
    onCapturePaused: (Boolean) -> Unit = {},
    onRound3Timeout: () -> Unit = {},
    onCaptureEnd: () -> Unit = {},
    onFinished: (score: Int) -> Unit = {},
) {
    val serverNowMs: () -> Long = { System.currentTimeMillis() + serverTimeOffsetMs }
    val rng = remember(seed) { Random(seed) }

    var board by remember { mutableLongStateOf(0L) }          // 64-bit board (nibbles)
    var shownMask by remember { mutableIntStateOf(0) }        // 16-bit mask: untapped number cells
    var tappedMask by remember { mutableIntStateOf(0) }       // 16-bit mask: correctly tapped cells (green)
    var wrongCell by remember { mutableIntStateOf(-1) }       // the mistaken cell (red, round over)
    var nextExpected by remember { mutableIntStateOf(1) }
    var count by remember { mutableIntStateOf(5) }
    var round by remember { mutableIntStateOf(1) }
    var score by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(true) }
    var preStartLeftMs by remember { mutableLongStateOf(startDelayMs) }

    // Round lifecycle: view window shows the numbers, tap window hides them.
    // roundOver = the student is done for THIS round (completed all taps, made
    // one mistake, or the window ran out) — no further clicks until the next
    // round's fixed slot. Mistakes never advance the sequence: brute-forcing
    // by tapping every cell is dead. Tapped cells reveal their number (green
    // = correct, red = the mistaken one) only after being pressed.
    var phaseShow by remember { mutableStateOf(true) }
    var roundOver by remember { mutableStateOf(false) }
    var viewEndAtMs by remember { mutableLongStateOf(0L) }
    var roundEndAtMs by remember { mutableLongStateOf(0L) }
    var timerFraction by remember { mutableFloatStateOf(0f) }
    var captureStarted by remember(seed, gameStartsAtMs) { mutableStateOf(false) }
    var r3TimeoutDispatched by remember(seed, gameStartsAtMs) { mutableStateOf(false) }
    var captureEnded by remember(seed, gameStartsAtMs) { mutableStateOf(false) }

    LaunchedEffect(captureStarted, captureEnded, running) {
        if (captureStarted && !captureEnded) {
            // Keep camera continuously hunting during R1-R3 even if user finishes or misses early.
            onCapturePaused(!running)
        }
    }

    fun newRound(r: Int, roundStart: Long) {
        round = r
        val n = countForRound(r)
        count = n
        val (b, mask) = dealBoard(n, rng)
        board = b
        shownMask = mask
        tappedMask = 0
        wrongCell = -1
        phaseShow = true
        roundOver = false
        nextExpected = 1
        // Fixed schedule: rounds start at their cumulative slot, never early,
        // never late — the class stays in lockstep through all 4 rounds.
        viewEndAtMs = roundStart + viewWindowMs(n)
        roundEndAtMs = roundStart + viewWindowMs(n) + tapWindowMs(n)
    }

    LaunchedEffect(seed, startDelayMs, gameStartsAtMs, serverTimeOffsetMs) {
        data class Slot(val r: Int, val start: Long, val viewEnd: Long, val end: Long)
        val startsAt = gameStartsAtMs
        if (startsAt != null) {
            // Server-slotted 22.0s schedule (join-in-progress): windows relative to gameStartsAt.
            val r2Start = GRID_R1_VIEW + GRID_R1_TAP
            val r3Start = r2Start + GRID_R2_VIEW + GRID_R2_TAP
            val r4Start = GRID_R3_CUMULATIVE_END_MS
            val slots = listOf(
                Slot(1, startsAt, startsAt + GRID_R1_VIEW, startsAt + r2Start),
                Slot(2, startsAt + r2Start, startsAt + r2Start + GRID_R2_VIEW, startsAt + r3Start),
                Slot(3, startsAt + r3Start, startsAt + r3Start + GRID_R3_VIEW, startsAt + r4Start),
                Slot(4, startsAt + r4Start, startsAt + r4Start + GRID_R4_VIEW, startsAt + GRID_TOTAL_DURATION_MS),
            )
            val r3End = startsAt + r4Start
            val gameEnd = startsAt + GRID_TOTAL_DURATION_MS
            // Pre-start countdown to scheduled game start
            while (serverNowMs() < startsAt) {
                preStartLeftMs = (startsAt - serverNowMs()).coerceAtLeast(0L)
                delay(100)
            }
            preStartLeftMs = 0L
            if (!captureStarted && !captureEnded && serverNowMs() < gameEnd) {
                captureStarted = true
                onCaptureStart()
            }
            var currentR = 0
            while (running) {
                val now = serverNowMs()
                if (!r3TimeoutDispatched && now >= r3End) {
                    r3TimeoutDispatched = true
                    onRound3Timeout()
                }
                if (now >= gameEnd) {
                    if (!captureEnded) {
                        captureEnded = true
                        onCaptureEnd()
                    }
                    running = false
                    onFinished(score)
                    break
                }
                val slot = slots.firstOrNull { now < it.end } ?: slots.last()
                if (slot.r != currentR) {
                    // Enter/join this round at its fixed slot (if late, phase reflects now)
                    currentR = slot.r
                    newRound(slot.r, slot.start)
                }
                phaseShow = now < slot.viewEnd && !roundOver
                timerFraction = when {
                    roundOver -> 0f
                    phaseShow -> ((slot.viewEnd - now).toFloat() / (slot.viewEnd - slot.start).coerceAtLeast(1L)).coerceIn(0f, 1f)
                    else -> ((slot.end - now).toFloat() / (slot.end - slot.viewEnd).coerceAtLeast(1L)).coerceIn(0f, 1f)
                }
                if (slot.r == 4 && now >= slot.end) {
                    if (!captureEnded) {
                        captureEnded = true
                        onCaptureEnd()
                    }
                    running = false
                    onFinished(score)
                    break
                }
                delay(30)
            }
        } else {
            // Legacy local timing fallback
            while (preStartLeftMs > 0L) {
                val step = minOf(200L, preStartLeftMs)
                delay(step)
                preStartLeftMs -= step
            }
            if (!captureStarted && !captureEnded) {
                captureStarted = true
                onCaptureStart()
            }
            newRound(1, System.currentTimeMillis())
            while (running) {
                val now = System.currentTimeMillis()
                if (phaseShow && now >= viewEndAtMs) {
                    phaseShow = false
                }
                timerFraction = when {
                    roundOver -> 0f
                    phaseShow -> ((viewEndAtMs - now).toFloat() / viewWindowMs(count).coerceAtLeast(1L)).coerceIn(0f, 1f)
                    else -> ((roundEndAtMs - now).toFloat() / tapWindowMs(count).coerceAtLeast(1L)).coerceIn(0f, 1f)
                }
                if (now >= roundEndAtMs) {
                    if (round == 3 && !r3TimeoutDispatched) {
                        r3TimeoutDispatched = true
                        onRound3Timeout()
                    }
                    if (round >= 4) {
                        if (!captureEnded) {
                            captureEnded = true
                            onCaptureEnd()
                        }
                        running = false
                        onFinished(score)
                        break
                    }
                    newRound(round + 1, roundEndAtMs)
                }
                delay(30)
            }
        }
    }

    // ---- Presentation-only state (no effect on game logic) -----------------
    val palette = rememberAnimatedRoundColors(round)

    // Presentation layout: a fixed top slot (pre-start countdown, then the
    // chimp mascot + round/score HUD) floats ABOVE the board and never shifts
    // it — the board itself is always exactly centered in the play area.
    Box(modifier = modifier.fillMaxSize()) {
        ChimpBoardGrid(
            board = board,
            shownMask = shownMask,
            tappedMask = tappedMask,
            wrongCell = wrongCell,
            phaseShow = phaseShow,
            interactive = running && !phaseShow && !roundOver,
            round = round,
            timerFractionProvider = { timerFraction },
            palette = palette,
            onCellTap = { idx, value ->
                if (value == nextExpected) {
                    score += 1
                    tappedMask = tappedMask or (1 shl idx)
                    shownMask = shownMask and (1 shl idx).inv()
                    nextExpected += 1
                    if (nextExpected > count) {
                        roundOver = true
                        if (round >= 4 && !captureEnded) {
                            captureEnded = true
                            onCaptureEnd()
                        }
                    }
                } else {
                    wrongCell = idx
                    roundOver = true
                    if (round >= 4 && !captureEnded) {
                        captureEnded = true
                        onCaptureEnd()
                    }
                }
            }
        )

        // Top slot: countdown before round 1, chimp mascot + HUD afterwards.
        // Fixed height so swapping contents never moves the centered board.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .align(Alignment.TopCenter),
            contentAlignment = Alignment.Center
        ) {
            if (preStartLeftMs > 0L) {
                PreStartCountdownText(preStartLeftMs = preStartLeftMs)
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ChimpMascot(
                        score = score,
                        round = round,
                        gameStarted = true,
                        mistakeMade = wrongCell >= 0,
                        accentColor = palette.accent,
                        isActive = running
                    )
                    Text(
                        text = "Score $score",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.accent
                    )
                }
            }
        }
    }
}

// Endless arcade Chimp Memory Game following attendance rules without a round limit.
@Composable
fun ChimpEasterEggGame(
    bestScore: Int,
    onBestScoreChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = AppTheme.colors
    val haptic = LocalHapticFeedback.current
    val glassAccent = profileAccentColor()

    var attemptKey by remember { mutableIntStateOf(0) }
    var round by remember { mutableIntStateOf(1) }
    var score by remember { mutableIntStateOf(0) }
    var board by remember { mutableLongStateOf(0L) }
    var shownMask by remember { mutableIntStateOf(0) }
    var tappedMask by remember { mutableIntStateOf(0) }
    var wrongCell by remember { mutableIntStateOf(-1) }
    var nextExpected by remember { mutableIntStateOf(1) }
    var count by remember { mutableIntStateOf(5) }
    var phaseShow by remember { mutableStateOf(true) }
    var roundCleared by remember { mutableStateOf(false) }
    var gameOver by remember { mutableStateOf(false) }
    var timerFraction by remember { mutableFloatStateOf(1f) }

    val rng = remember(attemptKey) { Random(System.currentTimeMillis().toInt() xor attemptKey) }

    LaunchedEffect(attemptKey, round) {
        val n = arcadeCountForRound(round)
        count = n
        val (b, mask) = dealBoard(n, rng)
        board = b
        shownMask = mask
        tappedMask = 0
        wrongCell = -1
        nextExpected = 1
        phaseShow = true
        roundCleared = false
        timerFraction = 1f

        val viewMs = arcadeViewWindowMs(n)
        val tapMs = arcadeTapWindowMs(n)
        val startAt = System.currentTimeMillis()
        val viewEnd = startAt + viewMs
        val roundEnd = viewEnd + tapMs

        while (!gameOver && !roundCleared) {
            val now = System.currentTimeMillis()
            if (phaseShow && now >= viewEnd) {
                phaseShow = false
            }
            if (now >= roundEnd) {
                timerFraction = 0f
                gameOver = true
                break
            }
            timerFraction = if (phaseShow) {
                ((viewEnd - now).toFloat() / viewMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            } else {
                ((roundEnd - now).toFloat() / tapMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            }
            delay(30)
        }
    }

    LaunchedEffect(roundCleared, gameOver) {
        if (roundCleared && !gameOver) {
            delay(460L)
            round += 1
        }
    }

    val palette = rememberAnimatedRoundColors(((round - 1) % ROUND_PALETTES.size) + 1)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val bottomIslandReserve = 88.dp
        val side = minOf(maxWidth * 0.94f, maxHeight - 232.dp).coerceAtLeast(210.dp)
        val boardPanelHeight = side + 12.5.dp
        val topHudHeight = ((maxHeight - boardPanelHeight - bottomIslandReserve) * 0.62f)
            .coerceAtLeast(124.dp)

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Fixed-height top HUD anchored directly above the board so the grid never shifts
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(topHudHeight)
                    .padding(bottom = 14.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ChimpMascot(
                        score = score,
                        round = round,
                        gameStarted = true,
                        mistakeMade = gameOver,
                        accentColor = palette.accent,
                        isActive = !gameOver
                    )
                    Text(
                        text = "Score $score",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.accent
                    )
                }
            }

            ChimpBoardPanel(
                side = side,
                board = board,
                shownMask = shownMask,
                tappedMask = tappedMask,
                wrongCell = wrongCell,
                phaseShow = phaseShow,
                interactive = !gameOver && !phaseShow && !roundCleared,
                round = round,
                timerFractionProvider = { if (gameOver || roundCleared) 0f else timerFraction },
                palette = palette,
                onCellTap = { idx, value ->
                    if (value == nextExpected) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        score += 1
                        if (score > bestScore) {
                            onBestScoreChange(score)
                        }
                        tappedMask = tappedMask or (1 shl idx)
                        shownMask = shownMask and (1 shl idx).inv()
                        nextExpected += 1
                        if (nextExpected > count) {
                            roundCleared = true
                        }
                    } else {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        wrongCell = idx
                        gameOver = true
                    }
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            AnimatedVisibility(
                visible = gameOver,
                enter = slideInVertically(
                    initialOffsetY = { -(it * 0.35f).toInt() },
                    animationSpec = spring(
                        dampingRatio = 0.78f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + scaleIn(
                    initialScale = 0.92f,
                    animationSpec = spring(
                        dampingRatio = 0.78f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeIn(tween(200, easing = FastOutSlowInEasing)),
                exit = slideOutVertically(
                    targetOffsetY = { -(it * 0.28f).toInt() },
                    animationSpec = tween(150, easing = FastOutSlowInEasing)
                ) + scaleOut(
                    targetScale = 0.94f,
                    animationSpec = tween(150, easing = FastOutSlowInEasing)
                ) + fadeOut(tween(130, easing = FastOutSlowInEasing))
            ) {
                GlassSurface(
                    shape = RoundedCornerShape(28.dp),
                    frosted = true,
                    modifier = Modifier.width(side)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "Score",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = score.toString(),
                                fontSize = 28.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = palette.accent,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "Best",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = bestScore.toString(),
                                fontSize = 28.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        GlassGlowButton(
                            onClick = {
                                score = 0
                                gameOver = false
                                roundCleared = false
                                round = 1
                                attemptKey += 1
                            },
                            minHeight = 40.dp,
                            shape = CircleShape,
                            glowColor = glassAccent,
                            glowActive = true,
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "Retry",
                                color = colors.textPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreStartCountdownText(preStartLeftMs: Long) {
    var dotCount by remember { mutableIntStateOf(1) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(400L)
            dotCount = (dotCount % 3) + 1
        }
    }
    Text(
        text = "Starting in ${(preStartLeftMs + 999) / 1000}${".".repeat(dotCount)}",
        color = Color(0xFF93C5FD),
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold
    )
}

// ---------------------------------------------------------------------------
// Chimp mascot — pure presentation, driven only by existing game state
// (round / score / wrongCell). Two reaction memes act out the performance:
//   GENIUS   (ratio >= 0.7): 😎 sunglasses emoji, confident bounce, accent
//            glow halo, twinkling ✨ sparkles.
//   CONFUSED (ratio <= 0.35, or a mistake sitting on the board): shocked
//            monkey, drained to grayscale, dizzy wobble, rising ❓ marks.
//   THINKING (in between): shocked monkey, slow pondering tilt, drifting 💭.
//   READY    (pre-start): shocked monkey, calm breathing.
// ---------------------------------------------------------------------------
private enum class ChimpMood { READY, THINKING, GENIUS, CONFUSED }

@Composable
private fun ChimpMoodPortrait(
    mood: ChimpMood,
    accentColor: Color,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = if (isActive) rememberInfiniteTransition(label = "chimp_idle") else null

    val bob = if (transition != null && mood == ChimpMood.GENIUS) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = -6f,
            animationSpec = infiniteRepeatable(
                animation = tween(650, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "chimp_bob"
        )
    } else null

    val wobble = if (transition != null && mood == ChimpMood.CONFUSED) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = keyframes {
                    0f at 0
                    -12f at 140
                    9f at 290
                    -6f at 430
                    4f at 570
                    0f at 720
                }
            ),
            label = "chimp_wobble"
        )
    } else null

    val tilt = if (transition != null && mood == ChimpMood.THINKING) {
        transition.animateFloat(
            initialValue = -4f,
            targetValue = 4f,
            animationSpec = infiniteRepeatable(
                animation = tween(1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "chimp_tilt"
        )
    } else null

    val breath = if (transition != null && mood == ChimpMood.READY) {
        transition.animateFloat(
            initialValue = 1f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(1400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "chimp_breath"
        )
    } else null

    // Pop whenever the mood changes (confused ↔ genius reads as an act swap).
    val pop = remember { Animatable(0.7f) }
    LaunchedEffect(mood) {
        pop.snapTo(0.7f)
        pop.animateTo(
            1f,
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
        )
    }

    // Glow halo color follows the mood; genius takes the round's accent.
    val glow = remember { ColorAnimatable(if (mood == ChimpMood.GENIUS) accentColor else Color(0xFF64748B)) }
    LaunchedEffect(mood, accentColor) {
        val target = when (mood) {
            ChimpMood.GENIUS -> accentColor
            ChimpMood.CONFUSED -> Color(0xFFF87171)
            ChimpMood.THINKING -> Color(0xFF93C5FD)
            ChimpMood.READY -> Color(0xFF64748B)
        }
        glow.animateTo(target, tween(500))
    }

    Box(modifier = modifier.size(112.dp), contentAlignment = Alignment.Center) {
        // Mood halo: cached unit white gradient tinted dynamically during draw with zero Brush allocations.
        Box(
            modifier = Modifier
                .size(112.dp)
                .drawWithCache {
                    val haloBrush = Brush.radialGradient(
                        0.00f to Color.White,
                        0.50f to Color.White.copy(alpha = 0.31f),
                        1.00f to Color.Transparent
                    )
                    onDrawBehind {
                        val c = glow.value
                        drawCircle(
                            brush = haloBrush,
                            alpha = 0.32f,
                            colorFilter = ColorFilter.tint(c)
                        )
                    }
                }
        )

        val faceRes = if (mood == ChimpMood.GENIUS) R.drawable.meme_cool else R.drawable.meme_monkey_shocked
        Image(
            painter = painterResource(id = faceRes),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = if (mood == ChimpMood.CONFUSED) CHIMP_GRAYSCALE_FILTER else null,
            modifier = Modifier
                .size(112.dp)
                .graphicsLayer {
                    val breathScale = breath?.value ?: 1f
                    val faceScale = if (mood == ChimpMood.GENIUS) 1.12f else 1f
                    scaleX = pop.value * breathScale * faceScale
                    scaleY = pop.value * breathScale * faceScale
                    translationY = (bob?.value ?: 0f).dp.toPx()
                    rotationZ = when (mood) {
                        ChimpMood.CONFUSED -> wobble?.value ?: 0f
                        ChimpMood.THINKING -> tilt?.value ?: 0f
                        else -> 0f
                    }
                }
        )

        if (isActive) {
            when (mood) {
                ChimpMood.GENIUS -> {
                    FloatingParticle("✨", durationMs = 900, modifier = Modifier.align(Alignment.TopStart))
                    FloatingParticle("✨", durationMs = 1250, modifier = Modifier.align(Alignment.BottomEnd))
                }
                ChimpMood.CONFUSED -> {
                    FloatingParticle("❓", durationMs = 1100, modifier = Modifier.align(Alignment.TopStart))
                    FloatingParticle("❓", durationMs = 1450, modifier = Modifier.align(Alignment.TopEnd))
                }
                ChimpMood.THINKING -> {
                    FloatingParticle("💭", durationMs = 1800, modifier = Modifier.align(Alignment.TopEnd))
                }
                ChimpMood.READY -> Unit
            }
        }
    }
}

@Composable
private fun ChimpMascot(
    score: Int,
    round: Int,
    gameStarted: Boolean,
    mistakeMade: Boolean,
    accentColor: Color,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val possibleSoFar = (1..round).sumOf { countForRound(it) }
    val ratio = if (gameStarted && possibleSoFar > 0) score.toFloat() / possibleSoFar else 0.5f
    val mood = when {
        !gameStarted -> ChimpMood.READY
        mistakeMade -> ChimpMood.CONFUSED
        round == 1 && score == 0 -> ChimpMood.THINKING
        ratio >= 0.7f -> ChimpMood.GENIUS
        ratio <= 0.35f -> ChimpMood.CONFUSED
        else -> ChimpMood.THINKING
    }
    ChimpMoodPortrait(mood = mood, accentColor = accentColor, isActive = isActive, modifier = modifier)
}

// Small looping glyph (✨ / ❓ / 💭): gentle fade + drift.
@Composable
private fun FloatingParticle(
    glyph: String,
    durationMs: Int,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "particle")
    val pAlpha by transition.animateFloat(
        initialValue = 0.15f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "particle_alpha"
    )
    val pRise by transition.animateFloat(
        initialValue = 5f,
        targetValue = -5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "particle_rise"
    )
    Text(
        text = glyph,
        fontSize = 13.sp,
        modifier = modifier.graphicsLayer {
            alpha = pAlpha
            translationY = pRise.dp.toPx()
        }
    )
}
