package com.example.myapplication.audiobooks.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.example.myapplication.data.local.AudiobookDatabase
import com.example.myapplication.data.local.Audiobook_bookmark
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Bookmark at a global position across the tracks of a narration. */
data class AudiobookMarker(
    val id: String,
    val globalMs: Long,
    val createdAt: Long,
    val chapterIndex: Int = 0,
    val note: String? = null,
)

/**
 * Per-narration bookmarks stored in `audiobook_bookmark`.
 */
class AudiobookMarkerStore(private val db: AudiobookDatabase) {
    private val q get() = db.audiobookQueries

    fun markers(narrationId: String): Flow<List<AudiobookMarker>> =
        q.bookmarksByNarration(narrationId).asFlow().mapToList(Dispatchers.IO)
            .map { rows ->
                rows.map {
                    AudiobookMarker(
                        id = it.id,
                        globalMs = it.global_ms,
                        createdAt = it.created_at,
                        chapterIndex = it.chapter_idx.toInt(),
                        note = it.note,
                    )
                }
            }
            .distinctUntilChanged()

    suspend fun add(narrationId: String, globalMs: Long, chapterIndex: Int, chapterOffsetMs: Long) =
        withContext(Dispatchers.IO) {
            val existing = q.bookmarksByNarration(narrationId).executeAsList()
            if (existing.any { kotlin.math.abs(it.global_ms - globalMs) < MERGE_WINDOW_MS }) return@withContext
            runCatching {
                q.insertBookmark(
                    Audiobook_bookmark(
                        id = UUID.randomUUID().toString(),
                        narration_id = narrationId,
                        global_ms = globalMs,
                        chapter_idx = chapterIndex.toLong(),
                        chapter_offset_ms = chapterOffsetMs,
                        note = null,
                        created_at = System.currentTimeMillis(),
                    ),
                )
            }
        }

    suspend fun updateNote(markerId: String, note: String?) = withContext(Dispatchers.IO) {
        q.updateBookmarkNote(note?.trim()?.takeIf { it.isNotEmpty() }, markerId)
    }

    suspend fun remove(marker: AudiobookMarker) = withContext(Dispatchers.IO) {
        q.deleteBookmark(marker.id)
    }

    companion object {
        const val MERGE_WINDOW_MS = 5_000L
    }
}
