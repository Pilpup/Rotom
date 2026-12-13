// Face Evidence

package com.college.feature.attendance

import android.graphics.BitmapFactory
import android.util.Base64
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.college.core.ui.components.AppDivider
import com.college.core.ui.components.DialogDimEffect
import com.college.core.ui.components.GlassSurface
import com.college.core.ui.components.oneUiSpringClickable
import com.college.core.ui.components.profileAccentColor
import com.college.core.ui.theme.AppTheme
import com.college.feature.attendance.network.AttendanceRecordItem
import com.college.feature.attendance.network.FlaggedMismatchItem
import com.college.feature.attendance.network.FlaggedPairItem
import kotlin.math.roundToInt

// Evidence Model
internal sealed interface FaceEvidence {
    val record: AttendanceRecordItem

    data class Mismatch(
        override val record: AttendanceRecordItem,
        val mismatch: FlaggedMismatchItem?
    ) : FaceEvidence

    data class DuplicatePair(
        override val record: AttendanceRecordItem,
        val pair: FlaggedPairItem?
    ) : FaceEvidence
}

// Mismatch Check
internal fun isFaceMismatchRecord(rec: AttendanceRecordItem): Boolean =
    rec.status == "IDENTITY_MISMATCH_REVIEW" || rec.verificationMethod == "FACE_1TO1_MISMATCH"

// Duplicate Check
internal fun isFaceDuplicateRecord(rec: AttendanceRecordItem): Boolean =
    rec.status == "DUPLICATE_FACE_PROXY" || rec.verificationMethod == "FACE_BIOMETRIC_MATCH"

// Evidence Resolver — prioritizes 1:1 mismatch over duplicate pair when keys match
internal fun resolveRecordFaceEvidence(
    rec: AttendanceRecordItem,
    pairs: List<FlaggedPairItem>,
    mismatches: List<FlaggedMismatchItem>
): FaceEvidence? {
    val devKey = rec.bleDeviceId.trim().uppercase()
    val rollKey = rec.rollNumber?.trim()?.uppercase().orEmpty()

    fun matchesKeys(k: String?, r: String?): Boolean {
        val kc = k?.trim()?.uppercase().orEmpty()
        val rc = r?.trim()?.uppercase().orEmpty()
        if (kc.isNotEmpty() && (kc == devKey || (rollKey.isNotEmpty() && kc == rollKey))) return true
        if (rc.isNotEmpty() && (rc == devKey || (rollKey.isNotEmpty() && rc == rollKey))) return true
        return false
    }

    val matchedMismatch = mismatches.firstOrNull { matchesKeys(it.studentKey, it.rollNumber) }
    if (matchedMismatch != null || isFaceMismatchRecord(rec)) {
        return FaceEvidence.Mismatch(rec, matchedMismatch)
    }

    val matchedPair = pairs.firstOrNull {
        matchesKeys(it.studentAKey, it.studentARoll) || matchesKeys(it.studentBKey, it.studentBRoll)
    }
    if (matchedPair != null || isFaceDuplicateRecord(rec)) {
        return FaceEvidence.DuplicatePair(rec, matchedPair)
    }

    return null
}

// Bitmap Decoder — strips optional data-URI prefix before Base64 decoding
private fun decodeFaceBitmap(rawB64: String?): ImageBitmap? {
    if (rawB64.isNullOrBlank()) return null
    return try {
        val clean = rawB64.substringAfter(',', rawB64).trim()
        val bytes = Base64.decode(clean, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    } catch (_: Exception) {
        null
    }
}

// Person Label
private fun resolvePersonLabel(
    key: String?,
    roll: String?,
    allRecords: List<AttendanceRecordItem>
): String {
    val kc = key?.trim()?.uppercase().orEmpty()
    val rc = roll?.trim()?.uppercase().orEmpty()
    val match = allRecords.firstOrNull { r ->
        val d = r.bleDeviceId.trim().uppercase()
        val rr = r.rollNumber?.trim()?.uppercase().orEmpty()
        (kc.isNotEmpty() && (d == kc || rr == kc)) || (rc.isNotEmpty() && (d == rc || rr == rc))
    }
    if (match != null) {
        val name = getDisplayStudentName(match)
        val rNo = getDisplayRollNo(match)
        return if (rNo.isNotBlank() && !name.contains(rNo)) "$name ($rNo)" else name
    }
    return roll?.takeIf { it.isNotBlank() } ?: key ?: "Student"
}

// Flag Chip
@Composable
internal fun MinimalFaceFlagChip(isDuplicate: Boolean) {
    val tint = if (isDuplicate) AppTheme.colors.dangerRed else AppTheme.colors.warningAmber
    val label = if (isDuplicate) "Dup" else "Face"
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = tint
        )
    }
}

// Face Thumbnail
@Composable
private fun FaceThumbnailBox(
    imageB64: String?,
    caption: String,
    boxSize: Dp,
    modifier: Modifier = Modifier
) {
    val bmp = remember(imageB64) { decodeFaceBitmap(imageB64) }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        GlassSurface(
            shape = RoundedCornerShape(20.dp),
            nested = true,
            modifier = Modifier.size(boxSize)
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = caption,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Unavailable",
                        fontSize = 12.sp,
                        color = AppTheme.colors.textMuted,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        if (caption.isNotBlank()) {
            Text(
                text = caption,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

// Evidence Dialog
@Composable
internal fun FaceEvidenceDialog(
    evidence: FaceEvidence,
    allRecords: List<AttendanceRecordItem>,
    onVerifyStudent: ((AttendanceRecordItem) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val view = LocalView.current
    val colors = AppTheme.colors
    val rec = evidence.record
    val canVerify = onVerifyStudent != null && !isRecordPresent(rec) && rec.status != "LEAVE"

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        DialogDimEffect(0.28f)
        GlassSurface(
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (evidence) {
                    // Mismatch View
                    is FaceEvidence.Mismatch -> {
                        val name = getDisplayStudentName(rec)
                        val roll = getDisplayRollNo(rec)
                        Text(
                            text = name,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (roll.isNotBlank()) {
                            Text(
                                text = roll,
                                fontSize = 12.5.sp,
                                color = colors.textSecondary
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        FaceThumbnailBox(
                            imageB64 = evidence.mismatch?.imageB64,
                            caption = "",
                            boxSize = 156.dp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        val sim = evidence.mismatch?.similarityScore
                        val gate = evidence.mismatch?.threshold
                        val summary = if (sim != null && gate != null) {
                            "1:1 match ${(sim * 100).roundToInt()}% (needed ${(gate * 100).roundToInt()}%)"
                        } else {
                            "Did not match stored profile"
                        }
                        Text(
                            text = summary,
                            fontSize = 13.sp,
                            color = colors.warningAmber,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                    }

                    // Duplicate View
                    is FaceEvidence.DuplicatePair -> {
                        val pair = evidence.pair
                        val simText = pair?.similarityScore?.let { " • ${(it * 100).roundToInt()}% match" } ?: ""
                        Text(
                            text = "Duplicate Face$simText",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        if (pair != null) {
                            val labelA = resolvePersonLabel(pair.studentAKey, pair.studentARoll, allRecords)
                            val labelB = resolvePersonLabel(pair.studentBKey, pair.studentBRoll, allRecords)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                            ) {
                                FaceThumbnailBox(
                                    imageB64 = pair.imageAB64,
                                    caption = labelA,
                                    boxSize = 118.dp,
                                    modifier = Modifier.weight(1f)
                                )
                                FaceThumbnailBox(
                                    imageB64 = pair.imageBB64,
                                    caption = labelB,
                                    boxSize = 118.dp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        } else {
                            Text(
                                text = "Preview expired from server memory",
                                fontSize = 13.sp,
                                color = colors.textSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                AppDivider(glass = true)
                Spacer(modifier = Modifier.height(10.dp))

                // Action Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Close",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onDismiss() }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                    if (canVerify) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(profileAccentColor().copy(alpha = 0.18f))
                                .oneUiSpringClickable(pressScale = 0.95f) {
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    onVerifyStudent?.invoke(rec)
                                    onDismiss()
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Verify Present",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = profileAccentColor()
                            )
                        }
                    }
                }
            }
        }
    }
}
