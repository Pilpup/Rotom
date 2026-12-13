// Teacher Roster

package com.college.feature.attendance.viewmodel

import com.college.feature.attendance.formatSavedListSubtitle
import com.college.feature.attendance.formatTeacherStudentsClassHeading
import com.college.feature.attendance.network.ChecklistMarkState
import com.college.feature.attendance.network.SavedStudentList
import com.college.feature.attendance.network.TeacherStudentSummaryItem
import com.college.feature.attendance.shortBranchLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Roster Suite
class TeacherStudentsSortTest {

    // Test Fixture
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

    // Sample Data
    private val sampleStudents = listOf(
        student("s1", "Zara", "CS10", "B10", 85.0),
        student("s2", "Aarav", "CS2", "B02", 95.0),
        student("s3", "Mohan", null, "CS1", null),
        student("s4", "Bina", "CS5", "B05", 60.0),
        student("s5", "bina", "CS3", "B03", 95.0)
    )

    // Roll Sort
    @Test
    fun rollAsc_ordersNumericallyByRollOrFallbackBleId() {
        val sorted = sortTeacherStudents(sampleStudents, TeacherStudentSortOption.ROLL_ASC)
        assertEquals(listOf("s3", "s2", "s5", "s4", "s1"), sorted.map { it.studentId })
    }

    // Attendance Descending
    @Test
    fun attendanceDesc_placesHighestFirstAndNullsLastWithRollTieBreak() {
        val sorted = sortTeacherStudents(sampleStudents, TeacherStudentSortOption.ATTENDANCE_DESC)
        assertEquals(listOf("s2", "s5", "s1", "s4", "s3"), sorted.map { it.studentId })
    }

    // Attendance Ascending
    @Test
    fun attendanceAsc_placesLowestFirstAndNullsLast() {
        val sorted = sortTeacherStudents(sampleStudents, TeacherStudentSortOption.ATTENDANCE_ASC)
        assertEquals(listOf("s4", "s1", "s2", "s5", "s3"), sorted.map { it.studentId })
    }

    // Name Sort
    @Test
    fun nameAsc_ordersCaseInsensitivelyWithRollTieBreak() {
        val sorted = sortTeacherStudents(sampleStudents, TeacherStudentSortOption.NAME_ASC)
        assertEquals(listOf("s2", "s5", "s4", "s3", "s1"), sorted.map { it.studentId })
    }

    // Heading Format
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
        val previewItem = SavedStudentList(
            id = "p1",
            name = "Assignment 1",
            program = "B-Tech",
            department = "Computer Science & Engineering",
            semester = "Sem 3",
            subjectName = "Data Structures"
        )
        assertEquals("B-Tech · CSE · Sem 3", formatSavedListSubtitle(previewItem))
    }

    // List Serialization — ensures legacy payloads missing checked/marked ID arrays decode without nulls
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

        val toggledTicked = toggleSavedListTick(decoded[1], "s9")
        assertEquals(ChecklistMarkState.TICKED, toggledTicked.stateFor("s9"))
        assertEquals(setOf("s9"), toggledTicked.checkedIdSet())
        assertTrue(toggledTicked.markedIdSet().isEmpty())

        val toggledMarked = toggleSavedListTick(toggledTicked, "s9")
        assertEquals(ChecklistMarkState.MARKED, toggledMarked.stateFor("s9"))
        assertTrue(toggledMarked.checkedIdSet().isEmpty())
        assertEquals(setOf("s9"), toggledMarked.markedIdSet())

        val toggledUnmarked = toggleSavedListTick(toggledMarked, "s9")
        assertEquals(ChecklistMarkState.UNMARKED, toggledUnmarked.stateFor("s9"))
        assertTrue(toggledUnmarked.checkedIdSet().isEmpty())
        assertTrue(toggledUnmarked.markedIdSet().isEmpty())

        val legacyJson = """[{"id":"3","name":"Legacy","program":"B-Tech","department":"CSE","semester":"Semester 3"}]"""
        val legacyDecoded = decodeSavedStudentLists(legacyJson)
        assertEquals(1, legacyDecoded.size)
        assertTrue(legacyDecoded.first().checkedIdSet().isEmpty())
        assertTrue(legacyDecoded.first().markedIdSet().isEmpty())

        assertTrue(decodeSavedStudentLists(null).isEmpty())
        assertTrue(decodeSavedStudentLists("not-json").isEmpty())
    }

    // Combined Columns
    @Test
    fun combineSavedLists_preservesBothColumnsAndTogglesIndependently() {
        val list1 = SavedStudentList(
            id = "1",
            name = "Assign 1",
            program = "B-Tech",
            department = "CSE",
            semester = "Semester 3",
            checkedStudentIds = listOf("s1"),
            markedStudentIds = listOf("s2")
        )
        val list2 = SavedStudentList(
            id = "2",
            name = "Assign 2",
            program = "B-Tech",
            department = "CSE",
            semester = "Semester 3",
            checkedStudentIds = listOf("s2")
        )

        var seq = 0
        val combined = buildCombinedSavedStudentList(
            id = "c1",
            name = "Combined",
            firstList = list1,
            secondList = list2,
            columnIdGenerator = { "col_${++seq}" }
        )

        assertTrue(combined.isCombinedList())
        val cols = combined.effectiveColumns()
        assertEquals(2, cols.size)
        assertEquals("Assign 1", cols[0].name)
        assertEquals(ChecklistMarkState.TICKED, cols[0].stateFor("s1"))
        assertEquals(ChecklistMarkState.MARKED, cols[0].stateFor("s2"))
        assertEquals("Assign 2", cols[1].name)
        assertEquals(ChecklistMarkState.UNMARKED, cols[1].stateFor("s1"))
        assertEquals(ChecklistMarkState.TICKED, cols[1].stateFor("s2"))

        val updated = toggleSavedListColumnTick(combined, cols[1].id, "s1")
        val updatedCols = updated.effectiveColumns()
        assertEquals(ChecklistMarkState.TICKED, updatedCols[0].stateFor("s1"))
        assertEquals(ChecklistMarkState.TICKED, updatedCols[1].stateFor("s1"))

        val roundTripped = decodeSavedStudentLists(encodeSavedStudentLists(listOf(updated)))
        assertEquals(listOf(updated), roundTripped)
    }

    // List CSV
    @Test
    fun savedListCsvExporter_exportsSingleAndCombinedListsAccurately() {
        val roster = listOf(
            student("s2", "Zara", "CS10", "B10", 80.0),
            student("s1", "Aarav, Jr.", "CS2", "B02", 95.0),
            student("s3", "Mohan", "CS5", "B05", 60.0)
        )
        val single = SavedStudentList(
            id = "1",
            name = "Assignment 1",
            program = "B-Tech",
            department = "CSE",
            semester = "Semester 3",
            checkedStudentIds = listOf("s1"),
            markedStudentIds = listOf("s3")
        )
        val singleCsv = AttendanceCsvExporter.buildSavedListCsvReport(single, roster)
        assertTrue(singleCsv.contains("List Name,Assignment 1"))
        assertTrue(singleCsv.contains("Roll Number,Student Name,Status"))
        assertTrue(singleCsv.contains("CS2,\"Aarav, Jr.\",Ticked"))
        assertTrue(singleCsv.contains("CS5,Mohan,Marked"))
        assertTrue(singleCsv.contains("CS10,Zara,Unmarked"))

        val combined = buildCombinedSavedStudentList(
            id = "c1",
            name = "Term Work",
            firstList = single,
            secondList = single.copy(
                id = "2",
                name = "Lab File",
                checkedStudentIds = listOf("s2", "s3"),
                markedStudentIds = emptyList()
            ),
            columnIdGenerator = { java.util.UUID.randomUUID().toString() }
        )
        val combinedCsv = AttendanceCsvExporter.buildSavedListCsvReport(
            savedList = combined,
            students = roster,
            sortOption = TeacherStudentSortOption.ATTENDANCE_DESC
        )
        assertTrue(combinedCsv.contains("Roll Number,Student Name,Assignment 1,Lab File"))
        assertTrue(combinedCsv.contains("CS2,\"Aarav, Jr.\",Ticked,Unmarked"))
        assertTrue(combinedCsv.contains("CS10,Zara,Unmarked,Ticked"))
        assertTrue(combinedCsv.contains("CS5,Mohan,Marked,Ticked"))
        assertTrue(combinedCsv.indexOf("CS2") < combinedCsv.indexOf("CS10"))
        assertTrue(combinedCsv.indexOf("CS10") < combinedCsv.indexOf("CS5"))
    }
}
