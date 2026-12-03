package com.college.feature.attendance.viewmodel

import com.college.feature.attendance.extractSubjectName
import com.college.feature.attendance.getDisplayStudentName
import com.college.feature.attendance.isRecordPresent
import com.college.feature.attendance.network.AttendanceRecordItem
import com.college.feature.attendance.network.AttendanceSessionResponse
import com.college.feature.attendance.network.CourseResponse
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

internal object AttendanceCsvExporter {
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

        sb.append("Course,$courseProg\n")
        if (courseProg != "BCA") {
            sb.append("Branch,$branch\n")
        }
        sb.append("Semester,$sem\n")
        sb.append("Subject Name,\"$subject\"\n")
        sb.append("Class Type,$clsType\n")
        sb.append("Batch,$batch\n")
        sb.append("Unit,$unit\n")
        sb.append("Topic Covered,\"$topic\"\n")
        val timestamp = activeSession?.startedAt ?: AttendanceExportDateFormats.formatExportNow()
        sb.append("Date,$timestamp\n")
        sb.append("Session Code,$sid\n\n")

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
            val status = if (isRecordPresent(rec)) "Present" else "Absent"
            sb.append("$roll,\"$studentName\",$status\n")
        }
        return sb.toString()
    }
}
