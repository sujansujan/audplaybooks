package com.example.myapplication.audiobooks.playback

/**
 * Pure state machine that measures actual wall-clock listening segments and emits completed chunks
 * (`>= MIN_SESSION_MS`) for persistence in `audiobook_listen_session`.
 */
class ListenSessionRecorder {
    data class RecordedSession(
        val narrationId: String,
        val startedAtMs: Long,
        val listenedMs: Long,
        val bookMs: Long,
    )

    private var activeNarrationId: String? = null
    private var startedAtMs: Long = 0L
    private var bookMs: Long = 0L

    fun isActive(): Boolean = activeNarrationId != null

    fun onStart(
        narrationId: String?,
        bookTotalMs: Long,
        nowWallMs: Long,
    ): RecordedSession? {
        if (narrationId.isNullOrBlank()) return null
        if (activeNarrationId == narrationId) return null
        val previous = onStop(nowWallMs)
        activeNarrationId = narrationId
        startedAtMs = nowWallMs
        bookMs = bookTotalMs.coerceAtLeast(0L)
        return previous
    }

    fun onPeriodicFlush(nowWallMs: Long): RecordedSession? {
        val id = activeNarrationId ?: return null
        val elapsed = (nowWallMs - startedAtMs).coerceIn(0L, MAX_CHUNK_MS)
        if (elapsed < PERIODIC_FLUSH_THRESHOLD_MS) return null
        val session = RecordedSession(
            narrationId = id,
            startedAtMs = startedAtMs,
            listenedMs = elapsed,
            bookMs = bookMs,
        )
        startedAtMs = nowWallMs
        return session
    }

    fun onStop(nowWallMs: Long): RecordedSession? {
        val id = activeNarrationId ?: return null
        val elapsed = (nowWallMs - startedAtMs).coerceIn(0L, MAX_CHUNK_MS)
        activeNarrationId = null
        val start = startedAtMs
        startedAtMs = 0L
        if (elapsed < MIN_SESSION_MS) return null
        return RecordedSession(
            narrationId = id,
            startedAtMs = start,
            listenedMs = elapsed,
            bookMs = bookMs,
        )
    }

    companion object {
        const val MIN_SESSION_MS = 5_000L
        const val PERIODIC_FLUSH_THRESHOLD_MS = 60_000L
        const val MAX_CHUNK_MS = 30 * 60_000L
    }
}
