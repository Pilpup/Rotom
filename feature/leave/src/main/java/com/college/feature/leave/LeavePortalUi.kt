package com.college.feature.leave

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.college.core.network.SessionManager
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.college.core.model.SessionState
import com.college.core.model.UtcIsoDateFormat
import com.college.core.ui.components.GlassDivider
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.formatDepartmentName
import com.college.core.ui.components.glassButtonTransition
import com.college.core.ui.components.oneUiSpringClickable
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.theme.AppTheme
import com.college.feature.leave.network.LeaveApplicationResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// ---------------------------------------------------------------------------
// Timezone-safe date helpers.
//
// Material3's date picker emits UTC-midnight millis, and the wire format is a
// bare calendar date ("YYYY-MM-DD"). Everything here treats those values as
// LOCAL CALENDAR DATES — no default-timezone instantiation, no UTC offset
// shifts — so a range picked on the phone is never off by one day when
// compared against the server's dates.
// ---------------------------------------------------------------------------

// Thread-cached display/timestamp formatters; bare yyyy-MM-dd UTC dates delegate to UtcIsoDateFormat.
private val PRETTY_LEAVE_DATE_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("dd MMM yyyy", Locale.US)
}
private val LEAVE_TS_PATTERNS = listOf(
    "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
    "yyyy-MM-dd'T'HH:mm:ssXXX",
    "yyyy-MM-dd'T'HH:mm:ss"
)
private val LEAVE_TS_PARSERS = object : ThreadLocal<List<SimpleDateFormat>>() {
    override fun initialValue(): List<SimpleDateFormat> = LEAVE_TS_PATTERNS.map { pat ->
        SimpleDateFormat(pat, Locale.US)
    }
}
private val PRETTY_LEAVE_TS_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US)
}
private val LEAVE_MILLI_REGEX = Regex("\\.(\\d{3})\\d*")

// Today's local calendar date projected to UTC-midnight millis — lower bound for selectable leave dates.
fun todayUtcMidnightMillis(): Long {
    val local = Calendar.getInstance()
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
    }.timeInMillis
}

// Builds 7-day calendar weeks for (year, monthZeroBased), hiding all dates before minDateUtcMillis
// and trimming empty leading weeks so the first visible date matches minDateUtcMillis or month start.
internal fun buildCalendarWeeksForMonth(
    year: Int,
    monthZeroBased: Int,
    minDateUtcMillis: Long? = null
): List<List<Long?>> {
    val utc = TimeZone.getTimeZone("UTC")
    val cal = Calendar.getInstance(utc).apply {
        clear()
        set(year, monthZeroBased, 1, 0, 0, 0)
    }
    val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val leadingBlanks = (cal.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY).coerceIn(0, 6)
    val slots = ArrayList<Long?>(leadingBlanks + daysInMonth + 6)
    repeat(leadingBlanks) { slots.add(null) }
    for (day in 1..daysInMonth) {
        cal.set(year, monthZeroBased, day, 0, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val millis = cal.timeInMillis
        slots.add(if (minDateUtcMillis == null || millis >= minDateUtcMillis) millis else null)
    }
    while (slots.size % 7 != 0) {
        slots.add(null)
    }
    return slots.chunked(7).filter { week -> week.any { it != null } }
}

// Parses a wire date ("YYYY-MM-DD") into UTC-midnight millis, or null when
// malformed. Same scheme the picker uses, so comparisons stay exact.
fun parseLeaveDate(raw: String?): Long? = UtcIsoDateFormat.parseMillis(raw)

fun formatLeaveDate(millis: Long?): String = UtcIsoDateFormat.formatMillis(millis)

// Interval intersection between a stored [from,to] and a candidate [from,to].
fun leaveRangesOverlap(aFrom: Long, aTo: Long, bFrom: Long, bTo: Long): Boolean =
    !(aTo < bFrom || aFrom > bTo)

// "2026-11-13" -> "13 Nov 2026" for card display
fun prettyLeaveDate(isoDate: String): String {
    val millis = parseLeaveDate(isoDate) ?: return isoDate
    return PRETTY_LEAVE_DATE_FORMAT.get()?.format(Date(millis)) ?: isoDate
}

// Renders an ISO timestamp from the API as "13 Nov 2026, 9:41 AM". On any
// surprise format the raw text is shown instead of crashing.
fun prettyLeaveTimestamp(iso: String?): String {
    if (iso.isNullOrBlank()) return ""
    val normalized = iso.replace("Z", "+00:00")
    val withMilli = normalized.replace(LEAVE_MILLI_REGEX) { m -> ".${m.groupValues[1]}" }
    val parsers = LEAVE_TS_PARSERS.get().orEmpty()
    for (parser in parsers) {
        try {
            val parsed = parser.parse(withMilli) ?: continue
            return PRETTY_LEAVE_TS_FORMAT.get()?.format(parsed).orEmpty()
        } catch (_: ParseException) {
            // try next pattern
        }
    }
    return normalized.take(16).replace("T", " ")
}

private const val MAX_REASON_LENGTH = 1000
private const val MIN_REASON_LENGTH = 3

// ---------------------------------------------------------------------------
// Leave application form: From/To date selection with chronological validation,
// overlap prevention, and the applicant reason with a live character counter.
// All errors render inline next to the field they belong to.
// ---------------------------------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaveApplicationForm(
    applications: List<LeaveApplicationResponse>,
    isSubmitting: Boolean,
    message: String?,
    onSubmit: (fromDate: String, toDate: String, reason: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var fromMillis by rememberSaveable { mutableStateOf<Long?>(null) }
    var toMillis by rememberSaveable { mutableStateOf<Long?>(null) }
    var showFromPicker by remember { mutableStateOf(false) }
    var showToPicker by remember { mutableStateOf(false) }
    var reason by rememberSaveable { mutableStateOf("") }

    val fromText = formatLeaveDate(fromMillis)
    val toText = formatLeaveDate(toMillis)

    // Overlap prevention against the student's own live (PENDING/APPROVED)
    // requests — mirrors the server-side guard so the error shows before any
    // network round trip.
    val overlapWith: LeaveApplicationResponse? = remember(applications, fromMillis, toMillis) {
        val newFrom = fromMillis
        val newTo = toMillis
        if (newFrom == null || newTo == null) {
            null
        } else {
            applications.firstOrNull { app ->
                (app.status.equals("PENDING", true) || app.status.equals("APPROVED", true)) &&
                        leaveRangesOverlap(
                            aFrom = parseLeaveDate(app.fromDate) ?: return@firstOrNull false,
                            aTo = parseLeaveDate(app.toDate) ?: return@firstOrNull false,
                            bFrom = newFrom,
                            bTo = newTo
                        )
            }
        }
    }

    val reasonTrimmed = reason.trim()
    val reasonError = when {
        reasonTrimmed.isNotEmpty() && reasonTrimmed.length < MIN_REASON_LENGTH ->
            "Reason must be at least $MIN_REASON_LENGTH characters"
        reason.length > MAX_REASON_LENGTH -> "Reason is too long"
        else -> null
    }

    val sessionState by SessionManager.default.state.collectAsState()
    val currentUser = (sessionState as? SessionState.Authenticated)?.user
    val isSemesterPaused = currentUser?.isSemesterPaused() == true

    if (isSemesterPaused) {
        GlassSurface(
            shape = RoundedCornerShape(22.dp),
            modifier = modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 260.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 260.dp)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Semester Ended",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.colors.textPrimary
                )
            }
        }
        return
    }

    val canSubmit = fromMillis != null && toMillis != null &&
            overlapWith == null &&
            reasonTrimmed.length >= MIN_REASON_LENGTH &&
            reason.length <= MAX_REASON_LENGTH &&
            !isSubmitting

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassSurface(
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // --- Date range (From / To) -------------------------------------
                var dateRowWidthPx by remember { mutableIntStateOf(0) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { dateRowWidthPx = it.size.width }
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LeaveDateChip(
                            label = "From",
                            text = if (fromMillis == null) "" else prettyLeaveDate(fromText),
                            onClick = {
                                showToPicker = false
                                showFromPicker = true
                            },
                            modifier = Modifier.weight(1f)
                        )
                        // The To chip stays locked until a From date exists — its
                        // picker's earliest selectable date IS the From date.
                        LeaveDateChip(
                            label = "To",
                            text = if (toMillis == null) "" else prettyLeaveDate(toText),
                            enabled = fromMillis != null,
                            onClick = {
                                showFromPicker = false
                                showToPicker = true
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Minimal glassy calendar pickers anchored directly underneath From/To
                    // so they cover Reason and Submit without hiding the selected From/To chips.
                    if (showFromPicker) {
                        val today = todayUtcMidnightMillis()
                        MinimalGlassDatePickerPopup(
                            anchorWidthPx = dateRowWidthPx,
                            minDateUtcMillis = today,
                            todayUtcMillis = today,
                            selectedDateUtcMillis = fromMillis,
                            onSelectDate = { picked ->
                                fromMillis = picked
                                if (toMillis != null && toMillis!! < picked) toMillis = picked
                                showFromPicker = false
                            },
                            onDismiss = { showFromPicker = false }
                        )
                    }

                    if (showToPicker) {
                        val today = todayUtcMidnightMillis()
                        val minDate = maxOf(today, fromMillis ?: today)
                        MinimalGlassDatePickerPopup(
                            anchorWidthPx = dateRowWidthPx,
                            minDateUtcMillis = minDate,
                            todayUtcMillis = today,
                            selectedDateUtcMillis = toMillis,
                            onSelectDate = { picked ->
                                toMillis = picked
                                showToPicker = false
                            },
                            onDismiss = { showToPicker = false }
                        )
                    }
                }

                // --- Inline overlap error ---------------------------------------
                if (overlapWith != null) {
                    Text(
                        text = "Overlapping with other applications :(",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppTheme.colors.dangerRed
                    )
                }

                // --- Applicant reason (required) ---------------------------------
                GlassSurface(
                    shape = RoundedCornerShape(22.dp),
                    border = if (reasonError != null) {
                        BorderStroke(1.dp, AppTheme.colors.dangerRed.copy(alpha = 0.7f))
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextField(
                        value = reason,
                        onValueChange = { if (it.length <= MAX_REASON_LENGTH) reason = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 160.dp),
                        placeholder = {
                            Text(
                                text = "Reason",
                                color = AppTheme.colors.textSecondary
                            )
                        },
                        isError = reasonError != null,
                        minLines = 6,
                        maxLines = 12,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        colors = TextFieldDefaults.colors(
                            focusedTextColor = AppTheme.colors.textPrimary,
                            unfocusedTextColor = AppTheme.colors.textPrimary,
                            errorTextColor = AppTheme.colors.textPrimary,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            errorContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            errorIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                            focusedPlaceholderColor = AppTheme.colors.textSecondary,
                            unfocusedPlaceholderColor = AppTheme.colors.textSecondary,
                            cursorColor = AppTheme.colors.textPrimary
                        )
                    )
                }
                if (reasonError != null) {
                    Text(
                        text = reasonError,
                        color = AppTheme.colors.dangerRed,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }

                // --- Submission error banner -------------------------------------
                if (!message.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = AppTheme.colors.dangerRedBg,
                        border = BorderStroke(
                            1.dp,
                            AppTheme.colors.dangerRed.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = message,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppTheme.colors.dangerRed,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                // --- Submit -------------------------------------------------------
                GlassGlowButton(
                    onClick = {
                        if (canSubmit) {
                            onSubmit(fromText, toText, reasonTrimmed)
                            reason = ""
                            fromMillis = null
                            toMillis = null
                        }
                    },
                    enabled = canSubmit,
                    fillMaxWidth = true,
                    minHeight = 46.dp,
                    shape = RoundedCornerShape(22.dp),
                    glowColor = if (isSubmitting) AppTheme.colors.accentOrange else profileAccentColor(),
                    glowActive = canSubmit || isSubmitting
                ) {
                    AnimatedContent(
                        targetState = isSubmitting,
                        transitionSpec = glassButtonTransition(),
                        label = "leave_submit_text"
                    ) { submitting ->
                        Text(
                            text = if (submitting) "Submitting…" else "Submit application",
                            fontWeight = FontWeight.SemiBold,
                            color = if (canSubmit || submitting) AppTheme.colors.textPrimary else AppTheme.colors.textMuted
                        )
                    }
                }
            }
        }
    }
}

private val MONTH_YEAR_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MMMM yyyy", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
}

private val DAY_NUMBER_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("d", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
}

private val WEEKDAY_HEADERS = listOf("S", "M", "T", "W", "T", "F", "S")

// Minimal translucent glass date picker supporting optional upper bound,
// gray Sundays, and hold-to-multi-select for batch date picking.
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MinimalGlassDatePickerPopup(
    anchorWidthPx: Int = 0,
    minDateUtcMillis: Long? = null,
    maxDateUtcMillis: Long? = null,
    todayUtcMillis: Long,
    selectedDateUtcMillis: Long? = null,
    selectedDatesUtcMillis: Set<Long> = emptySet(),
    allowMultiSelect: Boolean = false,
    graySundays: Boolean = false,
    onSelectDate: (Long) -> Unit = {},
    onConfirmDates: (Set<Long>) -> Unit = {},
    onDismiss: () -> Unit
) {
    val utc = remember { TimeZone.getTimeZone("UTC") }
    val minCal = remember(minDateUtcMillis) {
        minDateUtcMillis?.let { Calendar.getInstance(utc).apply { timeInMillis = it } }
    }
    val maxCal = remember(maxDateUtcMillis) {
        maxDateUtcMillis?.let { Calendar.getInstance(utc).apply { timeInMillis = it } }
    }
    val minYear = minCal?.get(Calendar.YEAR)
    val minMonth = minCal?.get(Calendar.MONTH)
    val maxYear = maxCal?.get(Calendar.YEAR)
    val maxMonth = maxCal?.get(Calendar.MONTH)

    val initialCal = remember(selectedDateUtcMillis, selectedDatesUtcMillis, minDateUtcMillis, maxDateUtcMillis, todayUtcMillis) {
        var target = selectedDateUtcMillis ?: selectedDatesUtcMillis.firstOrNull() ?: todayUtcMillis
        if (minDateUtcMillis != null && target < minDateUtcMillis) target = minDateUtcMillis
        if (maxDateUtcMillis != null && target > maxDateUtcMillis) target = maxDateUtcMillis
        Calendar.getInstance(utc).apply { timeInMillis = target }
    }
    var displayYear by remember(minDateUtcMillis, maxDateUtcMillis) { mutableIntStateOf(initialCal.get(Calendar.YEAR)) }
    var displayMonth by remember(minDateUtcMillis, maxDateUtcMillis) { mutableIntStateOf(initialCal.get(Calendar.MONTH)) }

    var isMultiMode by remember(allowMultiSelect, selectedDatesUtcMillis) {
        mutableStateOf(allowMultiSelect && selectedDatesUtcMillis.size > 1)
    }
    var draftDates by remember(selectedDateUtcMillis, selectedDatesUtcMillis) {
        mutableStateOf(
            if (selectedDatesUtcMillis.isNotEmpty()) selectedDatesUtcMillis else setOfNotNull(selectedDateUtcMillis)
        )
    }
    val haptic = LocalHapticFeedback.current

    val canGoPrev = minYear == null || minMonth == null ||
        displayYear > minYear || (displayYear == minYear && displayMonth > minMonth)
    val canGoNext = maxYear == null || maxMonth == null ||
        displayYear < maxYear || (displayYear == maxYear && displayMonth < maxMonth)
    val monthHeader = remember(displayYear, displayMonth) {
        val c = Calendar.getInstance(utc).apply {
            clear()
            set(displayYear, displayMonth, 1, 0, 0, 0)
        }
        MONTH_YEAR_FORMAT.get()?.format(c.time).orEmpty()
    }
    val weeks = remember(displayYear, displayMonth, minDateUtcMillis) {
        buildCalendarWeeksForMonth(displayYear, displayMonth, minDateUtcMillis)
    }
    val accent = profileAccentColor()
    val colors = AppTheme.colors
    val density = LocalDensity.current
    val positionProvider = remember(density) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val offsetDownPx = with(density) { 12.dp.roundToPx() }
                val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
                return IntOffset(
                    x = anchorBounds.left,
                    y = (anchorBounds.bottom + offsetDownPx).coerceIn(0, maxY)
                )
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        val anchorWidthDp = with(density) { anchorWidthPx.toDp() }
        GlassSurface(
            shape = RoundedCornerShape(22.dp),
            frosted = true,
            backdropBlur = true,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
            modifier = Modifier.width(if (anchorWidthDp > 0.dp) anchorWidthDp else 300.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Month + navigation arrows (no top title or pencil bar)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = monthHeader,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .oneUiSpringClickable(enabled = canGoPrev, pressScale = 0.88f) {
                                    if (displayMonth == 0) {
                                        displayYear -= 1
                                        displayMonth = 11
                                    } else {
                                        displayMonth -= 1
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "Previous month",
                                tint = if (canGoPrev) colors.textPrimary else colors.textMuted.copy(alpha = 0.35f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .oneUiSpringClickable(enabled = canGoNext, pressScale = 0.88f) {
                                    if (displayMonth == 11) {
                                        displayYear += 1
                                        displayMonth = 0
                                    } else {
                                        displayMonth += 1
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Next month",
                                tint = if (canGoNext) colors.textPrimary else colors.textMuted.copy(alpha = 0.35f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                // Weekday initials aligned to the 7-column grid
                Row(modifier = Modifier.fillMaxWidth()) {
                    WEEKDAY_HEADERS.forEachIndexed { colIdx, dayInitial ->
                        val isSundayHeader = graySundays && colIdx == 0
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = dayInitial,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSundayHeader) colors.textMuted.copy(alpha = 0.45f) else colors.textSecondary
                            )
                        }
                    }
                }

                // Calendar rows
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    weeks.forEach { week ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            week.forEachIndexed { colIdx, dayMillis ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (dayMillis != null) {
                                        val isEnabled = (minDateUtcMillis == null || dayMillis >= minDateUtcMillis) &&
                                            (maxDateUtcMillis == null || dayMillis <= maxDateUtcMillis)
                                        val isSunday = graySundays && colIdx == 0
                                        val isSelected = if (isMultiMode) {
                                            dayMillis in draftDates
                                        } else {
                                            selectedDateUtcMillis == dayMillis || dayMillis in draftDates
                                        }
                                        val isToday = dayMillis == todayUtcMillis
                                        val dayLabel = DAY_NUMBER_FORMAT.get()?.format(Date(dayMillis)).orEmpty()
                                        val cellInteraction = remember { MutableInteractionSource() }

                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .then(
                                                    if (isEnabled) {
                                                        Modifier.combinedClickable(
                                                            interactionSource = cellInteraction,
                                                            indication = null,
                                                            onClick = {
                                                                if (isMultiMode) {
                                                                    draftDates = if (dayMillis in draftDates) {
                                                                        draftDates - dayMillis
                                                                    } else {
                                                                        draftDates + dayMillis
                                                                    }
                                                                } else {
                                                                    onSelectDate(dayMillis)
                                                                }
                                                            },
                                                            onLongClick = if (allowMultiSelect) {
                                                                {
                                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                    if (!isMultiMode) {
                                                                        isMultiMode = true
                                                                        draftDates = setOf(dayMillis)
                                                                    } else {
                                                                        draftDates = if (dayMillis in draftDates) {
                                                                            draftDates - dayMillis
                                                                        } else {
                                                                            draftDates + dayMillis
                                                                        }
                                                                    }
                                                                }
                                                            } else null
                                                        )
                                                    } else {
                                                        Modifier
                                                    }
                                                )
                                                .then(
                                                    when {
                                                        isSelected -> Modifier
                                                            .background(accent.copy(alpha = 0.32f), CircleShape)
                                                            .border(1.dp, accent.copy(alpha = 0.85f), CircleShape)
                                                        isToday -> Modifier
                                                            .border(1.dp, Color.White.copy(alpha = 0.34f), CircleShape)
                                                        else -> Modifier
                                                    }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = dayLabel,
                                                fontSize = 14.sp,
                                                fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium,
                                                color = when {
                                                    !isEnabled -> colors.textMuted.copy(alpha = 0.25f)
                                                    isSelected -> colors.textPrimary
                                                    isSunday -> colors.textMuted.copy(alpha = 0.45f)
                                                    else -> colors.textPrimary
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (allowMultiSelect && isMultiMode) {
                    GlassDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${draftDates.size} selected",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.textSecondary
                        )
                        Text(
                            text = "Done",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (draftDates.isNotEmpty()) accent else colors.textMuted.copy(alpha = 0.4f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    if (draftDates.isNotEmpty()) {
                                        Modifier.clickable { onConfirmDates(draftDates) }
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

// A tappable date chip in the form ("From" / "To")
@Composable
private fun LeaveDateChip(
    label: String,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    GlassSurface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(22.dp),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            val hasDate = text.isNotBlank()
            Text(
                text = if (hasDate) text else label,
                fontSize = 15.sp,
                fontWeight = if (hasDate) FontWeight.SemiBold else FontWeight.Medium,
                color = when {
                    hasDate && enabled -> AppTheme.colors.textPrimary
                    hasDate -> AppTheme.colors.textMuted
                    else -> AppTheme.colors.textSecondary
                },
                textAlign = TextAlign.Center
            )
        }
    }
}

// Coordinates hold-and-drag-to-top cancellation for pending leave application cards.
@Stable
internal class LeaveHistoryDragState(
    val overlayScope: CoroutineScope
) {
    var floatingApp by mutableStateOf<LeaveApplicationResponse?>(null)
    var isDraggingCard by mutableStateOf(false)
    var inDropZone by mutableStateOf(false)
    var cardTopLeftInRoot by mutableStateOf(Offset.Zero)
    var cardSize by mutableStateOf(IntSize.Zero)
    val dragOffset: Animatable<Offset, AnimationVector2D> = Animatable(Offset.Zero, Offset.VectorConverter)
    val dismissProgress: Animatable<Float, AnimationVector1D> = Animatable(0f)
    var dismissedCardIds by mutableStateOf<Set<String>>(emptySet())
}

private class CardLayoutBounds {
    var posInRoot: Offset = Offset.Zero
    var size: IntSize = IntSize.Zero
}

internal fun sortLeaveHistoryApplications(
    applications: List<LeaveApplicationResponse>
): List<LeaveApplicationResponse> = applications.sortedWith(
    compareBy<LeaveApplicationResponse> {
        if (it.status.equals("PENDING", ignoreCase = true)) 0 else 1
    }.thenByDescending { it.createdAt ?: "" }
)

// ---------------------------------------------------------------------------
// Leave history: list of applications with expandable status/feedback, and
// hold-to-drag-to-top cancellation/deletion from the database.
// ---------------------------------------------------------------------------
@Composable
internal fun LeaveHistoryTracker(
    applications: List<LeaveApplicationResponse>,
    isLoading: Boolean,
    isCancelling: Boolean,
    onCancel: (String) -> Unit,
    dragState: LeaveHistoryDragState,
    dropZoneCenterY: Float,
    modifier: Modifier = Modifier
) {
    // Pending applications always stay on top, newest first within each group
    val ordered = remember(applications) {
        sortLeaveHistoryApplications(applications)
    }

    val animScope = rememberCoroutineScope()
    var latestOrdered by remember { mutableStateOf(ordered) }
    latestOrdered = ordered

    var renderedItems by remember { mutableStateOf(ordered) }
    var initialized by remember { mutableStateOf(false) }
    val enteringIds = remember { mutableStateMapOf<String, Boolean>() }
    val exitingIds = remember { mutableStateMapOf<String, Boolean>() }
    val exitingHiddenIds = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(ordered, isLoading) {
        if (isLoading && ordered.isEmpty()) return@LaunchedEffect

        if (!initialized) {
            renderedItems = ordered
            initialized = true
            return@LaunchedEffect
        }

        val currentIds = ordered.map { it.id }.toSet()
        val prevIds = renderedItems.map { it.id }.toSet()
        val addedIds = currentIds - prevIds
        val removedIds = prevIds - currentIds - exitingIds.keys

        // Keep cancelled items in their old index briefly so their slot collapses smoothly.
        val merged = ordered.toMutableList()
        for (oldIdx in renderedItems.indices) {
            val oldItem = renderedItems[oldIdx]
            val id = oldItem.id
            if (id in removedIds || id in exitingIds) {
                if (merged.none { it.id == id }) {
                    merged.add(oldIdx.coerceAtMost(merged.size), oldItem)
                }
            }
        }

        addedIds.forEach { id ->
            exitingIds.remove(id)
            exitingHiddenIds.remove(id)
            enteringIds[id] = false
        }

        removedIds.forEach { id ->
            exitingIds[id] = true
            if (id in dragState.dismissedCardIds || dragState.floatingApp?.id == id) {
                exitingHiddenIds[id] = true
            }
            animScope.launch {
                delay(280L)
                exitingIds.remove(id)
                exitingHiddenIds.remove(id)
                if (latestOrdered.none { it.id == id }) {
                    renderedItems = renderedItems.filterNot { it.id == id }
                }
            }
        }

        renderedItems = merged

        if (addedIds.isNotEmpty()) {
            animScope.launch {
                withFrameNanos { }
                addedIds.forEach { id -> enteringIds[id] = true }
                delay(320L)
                addedIds.forEach { id -> enteringIds.remove(id) }
            }
        }
    }

    val showSkeleton = isLoading && ordered.isEmpty() && exitingIds.isEmpty()
    val hasListItems = renderedItems.isNotEmpty() || exitingIds.isNotEmpty()
    val showSection = showSkeleton || hasListItems

    AnimatedVisibility(
        visible = showSection,
        enter = expandVertically(
            animationSpec = tween(220, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Top,
            clip = false
        ) + fadeIn(tween(180)),
        exit = shrinkVertically(
            animationSpec = tween(220, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top,
            clip = false
        ) + fadeOut(tween(150))
    ) {
        Column(modifier = modifier) {
            Text(
                text = "My applications",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.colors.textPrimary
            )

            if (showSkeleton) {
                repeat(3) {
                    Spacer(modifier = Modifier.height(10.dp))
                    LeaveSkeletonCard()
                }
            } else {
                renderedItems.forEach { app ->
                    key(app.id) {
                        val isExiting = exitingIds.containsKey(app.id)
                        val isEnteringVisible = enteringIds[app.id] ?: true
                        val itemVisible = isEnteringVisible && !isExiting

                        AnimatedVisibility(
                            visible = itemVisible,
                            enter = expandVertically(
                                animationSpec = spring(
                                    dampingRatio = 0.84f,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                expandFrom = Alignment.Top,
                                clip = false
                            ) + scaleIn(
                                initialScale = 0.94f,
                                animationSpec = spring(
                                    dampingRatio = 0.78f,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ) + fadeIn(tween(220, easing = FastOutSlowInEasing)),
                            exit = shrinkVertically(
                                animationSpec = tween(260, easing = FastOutSlowInEasing),
                                shrinkTowards = Alignment.Top,
                                clip = false
                            ) + fadeOut(tween(140))
                        ) {
                            Box(modifier = Modifier.padding(top = 10.dp)) {
                                LeaveHistoryCard(
                                    app = app,
                                    isCancelling = isCancelling,
                                    hideSlot = exitingHiddenIds.containsKey(app.id),
                                    dragState = dragState,
                                    dropZoneCenterY = dropZoneCenterY,
                                    onCancel = { onCancel(app.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// One history entry: date range, status badge, applicant reason, and expandable
// reviewer feedback. Only pending cards can be held and dragged to the top edge to cancel.
@Composable
private fun LeaveHistoryCard(
    app: LeaveApplicationResponse,
    isCancelling: Boolean,
    hideSlot: Boolean,
    dragState: LeaveHistoryDragState,
    dropZoneCenterY: Float,
    onCancel: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val isPending = app.status.equals("PENDING", ignoreCase = true)
    val canDragCancel = isPending && !isCancelling
    val bounds = remember { CardLayoutBounds() }
    val isDetached = dragState.floatingApp?.id == app.id || app.id in dragState.dismissedCardIds || hideSlot

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                bounds.posInRoot = coords.positionInRoot()
                bounds.size = coords.size
            }
            .pointerInput(app.id, canDragCancel, dropZoneCenterY) {
                if (!canDragCancel) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (dragState.floatingApp != null) return@awaitEachGesture

                    val holdMs = 260L
                    val maxPreHoldSlopPx = 12.dp.toPx()
                    val minUpwardTravelPx = 48.dp.toPx()
                    val startTimeMs = System.currentTimeMillis()
                    var aborted = false

                    while (System.currentTimeMillis() - startTimeMs < holdMs) {
                        val remainingMs = (holdMs - (System.currentTimeMillis() - startTimeMs)).coerceAtLeast(1L)
                        val event = withTimeoutOrNull(remainingMs) { awaitPointerEvent(PointerEventPass.Initial) } ?: break
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            aborted = true
                            break
                        }
                        if ((change.position - down.position).getDistance() > maxPreHoldSlopPx) {
                            aborted = true
                            break
                        }
                    }

                    if (aborted || dragState.floatingApp != null) return@awaitEachGesture

                    down.consume()
                    dragState.cardTopLeftInRoot = bounds.posInRoot
                    dragState.cardSize = bounds.size
                    dragState.floatingApp = app
                    dragState.isDraggingCard = true
                    dragState.inDropZone = false
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)

                    var currentDrag = Offset.Zero
                    val startCenterY = bounds.posInRoot.y + bounds.size.height * 0.5f

                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val delta = change.positionChange()
                            change.consume()
                            if (delta != Offset.Zero) {
                                currentDrag = Offset(
                                    x = (currentDrag.x + delta.x).coerceIn(-180f, 180f),
                                    y = currentDrag.y + delta.y
                                )
                                val targetDrag = currentDrag
                                dragState.overlayScope.launch { dragState.dragOffset.snapTo(targetDrag) }

                                val currentCenterY = startCenterY + targetDrag.y
                                val inside = currentCenterY <= dropZoneCenterY && targetDrag.y <= -minUpwardTravelPx
                                if (inside != dragState.inDropZone) {
                                    dragState.inDropZone = inside
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                        }
                    } finally {
                        val shouldCancel = dragState.inDropZone
                        dragState.isDraggingCard = false
                        dragState.inDropZone = false
                        if (shouldCancel) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            dragState.dismissedCardIds = dragState.dismissedCardIds + app.id
                            onCancel()
                            dragState.overlayScope.launch {
                                try {
                                    dragState.dismissProgress.snapTo(0f)
                                    dragState.dismissProgress.animateTo(
                                        targetValue = 1f,
                                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                                    )
                                } finally {
                                    if (dragState.floatingApp?.id == app.id) {
                                        dragState.floatingApp = null
                                        dragState.dragOffset.snapTo(Offset.Zero)
                                        dragState.dismissProgress.snapTo(0f)
                                    }
                                    delay(100L)
                                    dragState.dismissedCardIds = dragState.dismissedCardIds - app.id
                                }
                            }
                        } else {
                            dragState.overlayScope.launch {
                                try {
                                    dragState.dragOffset.animateTo(
                                        targetValue = Offset.Zero,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                            stiffness = Spring.StiffnessMedium
                                        )
                                    )
                                } finally {
                                    if (dragState.floatingApp?.id == app.id) {
                                        dragState.floatingApp = null
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .alpha(if (isDetached) 0f else 1f)
    ) {
        LeaveHistoryCardContent(app = app)
    }
}

@Composable
internal fun LeaveHistoryCardContent(
    app: LeaveApplicationResponse,
    modifier: Modifier = Modifier,
    interactive: Boolean = true
) {
    var detailsExpanded by remember(app.id) { mutableStateOf(false) }
    var feedbackExpanded by remember(app.id) { mutableStateOf(false) }
    val hasFeedback = !app.reviewComment.isNullOrBlank()
    val hasExpandableDetails = app.reason.isNotBlank() || hasFeedback
    val isRejected = app.status.equals("REJECTED", true)
    val statusAccent = when (app.status.uppercase(Locale.US)) {
        "APPROVED" -> AppTheme.colors.successGreen
        "REJECTED" -> AppTheme.colors.dangerRed
        else -> AppTheme.colors.warningAmber
    }

    GlassSurface(
        shape = RoundedCornerShape(22.dp),
        onClick = if (interactive) {
            { detailsExpanded = !detailsExpanded }
        } else null,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    if (size.width <= 0f || size.height <= 0f) return@drawBehind
                    drawRect(color = statusAccent.copy(alpha = 0.045f))
                    withTransform({
                        translate(left = size.width * 0.90f, top = size.height * 0.50f)
                        scale(scaleX = size.width * 0.78f, scaleY = size.height * 1.25f, pivot = Offset.Zero)
                    }) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                0.00f to statusAccent.copy(alpha = 0.34f),
                                0.55f to statusAccent.copy(alpha = 0.14f),
                                1.00f to Color.Transparent,
                                center = Offset.Zero,
                                radius = 1f
                            ),
                            radius = 1f,
                            center = Offset.Zero
                        )
                    }
                }
                .padding(16.dp)
        ) {
            // Header: date range with status badge and expand chevron
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (app.fromDate == app.toDate) prettyLeaveDate(app.fromDate)
                    else "${prettyLeaveDate(app.fromDate)} → ${prettyLeaveDate(app.toDate)}",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                AnimatedVisibility(
                    visible = detailsExpanded,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(120))
                ) {
                    LeaveStatusBadge(app.status)
                }
                if (interactive) {
                    Icon(
                        imageVector = if (detailsExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = if (detailsExpanded) "Collapse details" else "Expand details",
                        tint = AppTheme.colors.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Reason and optional reviewer feedback reveal only when the application is pressed
            AnimatedVisibility(
                visible = detailsExpanded && hasExpandableDetails,
                enter = expandVertically(tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(140))
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Spacer(modifier = Modifier.height(0.dp))
                    GlassDivider()

                    if (app.reason.isNotBlank()) {
                        Text(
                            text = app.reason,
                            fontSize = 13.5.sp,
                            color = AppTheme.colors.textSecondary
                        )
                    }

                    if (hasFeedback) {
                        val feedbackShape = RoundedCornerShape(16.dp)
                        val feedbackModifier = Modifier.fillMaxWidth()
                        val feedbackContent: @Composable ColumnScope.() -> Unit = {
                            if (!isRejected) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "HOD feedback",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AppTheme.colors.textSecondary
                                    )
                                    Spacer(modifier = Modifier.weight(1f))
                                    Text(
                                        text = if (feedbackExpanded) "Show less" else "Show full feedback",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = AppTheme.colors.primaryPurple
                                    )
                                }
                            }
                            Text(
                                text = app.reviewComment.orEmpty(),
                                fontSize = 13.5.sp,
                                fontWeight = if (isRejected) FontWeight.Medium else FontWeight.Normal,
                                color = if (isRejected) Color.White else AppTheme.colors.textPrimary,
                                maxLines = if (feedbackExpanded) Int.MAX_VALUE else 2
                            )
                            AnimatedVisibility(
                                visible = feedbackExpanded,
                                enter = expandVertically(tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                                exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(140))
                            ) {
                                val reviewerLine = remember(app.reviewerName, app.reviewedAt) {
                                    buildString {
                                        val reviewer = app.reviewerName
                                        if (!reviewer.isNullOrBlank()) append("— $reviewer")
                                        val reviewed = prettyLeaveTimestamp(app.reviewedAt)
                                        if (reviewed.isNotBlank()) {
                                            if (isNotBlank()) append(" · ")
                                            append(reviewed)
                                        }
                                    }
                                }
                                Text(
                                    text = reviewerLine,
                                    fontSize = 11.sp,
                                    color = if (isRejected) Color.White.copy(alpha = 0.72f) else AppTheme.colors.textMuted
                                )
                            }
                        }

                        if (isRejected) {
                            val danger = AppTheme.colors.dangerRed
                            GlassSurface(
                                shape = feedbackShape,
                                nested = true,
                                onClick = { feedbackExpanded = !feedbackExpanded },
                                modifier = feedbackModifier
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .drawBehind {
                                            if (size.width <= 0f || size.height <= 0f) return@drawBehind
                                            drawRect(color = danger.copy(alpha = 0.045f))
                                            withTransform({
                                                translate(left = size.width * 0.90f, top = size.height * 0.50f)
                                                scale(scaleX = size.width * 0.78f, scaleY = size.height * 1.25f, pivot = Offset.Zero)
                                            }) {
                                                drawCircle(
                                                    brush = Brush.radialGradient(
                                                        0.00f to danger.copy(alpha = 0.34f),
                                                        0.55f to danger.copy(alpha = 0.14f),
                                                        1.00f to Color.Transparent,
                                                        center = Offset.Zero,
                                                        radius = 1f
                                                    ),
                                                    radius = 1f,
                                                    center = Offset.Zero
                                                )
                                            }
                                        }
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    content = feedbackContent
                                )
                            }
                        } else {
                            GlassSurface(
                                shape = feedbackShape,
                                nested = true,
                                onClick = { feedbackExpanded = !feedbackExpanded },
                                modifier = feedbackModifier
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    content = feedbackContent
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// Clean plain-text status matching HOD Leave Approvals styling across the entire leave flow
@Composable
internal fun LeaveStatusBadge(status: String) {
    val upper = status.uppercase(Locale.US)
    val (label, tone) = when (upper) {
        "PENDING" -> "Pending" to AppTheme.colors.warningAmber
        "APPROVED" -> "Approved" to AppTheme.colors.successGreen
        "REJECTED" -> "Rejected" to AppTheme.colors.dangerRed
        else -> upper.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) } to AppTheme.colors.textMuted
    }
    Text(
        text = label,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = tone
    )
}

// Pulsing glassy placeholder card shown while history loads
@Composable
private fun LeaveSkeletonCard() {
    val transition = rememberInfiniteTransition(label = "leave_skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.30f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "leave_skeleton_alpha"
    )
    GlassSurface(
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.5f)
                    .height(14.dp)
                    .alpha(alpha)
                    .background(AppTheme.colors.textSecondary.copy(alpha = 0.25f), RoundedCornerShape(7.dp))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.8f)
                    .height(12.dp)
                    .alpha(alpha)
                    .background(AppTheme.colors.textSecondary.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .alpha(alpha)
                    .background(AppTheme.colors.textSecondary.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
            )
        }
    }
}

private const val DEFAULT_COLLEGE_NAME = "Institute of Technology Gopeshwar"
private val SHORT_DAY_MONTH_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("d MMM", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
}
private val SHORT_DAY_MONTH_YEAR_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("d MMM yyyy", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
}

private fun formatSingleLetterDate(millis: Long, fallbackIso: String): String =
    SHORT_DAY_MONTH_YEAR_FORMAT.get()?.format(Date(millis)) ?: prettyLeaveDate(fallbackIso)

// Formats a smart natural-language leave duration from student's From/To ISO dates.
internal fun formatSmartLeaveSpan(fromIso: String, toIso: String): String {
    val fromMs = parseLeaveDate(fromIso)
    val toMs = parseLeaveDate(toIso)
    if (fromMs == null || toMs == null || toMs < fromMs) {
        return if (fromIso == toIso) "on ${prettyLeaveDate(fromIso)}"
        else "from ${prettyLeaveDate(fromIso)} to ${prettyLeaveDate(toIso)}"
    }
    val days = (((toMs - fromMs) / 86_400_000L).toInt() + 1).coerceAtLeast(1)
    if (days == 1 || fromIso == toIso) {
        return "for 1 day on ${formatSingleLetterDate(fromMs, fromIso)}"
    }
    val utc = TimeZone.getTimeZone("UTC")
    val cFrom = Calendar.getInstance(utc).apply { timeInMillis = fromMs }
    val cTo = Calendar.getInstance(utc).apply { timeInMillis = toMs }
    val sameYear = cFrom.get(Calendar.YEAR) == cTo.get(Calendar.YEAR)
    val sameMonth = sameYear && cFrom.get(Calendar.MONTH) == cTo.get(Calendar.MONTH)
    val span = when {
        sameMonth -> "${cFrom.get(Calendar.DAY_OF_MONTH)} to ${formatSingleLetterDate(toMs, toIso)}"
        sameYear -> {
            val shortStart = SHORT_DAY_MONTH_FORMAT.get()?.format(Date(fromMs)) ?: prettyLeaveDate(fromIso)
            "$shortStart to ${formatSingleLetterDate(toMs, toIso)}"
        }
        else -> "${formatSingleLetterDate(fromMs, fromIso)} to ${formatSingleLetterDate(toMs, toIso)}"
    }
    return "for $days days from $span"
}

// Composes a formal natural-language leave body with the student's reason on its own line,
// followed cleanly on a new line by the leave request sentence without manual mid-sentence breaks.
internal fun formatSmartLeaveLetterBody(reason: String, fromIso: String, toIso: String): String {
    val span = formatSmartLeaveSpan(fromIso, toIso)
    val cleanedReason = reason.trim().let { raw ->
        if (raw.isEmpty()) ""
        else {
            val capped = raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            if (capped.last() in charArrayOf('.', '!', '?')) capped else "$capped."
        }
    }
    val requestLine = "I request you to please grant me leave $span."
    return if (cleanedReason.isEmpty()) requestLine else "$cleanedReason\n$requestLine"
}

// Binds the date range portion ("<first> to <second>") with non-breaking spaces for display
// so soft wrapping never tears between the first date and "to <second>".
private fun formatDisplayLetterBody(reason: String, fromIso: String, toIso: String): String {
    val raw = formatSmartLeaveLetterBody(reason, fromIso, toIso)
    val idx = raw.lastIndexOf(" from ")
    if (idx < 0) return raw
    val prefix = raw.substring(0, idx + 6)
    val dateRange = raw.substring(idx + 6).replace(' ', '\u00A0')
    return prefix + dateRange
}

// Derives student's year label ("1st Year".."4th Year") from semester (or fallback 2-digit admission prefix).
internal fun formatStudentYearLabel(semester: Int?, rollNumber: String? = null): String? {
    val yearNumber = when {
        semester != null && semester >= 1 -> (semester + 1) / 2
        else -> {
            val digits = rollNumber?.trim().orEmpty()
            val admitYearTwoDigit = if (digits.length >= 10 && digits.all { it.isDigit() }) {
                digits.take(2).toIntOrNull()
            } else null
            if (admitYearTwoDigit != null) {
                val nowYearTwoDigit = Calendar.getInstance().get(Calendar.YEAR) % 100
                (nowYearTwoDigit - admitYearTwoDigit + 1).takeIf { it in 1..6 }
            } else null
        }
    } ?: return null
    return when (yearNumber) {
        1 -> "1st Year"
        2 -> "2nd Year"
        3 -> "3rd Year"
        else -> "${yearNumber}th Year"
    }
}

// ---------------------------------------------------------------------------
// HOD review modal styled as a clean formal leave application letter.
// Pressing Approve submits immediately; pressing Reject reveals the required
// feedback box without repeating any letter fields twice.
// ---------------------------------------------------------------------------
@Composable
fun LeaveReviewDialog(
    app: LeaveApplicationResponse,
    isReviewing: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (decision: String, comment: String?) -> Unit
) {
    var showRejectFeedback by remember(app.id) { mutableStateOf(false) }
    var comment by remember(app.id) { mutableStateOf("") }

    val commentTrimmed = comment.trim()
    val canConfirmReject = !isReviewing && commentTrimmed.isNotEmpty()
    val isPendingReviewable = app.canReview && app.status.equals("PENDING", ignoreCase = true)
    val isDark = AppTheme.colors.isDark
    val colors = AppTheme.colors
    val accent = profileAccentColor()

    val letterBody = remember(app.reason, app.fromDate, app.toDate) {
        formatDisplayLetterBody(app.reason, app.fromDate, app.toDate)
    }
    val yearLabel = remember(app.studentSemester, app.studentRoll) {
        formatStudentYearLabel(app.studentSemester, app.studentRoll)
    }
    val branchLabel = remember(app.department, app.studentProgram) {
        val formattedDept = formatDepartmentName(app.department)
        when {
            formattedDept.isNotBlank() && app.studentProgram.equals("BCA", ignoreCase = true) -> "BCA"
            formattedDept.isNotBlank() -> formattedDept
            !app.studentProgram.isNullOrBlank() -> app.studentProgram
            else -> ""
        }
    }
    val yearBranchLine = remember(yearLabel, branchLabel) {
        listOfNotNull(
            yearLabel?.takeIf { it.isNotBlank() },
            branchLabel.takeIf { it.isNotBlank() }
        ).joinToString(", ")
    }

    Dialog(
        onDismissRequest = { if (!isReviewing) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0.32f)
        }

        // Fixed full-screen overlay inside the Dialog window prevents Android's WindowManager
        // from synchronously resizing/re-centering the OS window surface during expand/collapse.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (!isReviewing) onDismiss()
                },
            contentAlignment = Alignment.Center
        ) {
            GlassSurface(
                shape = RoundedCornerShape(22.dp),
                frosted = true,
                backdropBlur = true,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isDark) Color(0xFF0A0E1A).copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.22f))
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                // Formal recipient salutation (clean white lettering throughout)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "To,",
                        fontSize = 14.5.sp,
                        color = Color.White
                    )
                    Text(
                        text = "The Head of Department,",
                        fontSize = 14.5.sp,
                        color = Color.White
                    )
                    Text(
                        text = SessionManager.default.currentUser?.collegeName?.takeIf { it.isNotBlank() }
                            ?: "Head of Department Portal",
                        fontSize = 14.5.sp,
                        color = Color.White
                    )
                }

                // Letter body (reason followed smartly by From/To dates)
                Text(
                    text = letterBody,
                    fontSize = 14.5.sp,
                    lineHeight = 21.sp,
                    color = Color.White
                )

                // Student sign-off
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Thank you,",
                        fontSize = 14.5.sp,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = app.studentName?.takeIf { it.isNotBlank() } ?: "Student",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    if (!app.studentRoll.isNullOrBlank()) {
                        Text(
                            text = app.studentRoll,
                            fontSize = 14.sp,
                            color = Color.White
                        )
                    }
                    if (yearBranchLine.isNotBlank()) {
                        Text(
                            text = yearBranchLine,
                            fontSize = 14.sp,
                            color = Color.White
                        )
                    }
                }

                if (isPendingReviewable) {
                    GlassDivider()

                    // Defer clearing input until after collapse completes so text doesn't jump mid-exit
                    LaunchedEffect(showRejectFeedback) {
                        if (!showRejectFeedback && comment.isNotEmpty()) {
                            delay(220)
                            if (!showRejectFeedback) comment = ""
                        }
                    }

                    AnimatedVisibility(
                        visible = showRejectFeedback,
                        enter = expandVertically(
                            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                        ) + fadeIn(
                            animationSpec = tween(durationMillis = 180, delayMillis = 40, easing = FastOutSlowInEasing)
                        ),
                        exit = shrinkVertically(
                            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
                        ) + fadeOut(
                            animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing)
                        )
                    ) {
                        OutlinedTextField(
                            value = comment,
                            onValueChange = { if (it.length <= 500) comment = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            shape = RoundedCornerShape(22.dp),
                            label = { Text("Reason") },
                            minLines = 2,
                            maxLines = 4,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedContainerColor = Color.White.copy(alpha = 0.08f),
                                unfocusedContainerColor = Color.White.copy(alpha = 0.04f),
                                focusedBorderColor = Color.White.copy(alpha = 0.45f),
                                unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
                                focusedLabelColor = Color.White,
                                unfocusedLabelColor = colors.textSecondary,
                                cursorColor = Color.White
                            )
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 76.dp)
                                .height(44.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .clickable(enabled = !isReviewing) {
                                    showRejectFeedback = !showRejectFeedback
                                }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedContent(
                                targetState = showRejectFeedback,
                                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                                label = "leave_secondary_action_text"
                            ) { rejecting ->
                                Text(
                                    text = if (rejecting) "Back" else "Reject",
                                    fontSize = 15.sp,
                                    fontWeight = if (rejecting) FontWeight.Medium else FontWeight.SemiBold,
                                    color = if (rejecting) Color.White.copy(alpha = 0.85f) else colors.dangerRed
                                )
                            }
                        }

                        // Single shared GlassGlowButton instance so glow, color & label crossfade in place without snapping
                        GlassGlowButton(
                            onClick = {
                                if (showRejectFeedback) {
                                    onConfirm("REJECTED", commentTrimmed)
                                } else {
                                    onConfirm("APPROVED", null)
                                }
                            },
                            enabled = if (showRejectFeedback) canConfirmReject else !isReviewing,
                            minWidth = 116.dp,
                            minHeight = 44.dp,
                            shape = RoundedCornerShape(22.dp),
                            glowColor = if (showRejectFeedback) colors.dangerRed else accent,
                            glowActive = if (showRejectFeedback) (canConfirmReject || isReviewing) else true,
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp)
                        ) {
                            AnimatedContent(
                                targetState = Pair(isReviewing, showRejectFeedback),
                                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                                label = "leave_primary_action_btn"
                            ) { (reviewing, rejecting) ->
                                if (reviewing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = if (rejecting) colors.dangerRed else accent,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    val enabled = if (rejecting) canConfirmReject else true
                                    Text(
                                        text = if (rejecting) "Reject" else "Approve",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (enabled) Color.White else colors.textMuted,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }
                } else {
                    GlassDivider()
                    val decidedUpper = app.status.uppercase(Locale.US)
                    val (decidedLabel, decidedColor) = when (decidedUpper) {
                        "APPROVED" -> "Approved" to colors.successGreen
                        "REJECTED" -> "Rejected" to colors.dangerRed
                        else -> decidedUpper.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) } to colors.textSecondary
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = decidedLabel,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = decidedColor
                        )
                        if (!app.reviewComment.isNullOrBlank()) {
                            Text(
                                text = app.reviewComment,
                                fontSize = 13.sp,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }
        }
    }
}
