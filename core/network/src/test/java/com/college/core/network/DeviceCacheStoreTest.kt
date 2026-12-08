package com.college.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeviceCacheStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    data class CachedItem(val id: String, val name: String, val count: Int)

    @Test
    fun writeAndReadList_persistsAcrossInstances_andIsolatesUsersAndServers() {
        val dir = tempFolder.newFolder("cache")
        val writer = DeviceCacheStore().apply { initDirectory(dir) }
        val itemsA = listOf(CachedItem("c1", "Algorithms", 3), CachedItem("c2", "OS", 5))
        writer.write("courses", itemsA, userId = "user-a", baseUrl = "https://college-a.example/")

        // Cold restart: fresh store reading the same folder gets exact data back
        val reader = DeviceCacheStore().apply { initDirectory(dir) }
        val restored = reader.readList<CachedItem>(
            "courses",
            userId = "user-a",
            baseUrl = "https://college-a.example/"
        )
        assertEquals(itemsA, restored)

        // Different user or different server URL never reads user-a's cached data
        assertNull(
            reader.readList<CachedItem>(
                "courses",
                userId = "user-b",
                baseUrl = "https://college-a.example/"
            )
        )
        assertNull(
            reader.readList<CachedItem>(
                "courses",
                userId = "user-a",
                baseUrl = "https://college-b.example/"
            )
        )
        assertNull(reader.readList<CachedItem>("courses", userId = null, baseUrl = "https://college-a.example/"))
    }

    @Test
    fun corruptCacheFile_recoversGracefullyAndClearAllWipesDisk() {
        val dir = tempFolder.newFolder("corrupt_cache")
        val store = DeviceCacheStore().apply { initDirectory(dir) }
        store.write("courses", listOf(CachedItem("c1", "DB", 1)), userId = "u1", baseUrl = "https://srv/")
        val cachedFiles = dir.listFiles().orEmpty()
        assertEquals(1, cachedFiles.size)

        // Corrupt JSON on disk should yield null instead of throwing
        cachedFiles[0].writeText("{not valid json", Charsets.UTF_8)
        assertNull(store.readList<CachedItem>("courses", userId = "u1", baseUrl = "https://srv/"))

        // Re-write clean entry and verify clearAll deletes it
        store.write("courses", listOf(CachedItem("c2", "AI", 2)), userId = "u1", baseUrl = "https://srv/")
        assertEquals(1, dir.listFiles()?.size ?: 0)
        store.clearAll()
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }
}
