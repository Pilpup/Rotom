// Session State Tests
package com.college.core.network

import com.college.core.model.Role
import com.college.core.model.SessionState
import com.college.core.model.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// State Tests
class SessionManagerStateTest {

    // Session Transitions
    @Test
    fun initialSessionState_isLoadingUntilResolvedOrSignedIn() {
        val manager = SessionManager()
        assertEquals(SessionState.Loading, manager.state.value)
        assertFalse(manager.isReady.value)
        assertFalse(manager.isLoggedIn)

        val user = User(
            id = "u-1",
            name = "Test Student",
            email = "test@univ.edu",
            roles = setOf(Role.STUDENT),
            rollNumber = "2301"
        )
        manager.startSession(user, "token-123")
        assertTrue(manager.state.value is SessionState.Authenticated)
        assertTrue(manager.isLoggedIn)
        assertEquals("token-123", manager.activeToken)

        manager.endSession()
        assertEquals(SessionState.LoggedOut, manager.state.value)
        assertFalse(manager.isLoggedIn)
    }
}
