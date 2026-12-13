package com.example.myapplication.audiobooks.data

import com.example.myapplication.audiobooks.playback.ListenSessionRecorder
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ListeningStatsCalculatorTest {

    @Test
    fun `summarizeSessions computes today, 7-day window, all-time, buckets, and streaks`() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2026, 12, 13)
        fun dayMs(daysAgo: Long): Long = today.minusDays(daysAgo).atStartOfDay(zone).toInstant().toEpochMilli() + 3_600_000L
        val nowMs = dayMs(0) + 1_000_000L

        val sessions = listOf(
            // Older than 7 days -> counted in allTime only
            ListenSessionRecord(dayMs(10), 1_800_000L),
            // Gap at 3 days ago breaks streak!
            ListenSessionRecord(dayMs(4), 600_000L),
            // Consecutive 3-day streak ending today (day 2, day 1, day 0)
            ListenSessionRecord(dayMs(2), 900_000L),
            ListenSessionRecord(dayMs(1), 1_200_000L),
            ListenSessionRecord(dayMs(0), 1_500_000L),
            // Below 5s threshold on day 5 should not start a streak
            ListenSessionRecord(dayMs(5), 2_000L),
        )

        val summary = ListeningStatsCalculator.summarizeSessions(sessions, nowMs, zone)

        assertEquals(1_500_000L, summary.todayMs)
        assertEquals(1_500_000L + 1_200_000L + 900_000L + 600_000L + 2_000L, summary.weekMs)
        assertEquals(1_800_000L + summary.weekMs, summary.allTimeMs)
        assertEquals(3, summary.currentStreakDays)
        assertEquals(3, summary.longestStreakDays)
        assertEquals(7, summary.dailyBuckets.size)
        assertEquals(today, summary.dailyBuckets.last().date)
        assertEquals(1_500_000L, summary.dailyBuckets.last().listenedMs)
    }

    @Test
    fun `ListenSessionRecorder ignores sub-5s noise and caps periodic chunks`() {
        val recorder = ListenSessionRecorder()
        assertNull(recorder.onStart("nar-1", 100_000L, 1_000L))
        // Stop after 3s -> ignored
        assertNull(recorder.onStop(4_000L))

        // Start, wait 65s -> periodic flush emits 65s
        assertNull(recorder.onStart("nar-1", 100_000L, 10_000L))
        assertNull(recorder.onPeriodicFlush(30_000L))
        val flushed = recorder.onPeriodicFlush(75_000L)
        assertNotNull(flushed)
        assertEquals(65_000L, flushed?.listenedMs)

        // Switching books flushes previous remaining 10s segment
        val switched = recorder.onStart("nar-2", 200_000L, 85_000L)
        assertEquals("nar-1", switched?.narrationId)
        assertEquals(10_000L, switched?.listenedMs)

        // Stop caps huge clock jumps to 30m
        val capped = recorder.onStop(85_000L + 4 * 3_600_000L)
        assertEquals(ListenSessionRecorder.MAX_CHUNK_MS, capped?.listenedMs)
    }
}
