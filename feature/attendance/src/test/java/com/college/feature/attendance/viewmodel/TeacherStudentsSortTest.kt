package com.college.feature.attendance.viewmodel

import com.college.feature.attendance.network.TeacherStudentSummaryItem
import org.junit.Assert.assertEquals
import org.junit.Test

class TeacherStudentsSortTest {

    private fun student(
        id: String,
        name: String,
        roll: String?,
        ble: String,
        pct: Double?
    ) = TeacherStudentSummaryItem(
        studentId = id,
        name = name,
        rollNumber = roll,
        bleDeviceId = ble,
        attendancePercentage = pct
    )

    private val sampleStudents = listOf(
        student("s1", "Zara", "CS10", "B10", 85.0),
        student("s2", "Aarav", "CS2", "B02", 95.0),
        student("s3", "Mohan", null, "CS1", null),
        student("s4", "Bina", "CS5", "B05", 60.0),
        student("s5", "bina", "CS3", "B03", 95.0)
    )

    @Test
    fun rollAsc_ordersNumericallyByRollOrFallbackBleId() {
        val sorted = sortTeacherStudents(sampleStudents, TeacherStudentSortOption.ROLL_ASC)
        assertEquals(listOf("s3", "s2", "s5", "s4", "s1"), sorted.map { it.studentId })
    }

    @Test
    fun attendanceDesc_placesHighestFirstAndNullsLastWithRollTieBreak() {
        val sorted = sortTeacherStudents(sampleStudents, TeacherStudentSortOption.ATTENDANCE_DESC)
        assertEquals(listOf("s2", "s5", "s1", "s4", "s3"), sorted.map { it.studentId })
    }

    @Test
    fun attendanceAsc_placesLowestFirstAndNullsLast() {
        val sorted = sortTeacherStudents(sampleStudents, TeacherStudentSortOption.ATTENDANCE_ASC)
        assertEquals(listOf("s4", "s1", "s2", "s5", "s3"), sorted.map { it.studentId })
    }

    @Test
    fun nameAsc_ordersCaseInsensitivelyWithRollTieBreak() {
        val sorted = sortTeacherStudents(sampleStudents, TeacherStudentSortOption.NAME_ASC)
        assertEquals(listOf("s2", "s5", "s4", "s3", "s1"), sorted.map { it.studentId })
    }
}
