// Graph Engine

package com.college.feature.attendance

import com.college.feature.attendance.network.GraphEngineStatusResponse
import com.college.feature.attendance.network.GraphEngineSwitchRequest
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Gson Suite
class GraphEngineGsonTest {

    // Engine Models
    @Test
    fun gsonRoundTripsGraphEngineModelsWithBackendFieldNames() {
        val gson = Gson()
        val statusJson = """
            {
              "active_version": "3.1",
              "configured_version": "4.2",
              "runtime_override": "3.1",
              "available_versions": ["3.1", "4.2"]
            }
        """.trimIndent()

        val parsed = gson.fromJson(statusJson, GraphEngineStatusResponse::class.java)
        assertEquals("3.1", parsed.activeVersion)
        assertEquals("4.2", parsed.configuredVersion)
        assertEquals("3.1", parsed.runtimeOverride)
        assertEquals(listOf("3.1", "4.2"), parsed.availableVersions)

        val defaultJson = """
            {
              "active_version": "4.2",
              "configured_version": "4.2",
              "runtime_override": null,
              "available_versions": ["3.1", "4.2"]
            }
        """.trimIndent()
        assertNull(gson.fromJson(defaultJson, GraphEngineStatusResponse::class.java).runtimeOverride)

        val reqJson = gson.toJson(GraphEngineSwitchRequest(version = "3.1"))
        assertEquals("""{"version":"3.1"}""", reqJson)
    }
}
