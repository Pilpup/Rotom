package com.college.feature.attendance.viewmodel

import com.college.feature.attendance.formatTeacherStudentsClassHeading
import com.college.feature.attendance.network.SavedStudentList
import com.college.feature.attendance.network.TeacherStudentSummaryItem
import com.college.feature.attendance.shortBranchLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun classHeading_formatsShortBranchWithMiddleDotAndSemester() {
        assertEquals("CSE", shortBranchLabel("Computer Science & Engineering"))
        assertEquals("CSE (Cyber)", shortBranchLabel("Computer Science & Engineering (Cyber Security)"))
        assertEquals(
            "CSE · Sem 3",
            formatTeacherStudentsClassHeading("B-Tech", "Computer Science & Engineering", "Semester 3")
        )
        assertEquals(
            "ECE · Sem 5",
            formatTeacherStudentsClassHeading("B-Tech", "ECE", "Semester 5")
        )
    }

    @Test
    fun savedListsSerialization_roundTripsAndTogglesTicksSafely() {
        val lists = listOf(
            SavedStudentList(
                id = "1",
                name = "Assignment 1",
                program = "B-Tech",
                department = "Computer Science & Engineering",
                semester = "Semester 3",
                checkedStudentIds = listOf("s1", "s3")
            ),
            SavedStudentList(
                id = "2",
                name = "Lab File",
                program = "B-Tech",
                department = "AI & ML",
                semester = "Semester 5",
                checkedStudentIds = emptyList()
            )
        )
        val json = encodeSavedStudentLists(lists)
        val decoded = decodeSavedStudentLists(json)
        assertEquals(lists, decoded)

        val toggledOn = toggleSavedListTick(decoded[1], "s9")
        assertEquals(setOf("s9"), toggledOn.checkedIdSet())
        val toggledOff = toggleSavedListTick(toggledOn, "s9")
        assertTrue(toggledOff.checkedIdSet().isEmpty())

        // Legacy JSON missing checked_student_ids must deserialize without nulls
        val legacyJson = """[{"id":"3","name":"Legacy","program":"B-Tech","department":"CSE","semester":"Semester 3"}]"""
        val legacyDecoded = decodeSavedStudentLists(legacyJson)
        assertEquals(1, legacyDecoded.size)
        assertTrue(legacyDecoded.first().checkedIdSet().isEmpty())

        assertTrue(decodeSavedStudentLists(null).isEmpty())
        assertTrue(decodeSavedStudentLists("not-json").isEmpty())
    }
}
