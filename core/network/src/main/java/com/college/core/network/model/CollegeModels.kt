// College DTOs
package com.college.core.network.model

import com.college.core.model.AcademicTermInfo
import com.college.core.model.BranchConfig
import com.college.core.model.CollegeAcademicConfig
import com.college.core.model.CollegePublicProfile
import com.college.core.model.ProgramConfig
import com.college.core.model.RollNumberRule
import com.college.core.model.TermArchiveSummary
import com.google.gson.annotations.SerializedName

// Branch Config
data class BranchConfigDto(
    val code: String = "",
    val name: String = ""
) {
    // Domain Mapping
    fun toDomain(): BranchConfig = BranchConfig(code = code, name = name)
}

// Program Config
data class ProgramConfigDto(
    val name: String = "",
    @SerializedName("semester_count") val semesterCount: Int = 8,
    val branches: List<BranchConfigDto> = emptyList()
) {
    // Domain Mapping
    fun toDomain(): ProgramConfig = ProgramConfig(
        name = name,
        semesterCount = semesterCount,
        branches = branches.map { it.toDomain() }
    )
}

// Roll Rule
data class RollNumberRuleDto(
    val regex: String? = null,
    val example: String? = null,
    val hint: String? = null
) {
    // Domain Mapping
    fun toDomain(): RollNumberRule = RollNumberRule(regex = regex, example = example, hint = hint)
}

// Academic Config
data class CollegeAcademicConfigDto(
    val programs: List<ProgramConfigDto> = emptyList(),
    @SerializedName("roll_number_rule") val rollNumberRule: RollNumberRuleDto? = null,
    @SerializedName("email_domains") val emailDomains: List<String> = emptyList(),
    @SerializedName("class_types") val classTypes: List<String> = listOf("Regular", "Extra", "Adjustment"),
    @SerializedName("batch_types") val batchTypes: List<String> = listOf("Lecture", "Lab", "Tutorial")
) {
    // Domain Mapping
    fun toDomain(): CollegeAcademicConfig = CollegeAcademicConfig(
        programs = programs.map { it.toDomain() },
        rollNumberRule = rollNumberRule?.toDomain(),
        emailDomains = emailDomains,
        classTypes = classTypes,
        batchTypes = batchTypes
    )
}

// Archive Summary
data class TermArchiveSummaryDto(
    @SerializedName("total_courses") val totalCourses: Int = 0,
    @SerializedName("total_sessions") val totalSessions: Int = 0,
    @SerializedName("completed_sessions") val completedSessions: Int = 0,
    @SerializedName("total_attendance_records") val totalAttendanceRecords: Int = 0,
    @SerializedName("verified_attendance_records") val verifiedAttendanceRecords: Int = 0,
    @SerializedName("average_attendance_pct") val averageAttendancePct: Double = 0.0,
    @SerializedName("total_leave_applications") val totalLeaveApplications: Int = 0,
    @SerializedName("approved_leaves") val approvedLeaves: Int = 0,
    @SerializedName("rejected_leaves") val rejectedLeaves: Int = 0,
    @SerializedName("pending_leaves") val pendingLeaves: Int = 0,
    val notes: String? = null
) {
    // Domain Mapping
    fun toDomain(): TermArchiveSummary = TermArchiveSummary(
        totalCourses = totalCourses,
        totalSessions = totalSessions,
        completedSessions = completedSessions,
        totalAttendanceRecords = totalAttendanceRecords,
        verifiedAttendanceRecords = verifiedAttendanceRecords,
        averageAttendancePct = averageAttendancePct,
        totalLeaveApplications = totalLeaveApplications,
        approvedLeaves = approvedLeaves,
        rejectedLeaves = rejectedLeaves,
        pendingLeaves = pendingLeaves,
        notes = notes
    )
}

// Academic Term
data class AcademicTermDto(
    val id: String,
    @SerializedName("college_id") val collegeId: String,
    @SerializedName("term_number") val termNumber: Int,
    val code: String,
    val name: String,
    val status: String,
    @SerializedName("started_at") val startedAt: String,
    @SerializedName("ended_at") val endedAt: String? = null,
    @SerializedName("archive_summary") val archiveSummary: TermArchiveSummaryDto? = null
) {
    // Domain Mapping
    fun toDomain(): AcademicTermInfo = AcademicTermInfo(
        id = id,
        collegeId = collegeId,
        termNumber = termNumber,
        code = code,
        name = name,
        status = status,
        startedAt = startedAt,
        endedAt = endedAt,
        archiveSummary = archiveSummary?.toDomain()
    )
}

// Public Profile
data class CollegePublicDto(
    val id: String,
    val code: String,
    val name: String,
    @SerializedName("short_name") val shortName: String? = null,
    val timezone: String = "Asia/Kolkata",
    @SerializedName("semester_status") val semesterStatus: String = "ACTIVE",
    @SerializedName("active_term") val activeTerm: AcademicTermDto? = null,
    @SerializedName("academic_config") val academicConfig: CollegeAcademicConfigDto? = null
) {
    // Domain Mapping
    fun toDomain(): CollegePublicProfile = CollegePublicProfile(
        id = id,
        code = code,
        name = name,
        shortName = shortName,
        timezone = timezone,
        semesterStatus = semesterStatus,
        activeTerm = activeTerm?.toDomain(),
        academicConfig = academicConfig?.toDomain() ?: CollegeAcademicConfig()
    )
}
