package com.college.feature.attendance.viewmodel

import com.college.feature.attendance.extractSubjectName
import com.college.feature.attendance.getDisplayStudentName
import com.college.feature.attendance.getRecordAuditStatus
import com.college.feature.attendance.network.AttendanceRecordItem
import com.college.feature.attendance.network.AttendanceSessionResponse
import com.college.feature.attendance.network.ChecklistMarkState
import com.college.feature.attendance.network.CourseResponse
import com.college.feature.attendance.network.SavedStudentList
import com.college.feature.attendance.network.TeacherStudentSummaryItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Export Dates — ThreadLocal SimpleDateFormat keeps formatting thread-safe without allocations
internal object AttendanceExportDateFormats {
    private val exportLocalFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    }
    private val historyIsoLocalFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault())
    }

    fun formatExportNow(): String = exportLocalFormat.get()?.format(Date()).orEmpty()

    fun formatHistoryTimestampNow(): String = historyIsoLocalFormat.get()?.format(Date()).orEmpty()
}

// CSV Exporter
internal object AttendanceCsvExporter {
    // Session CSV — sorts numerically by roll digits and escapes RFC-4180 cells
    fun buildCsvReport(
        activeSession: AttendanceSessionResponse?,
        selectedCourse: CourseResponse?,
        fallbackSessionId: String,
        fallbackRecords: List<AttendanceRecordItem>,
        selectedClassType: String,
        selectedBatchType: String,
        selectedUnit: String?,
        selectedTopicCovered: String?,
        selectedClassSemester: Int?
    ): String {
        val code = activeSession?.courseCode ?: selectedCourse?.courseCode ?: "N/A"
        val name = activeSession?.courseName ?: selectedCourse?.courseName ?: "N/A"
        val sid = activeSession?.sessionToken ?: fallbackSessionId
        val recordsToExport = activeSession?.records ?: fallbackRecords

        val sb = StringBuilder()
        sb.append("Session Details\n")

        val courseProg = activeSession?.courseProgram?.takeIf { it.isNotBlank() }
            ?: activeSession?.eligibilityProgram?.takeIf { it.isNotBlank() }
            ?: selectedCourse?.program
            ?: "N/A"
        val branch = activeSession?.branch?.takeIf { it.isNotBlank() }
            ?: activeSession?.eligibilityDepartment?.takeIf { it.isNotBlank() }
            ?: selectedCourse?.department
            ?: "N/A"
        val sem = activeSession?.semester?.takeIf { it.isNotBlank() }
            ?: activeSession?.eligibilitySemester?.let { "Semester $it" }
            ?: Regex("Semester\\s*\\d", RegexOption.IGNORE_CASE).find(code)?.value
            ?: Regex("Sem\\s*\\d", RegexOption.IGNORE_CASE).find(code)?.value
            ?: selectedClassSemester?.let { "Semester $it" }
            ?: "N/A"
        val subject = activeSession?.subjectName?.takeIf { it.isNotBlank() }
            ?: extractSubjectName(name, code)
        val remainder = if (name.contains("•")) name.substringAfter("•").trim() else name
        val clsType = activeSession?.classType?.takeIf { it.isNotBlank() } ?: selectedClassType.ifBlank {
            when {
                remainder.contains("Extra", ignoreCase = true) -> "Extra"
                remainder.contains("Adjustment", ignoreCase = true) -> "Adjustment"
                else -> "Regular"
            }
        }
        val batch = activeSession?.batchType?.takeIf { it.isNotBlank() } ?: selectedBatchType.ifBlank {
            when {
                remainder.contains("Lab", ignoreCase = true) -> "Lab"
                remainder.contains("Tutorial", ignoreCase = true) -> "Tutorial"
                else -> "Lecture"
            }
        }
        val unit = activeSession?.unit?.takeIf { it.isNotBlank() }
            ?: Regex("Unit\\s*\\d", RegexOption.IGNORE_CASE).find(remainder)?.value
            ?: selectedUnit?.takeIf { it.isNotBlank() }
            ?: "N/A"
        val topic = activeSession?.topicCovered?.takeIf { it.isNotBlank() }
            ?: if (remainder.contains("(") && remainder.contains(")")) {
                val inside = remainder.substringAfter("(").substringBefore(")")
                if (inside.contains("•")) inside.substringAfter("•").trim() else inside.trim()
            } else {
                selectedTopicCovered?.takeIf { it.isNotBlank() } ?: "N/A"
            }

        sb.append("Course,${escapeCsvCell(courseProg)}\n")
        if (courseProg != "BCA") {
            sb.append("Branch,${escapeCsvCell(branch)}\n")
        }
        sb.append("Semester,${escapeCsvCell(sem)}\n")
        sb.append("Subject Name,${escapeCsvCell(subject)}\n")
        sb.append("Class Type,${escapeCsvCell(clsType)}\n")
        sb.append("Batch,${escapeCsvCell(batch)}\n")
        sb.append("Unit,${escapeCsvCell(unit)}\n")
        sb.append("Topic Covered,${escapeCsvCell(topic)}\n")
        val timestamp = activeSession?.startedAt ?: AttendanceExportDateFormats.formatExportNow()
        sb.append("Date,${escapeCsvCell(timestamp)}\n")
        sb.append("Session Code,${escapeCsvCell(sid)}\n\n")

        sb.append("Roll Number,Student Name,Status\n")
        val sortedList = recordsToExport.sortedWith { r1, r2 ->
            val roll1 = r1.rollNumber?.takeIf { it.isNotBlank() } ?: r1.bleDeviceId.removePrefix("BLE-")
            val roll2 = r2.rollNumber?.takeIf { it.isNotBlank() } ?: r2.bleDeviceId.removePrefix("BLE-")
            val d1 = roll1.filter { it.isDigit() }.toLongOrNull() ?: 0L
            val d2 = roll2.filter { it.isDigit() }.toLongOrNull() ?: 0L
            if (d1 != d2) d1.compareTo(d2) else roll1.compareTo(roll2)
        }

        for (rec in sortedList) {
            val roll = rec.rollNumber?.takeIf { it.isNotBlank() } ?: rec.bleDeviceId.removePrefix("BLE-")
            val studentName = getDisplayStudentName(rec)
            val status = getRecordAuditStatus(rec)
            sb.append("${escapeCsvCell(roll)},${escapeCsvCell(studentName)},${escapeCsvCell(status)}\n")
        }
        return sb.toString()
    }

    // Cell Escaping
    private fun escapeCsvCell(raw: String): String {
        val escaped = raw.replace("\"", "\"\"")
        return if (escaped.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"$escaped\""
        } else {
            escaped
        }
    }

    // Mark Label
    private fun ChecklistMarkState.toCsvLabel(): String = when (this) {
        ChecklistMarkState.TICKED -> "Ticked"
        ChecklistMarkState.MARKED -> "Marked"
        ChecklistMarkState.UNMARKED -> "Unmarked"
    }

    // Saved-List CSV
    fun buildSavedListCsvReport(
        savedList: SavedStudentList,
        students: List<TeacherStudentSummaryItem>,
        sortOption: TeacherStudentSortOption = TeacherStudentSortOption.ROLL_ASC
    ): String {
        val sb = StringBuilder()
        sb.append("List Details\n")
        sb.append("List Name,${escapeCsvCell(savedList.name)}\n")
        if (savedList.program.isNotBlank()) {
            sb.append("Course,${escapeCsvCell(savedList.program)}\n")
        }
        if (savedList.department.isNotBlank()) {
            sb.append("Branch,${escapeCsvCell(savedList.department)}\n")
        }
        if (savedList.semester.isNotBlank()) {
            sb.append("Semester,${escapeCsvCell(savedList.semester)}\n")
        }
        sb.append("Exported At,${escapeCsvCell(AttendanceExportDateFormats.formatExportNow())}\n\n")

        val isCombined = savedList.isCombinedList()
        val ordered = sortTeacherStudents(
            students,
            if (isCombined) sortOption else TeacherStudentSortOption.ROLL_ASC
        )

        if (!isCombined) {
            sb.append("Roll Number,Student Name,Status\n")
            for (st in ordered) {
                val roll = st.rollNumber?.takeIf { it.isNotBlank() } ?: st.bleDeviceId
                val status = savedList.stateFor(st.studentId).toCsvLabel()
                sb.append("${escapeCsvCell(roll)},${escapeCsvCell(st.name)},$status\n")
            }
        } else {
            val cols = savedList.effectiveColumns()
            sb.append("Roll Number,Student Name")
            for (col in cols) {
                sb.append(",${escapeCsvCell(col.name)}")
            }
            sb.append('\n')
            for (st in ordered) {
                val roll = st.rollNumber?.takeIf { it.isNotBlank() } ?: st.bleDeviceId
                sb.append("${escapeCsvCell(roll)},${escapeCsvCell(st.name)}")
                for (col in cols) {
                    val status = col.stateFor(st.studentId).toCsvLabel()
                    sb.append(",$status")
                }
                sb.append('\n')
            }
        }
        return sb.toString()
    }
}
