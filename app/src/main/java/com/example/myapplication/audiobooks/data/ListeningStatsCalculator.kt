package com.example.myapplication.audiobooks.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

data class ListenSessionRecord(
    val startedAtMs: Long,
    val listenedMs: Long,
)

data class DailyListeningBucket(
    val date: LocalDate,
    val shortLabel: String,
    val listenedMs: Long,
)

data class ListeningHistoryEntry(
    val workId: String,
    val narrationId: String,
    val variantId: String?,
    val title: String,
    val authors: List<String>,
    val coverUrl: String?,
    val globalMs: Long,
    val totalMs: Long?,
    val speed: Float,
    val finished: Boolean,
    val updatedAtMs: Long,
)

data class ListeningStatsSummary(
    val todayMs: Long,
    val weekMs: Long,
    val allTimeMs: Long,
    val currentStreakDays: Int,
    val longestStreakDays: Int,
    val finishedBooksCount: Int,
    val inProgressBooksCount: Int,
    val dailyBuckets: List<DailyListeningBucket>,
    val recentHistory: List<ListeningHistoryEntry>,
)

/**
 * Pure calculator aggregating raw `audiobook_listen_session` timestamps into daily buckets,
 * today / 7-day / all-time listening totals, and consecutive listening-day streaks.
 */
object ListeningStatsCalculator {
    const val ACTIVE_DAY_THRESHOLD_MS = 5_000L

    fun summarizeSessions(
        sessions: List<ListenSessionRecord>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): SessionAggregates {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val weekStart = today.minusDays(6)

        val byDay = HashMap<LocalDate, Long>()
        var allTimeMs = 0L

        for (s in sessions) {
            if (s.listenedMs <= 0L) continue
            allTimeMs += s.listenedMs
            val day = Instant.ofEpochMilli(s.startedAtMs).atZone(zone).toLocalDate()
            byDay[day] = (byDay[day] ?: 0L) + s.listenedMs
        }

        val todayMs = byDay[today] ?: 0L
        var weekMs = 0L
        val buckets = (0L..6L).map { offset ->
            val date = weekStart.plusDays(offset)
            val ms = byDay[date] ?: 0L
            weekMs += ms
            val label = date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.US)
            DailyListeningBucket(date = date, shortLabel = label, listenedMs = ms)
        }

        val activeDays = byDay.entries
            .filter { it.value >= ACTIVE_DAY_THRESHOLD_MS }
            .map { it.key }
            .toSet()

        var currentStreak = 0
        var cursor = if (today in activeDays) today else today.minusDays(1)
        while (cursor in activeDays) {
            currentStreak++
            cursor = cursor.minusDays(1)
        }

        var longestStreak = 0
        for (day in activeDays.sorted()) {
            if (day.minusDays(1) in activeDays) continue
            var run = 1
            var next = day.plusDays(1)
            while (next in activeDays) {
                run++
                next = next.plusDays(1)
            }
            if (run > longestStreak) longestStreak = run
        }

        return SessionAggregates(
            todayMs = todayMs,
            weekMs = weekMs,
            allTimeMs = allTimeMs,
            currentStreakDays = currentStreak,
            longestStreakDays = longestStreak,
            dailyBuckets = buckets,
        )
    }

    data class SessionAggregates(
        val todayMs: Long,
        val weekMs: Long,
        val allTimeMs: Long,
        val currentStreakDays: Int,
        val longestStreakDays: Int,
        val dailyBuckets: List<DailyListeningBucket>,
    )
}
