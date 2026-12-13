// User Model

package com.college.core.model

// Profile Palette — server-derived colors so client never decodes photos
data class ProfilePalette(
    val primary: String,
    val secondary: String,
    val tertiary: String
)

// Default Palette — fallback applied when logged out or photo unset
val DefaultProfilePalette = ProfilePalette(
    primary = "#40C9FF",
    secondary = "#0055FF",
    tertiary = "#061540"
)

// User Entity
data class User(
    val id: String,
    val name: String,
    val email: String,
    val roles: Set<Role>,
    val rollNumber: String? = null,
    val department: String? = null,
    val program: String? = null,
    val semester: Int? = null,
    val collegeId: String? = null,
    val collegeCode: String? = null,
    val collegeName: String? = null,
    val semesterStatus: String? = null,
    val activeTermId: String? = null,
    val activeTermName: String? = null,
    val collegeConfig: CollegeAcademicConfig? = null,
    // Avatar Fields — owner-only content-versioned path and server palette
    val profilePhotoUrl: String? = null,
    val profilePalette: ProfilePalette? = null
) {
    // Primary Role
    val primaryRole: Role? get() = roles.maxByOrNull { it.priority }

    // Role Checks
    fun hasRole(role: Role): Boolean = role in roles
    fun isDeveloper(): Boolean = roles.any { it.isDeveloper() }
    fun canAccessStaffTools(): Boolean = roles.any { it.canAccessStaffTools() }
    fun canTakeAttendance(): Boolean = roles.any { it.canTakeAttendance() }

    // Semester Status
    fun isSemesterPaused(): Boolean = semesterStatus?.equals("PAUSED", ignoreCase = true) == true
}
