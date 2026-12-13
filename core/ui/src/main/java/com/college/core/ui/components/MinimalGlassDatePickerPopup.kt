// Glass Date Picker

package com.college.core.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.college.core.model.UtcIsoDateFormat
import com.college.core.ui.theme.AppTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

// Preallocated Formatters — avoids per-cell SimpleDateFormat and string allocations
private val MONTH_YEAR_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MMMM yyyy", Locale.US).apply {
        timeZone = UtcIsoDateFormat.UTC_ZONE
    }
}

private val WEEKDAY_HEADERS = listOf("S", "M", "T", "W", "T", "F", "S")
private val DAY_LABELS = Array(32) { day -> day.toString() }
private const val MILLIS_PER_DAY = 86_400_000L

// Calendar Grid — filters out weeks completely before minDateUtcMillis
fun buildCalendarWeeksForMonth(
    year: Int,
    monthZeroBased: Int,
    minDateUtcMillis: Long? = null
): List<List<Long?>> {
    val cal = Calendar.getInstance(UtcIsoDateFormat.UTC_ZONE).apply {
        clear()
        set(year, monthZeroBased, 1, 0, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val leadingBlanks = (cal.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY).coerceIn(0, 6)
    val firstDayMillis = cal.timeInMillis
    val slots = ArrayList<Long?>(leadingBlanks + daysInMonth + 6)
    repeat(leadingBlanks) { slots.add(null) }
    for (dayOffset in 0 until daysInMonth) {
        val millis = firstDayMillis + dayOffset * MILLIS_PER_DAY
        slots.add(if (minDateUtcMillis == null || millis >= minDateUtcMillis) millis else null)
    }
    while (slots.size % 7 != 0) {
        slots.add(null)
    }
    return slots.chunked(7).filter { week -> week.any { it != null } }
}

// Date Picker Popup — supports single, long-press multi, and tap-multi without per-cell allocations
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
    tapMultiSelect: Boolean = false,
    graySundays: Boolean = false,
    onSelectDate: (Long) -> Unit = {},
    onConfirmDates: (Set<Long>) -> Unit = {},
    onDismiss: () -> Unit
) {
    // Picker State — clamps initial month to [min, max] so out-of-range dates never open
    val utc = remember { UtcIsoDateFormat.UTC_ZONE }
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

    var isMultiMode by remember(allowMultiSelect, tapMultiSelect, selectedDatesUtcMillis) {
        mutableStateOf(tapMultiSelect || (allowMultiSelect && selectedDatesUtcMillis.size > 1))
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

    val monthBaseMillis = remember(displayYear, displayMonth) {
        Calendar.getInstance(utc).apply {
            clear()
            set(displayYear, displayMonth, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val monthHeader = remember(displayYear, displayMonth) {
        val c = Calendar.getInstance(utc).apply { timeInMillis = monthBaseMillis }
        MONTH_YEAR_FORMAT.get()?.format(c.time).orEmpty()
    }
    val weeks = remember(displayYear, displayMonth, minDateUtcMillis) {
        buildCalendarWeeksForMonth(displayYear, displayMonth, minDateUtcMillis)
    }
    val accent = profileAccentColor()
    val colors = AppTheme.colors
    // Popup Positioning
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
            shape = RoundedCornerShape(28.dp),
            frosted = true,
            backdropBlur = true,
            modifier = Modifier.width(if (anchorWidthDp > 0.dp) anchorWidthDp else 300.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Month Header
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

                // Weekday Row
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

                // Day Grid — derives day number from UTC midnight offset to avoid Calendar per cell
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
                                        val dayNumber = (((dayMillis - monthBaseMillis) / MILLIS_PER_DAY).toInt() + 1).coerceIn(1, 31)
                                        val dayLabel = DAY_LABELS[dayNumber]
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

                // Multi-Select Footer
                if (tapMultiSelect || (allowMultiSelect && isMultiMode)) {
                    GlassDivider()
                    val canConfirm = tapMultiSelect || draftDates.isNotEmpty()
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
                            text = if (tapMultiSelect && draftDates.isEmpty()) "Clear" else "Done",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (canConfirm) accent else colors.textMuted.copy(alpha = 0.4f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    if (canConfirm) {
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
