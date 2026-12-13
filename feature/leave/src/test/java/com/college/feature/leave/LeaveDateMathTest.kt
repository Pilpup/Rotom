// Date Tests
package com.college.feature.leave

import com.college.core.model.UtcIsoDateFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

// Date Math
class LeaveDateMathTest {

    // Timezone Roundtrip
    @Test
    fun utcIsoDateFormat_roundTripsConsistentlyAcrossTimezones() {
        val originalTz = TimeZone.getDefault()
        try {
            for (tzId in listOf("UTC", "Asia/Kolkata", "America/Los_Angeles")) {
                TimeZone.setDefault(TimeZone.getTimeZone(tzId))
                val millis = parseLeaveDate("2026-11-13")
                assertNotNull("Expected valid millis in $tzId", millis)
                assertEquals("2026-11-13", formatLeaveDate(millis))
                assertEquals("2026-11-13", UtcIsoDateFormat.formatMillis(millis))
            }
        } finally {
            TimeZone.setDefault(originalTz)
        }
    }

    // Invalid Dates
    @Test
    fun utcIsoDateFormat_rejectsInvalidDatesAndMalformedStrings() {
        assertNull(parseLeaveDate(null))
        assertNull(parseLeaveDate(""))
        assertNull(parseLeaveDate("2026-02-30"))
        assertNull(parseLeaveDate("13-11-2026"))
        assertNull(UtcIsoDateFormat.parseDate("not-a-date"))
        assertEquals("", formatLeaveDate(null))
    }

    // Range Overlap
    @Test
    fun leaveRangesOverlap_detectsIntersectionAndDisjointRanges() {
        val d10 = parseLeaveDate("2026-11-10")!!
        val d12 = parseLeaveDate("2026-11-12")!!
        val d13 = parseLeaveDate("2026-11-13")!!
        val d15 = parseLeaveDate("2026-11-15")!!

        assertTrue(leaveRangesOverlap(d10, d12, d12, d15))
        assertTrue(leaveRangesOverlap(d10, d15, d12, d13))
        assertFalse(leaveRangesOverlap(d10, d12, d13, d15))
    }

    // Display Formatting
    @Test
    fun prettyLeaveFormatting_rendersExpectedDisplayOrFallback() {
        val originalTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals("13 Nov 2026", prettyLeaveDate("2026-11-13"))
            assertEquals("bad-date", prettyLeaveDate("bad-date"))
            assertEquals("13 Nov 2026, 9:41 AM", prettyLeaveTimestamp("2026-11-13T09:41:00Z"))
            assertEquals("13 Nov 2026, 9:41 AM", prettyLeaveTimestamp("2026-11-13T09:41:00.123456Z"))
            assertEquals("", prettyLeaveTimestamp(null))
            assertEquals("2026/11/13 09:41", prettyLeaveTimestamp("2026/11/13T09:41:00"))
        } finally {
            TimeZone.setDefault(originalTz)
        }
    }

    // Calendar Grid
    @Test
    fun buildCalendarWeeksForMonth_hidesDatesBeforeMinDateAndTrimsPastWeeks() {
        // Mid-Month Min — Dec 3 is Thursday so Sun-Wed stay blank
        val dec3 = parseLeaveDate("2026-12-03")!!
        val weeksFromDec3 = buildCalendarWeeksForMonth(2026, 11, dec3)
        val firstRow = weeksFromDec3.first()
        assertEquals(listOf(null, null, null, null, dec3), firstRow.take(5))
        val visibleDates = weeksFromDec3.flatten().filterNotNull()
        assertEquals(dec3, visibleDates.first())
        assertEquals(parseLeaveDate("2026-12-31"), visibleDates.last())

        // Late-Month Min — trims empty leading weeks
        val dec24 = parseLeaveDate("2026-12-24")!!
        val weeksFromDec24 = buildCalendarWeeksForMonth(2026, 11, dec24)
        assertEquals(2, weeksFromDec24.size)
        assertEquals(dec24, weeksFromDec24.flatten().filterNotNull().first())
    }

    // Letter Formatting
    @Test
    fun smartLeaveLetterFormatting_compressesRangesAndDerivesYear() {
        val originalTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals("for 1 day on 4 Dec 2026", formatSmartLeaveSpan("2026-12-04", "2026-12-04"))
            assertEquals("for 3 days from 4 to 6 Dec 2026", formatSmartLeaveSpan("2026-12-04", "2026-12-06"))
            assertEquals("for 5 days from 28 Nov to 2 Dec 2026", formatSmartLeaveSpan("2026-11-28", "2026-12-02"))
            assertEquals("for 4 days from 30 Dec 2026 to 2 Jan 2027", formatSmartLeaveSpan("2026-12-30", "2027-01-02"))

            assertEquals(
                "Attending sister's wedding.\nI request you to please grant me leave for 3 days from 4 to 6 Dec 2026.",
                formatSmartLeaveLetterBody("attending sister's wedding", "2026-12-04", "2026-12-06")
            )

            assertEquals("1st Year", formatStudentYearLabel(1))
            assertEquals("2nd Year", formatStudentYearLabel(3))
            assertEquals("3rd Year", formatStudentYearLabel(5))
            assertEquals("4th Year", formatStudentYearLabel(8))

            // Discrete Dates
            assertEquals("Select Date", formatSelectedLeaveDatesLabel(emptyList()))
            val dec10 = parseLeaveDate("2026-12-10")!!
            val dec11 = parseLeaveDate("2026-12-11")!!
            val dec12 = parseLeaveDate("2026-12-12")!!
            val dec14 = parseLeaveDate("2026-12-14")!!
            assertEquals("10 Dec 2026", formatSelectedLeaveDatesLabel(listOf(dec10)))
            assertEquals("10–12 Dec 2026", formatSelectedLeaveDatesLabel(listOf(dec10, dec11, dec12)))
            assertEquals("10, 12, 14 Dec 2026", formatSelectedLeaveDatesLabel(listOf(dec10, dec12, dec14)))
            assertEquals(
                "for 2 days (10, 12 Dec 2026)",
                formatSmartLeaveSpan("2026-12-10", "2026-12-12", listOf("2026-12-10", "2026-12-12"))
            )
        } finally {
            TimeZone.setDefault(originalTz)
        }
    }
}
