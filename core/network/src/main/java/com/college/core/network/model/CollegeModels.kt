package com.college.core.network.model

import com.college.core.model.AcademicTermInfo
import com.college.core.model.BranchConfig
import com.college.core.model.CollegeAcademicConfig
import com.college.core.model.CollegePublicProfile
import com.college.core.model.ProgramConfig
import com.college.core.model.RollNumberRule
import com.college.core.model.TermArchiveSummary
import com.google.gson.annotations.SerializedName

data class BranchConfigDto(
    val code: String = "",
    val name: String = ""
) {
    fun toDomain(): BranchConfig = BranchConfig(code = code, name = name)
}

data class ProgramConfigDto(
    val name: String = "",
    @SerializedName("semester_count") val semesterCount: Int = 8,
    val branches: List<BranchConfigDto> = emptyList()
) {
    fun toDomain(): ProgramConfig = ProgramConfig(
        name = name,
        semesterCount = semesterCount,
        branches = branches.map { it.toDomain() }
    )
}

data class RollNumberRuleDto(
    val regex: String? = null,
    val example: String? = null,
    val hint: String? = null
) {
    fun toDomain(): RollNumberRule = RollNumberRule(regex = regex, example = example, hint = hint)
}

data class CollegeAcademicConfigDto(
    val programs: List<ProgramConfigDto> = emptyList(),
    @SerializedName("roll_number_rule") val rollNumberRule: RollNumberRuleDto? = null,
    @SerializedName("email_domains") val emailDomains: List<String> = emptyList(),
    @SerializedName("class_types") val classTypes: List<String> = listOf("Regular", "Extra", "Adjustment"),
    @SerializedName("batch_types") val batchTypes: List<String> = listOf("Lecture", "Lab", "Tutorial")
) {
    fun toDomain(): CollegeAcademicConfig = CollegeAcademicConfig(
        programs = programs.map { it.toDomain() },
        rollNumberRule = rollNumberRule?.toDomain(),
        emailDomains = emailDomains,
        classTypes = classTypes,
        batchTypes = batchTypes
    )
}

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

data class ArchivedCourseDto(
    val id: String,
    @SerializedName("course_code") val courseCode: String,
    @SerializedName("course_name") val courseName: String,
    val program: String? = null,
    val department: String? = null,
    val semester: Int? = null
)

data class ArchivedSessionDto(
    val id: String,
    @SerializedName("course_id") val courseId: String,
    @SerializedName("course_code") val courseCode: String? = null,
    @SerializedName("course_name") val courseName: String? = null,
    @SerializedName("teacher_name") val teacherName: String? = null,
    @SerializedName("eligibility_program") val eligibilityProgram: String? = null,
    @SerializedName("eligibility_department") val eligibilityDepartment: String? = null,
    @SerializedName("eligibility_semester") val eligibilitySemester: Int? = null,
    @SerializedName("class_type") val classType: String? = null,
    @SerializedName("batch_type") val batchType: String? = null,
    val unit: String? = null,
    @SerializedName("topic_covered") val topicCovered: String? = null,
    val status: String,
    @SerializedName("started_at") val startedAt: String,
    @SerializedName("ended_at") val endedAt: String? = null,
    @SerializedName("total_enrolled") val totalEnrolled: Int = 0,
    @SerializedName("total_verified") val totalVerified: Int = 0,
    @SerializedName("total_unverified") val totalUnverified: Int = 0,
    @SerializedName("student_status") val studentStatus: String? = null
)

data class ArchivedLeaveDto(
    val id: String,
    @SerializedName("student_id") val studentId: String,
    @SerializedName("student_name") val studentName: String? = null,
    @SerializedName("roll_number") val rollNumber: String? = null,
    val department: String,
    @SerializedName("from_date") val fromDate: String,
    @SerializedName("to_date") val toDate: String,
    val reason: String,
    val status: String,
    @SerializedName("review_comment") val reviewComment: String? = null,
    @SerializedName("created_at") val createdAt: String
)

data class TermArchiveResponseDto(
    @SerializedName("college_code") val collegeCode: String,
    @SerializedName("college_name") val collegeName: String,
    val term: AcademicTermDto,
    val courses: List<ArchivedCourseDto> = emptyList(),
    val sessions: List<ArchivedSessionDto> = emptyList(),
    val leaves: List<ArchivedLeaveDto> = emptyList()
)
