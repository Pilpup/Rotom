package com.college.feature.attendance.network

import androidx.compose.runtime.Immutable
import com.google.gson.annotations.SerializedName

// Course & Session models
data class CourseCreateRequest(
    @SerializedName("course_code") val courseCode: String,
    @SerializedName("course_name") val courseName: String
)

@Immutable
data class UnitTopicResponse(
    val id: String? = null,
    @SerializedName("topic_order") val topicOrder: Int = 1,
    @SerializedName("topic_name") val topicName: String = ""
)

@Immutable
data class CourseUnitResponse(
    val id: String? = null,
    @SerializedName("course_id") val courseId: String? = null,
    @SerializedName("unit_number") val unitNumber: Int = 1,
    @SerializedName("unit_title") val unitTitle: String = "",
    @SerializedName("topics") val topics: List<UnitTopicResponse> = emptyList()
)

@Immutable
data class CourseResponse(
    val id: String,
    @SerializedName("course_code") val courseCode: String,
    @SerializedName("course_name") val courseName: String,
    // Class identity for the eligibility gate + beacon tag. Server course rows
    // serialize an int, Gson coerces it leniently into this String.
    @SerializedName("program") val program: String? = null,
    @SerializedName("department") val department: String? = null,
    @SerializedName("semester") val semester: String? = null,
    @SerializedName("category") val category: String? = null,
    @SerializedName("course_type") val courseType: String? = null,
    @SerializedName("units") val units: List<CourseUnitResponse> = emptyList()
)

data class SessionCreateRequest(
    @SerializedName("course_id") val courseId: String? = null,
    @SerializedName("session_token") val sessionToken: String,
    @SerializedName("session_salt") val sessionSalt: String? = null,
    @SerializedName("total_enrolled") val totalEnrolled: Int = 0,
    @SerializedName("course_code") val courseCode: String? = null,
    @SerializedName("course_name") val courseName: String? = null,
    // Teacher-declared class identity — eligibility snapshot source of truth
    @SerializedName("course_program") val courseProgram: String? = null,
    @SerializedName("course_semester") val courseSemester: Int? = null,
    @SerializedName("class_type") val classType: String? = null,
    @SerializedName("batch_type") val batchType: String? = null,
    @SerializedName("unit") val unit: String? = null,
    @SerializedName("topic_covered") val topicCovered: String? = null
)

@Immutable
data class RosterStudentItem(
    @SerializedName("student_id") val studentId: String,
    val name: String,
    @SerializedName("roll_number") val rollNumber: String? = null,
    @SerializedName("ble_device_id") val bleDeviceId: String,
    @SerializedName("approved_leave") val approvedLeave: Boolean = false,
    @SerializedName("leave_remarks") val leaveRemarks: String? = null
)

data class ManualSessionCreateRequest(
    @SerializedName("course_id") val courseId: String? = null,
    @SerializedName("course_code") val courseCode: String? = null,
    @SerializedName("course_name") val courseName: String? = null,
    @SerializedName("course_program") val courseProgram: String? = null,
    @SerializedName("course_semester") val courseSemester: Int? = null,
    @SerializedName("class_type") val classType: String? = null,
    @SerializedName("batch_type") val batchType: String? = null,
    @SerializedName("unit") val unit: String? = null,
    @SerializedName("topic_covered") val topicCovered: String? = null,
    @SerializedName("session_date") val sessionDate: String? = null,
    @SerializedName("session_dates") val sessionDates: List<String>? = null,
    @SerializedName("present_student_ids") val presentStudentIds: List<String> = emptyList()
)

@Immutable
data class AttendanceRecordItem(
    val id: String? = null,
    @SerializedName("ble_device_id") val bleDeviceId: String,
    val status: String,
    @SerializedName("verification_method") val verificationMethod: String,
    val remarks: String? = null,
    @SerializedName("roll_number") val rollNumber: String? = null,
    @SerializedName("student_name") val studentName: String? = null,
    @SerializedName("student_id") val studentId: String? = null,
    // Chimp cognitive challenge score (client-attested, server-gated)
    @SerializedName("game_score") val gameScore: Int? = null
)

@Immutable
data class FlaggedPairItem(
    @SerializedName("student_a_key") val studentAKey: String? = null,
    @SerializedName("student_a_roll") val studentARoll: String? = null,
    @SerializedName("student_b_key") val studentBKey: String? = null,
    @SerializedName("student_b_roll") val studentBRoll: String? = null,
    @SerializedName("similarity_score") val similarityScore: Double? = null,
    @SerializedName("image_a_b64") val imageAB64: String? = null,
    @SerializedName("image_b_b64") val imageBB64: String? = null,
    val remarks: String? = null
)

@Immutable
data class FlaggedMismatchItem(
    @SerializedName("student_key") val studentKey: String? = null,
    @SerializedName("roll_number") val rollNumber: String? = null,
    @SerializedName("similarity_score") val similarityScore: Double? = null,
    val threshold: Double? = null,
    @SerializedName("image_b64") val imageB64: String? = null,
    val remarks: String? = null
)

@Immutable
data class FlaggedFacesResponse(
    @SerializedName("session_id") val sessionId: String? = null,
    val count: Int = 0,
    @SerializedName("flagged_pairs") val flaggedPairs: List<FlaggedPairItem> = emptyList(),
    @SerializedName("flagged_mismatches") val flaggedMismatches: List<FlaggedMismatchItem> = emptyList()
)

data class RecordOverrideRequest(
    val status: String = "VERIFIED",
    val remarks: String? = "Verified by instructor"
)

@Immutable
data class AttendanceSessionResponse(
    val id: String,
    @SerializedName("session_token") val sessionToken: String,
    // H5: canonical (server-generated) and derived wire salt for BLE beacon.
    @SerializedName("session_salt") val sessionSalt: String? = null,
    @SerializedName("session_wire_salt") val sessionWireSalt: String? = null,
    val status: String,
    @SerializedName("started_at") val startedAt: String? = null,
    @SerializedName("game_starts_at") val gameStartsAt: String? = null,
    @SerializedName("game_ends_at") val gameEndsAt: String? = null,
    val records: List<AttendanceRecordItem>? = null,
    @SerializedName("course_code") val courseCode: String? = null,
    @SerializedName("course_name") val courseName: String? = null,
    @SerializedName("class_type") val classType: String? = null,
    @SerializedName("course_program") val courseProgram: String? = null,
    @SerializedName("branch") val branch: String? = null,
    @SerializedName("semester") val semester: String? = null,
    @SerializedName("rssi_cutoff") val rssiCutoff: Int? = null,
    @SerializedName("batch_type") val batchType: String? = null,
    @SerializedName("unit") val unit: String? = null,
    @SerializedName("topic_covered") val topicCovered: String? = null,
    @SerializedName("subject_name") val subjectName: String? = null,
    @SerializedName("eligibility_program") val eligibilityProgram: String? = null,
    @SerializedName("eligibility_department") val eligibilityDepartment: String? = null,
    @SerializedName("eligibility_semester") val eligibilitySemester: Int? = null
)

data class SessionJoinRequest(
    @SerializedName("session_salt") val sessionSalt: String
)

data class SessionJoinResponse(
    val eligible: Boolean,
    @SerializedName("game_starts_at") val gameStartsAt: String? = null,
    @SerializedName("game_ends_at") val gameEndsAt: String? = null,
    @SerializedName("server_time") val serverTime: String? = null,
    @SerializedName("rssi_cutoff") val rssiCutoff: Int? = null,
    val reason: String? = null
)

data class EligibleSessionCountResponse(
    @SerializedName("eligible_count") val eligibleCount: Int = 0
)

data class FacePrecheckRequest(
    @SerializedName("session_salt") val sessionSalt: String? = null,
    @SerializedName("face_image_base64") val faceImageBase64: String? = null
)

data class FacePrecheckResponse(
    @SerializedName("face_verified") val faceVerified: Boolean = false,
    @SerializedName("is_duplicate") val isDuplicate: Boolean = false,
    val reason: String? = null
)

// Payload when posting BLE mesh graph
class MeshAuditRunRequest()

// Payload when student submits their top neighbors directly
data class SubmitNeighborsRequest(
    @SerializedName("student_id") val studentId: String? = null,
    val neighbors: List<String>,
    @SerializedName("close_neighbors") val closeNeighbors: List<String>? = null,
    @SerializedName("session_salt") val sessionSalt: String? = null,
    @SerializedName("relayed_reports") val relayedReports: Map<String, List<String>>? = null,
    @SerializedName("face_image_base64") val faceImageBase64: String? = null,
    @SerializedName("face_image_backup_base64") val faceImageBackupBase64: String? = null,
    @SerializedName("challenge_report") val challengeReport: Map<String, Int>? = null,
    @SerializedName("game_score") val gameScore: Int? = null
)

@Immutable
data class StudentHeatmapSessionItem(
    @SerializedName("session_id") val sessionId: String,
    @SerializedName("course_id") val courseId: String? = null,
    @SerializedName("course_code") val courseCode: String? = null,
    @SerializedName("course_name") val courseName: String? = null,
    @SerializedName("subject_name") val subjectName: String? = null,
    @SerializedName("class_type") val classType: String = "Regular",
    @SerializedName("batch_type") val batchType: String = "Lecture",
    val unit: String? = null,
    @SerializedName("topic_covered") val topicCovered: String? = null,
    @SerializedName("started_at") val startedAt: String,
    val status: String
)

@Immutable
data class StudentHeatmapDayItem(
    val date: String,
    @SerializedName("present_count") val presentCount: Int = 0,
    @SerializedName("absent_count") val absentCount: Int = 0,
    @SerializedName("leave_count") val leaveCount: Int = 0,
    @SerializedName("total_sessions_count") val totalSessionsCount: Int = 0,
    val level: Int = 0,
    val sessions: List<StudentHeatmapSessionItem> = emptyList()
)

@Immutable
data class StudentHeatmapCourseDayItem(
    val date: String,
    @SerializedName("present_count") val presentCount: Int = 0,
    @SerializedName("absent_count") val absentCount: Int = 0,
    @SerializedName("leave_count") val leaveCount: Int = 0,
    @SerializedName("total_sessions_count") val totalSessionsCount: Int = 0,
    val level: Int = 0
)

@Immutable
data class StudentHeatmapCourseItem(
    @SerializedName("course_code") val courseCode: String,
    @SerializedName("course_name") val courseName: String
)

@Immutable
data class StudentHeatmapSummary(
    @SerializedName("total_sessions") val totalSessions: Int = 0,
    @SerializedName("present_count") val presentCount: Int = 0,
    @SerializedName("absent_count") val absentCount: Int = 0,
    @SerializedName("leave_count") val leaveCount: Int = 0,
    @SerializedName("attendance_percentage") val attendancePercentage: Double? = null,
    @SerializedName("current_streak_days") val currentStreakDays: Int = 0,
    @SerializedName("longest_streak_days") val longestStreakDays: Int = 0
)

@Immutable
data class StudentHeatmapCourseView(
    val summary: StudentHeatmapSummary = StudentHeatmapSummary(),
    val days: List<StudentHeatmapCourseDayItem> = emptyList()
)

@Immutable
data class StudentHeatmapResponse(
    @SerializedName("start_date") val startDate: String,
    @SerializedName("end_date") val endDate: String,
    val timezone: String,
    val summary: StudentHeatmapSummary = StudentHeatmapSummary(),
    val courses: List<StudentHeatmapCourseItem> = emptyList(),
    val days: List<StudentHeatmapDayItem> = emptyList(),
    @SerializedName("course_views") val courseViews: Map<String, StudentHeatmapCourseView> = emptyMap()
)

@Immutable
data class TeacherStudentSummaryItem(
    @SerializedName("student_id") val studentId: String,
    val name: String,
    @SerializedName("roll_number") val rollNumber: String? = null,
    @SerializedName("ble_device_id") val bleDeviceId: String = "",
    val program: String? = null,
    val department: String? = null,
    val semester: Int? = null,
    @SerializedName("total_sessions") val totalSessions: Int = 0,
    @SerializedName("present_count") val presentCount: Int = 0,
    @SerializedName("absent_count") val absentCount: Int = 0,
    @SerializedName("leave_count") val leaveCount: Int = 0,
    @SerializedName("attendance_percentage") val attendancePercentage: Double? = null
)

enum class ChecklistMarkState {
    UNMARKED,
    TICKED,
    MARKED;

    fun next(): ChecklistMarkState = when (this) {
        UNMARKED -> TICKED
        TICKED -> MARKED
        MARKED -> UNMARKED
    }
}

@Immutable
data class SavedListColumn(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("ticked_ids") val tickedIds: List<String>? = emptyList(),
    @SerializedName("marked_ids") val markedIds: List<String>? = emptyList()
) {
    // Transient nullable caches instead of Kotlin `by lazy`: Gson constructs DTOs via Unsafe
    // bypassing delegate initialization.
    @Transient
    @Volatile
    private var cachedTickedSet: Set<String>? = null

    @Transient
    @Volatile
    private var cachedMarkedSet: Set<String>? = null

    fun tickedIdSet(): Set<String> =
        cachedTickedSet ?: tickedIds.orEmpty().toSet().also { cachedTickedSet = it }

    fun markedIdSet(): Set<String> =
        cachedMarkedSet ?: markedIds.orEmpty().toSet().also { cachedMarkedSet = it }

    fun stateFor(studentId: String): ChecklistMarkState = when {
        studentId in tickedIdSet() -> ChecklistMarkState.TICKED
        studentId in markedIdSet() -> ChecklistMarkState.MARKED
        else -> ChecklistMarkState.UNMARKED
    }
}

@Immutable
data class SavedStudentList(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("program") val program: String,
    @SerializedName("department") val department: String,
    @SerializedName("semester") val semester: String,
    @SerializedName("subject_name") val subjectName: String? = null,
    @SerializedName("course_id") val courseId: String? = null,
    @SerializedName("checked_student_ids") val checkedStudentIds: List<String>? = emptyList(),
    @SerializedName("marked_student_ids") val markedStudentIds: List<String>? = emptyList(),
    @SerializedName("columns") val columns: List<SavedListColumn>? = null
) {
    @Transient
    @Volatile
    private var cachedCheckedSet: Set<String>? = null

    @Transient
    @Volatile
    private var cachedMarkedSet: Set<String>? = null

    fun checkedIdSet(): Set<String> =
        cachedCheckedSet ?: checkedStudentIds.orEmpty().toSet().also { cachedCheckedSet = it }

    fun markedIdSet(): Set<String> =
        cachedMarkedSet ?: markedStudentIds.orEmpty().toSet().also { cachedMarkedSet = it }

    fun stateFor(studentId: String): ChecklistMarkState = when {
        studentId in checkedIdSet() -> ChecklistMarkState.TICKED
        studentId in markedIdSet() -> ChecklistMarkState.MARKED
        else -> ChecklistMarkState.UNMARKED
    }

    fun isCombinedList(): Boolean = !columns.isNullOrEmpty() && columns.size > 1

    fun effectiveColumns(): List<SavedListColumn> {
        val cols = columns
        return if (!cols.isNullOrEmpty()) {
            cols
        } else {
            listOf(
                SavedListColumn(
                    id = id,
                    name = name,
                    tickedIds = checkedStudentIds.orEmpty(),
                    markedIds = markedStudentIds.orEmpty()
                )
            )
        }
    }
}

data class GraphEngineSwitchRequest(
    @SerializedName("version") val version: String? = null
)

@Immutable
data class GraphEngineStatusResponse(
    @SerializedName("active_version") val activeVersion: String,
    @SerializedName("configured_version") val configuredVersion: String,
    @SerializedName("runtime_override") val runtimeOverride: String? = null,
    @SerializedName("available_versions") val availableVersions: List<String> = emptyList()
)


