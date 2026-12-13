package com.example.myapplication.audiobooks.data

import android.content.Context
import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
data class PositionHistoryEntry(
    val globalMs: Long,
    val chapterTitle: String,
    val reason: String,
    val timestampMs: Long,
)

/**
 * Per-narration chronological log of recent listening checkpoints (pauses, seek jumps,
 * chapter skips, sleep timer stops) so users can recover immediately from accidental seeks or falling asleep.
 */
class PositionHistoryStore(
    private val store: JsonMapFileStore<List<PositionHistoryEntry>>,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context, nowMs: () -> Long = System::currentTimeMillis) : this(
        store = JsonMapFileStore(
            File(context.filesDir, "audiobooks/position_history.json"),
            ListSerializer(PositionHistoryEntry.serializer()),
            "PositionHistory",
        ),
        nowMs = nowMs,
    )

    fun history(narrationId: String): Flow<List<PositionHistoryEntry>> =
        store.flow.map { it[narrationId].orEmpty() }

    suspend fun loadHistory(narrationId: String): List<PositionHistoryEntry> {
        store.ensureLoaded()
        return store[narrationId].orEmpty()
    }

    suspend fun record(
        narrationId: String,
        globalMs: Long,
        chapterTitle: String,
        reason: String,
    ) {
        if (narrationId.isBlank() || globalMs < 0L) return
        val now = nowMs()
        val cleanChapter = chapterTitle.trim()
        val entry = PositionHistoryEntry(
            globalMs = globalMs,
            chapterTitle = cleanChapter,
            reason = reason,
            timestampMs = now,
        )
        store.update { map ->
            val current = map[narrationId].orEmpty()
            val top = current.firstOrNull()
            if (top != null &&
                kotlin.math.abs(top.globalMs - globalMs) < DEDUP_MS &&
                now - top.timestampMs < DEDUP_WINDOW_WALL_MS
            ) {
                return@update map
            }
            map + (narrationId to (listOf(entry) + current).take(MAX_ENTRIES))
        }
    }

    suspend fun clear(narrationId: String) {
        store.ensureLoaded()
        if (store[narrationId] != null) {
            store.update { it - narrationId }
        }
    }

    companion object {
        const val MAX_ENTRIES = 30
        const val DEDUP_MS = 5_000L
        const val DEDUP_WINDOW_WALL_MS = 10_000L
    }
}
