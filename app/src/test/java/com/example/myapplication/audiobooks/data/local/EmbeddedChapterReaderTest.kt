package com.example.myapplication.audiobooks.data.local

import org.junit.Assert.assertEquals
import org.junit.Test

class EmbeddedChapterReaderTest {

    @Test
    fun `normalizeChapters sorts, deduplicates by startMs, and computes missing durations`() {
        val raw = listOf(
            EmbeddedChapter("Chapter 2", startMs = 60_000L, durationMs = null),
            EmbeddedChapter("Chapter 1", startMs = 0L, durationMs = null),
            EmbeddedChapter("Duplicate 1", startMs = 0L, durationMs = 5_000L),
            EmbeddedChapter("Chapter 3", startMs = 150_000L, durationMs = 0L),
            EmbeddedChapter("Invalid", startMs = -500L, durationMs = 10_000L),
        )

        val normalized = EmbeddedChapterReader.normalizeChapters(raw, trackDurationMs = 210_000L)

        assertEquals(3, normalized.size)
        assertEquals("Chapter 1", normalized[0].title)
        assertEquals(0L, normalized[0].startMs)
        assertEquals(60_000L, normalized[0].durationMs)

        assertEquals("Chapter 2", normalized[1].title)
        assertEquals(60_000L, normalized[1].startMs)
        assertEquals(90_000L, normalized[1].durationMs)

        assertEquals("Chapter 3", normalized[2].title)
        assertEquals(150_000L, normalized[2].startMs)
        assertEquals(60_000L, normalized[2].durationMs)
    }

    @Test
    fun `normalizeChapters preserves explicit positive durations`() {
        val raw = listOf(
            EmbeddedChapter("Opening", startMs = 0L, durationMs = 45_000L),
            EmbeddedChapter("Part Two", startMs = 45_000L, durationMs = 55_000L),
        )

        val normalized = EmbeddedChapterReader.normalizeChapters(raw, trackDurationMs = 100_000L)

        assertEquals(listOf(45_000L, 55_000L), normalized.map { it.durationMs })
    }
}
