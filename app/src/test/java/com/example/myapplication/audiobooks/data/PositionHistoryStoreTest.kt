package com.example.myapplication.audiobooks.data

import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PositionHistoryStoreTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = kotlin.io.path.createTempDirectory("position_history_test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `records newest first, deduplicates close checkpoints, enforces cap, persists across reload, and clears`() = runBlocking {
        var now = 10_000L
        val file = File(tempDir, "position_history.json")
        val store = PositionHistoryStore(
            store = JsonMapFileStore(file, ListSerializer(PositionHistoryEntry.serializer()), "HistoryTest"),
            nowMs = { now },
        )

        store.record("nar-1", 100_000L, "Chapter 1", "Paused")
        // Within 5s position and 10s wall time -> deduplicated
        now = 15_000L
        store.record("nar-1", 102_000L, "Chapter 1", "Paused")
        assertEquals(1, store.loadHistory("nar-1").size)

        // Larger jump -> recorded as newest
        now = 20_000L
        store.record("nar-1", 300_000L, "Chapter 3", "Before seek")
        val items = store.loadHistory("nar-1")
        assertEquals(2, items.size)
        assertEquals(300_000L, items[0].globalMs)
        assertEquals("Before seek", items[0].reason)
        assertEquals(100_000L, items[1].globalMs)

        // Cap at MAX_ENTRIES (30)
        for (i in 1..40) {
            now += 20_000L
            store.record("nar-1", i * 50_000L + 1_000_000L, "Chapter $i", "Paused")
        }
        val capped = store.loadHistory("nar-1")
        assertEquals(PositionHistoryStore.MAX_ENTRIES, capped.size)
        assertEquals(40 * 50_000L + 1_000_000L, capped.first().globalMs)

        // Reload from disk with a new instance
        val reloaded = PositionHistoryStore(
            store = JsonMapFileStore(file, ListSerializer(PositionHistoryEntry.serializer()), "HistoryTest2"),
            nowMs = { now },
        )
        assertEquals(PositionHistoryStore.MAX_ENTRIES, reloaded.loadHistory("nar-1").size)
        assertEquals(capped.first(), reloaded.history("nar-1").first().first())

        // Clear removes only that narration
        reloaded.clear("nar-1")
        assertTrue(reloaded.loadHistory("nar-1").isEmpty())
    }
}
