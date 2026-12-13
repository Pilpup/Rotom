// Saved List

package com.college.feature.attendance

import com.college.feature.attendance.network.ChecklistMarkState
import com.college.feature.attendance.network.SavedStudentList
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Gson Suite
class SavedListGsonTest {

    // Transient Caches
    @Test
    fun gsonDeserializedSavedStudentList_initializesTransientSetCachesSafely() {
        val json = """
            {
              "id": "list-1",
              "name": "Lab A",
              "program": "B-Tech",
              "department": "CSE",
              "semester": "3",
              "checked_student_ids": ["s1", "s2"],
              "marked_student_ids": ["s3"],
              "columns": [
                {
                  "id": "col-1",
                  "name": "Week 1",
                  "ticked_ids": ["s1"],
                  "marked_ids": ["s2", "s3"]
                }
              ]
            }
        """.trimIndent()

        val parsed = Gson().fromJson(json, SavedStudentList::class.java)
        assertEquals(setOf("s1", "s2"), parsed.checkedIdSet())
        assertEquals(setOf("s3"), parsed.markedIdSet())
        assertEquals(ChecklistMarkState.TICKED, parsed.stateFor("s1"))
        assertEquals(ChecklistMarkState.MARKED, parsed.stateFor("s3"))
        assertEquals(ChecklistMarkState.UNMARKED, parsed.stateFor("s99"))

        val col = parsed.effectiveColumns().single()
        assertTrue("s1" in col.tickedIdSet())
        assertEquals(setOf("s2", "s3"), col.markedIdSet())
    }
}
