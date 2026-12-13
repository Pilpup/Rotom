// Sort Tests
package com.college.feature.leave

import com.college.feature.leave.network.LeaveApplicationResponse
import org.junit.Assert.assertEquals
import org.junit.Test

// History Sort
class LeaveHistorySortTest {

    // Pending Priority
    @Test
    fun sortLeaveHistoryApplications_pinsPendingOnTopNewestFirst() {
        val apps = listOf(
            LeaveApplicationResponse(id = "approved-new", status = "APPROVED", createdAt = "2026-12-03T10:00:00Z"),
            LeaveApplicationResponse(id = "pending-old", status = "PENDING", createdAt = "2026-12-01T10:00:00Z"),
            LeaveApplicationResponse(id = "rejected-mid", status = "REJECTED", createdAt = "2026-12-02T10:00:00Z"),
            LeaveApplicationResponse(id = "pending-new", status = "PENDING", createdAt = "2026-12-04T10:00:00Z")
        )

        val sorted = sortLeaveHistoryApplications(apps)

        assertEquals(
            listOf("pending-new", "pending-old", "approved-new", "rejected-mid"),
            sorted.map { it.id }
        )
    }
}
