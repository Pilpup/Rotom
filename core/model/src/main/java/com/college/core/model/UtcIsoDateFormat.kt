// Date Formatter — ThreadLocal UTC yyyy-MM-dd for bare calendar dates without timezone shift

package com.college.core.model

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object UtcIsoDateFormat {
    val UTC_ZONE: TimeZone = TimeZone.getTimeZone("UTC")

    private val threadFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            isLenient = false
            timeZone = UTC_ZONE
        }
    }

    private val prettyFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("dd MMM yyyy", Locale.US).apply {
            timeZone = UTC_ZONE
        }
    }

    // Date Parsing
    fun parseDate(raw: String?): Date? {
        if (raw.isNullOrBlank()) return null
        return try {
            threadFormat.get()?.parse(raw.trim())
        } catch (_: ParseException) {
            null
        }
    }

    // Millis Parsing
    fun parseMillis(raw: String?): Long? = parseDate(raw)?.time

    // Date Formatting
    fun formatDate(date: Date): String = threadFormat.get()?.format(date).orEmpty()

    // Millis Formatting
    fun formatMillis(millis: Long?): String {
        if (millis == null) return ""
        return formatDate(Date(millis))
    }

    // Display Date
    fun prettyDate(rawIso: String): String {
        val millis = parseMillis(rawIso) ?: return rawIso
        return prettyFormat.get()?.format(Date(millis)) ?: rawIso
    }

    // Today Midnight — projects local calendar date onto UTC midnight
    fun todayUtcMidnightMillis(): Long {
        val local = Calendar.getInstance()
        return Calendar.getInstance(UTC_ZONE).apply {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    // Range Overlap
    fun rangesOverlap(aFrom: Long, aTo: Long, bFrom: Long, bTo: Long): Boolean =
        !(aTo < bFrom || aFrom > bTo)
}
