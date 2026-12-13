// Face Evidence

package com.college.feature.attendance

import com.college.feature.attendance.network.AttendanceRecordItem
import com.college.feature.attendance.network.FlaggedMismatchItem
import com.college.feature.attendance.network.FlaggedPairItem
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Evidence Suite
class FaceEvidenceResolutionTest {

    // Evidence Resolution
    @Test
    fun resolveRecordFaceEvidence_matchesMismatchPairAndNormalRowsCleanly() {
        val mismatchRec = AttendanceRecordItem(
            id = "r1",
            bleDeviceId = "DEV101",
            status = "IDENTITY_MISMATCH_REVIEW",
            verificationMethod = "FACE_1TO1_MISMATCH",
            rollNumber = "22CS04"
        )
        val dupRec = AttendanceRecordItem(
            id = "r2",
            bleDeviceId = "DEV202",
            status = "UNVERIFIED",
            verificationMethod = "FACE_BIOMETRIC_MATCH",
            rollNumber = "22CS19"
        )
        val cleanRec = AttendanceRecordItem(
            id = "r3",
            bleDeviceId = "DEV303",
            status = "VERIFIED",
            verificationMethod = "MUTUAL_NEIGHBOR",
            rollNumber = "22CS25"
        )

        val mismatches = listOf(
            FlaggedMismatchItem(
                studentKey = "DEV101",
                rollNumber = "22CS04",
                similarityScore = 0.42,
                threshold = 0.50,
                imageB64 = "abc"
            )
        )
        val pairs = listOf(
            FlaggedPairItem(
                studentAKey = "DEV201",
                studentARoll = "22CS18",
                studentBKey = "DEV202",
                studentBRoll = "22CS19",
                similarityScore = 0.89,
                imageAB64 = "imgA",
                imageBB64 = "imgB"
            )
        )

        val evMismatch = resolveRecordFaceEvidence(mismatchRec, pairs, mismatches)
        assertTrue(evMismatch is FaceEvidence.Mismatch && evMismatch.mismatch?.imageB64 == "abc")

        val evDup = resolveRecordFaceEvidence(dupRec, pairs, mismatches)
        assertTrue(evDup is FaceEvidence.DuplicatePair && evDup.pair?.imageAB64 == "imgA")

        assertNull(resolveRecordFaceEvidence(cleanRec, pairs, mismatches))
    }
}
