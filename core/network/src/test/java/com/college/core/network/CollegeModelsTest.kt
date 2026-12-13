// College Model Tests
package com.college.core.network

import com.college.core.model.BranchConfig
import com.college.core.model.CollegeAcademicConfig
import com.college.core.model.ProgramConfig
import com.college.core.model.Role
import com.college.core.model.RollNumberRule
import com.college.core.model.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Model Tests
class CollegeModelsTest {

    // Academic Config
    @Test
    fun collegeAcademicConfig_filtersProgramsBranchesAndValidatesRollPattern() {
        val cfg = CollegeAcademicConfig(
            programs = listOf(
                ProgramConfig(
                    name = "B.Tech",
                    semesterCount = 8,
                    branches = listOf(
                        BranchConfig("CSE", "Computer Science"),
                        BranchConfig("ECE", "Electronics")
                    )
                ),
                ProgramConfig(
                    name = "BCA",
                    semesterCount = 6,
                    branches = listOf(BranchConfig("CA", "Computer Applications"))
                )
            ),
            rollNumberRule = RollNumberRule(
                regex = "^202\\d[A-Z]{2}\\d{3}$",
                example = "2024CS001",
                hint = "Format: YYYYBBNNN (e.g. 2024CS001)"
            ),
            emailDomains = listOf("nitc.ac.in")
        )

        assertEquals(listOf("B.Tech", "BCA"), cfg.programOptions())
        assertEquals(8, cfg.semesterCountFor("B-Tech"))
        assertEquals(6, cfg.semesterCountFor("BCA"))
        assertEquals(listOf("CSE", "ECE"), cfg.branchesFor("B.Tech").map { it.code })
        assertEquals(listOf("CA"), cfg.branchesFor("bca").map { it.code })

        assertNull(cfg.rollRuleError("2024cs001"))
        assertNotNull(cfg.rollRuleError("bad"))
        assertEquals("Enter your roll number", cfg.rollRuleError("   "))
    }

    // Cache Isolation
    @Test
    fun user_isSemesterPausedAndTermScopedCacheKeyIsolatesCollegesAndTerms() {
        val activeUser = User(
            id = "u1",
            name = "Alice",
            email = "alice@itg.edu",
            roles = setOf(Role.STUDENT),
            collegeId = "col-itg",
            collegeCode = "ITG",
            semesterStatus = "ACTIVE",
            activeTermId = "term-1"
        )
        val pausedSameCollegeNewTerm = activeUser.copy(
            semesterStatus = "PAUSED",
            activeTermId = "term-2"
        )
        val otherCollegeSameTermId = activeUser.copy(
            collegeId = "col-nitc",
            collegeCode = "NITC"
        )

        assertFalse(activeUser.isSemesterPaused())
        assertTrue(pausedSameCollegeNewTerm.isSemesterPaused())

        val keyT1 = DeviceCacheStore.termScopedKey("past_sessions", activeUser)
        val keyT2 = DeviceCacheStore.termScopedKey("past_sessions", pausedSameCollegeNewTerm)
        val keyOtherCollege = DeviceCacheStore.termScopedKey("past_sessions", otherCollegeSameTermId)

        assertNotEquals(keyT1, keyT2)
        assertNotEquals(keyT1, keyOtherCollege)
    }
}
