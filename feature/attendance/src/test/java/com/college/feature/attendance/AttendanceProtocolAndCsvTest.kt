// Protocol Tests

package com.college.feature.attendance

import com.college.feature.attendance.network.AttendanceRecordItem
import com.college.feature.attendance.network.AttendanceSessionResponse
import com.college.feature.attendance.network.CourseResponse
import com.college.feature.attendance.viewmodel.AttendanceBleProtocol
import com.college.feature.attendance.viewmodel.AttendanceCsvExporter
import com.college.feature.attendance.viewmodel.PeerData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Protocol Suite
class AttendanceProtocolAndCsvTest {

    // Device ID
    @Test
    fun deriveShortDeviceId_isDeterministicUppercaseSixHexChars() {
        val a = AttendanceBleProtocol.deriveShortDeviceId("23cs001")
        val b = AttendanceBleProtocol.deriveShortDeviceId("  23CS001 ")
        assertEquals(6, a.length)
        assertEquals(a, b)
        assertTrue(a.all { it in '0'..'9' || it in 'A'..'F' })

        val fallback = AttendanceBleProtocol.deriveShortDeviceId("   ", fallback = "LOCAL1")
        assertEquals(AttendanceBleProtocol.deriveShortDeviceId("LOCAL1"), fallback)
    }

    // Beacon Codec
    @Test
    fun beaconBuildAndParse_supportsCompactAndLegacyPackets() {
        assertEquals("/A1B2Z9Y83", AttendanceBleProtocol.buildTeacherBeacon("A1B2", "Z9Y8", 3))
        assertEquals("/A1B2Z9Y8", AttendanceBleProtocol.buildTeacherBeacon("A1B2", "Z9Y8", null))

        val compactWithSem = AttendanceBleProtocol.parseTeacherBeacon(" /a1b2z9y83 ")
        assertEquals("A1B2", compactWithSem?.token)
        assertEquals("Z9Y8", compactWithSem?.salt)
        assertEquals(3, compactWithSem?.semester)

        val compactNoSem = AttendanceBleProtocol.parseTeacherBeacon("/A1B2Z9Y8")
        assertEquals("A1B2", compactNoSem?.token)
        assertEquals("Z9Y8", compactNoSem?.salt)
        assertNull(compactNoSem?.semester)

        val legacyShort = AttendanceBleProtocol.parseTeacherBeacon("S:ab12:salt:5")
        assertEquals("AB12", legacyShort?.token)
        assertEquals("SALT", legacyShort?.salt)
        assertEquals(5, legacyShort?.semester)

        val legacyLong = AttendanceBleProtocol.parseTeacherBeacon("SESSION:tk09:9988:2")
        assertEquals("TK09", legacyLong?.token)
        assertEquals("9988", legacyLong?.salt)
        assertEquals(2, legacyLong?.semester)

        assertNull(AttendanceBleProtocol.parseTeacherBeacon("/SHORT"))
        assertNull(AttendanceBleProtocol.parseTeacherBeacon("/AB!2Z9Y8"))
        assertNull(AttendanceBleProtocol.parseTeacherBeacon("S:"))
        assertNull(AttendanceBleProtocol.parseTeacherBeacon("UNRELATED"))
    }

    // Verdict Matching
    @Test
    fun verdictParsingAndMatching_coversCompactAndLegacyShapes() {
        assertEquals("3fA9c1", AttendanceBleProtocol.parseVerdictTarget(" \\3fA9c1 "))
        assertEquals("23CS015", AttendanceBleProtocol.parseVerdictTarget("V:23CS015:OK"))
        assertNull(AttendanceBleProtocol.parseVerdictTarget("V:23CS015:FAIL"))
        assertNull(AttendanceBleProtocol.parseVerdictTarget("\\   "))
        assertNull(AttendanceBleProtocol.parseVerdictTarget("NOISE"))

        assertTrue(AttendanceBleProtocol.matchesVerdictTarget("3fa9c1", "3FA9C1", "23CS015"))
        assertTrue(AttendanceBleProtocol.matchesVerdictTarget("23cs015", "3FA9C1", "23CS015"))
        assertTrue(AttendanceBleProtocol.matchesVerdictTarget("015", "3FA9C1", "23CS015"))
        assertFalse(AttendanceBleProtocol.matchesVerdictTarget("999", "3FA9C1", "23CS015"))
        assertFalse(AttendanceBleProtocol.matchesVerdictTarget("   ", "3FA9C1", "23CS015"))
    }

    // Peer Probes — ignores self-echo and malformed prefixes to prevent mesh loops
    @Test
    fun peerProbeParsing_rejectsOwnEchoPrefixesAndGarbage() {
        assertEquals("DEAD01", AttendanceBleProtocol.parsePeerProbe("A1B2dead01", "A1B2", "CAFE99"))
        assertEquals("AA-01Z", AttendanceBleProtocol.parsePeerProbe("A1B2aa-01z", "A1B2", "CAFE99"))
        assertNull(AttendanceBleProtocol.parsePeerProbe("A1B2CAFE99", "A1B2", "CAFE99"))
        assertNull(AttendanceBleProtocol.parsePeerProbe("A1B2DEAD01", "----", "CAFE99"))
        assertNull(AttendanceBleProtocol.parsePeerProbe("/A1B2DEAD01", "/", "CAFE99"))
        assertNull(AttendanceBleProtocol.parsePeerProbe("A1B2BAD!ID", "A1B2", "CAFE99"))
        assertNull(AttendanceBleProtocol.parsePeerProbe("ZZZZDEAD01", "A1B2", "CAFE99"))
    }

    // RSSI Median — caps ring buffer at 10 samples and picks upper-middle index
    @Test
    fun peerDataRingBuffer_capsWindowAndComputesMedian() {
        var peer = PeerData("PEER01")
        for (rssi in listOf(-90, -80, -70, -60, -50, -40, -30, -20, -10, -5, -1)) {
            peer = peer.withSample(rssi, maxSamples = 10)
        }
        assertEquals(10, peer.sampleCount)
        assertEquals(-30, peer.medianRssi)
    }

    // Peer Ranking — drops 1-packet passersby unless <= 2 peers exist for desk testing
    @Test
    fun filterAndRankPeers_dropsSinglePacketHallwayFlukesAndRanksPersistence() {
        val singlePacketPasserby = PeerData("PASSER").withSample(-60)
        val solidMid = PeerData("SOLID1").withSample(-74).withSample(-72)
        val morePersistentTie = PeerData("SOLID2").withSample(-73).withSample(-72).withSample(-71)
        val tooWeak = PeerData("WEAK01").withSample(-90).withSample(-89)

        val ranked = AttendanceBleProtocol.filterAndRankPeers(
            peers = listOf(singlePacketPasserby, solidMid, morePersistentTie, tooWeak),
            rssiCutoff = -86
        )
        assertEquals(listOf("SOLID2", "SOLID1"), ranked)

        val twoPhoneRanked = AttendanceBleProtocol.filterAndRankPeers(
            peers = listOf(singlePacketPasserby),
            rssiCutoff = -86
        )
        assertEquals(listOf("PASSER"), twoPhoneRanked)
    }

    // Timestamp Parsing
    @Test
    fun parseIsoToEpochMs_handlesIsoVariantsAndRejectsGarbage() {
        val utcZ = AttendanceBleProtocol.parseIsoToEpochMs("2026-12-03T06:00:00Z")
        val utcMicros = AttendanceBleProtocol.parseIsoToEpochMs("2026-12-03T06:00:00.123456+00:00")
        val noOffset = AttendanceBleProtocol.parseIsoToEpochMs("2026-12-03T06:00:00")

        assertNotNull(utcZ)
        assertEquals(utcZ!! + 123L, utcMicros)
        assertEquals(utcZ, noOffset)
        assertNull(AttendanceBleProtocol.parseIsoToEpochMs(null))
        assertNull(AttendanceBleProtocol.parseIsoToEpochMs("not-a-timestamp"))
    }

    // CSV Export — verifies numeric roll sorting and BTech-only Branch row
    @Test
    fun csvExporter_sortsLongRollNumbersNumericallyAndRespectsCourseFields() {
        val records = listOf(
            AttendanceRecordItem(
                id = "2",
                bleDeviceId = "DEV02",
                status = "ABSENT",
                verificationMethod = "NONE",
                rollNumber = "230010000010",
                studentName = "Second Listed"
            ),
            AttendanceRecordItem(
                id = "1",
                bleDeviceId = "DEV01",
                status = "VERIFIED",
                verificationMethod = "MESH",
                rollNumber = "230010000002",
                studentName = "First Listed"
            )
        )
        val session = AttendanceSessionResponse(
            id = "sess-1",
            sessionToken = "XK42",
            status = "COMPLETED",
            startedAt = "2026-12-03 10:00",
            records = records,
            courseCode = "CS301",
            courseName = "Algorithms",
            courseProgram = "BTech",
            branch = "CSE",
            semester = "Semester 5",
            classType = "Regular",
            batchType = "Lecture",
            unit = "Unit 2",
            topicCovered = "Dynamic Programming",
            subjectName = "Algorithms"
        )

        val csv = AttendanceCsvExporter.buildCsvReport(
            activeSession = session,
            selectedCourse = CourseResponse(id = "c1", courseCode = "CS301", courseName = "Algorithms"),
            fallbackSessionId = "FALLBACK",
            fallbackRecords = emptyList(),
            selectedClassType = "Regular",
            selectedBatchType = "Lecture",
            selectedUnit = null,
            selectedTopicCovered = null,
            selectedClassSemester = 5
        )

        assertTrue(csv.contains("Course,BTech"))
        assertTrue(csv.contains("Branch,CSE"))
        val firstRowIdx = csv.indexOf("230010000002,First Listed,Present")
        val secondRowIdx = csv.indexOf("230010000010,Second Listed,Absent")
        assertTrue(firstRowIdx > 0)
        assertTrue(secondRowIdx > firstRowIdx)

        val bcaCsv = AttendanceCsvExporter.buildCsvReport(
            activeSession = session.copy(courseProgram = "BCA"),
            selectedCourse = null,
            fallbackSessionId = "XK42",
            fallbackRecords = emptyList(),
            selectedClassType = "Regular",
            selectedBatchType = "Lecture",
            selectedUnit = null,
            selectedTopicCovered = null,
            selectedClassSemester = 5
        )
        assertFalse(bcaCsv.contains("\nBranch,"))
    }

    // Teacher Helpers
    @Test
    fun teacherSectionHelpers_classifyStatusAndCompareRolls() {
        val verified = AttendanceRecordItem(bleDeviceId = "A", status = "VERIFIED", verificationMethod = "MESH")
        val manual = AttendanceRecordItem(bleDeviceId = "B", status = "UNVERIFIED", verificationMethod = "TEACHER_MANUAL")
        val autoLeave = AttendanceRecordItem(bleDeviceId = "L1", status = "LEAVE", verificationMethod = "LEAVE_APPROVAL")
        val manualLeave = AttendanceRecordItem(bleDeviceId = "L2", status = "LEAVE", verificationMethod = "APPROVED_LEAVE")
        val absent = AttendanceRecordItem(bleDeviceId = "C", status = "ABSENT", verificationMethod = "NONE")

        assertTrue(isRecordPresent(verified))
        assertTrue(isRecordPresent(manual))
        assertFalse(isRecordPresent(autoLeave))
        assertFalse(isRecordPresent(manualLeave))
        assertFalse(isRecordPresent(absent))
        assertEquals("Present", getRecordAuditStatus(manual))
        assertEquals("Leave", getRecordAuditStatus(autoLeave))
        assertEquals("Leave", getRecordAuditStatus(manualLeave))
        assertEquals("Absent", getRecordAuditStatus(absent))
        assertTrue(compareRollNumbers("23CS2", "23CS10") < 0)
        assertEquals("Dev Patel", getDisplayStudentName(AttendanceRecordItem(bleDeviceId = "X07", status = "ABSENT", verificationMethod = "NONE", rollNumber = "23CS07")))
    }
}
