package com.college.feature.leave

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PictureAsPdf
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.FileProvider
import com.college.core.network.NetworkClient
import com.college.core.network.ServerConfigManager
import com.college.core.network.SessionManager
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.college.core.model.SessionState
import com.college.core.model.UtcIsoDateFormat
import com.college.core.ui.components.DialogDimEffect
import com.college.core.ui.components.GlassDivider
import com.college.core.ui.components.GlassGlowButton
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.HoldDragController
import com.college.core.ui.components.MinimalGlassDatePickerPopup
import com.college.core.ui.components.SemesterEndedIsland
import com.college.core.ui.components.formatDepartmentName
import com.college.core.ui.components.glassButtonTransition
import com.college.core.ui.components.oneUiSpringClickable
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.theme.AppTheme
import com.college.feature.leave.network.LeaveApplicationResponse
import com.college.feature.leave.network.LeaveAttachmentDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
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
fun todayUtcMidnightMillis(): Long = UtcIsoDateFormat.todayUtcMidnightMillis()

// Builds 7-day calendar weeks for (year, monthZeroBased), filtering dates before minDateUtcMillis.
internal fun buildCalendarWeeksForMonth(
    year: Int,
    monthZeroBased: Int,
    minDateUtcMillis: Long? = null
): List<List<Long?>> = com.college.core.ui.components.buildCalendarWeeksForMonth(
    year = year,
    monthZeroBased = monthZeroBased,
    minDateUtcMillis = minDateUtcMillis
)

// Parses a wire date ("YYYY-MM-DD") into UTC-midnight millis, or null when malformed.
fun parseLeaveDate(raw: String?): Long? = UtcIsoDateFormat.parseMillis(raw)

fun formatLeaveDate(millis: Long?): String = UtcIsoDateFormat.formatMillis(millis)

// Interval intersection between a stored [from,to] and a candidate [from,to].
fun leaveRangesOverlap(aFrom: Long, aTo: Long, bFrom: Long, bTo: Long): Boolean =
    UtcIsoDateFormat.rangesOverlap(aFrom, aTo, bFrom, bTo)

// "2026-11-13" -> "13 Nov 2026" for card display
fun prettyLeaveDate(isoDate: String): String = UtcIsoDateFormat.prettyDate(isoDate)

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
internal const val MAX_LEAVE_ATTACHMENT_BYTES = 1_000_000
private const val MILLIS_PER_DAY = 86_400_000L

private fun effectiveLeaveMillisSet(app: LeaveApplicationResponse): Set<Long> {
    val discrete = app.selectedDates?.mapNotNull(::parseLeaveDate)?.toSet()
    if (!discrete.isNullOrEmpty()) return discrete
    val start = parseLeaveDate(app.fromDate) ?: return emptySet()
    val end = parseLeaveDate(app.toDate) ?: return setOf(start)
    if (end < start) return setOf(start)
    val result = LinkedHashSet<Long>()
    var cur = start
    while (cur <= end) {
        result.add(cur)
        cur += MILLIS_PER_DAY
    }
    return result
}

private fun areConsecutiveUtcMillis(sortedMillis: List<Long>): Boolean {
    if (sortedMillis.size <= 1) return true
    for (i in 1 until sortedMillis.size) {
        if (sortedMillis[i] - sortedMillis[i - 1] != MILLIS_PER_DAY) return false
    }
    return true
}

internal fun formatSelectedLeaveDatesLabel(sortedMillis: List<Long>): String {
    if (sortedMillis.isEmpty()) return "Select Date"
    if (sortedMillis.size == 1) {
        return prettyLeaveDate(formatLeaveDate(sortedMillis.first()))
    }
    val utc = TimeZone.getTimeZone("UTC")
    val cFirst = Calendar.getInstance(utc).apply { timeInMillis = sortedMillis.first() }
    val cLast = Calendar.getInstance(utc).apply { timeInMillis = sortedMillis.last() }
    val sameYear = cFirst.get(Calendar.YEAR) == cLast.get(Calendar.YEAR)
    val sameMonth = sameYear && cFirst.get(Calendar.MONTH) == cLast.get(Calendar.MONTH)
    if (areConsecutiveUtcMillis(sortedMillis)) {
        val lastFull = formatSingleLetterDate(sortedMillis.last(), formatLeaveDate(sortedMillis.last()))
        return when {
            sameMonth -> "${cFirst.get(Calendar.DAY_OF_MONTH)}–$lastFull"
            sameYear -> {
                val shortStart = SHORT_DAY_MONTH_FORMAT.get()?.format(Date(sortedMillis.first())).orEmpty()
                "$shortStart – $lastFull"
            }
            else -> {
                val firstFull = formatSingleLetterDate(sortedMillis.first(), formatLeaveDate(sortedMillis.first()))
                "$firstFull – $lastFull"
            }
        }
    }
    if (sameMonth && sortedMillis.size <= 3) {
        val days = sortedMillis.map { ms ->
            Calendar.getInstance(utc).apply { timeInMillis = ms }.get(Calendar.DAY_OF_MONTH)
        }
        val monthYear = prettyLeaveDate(formatLeaveDate(sortedMillis.first())).substringAfter(' ')
        return "${days.joinToString(", ")} $monthYear"
    }
    if (sortedMillis.size == 2) {
        val d1 = SHORT_DAY_MONTH_FORMAT.get()?.format(Date(sortedMillis[0])) ?: prettyLeaveDate(formatLeaveDate(sortedMillis[0]))
        val d2 = formatSingleLetterDate(sortedMillis[1], formatLeaveDate(sortedMillis[1]))
        return "$d1, $d2"
    }
    return "${sortedMillis.size} dates selected"
}

private fun sniffLeaveAttachmentMime(bytes: ByteArray): String? {
    if (bytes.size >= 5 &&
        bytes[0] == '%'.code.toByte() &&
        bytes[1] == 'P'.code.toByte() &&
        bytes[2] == 'D'.code.toByte() &&
        bytes[3] == 'F'.code.toByte() &&
        bytes[4] == '-'.code.toByte()
    ) return "application/pdf"
    if (bytes.size >= 3 &&
        bytes[0] == 0xFF.toByte() &&
        bytes[1] == 0xD8.toByte() &&
        bytes[2] == 0xFF.toByte()
    ) return "image/jpeg"
    if (bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte() &&
        bytes[4] == 0x0D.toByte() &&
        bytes[5] == 0x0A.toByte() &&
        bytes[6] == 0x1A.toByte() &&
        bytes[7] == 0x0A.toByte()
    ) return "image/png"
    if (bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
    ) return "image/webp"
    return null
}

private fun formatAttachmentSize(bytes: Int): String = when {
    bytes < 1024 -> "$bytes B"
    else -> "${((bytes + 512) / 1024).coerceAtLeast(1)} KB"
}

private fun resolveUriDisplayName(context: Context, uri: Uri, mime: String): String {
    val queried = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }
    if (!queried.isNullOrBlank()) return queried
    val ext = when (mime) {
        "application/pdf" -> "pdf"
        "image/png" -> "png"
        "image/webp" -> "webp"
        else -> "jpg"
    }
    return "attachment.$ext"
}

private fun readLeaveAttachmentDraft(context: Context, uri: Uri): Result<LeaveAttachmentDraft> {
    return try {
        val declaredLen = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        if (declaredLen >= MAX_LEAVE_ATTACHMENT_BYTES) {
            return Result.failure(IllegalArgumentException("Attachment must be under 1 MB"))
        }
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = stream.read(buf)
                if (read < 0) break
                total += read
                if (total >= MAX_LEAVE_ATTACHMENT_BYTES) {
                    return Result.failure(IllegalArgumentException("Attachment must be under 1 MB"))
                }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: return Result.failure(IllegalStateException("Could not read selected file"))

        if (bytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Selected file is empty"))
        }
        val detectedMime = sniffLeaveAttachmentMime(bytes)
            ?: return Result.failure(IllegalArgumentException("Only PNG, JPEG, WebP images and PDF files are supported"))
        val name = resolveUriDisplayName(context, uri, detectedMime)
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        Result.success(
            LeaveAttachmentDraft(
                fileName = name,
                mimeType = detectedMime,
                sizeBytes = bytes.size,
                base64Data = b64
            )
        )
    } catch (e: Exception) {
        Result.failure(IllegalStateException(e.message ?: "Could not read attachment"))
    }
}

// ---------------------------------------------------------------------------
// Leave application form: multi-date selection ("Select Date" plain trigger),
// overlap prevention, reason input (collapses header on focus), optional <1MB
// image/PDF attachment next to Submit ("Attach"), and inline error feedback.
// ---------------------------------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaveApplicationForm(
    applications: List<LeaveApplicationResponse>,
    isSubmitting: Boolean,
    message: String?,
    onReasonFocused: () -> Unit = {},
    onSubmit: (selectedDatesIso: List<String>, reason: String, attachment: LeaveAttachmentDraft?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var selectedDateMillisList by rememberSaveable { mutableStateOf<List<Long>>(emptyList()) }
    var showDatePicker by remember { mutableStateOf(false) }
    var reason by rememberSaveable { mutableStateOf("") }
    var attachment by remember { mutableStateOf<LeaveAttachmentDraft?>(null) }
    var attachmentError by remember { mutableStateOf<String?>(null) }

    val selectedMillisSorted = remember(selectedDateMillisList) {
        selectedDateMillisList.distinct().sorted()
    }
    val selectedDatesIso = remember(selectedMillisSorted) {
        selectedMillisSorted.mapNotNull { ms -> formatLeaveDate(ms).takeIf { it.isNotBlank() } }
    }
    val selectedDatesSet = remember(selectedMillisSorted) { selectedMillisSorted.toSet() }
    val dateTriggerLabel = remember(selectedMillisSorted) {
        formatSelectedLeaveDatesLabel(selectedMillisSorted)
    }

    val pickAttachmentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        attachmentError = null
        scope.launch(Dispatchers.IO) {
            val result = readLeaveAttachmentDraft(context, uri)
            withContext(Dispatchers.Main) {
                result.onSuccess { draft ->
                    attachment = draft
                    attachmentError = null
                }.onFailure { err ->
                    attachmentError = err.message ?: "Could not attach file"
                }
            }
        }
    }

    // Overlap prevention against the student's own live (PENDING/APPROVED)
    // requests — compares exact selected date sets so non-contiguous gaps remain valid.
    val overlapWith: LeaveApplicationResponse? = remember(applications, selectedDatesSet) {
        if (selectedDatesSet.isEmpty()) {
            null
        } else {
            applications.firstOrNull { app ->
                (app.status.equals("PENDING", true) || app.status.equals("APPROVED", true)) &&
                    effectiveLeaveMillisSet(app).any { it in selectedDatesSet }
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
        SemesterEndedIsland(
            modifier = modifier,
            minHeight = 260.dp
        )
        return
    }

    val canSubmit = selectedDatesIso.isNotEmpty() &&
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
                // --- Plain date trigger ("Select Date", no pill) ----------------
                var dateRowWidthPx by remember { mutableIntStateOf(0) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { dateRowWidthPx = it.size.width }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val dateInteraction = remember { MutableInteractionSource() }
                        Text(
                            text = dateTriggerLabel,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selectedDatesIso.isEmpty()) profileAccentColor() else AppTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(
                                    interactionSource = dateInteraction,
                                    indication = null
                                ) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    showDatePicker = true
                                }
                                .padding(vertical = 4.dp)
                        )

                        if (selectedDatesIso.isNotEmpty()) {
                            Text(
                                text = "${selectedDatesIso.size} ${if (selectedDatesIso.size == 1) "day" else "days"}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppTheme.colors.textSecondary
                            )
                        }
                    }

                    if (showDatePicker) {
                        val today = todayUtcMidnightMillis()
                        MinimalGlassDatePickerPopup(
                            anchorWidthPx = dateRowWidthPx,
                            minDateUtcMillis = today,
                            todayUtcMillis = today,
                            selectedDatesUtcMillis = selectedDatesSet,
                            tapMultiSelect = true,
                            onConfirmDates = { pickedSet ->
                                selectedDateMillisList = pickedSet.sorted()
                                showDatePicker = false
                            },
                            onDismiss = { showDatePicker = false }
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
                            .defaultMinSize(minHeight = 160.dp)
                            .onFocusChanged { focusState ->
                                if (focusState.isFocused) {
                                    onReasonFocused()
                                }
                            },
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

                // --- Optional attachment preview / error -------------------------
                val currentAttachment = attachment
                if (currentAttachment != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (currentAttachment.mimeType == "application/pdf") {
                                Icons.Filled.PictureAsPdf
                            } else {
                                Icons.Filled.Image
                            },
                            contentDescription = null,
                            tint = profileAccentColor(),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = currentAttachment.fileName,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = formatAttachmentSize(currentAttachment.sizeBytes),
                            fontSize = 11.5.sp,
                            color = AppTheme.colors.textSecondary
                        )
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Remove attachment",
                            tint = AppTheme.colors.textSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !isSubmitting) {
                                    attachment = null
                                    attachmentError = null
                                }
                        )
                    }
                }
                if (!attachmentError.isNullOrBlank()) {
                    Text(
                        text = attachmentError.orEmpty(),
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

                // Clear form fields ONLY after a successful submission (keep fields intact on error)
                var wasSubmitting by remember { mutableStateOf(false) }
                LaunchedEffect(isSubmitting, message) {
                    if (wasSubmitting && !isSubmitting && message.isNullOrBlank()) {
                        reason = ""
                        selectedDateMillisList = emptyList()
                        attachment = null
                        attachmentError = null
                    }
                    wasSubmitting = isSubmitting
                }

                // --- Action Row: plain "Attach" trigger + "Submit application" pill ---
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val attachInteraction = remember { MutableInteractionSource() }
                    Text(
                        text = if (attachment == null) "Attach" else "Change",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (!isSubmitting) AppTheme.colors.textPrimary else AppTheme.colors.textMuted.copy(alpha = 0.55f),
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .then(
                                if (!isSubmitting) {
                                    Modifier.clickable(
                                        interactionSource = attachInteraction,
                                        indication = null
                                    ) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        pickAttachmentLauncher.launch(arrayOf("image/*", "application/pdf"))
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(horizontal = 14.dp, vertical = 14.dp)
                    )

                    GlassGlowButton(
                        onClick = {
                            if (canSubmit) {
                                onSubmit(selectedDatesIso, reasonTrimmed, attachment)
                            }
                        },
                        enabled = canSubmit,
                        fillMaxWidth = true,
                        minHeight = 46.dp,
                        shape = RoundedCornerShape(22.dp),
                        glowColor = if (isSubmitting) AppTheme.colors.accentOrange else profileAccentColor(),
                        glowActive = canSubmit || isSubmitting,
                        modifier = Modifier.weight(1f)
                    ) {
                        AnimatedContent(
                            targetState = isSubmitting,
                            transitionSpec = glassButtonTransition(),
                            label = "leave_submit_text"
                        ) { submitting ->
                            Text(
                                text = if (submitting) "Submitting…" else "Submit application",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                color = if (canSubmit || submitting) AppTheme.colors.textPrimary else AppTheme.colors.textMuted
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LeaveAttachmentActionRow(
    app: LeaveApplicationResponse,
    tintColor: Color = AppTheme.colors.textPrimary
) {
    val attachmentUrl = app.attachmentUrl ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isOpening by remember(app.id) { mutableStateOf(false) }
    var previewImage by remember(app.id) { mutableStateOf<ImageBitmap?>(null) }

    val label = app.attachmentName?.takeIf { it.isNotBlank() } ?: "View attachment"
    val sizeText = app.attachmentSize?.takeIf { it > 0 }?.let(::formatAttachmentSize)
    val isPdf = app.attachmentMime.equals("application/pdf", ignoreCase = true)

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !isOpening) {
                isOpening = true
                scope.launch(Dispatchers.IO) {
                    val result = runCatching {
                        val safeName = label.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val cacheDir = File(context.cacheDir, "leave_attachments").apply { mkdirs() }
                        val localFile = File(cacheDir, "${app.id}_$safeName")
                        val bytes = if (localFile.exists() && localFile.length() > 0L) {
                            localFile.readBytes()
                        } else {
                            val resolved = ServerConfigManager.default.activeHttpUrl
                                .resolve(attachmentUrl.trimStart('/'))
                                ?: throw IllegalStateException("Invalid server URL")
                            val req = Request.Builder().url(resolved).get().build()
                            NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                                if (!resp.isSuccessful) {
                                    throw IllegalStateException("HTTP ${resp.code}")
                                }
                                val bodyBytes = resp.body?.bytes()
                                    ?: throw IllegalStateException("Empty attachment")
                                localFile.writeBytes(bodyBytes)
                                bodyBytes
                            }
                        }
                        localFile to bytes
                    }
                    withContext(Dispatchers.Main) {
                        isOpening = false
                        result.onSuccess { (file, bytes) ->
                            val mime = app.attachmentMime?.takeIf { it.isNotBlank() }
                                ?: sniffLeaveAttachmentMime(bytes)
                                ?: "application/octet-stream"
                            if (mime.startsWith("image/")) {
                                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                if (bmp != null) {
                                    previewImage = bmp.asImageBitmap()
                                    return@onSuccess
                                }
                            }
                            try {
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    file
                                )
                                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, mime)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(viewIntent)
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, "No viewer app found for this file", Toast.LENGTH_SHORT).show()
                            } catch (_: Exception) {
                                Toast.makeText(context, "Could not open attachment", Toast.LENGTH_SHORT).show()
                            }
                        }.onFailure {
                            Toast.makeText(context, "Could not load attachment", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (isOpening) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 1.8.dp,
                color = tintColor
            )
        } else {
            Icon(
                imageVector = if (isPdf) Icons.Filled.PictureAsPdf else Icons.Filled.AttachFile,
                contentDescription = null,
                tint = tintColor,
                modifier = Modifier.size(15.dp)
            )
        }
        Text(
            text = if (sizeText != null) "$label · $sizeText" else label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = tintColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
    }

    val activeBitmap = previewImage
    if (activeBitmap != null) {
        Dialog(
            onDismissRequest = { previewImage = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            DialogDimEffect(0.65f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { previewImage = null }
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                GlassSurface(
                    shape = RoundedCornerShape(20.dp),
                    frosted = true,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Image(
                        bitmap = activeBitmap,
                        contentDescription = label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                }
            }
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
    val dragController = HoldDragController(overlayScope)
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
    val latestOrdered by rememberUpdatedState(ordered)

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
                val skeletonTransition = rememberInfiniteTransition(label = "leave_skeleton")
                val skeletonAlpha by skeletonTransition.animateFloat(
                    initialValue = 0.30f,
                    targetValue = 0.65f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(750, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "leave_skeleton_alpha"
                )
                repeat(3) {
                    Spacer(modifier = Modifier.height(10.dp))
                    LeaveSkeletonCard(alpha = skeletonAlpha)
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
                    dragState.dragController.beginDrag(currentDrag)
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
                                dragState.dragController.updateDrag(currentDrag)

                                val currentCenterY = startCenterY + currentDrag.y
                                val inside = currentCenterY <= dropZoneCenterY && currentDrag.y <= -minUpwardTravelPx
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
                                        dragState.dragController.snapZeroImmediate()
                                        dragState.dismissProgress.snapTo(0f)
                                    }
                                    delay(100L)
                                    dragState.dismissedCardIds = dragState.dismissedCardIds - app.id
                                }
                            }
                        } else {
                            dragState.overlayScope.launch {
                                dragState.dragController.springBack {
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
    val hasAttachment = !app.attachmentUrl.isNullOrBlank()
    val hasExpandableDetails = app.reason.isNotBlank() || hasFeedback || hasAttachment
    val headerDateText = remember(app.fromDate, app.toDate, app.selectedDates) {
        val discrete = app.selectedDates?.mapNotNull(::parseLeaveDate)?.distinct()?.sorted().orEmpty()
        when {
            discrete.size >= 2 && !areConsecutiveUtcMillis(discrete) -> formatSelectedLeaveDatesLabel(discrete)
            app.fromDate == app.toDate -> prettyLeaveDate(app.fromDate)
            else -> "${prettyLeaveDate(app.fromDate)} → ${prettyLeaveDate(app.toDate)}"
        }
    }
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
                    text = headerDateText,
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

                    if (hasAttachment) {
                        LeaveAttachmentActionRow(
                            app = app,
                            tintColor = profileAccentColor()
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
private fun LeaveSkeletonCard(alpha: Float) {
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

// Formats a smart natural-language leave duration from student's selected dates or From/To ISO dates.
internal fun formatSmartLeaveSpan(
    fromIso: String,
    toIso: String,
    selectedDates: List<String>? = null
): String {
    val discrete = selectedDates?.mapNotNull(::parseLeaveDate)?.distinct()?.sorted().orEmpty()
    if (discrete.size >= 2 && !areConsecutiveUtcMillis(discrete)) {
        return "for ${discrete.size} days (${formatSelectedLeaveDatesLabel(discrete)})"
    }
    val fromMs = discrete.firstOrNull() ?: parseLeaveDate(fromIso)
    val toMs = discrete.lastOrNull() ?: parseLeaveDate(toIso)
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
internal fun formatSmartLeaveLetterBody(
    reason: String,
    fromIso: String,
    toIso: String,
    selectedDates: List<String>? = null
): String {
    val span = formatSmartLeaveSpan(fromIso, toIso, selectedDates)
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
private fun formatDisplayLetterBody(
    reason: String,
    fromIso: String,
    toIso: String,
    selectedDates: List<String>? = null
): String {
    val raw = formatSmartLeaveLetterBody(reason, fromIso, toIso, selectedDates)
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

    val letterBody = remember(app.reason, app.fromDate, app.toDate, app.selectedDates) {
        formatDisplayLetterBody(app.reason, app.fromDate, app.toDate, app.selectedDates)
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
        DialogDimEffect(0.32f)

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

                // Letter body (reason followed smartly by selected dates)
                Text(
                    text = letterBody,
                    fontSize = 14.5.sp,
                    lineHeight = 21.sp,
                    color = Color.White
                )

                if (!app.attachmentUrl.isNullOrBlank()) {
                    LeaveAttachmentActionRow(
                        app = app,
                        tintColor = Color.White
                    )
                }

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
                                unfocusedLabelColor = Color.White.copy(alpha = 0.72f),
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
