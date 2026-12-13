// User Roles

package com.college.core.model

enum class Role(val priority: Int) {
    STUDENT(priority = 1),
    STAFF(priority = 2),
    TEACHER(priority = 3),
    HOD(priority = 4),
    DEVELOPER(priority = 5);

    // Staff Check
    fun canAccessStaffTools(): Boolean = this == STAFF || this == DEVELOPER

    // Developer Check
    fun isDeveloper(): Boolean = this == DEVELOPER

    // Attendance Check
    fun canTakeAttendance(): Boolean = this == TEACHER || this == HOD || this == DEVELOPER

    // Role Parser
    companion object {
        fun fromBackendName(name: String?): Role? =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}
