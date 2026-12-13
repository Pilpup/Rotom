// Leave DTOs
package com.college.feature.leave.network

import androidx.compose.runtime.Immutable
import com.google.gson.annotations.SerializedName

// Attachment Draft
@Immutable
data class LeaveAttachmentDraft(
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Int,
    val base64Data: String
)

// Create Request — sends both date bounds and discrete dates for backend compatibility
data class LeaveCreateRequest(
    @SerializedName("from_date") val fromDate: String,
    @SerializedName("to_date") val toDate: String,
    @SerializedName("selected_dates") val selectedDates: List<String>? = null,
    @SerializedName("reason") val reason: String,
    // Reason Alias — server accepts either v1 or v2 field
    @SerializedName("applicant_reason") val applicantReason: String? = null,
    @SerializedName("attachment_name") val attachmentName: String? = null,
    @SerializedName("attachment_mime") val attachmentMime: String? = null,
    @SerializedName("attachment_base64") val attachmentBase64: String? = null
)

// Application DTO
@Immutable
data class LeaveApplicationResponse(
    @SerializedName("id") val id: String = "",
    @SerializedName("student_id") val studentId: String? = null,
    @SerializedName("student_name") val studentName: String? = null,
    @SerializedName("student_roll") val studentRoll: String? = null,
    @SerializedName("student_semester") val studentSemester: Int? = null,
    @SerializedName("student_program") val studentProgram: String? = null,
    @SerializedName("department") val department: String = "",
    @SerializedName("from_date") val fromDate: String = "",
    @SerializedName("to_date") val toDate: String = "",
    @SerializedName("selected_dates") val selectedDates: List<String>? = null,
    @SerializedName("reason") val reason: String = "",
    @SerializedName("attachment_url") val attachmentUrl: String? = null,
    @SerializedName("attachment_name") val attachmentName: String? = null,
    @SerializedName("attachment_mime") val attachmentMime: String? = null,
    @SerializedName("attachment_size") val attachmentSize: Int? = null,
    @SerializedName("status") val status: String = "PENDING",
    @SerializedName("review_comment") val reviewComment: String? = null,
    @SerializedName("reviewer_name") val reviewerName: String? = null,
    @SerializedName("reviewed_at") val reviewedAt: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("can_review") val canReview: Boolean = false
)

// Review Request
data class LeaveReviewRequest(
    @SerializedName("decision") val decision: String,
    @SerializedName("comment") val comment: String? = null
)
