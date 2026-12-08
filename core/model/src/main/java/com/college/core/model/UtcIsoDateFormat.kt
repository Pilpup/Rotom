package com.college.core.model

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Thread-cached parser/formatter for bare wire calendar dates (`yyyy-MM-dd`) pinned to UTC.
 * Only for calendar-date strings without time-of-day components; display timestamp formatters
 * with device-local timezones remain scoped to their respective feature screens.
 */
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

    fun parseDate(raw: String?): Date? {
        if (raw.isNullOrBlank()) return null
        return try {
            threadFormat.get()?.parse(raw.trim())
        } catch (_: ParseException) {
            null
        }
    }

    fun parseMillis(raw: String?): Long? = parseDate(raw)?.time

    fun formatDate(date: Date): String = threadFormat.get()?.format(date).orEmpty()

    fun formatMillis(millis: Long?): String {
        if (millis == null) return ""
        return formatDate(Date(millis))
    }

    fun prettyDate(rawIso: String): String {
        val millis = parseMillis(rawIso) ?: return rawIso
        return prettyFormat.get()?.format(Date(millis)) ?: rawIso
    }

    fun todayUtcMidnightMillis(): Long {
        val local = Calendar.getInstance()
        return Calendar.getInstance(UTC_ZONE).apply {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    fun rangesOverlap(aFrom: Long, aTo: Long, bFrom: Long, bTo: Long): Boolean =
        !(aTo < bFrom || aFrom > bTo)
}
