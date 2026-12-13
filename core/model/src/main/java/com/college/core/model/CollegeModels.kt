// College Models

package com.college.core.model

// Branch Config
data class BranchConfig(
    val code: String,
    val name: String
)

// Program Config
data class ProgramConfig(
    val name: String,
    val semesterCount: Int = 8,
    val branches: List<BranchConfig> = emptyList()
)

// Roll Rule
data class RollNumberRule(
    val regex: String? = null,
    val example: String? = null,
    val hint: String? = null
)

// Academic Config
data class CollegeAcademicConfig(
    val programs: List<ProgramConfig> = emptyList(),
    val rollNumberRule: RollNumberRule? = null,
    val emailDomains: List<String> = emptyList(),
    val classTypes: List<String> = listOf("Regular", "Extra", "Adjustment"),
    val batchTypes: List<String> = listOf("Lecture", "Lab", "Tutorial")
) {
    // Program Options
    fun programOptions(): List<String> = programs.map { it.name }.distinct()

    // Program Lookup
    fun findProgram(programName: String?): ProgramConfig? {
        if (programName.isNullOrBlank()) return null
        val target = normalizeProgramKey(programName)
        return programs.firstOrNull { normalizeProgramKey(it.name) == target }
    }

    // Branch Lookup
    fun branchesFor(programName: String?): List<BranchConfig> =
        findProgram(programName)?.branches.orEmpty()

    // Semester Count — clamped to 1..20 to guard against malformed config
    fun semesterCountFor(programName: String?): Int =
        findProgram(programName)?.semesterCount?.coerceIn(1, 20)
            ?: maxSemesterCount()

    // Max Semesters — clamped to 1..20 to guard against malformed config
    fun maxSemesterCount(): Int =
        programs.maxOfOrNull { it.semesterCount }?.coerceIn(1, 20) ?: 8

    // Roll Validation — ignores invalid regex patterns from server config
    fun rollRuleError(rawRoll: String): String? {
        val cleaned = rawRoll.trim().uppercase()
        if (cleaned.isEmpty()) return "Enter your roll number"
        val pattern = rollNumberRule?.regex?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val regex = Regex(pattern, RegexOption.IGNORE_CASE)
            if (!regex.matches(cleaned)) {
                rollNumberRule?.hint?.takeIf { it.isNotBlank() }
                    ?: "Invalid roll number format"
            } else {
                null
            }
        }.getOrNull()
    }

    // Key Normalization
    companion object {
        private val NON_ALNUM = Regex("[^a-z0-9]")

        fun normalizeProgramKey(raw: String?): String =
            NON_ALNUM.replace((raw ?: "").lowercase(), "")
    }
}

// Term Summary
data class TermArchiveSummary(
    val totalCourses: Int = 0,
    val totalSessions: Int = 0,
    val completedSessions: Int = 0,
    val totalAttendanceRecords: Int = 0,
    val verifiedAttendanceRecords: Int = 0,
    val averageAttendancePct: Double = 0.0,
    val totalLeaveApplications: Int = 0,
    val approvedLeaves: Int = 0,
    val rejectedLeaves: Int = 0,
    val pendingLeaves: Int = 0,
    val notes: String? = null
)

// Term Info
data class AcademicTermInfo(
    val id: String,
    val collegeId: String,
    val termNumber: Int,
    val code: String,
    val name: String,
    val status: String,
    val startedAt: String,
    val endedAt: String? = null,
    val archiveSummary: TermArchiveSummary? = null
)

// College Profile
data class CollegePublicProfile(
    val id: String,
    val code: String,
    val name: String,
    val shortName: String? = null,
    val timezone: String = "Asia/Kolkata",
    val semesterStatus: String = "ACTIVE",
    val activeTerm: AcademicTermInfo? = null,
    val academicConfig: CollegeAcademicConfig = CollegeAcademicConfig()
)
