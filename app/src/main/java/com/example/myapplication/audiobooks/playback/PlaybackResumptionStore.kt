package com.example.myapplication.audiobooks.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.example.myapplication.audiobooks.domain.model.TrackUriCodec
import org.json.JSONArray
import org.json.JSONObject

/** Local snapshot for Media3 playback resumption, avoiding full queue JSON rewrites when unchanged. */
class PlaybackResumptionStore(context: Context) {
    private val prefs = context.getSharedPreferences("audiobook_playback_resumption", Context.MODE_PRIVATE)
    private var lastQueueSignature: String? = null
    private var lastSavedPositionMs = Long.MIN_VALUE
    private var lastSavedIndex = -1
    private var lastSavedMediaId: String? = null

    fun save(player: Player, force: Boolean = false) {
        val item = player.currentMediaItem ?: return
        val uri = item.localConfiguration?.uri ?: return
        if (!supported(uri)) return
        val index = player.currentMediaItemIndex
        val pos = player.currentPosition.coerceAtLeast(0L)
        if (!force &&
            item.mediaId == lastSavedMediaId &&
            index == lastSavedIndex &&
            kotlin.math.abs(pos - lastSavedPositionMs) < MIN_POSITION_DELTA_MS
        ) {
            return
        }
        val count = player.mediaItemCount
        val firstId = if (count > 0) player.getMediaItemAt(0).mediaId else ""
        val lastId = if (count > 0) player.getMediaItemAt(count - 1).mediaId else ""
        val signature = "$count|$firstId|$lastId|${item.mediaId}|${item.mediaMetadata.title}"
        val editor = prefs.edit()
            .putInt(KEY_INDEX, index)
            .putString(KEY_URI, uri.toString())
            .putString(KEY_ID, item.mediaId)
            .putString(KEY_TITLE, item.mediaMetadata.title?.toString())
            .putString(KEY_ALBUM, item.mediaMetadata.albumTitle?.toString())
            .putString(KEY_ARTIST, item.mediaMetadata.artist?.toString())
            .putLong(KEY_POSITION, pos)
        if (signature != lastQueueSignature) {
            val queue = JSONArray()
            for (index in 0 until count) {
                val queued = player.getMediaItemAt(index)
                val queuedUri = queued.localConfiguration?.uri ?: return
                if (!supported(queuedUri)) return
                queue.put(JSONObject().apply {
                    put("uri", queuedUri.toString())
                    put("id", queued.mediaId)
                    put("title", queued.mediaMetadata.title?.toString())
                    put("album", queued.mediaMetadata.albumTitle?.toString())
                    put("artist", queued.mediaMetadata.artist?.toString())
                    put("displayTitle", queued.mediaMetadata.displayTitle?.toString())
                    // Без extras восстановленная из системы очередь теряла книгу: ни прогресса, ни автора.
                    queued.mediaMetadata.extras?.let { extras ->
                        put("workId", extras.getString("workId"))
                        put("narrationId", extras.getString("narrationId"))
                        put("author", extras.getString(AudiobookMediaText.AUTHOR))
                    }
                    put("narrator", queued.mediaMetadata.albumArtist?.toString())
                    put("artwork", queued.mediaMetadata.artworkUri?.toString())
                    put("mime", queued.localConfiguration?.mimeType)
                })
            }
            editor.putString(KEY_QUEUE, queue.toString())
            lastQueueSignature = signature
        }
        editor.apply()
        lastSavedPositionMs = pos
        lastSavedIndex = index
        lastSavedMediaId = item.mediaId
    }

    fun load(): Snapshot? {
        prefs.getString(KEY_QUEUE, null)?.let { raw ->
            runCatching {
                val array = JSONArray(raw)
                val items = (0 until array.length()).map { index ->
                    val entry = array.getJSONObject(index)
                    val uri = Uri.parse(entry.getString("uri"))
                    require(supported(uri))
                    val extras = android.os.Bundle().apply {
                        entry.optString("workId").takeIf(String::isNotBlank)?.let { putString("workId", it) }
                        entry.optString("narrationId").takeIf(String::isNotBlank)?.let { putString("narrationId", it) }
                        if (entry.has("author")) putString(AudiobookMediaText.AUTHOR, entry.optString("author"))
                    }
                    val metadata = MediaMetadata.Builder()
                        .setTitle(entry.optString("title"))
                        .setDisplayTitle(entry.optString("displayTitle").ifBlank { entry.optString("album") }.ifBlank { null })
                        .setAlbumTitle(entry.optString("album"))
                        .setArtist(entry.optString("artist"))
                        .apply { if (!extras.isEmpty) setExtras(extras) }
                        .setAlbumArtist(entry.optString("narrator"))
                        .apply { entry.optString("artwork").takeIf(String::isNotBlank)?.let { setArtworkUri(Uri.parse(it)) } }
                        .build()
                    MediaItem.Builder()
                        .setMediaId(entry.getString("id"))
                        .setUri(uri)
                        .setMediaMetadata(metadata)
                        .apply { entry.optString("mime").takeIf(String::isNotBlank)?.let(::setMimeType) }
                        .build()
                }
                val index = prefs.getInt(KEY_INDEX, 0)
                require(items.isNotEmpty() && index in items.indices)
                Snapshot(items, index, prefs.getLong(KEY_POSITION, 0L).coerceAtLeast(0L))
            }.getOrNull()?.let { return it }
        }
        val uri = prefs.getString(KEY_URI, null)?.let(Uri::parse) ?: return null
        if (!supported(uri)) return null
        val metadata = MediaMetadata.Builder()
            .setTitle(prefs.getString(KEY_TITLE, null))
            .setAlbumTitle(prefs.getString(KEY_ALBUM, null))
            .setArtist(prefs.getString(KEY_ARTIST, null))
            .build()
        val item = MediaItem.Builder()
            .setMediaId(prefs.getString(KEY_ID, null).orEmpty())
            .setUri(uri)
            .setMediaMetadata(metadata)
            .build()
        return Snapshot(listOf(item), 0, prefs.getLong(KEY_POSITION, 0L).coerceAtLeast(0L))
    }

    data class Snapshot(val items: List<MediaItem>, val mediaIndex: Int, val positionMs: Long) {
        val item: MediaItem get() = items[mediaIndex]
    }

    private fun supported(uri: Uri): Boolean = uri.scheme in setOf("content", "file") ||
        TrackUriCodec.decode(uri.toString()) != null

    private companion object {
        const val KEY_URI = "uri"
        const val KEY_QUEUE = "queue"
        const val KEY_INDEX = "index"
        const val KEY_ID = "media_id"
        const val KEY_TITLE = "title"
        const val KEY_ALBUM = "album"
        const val KEY_ARTIST = "artist"
        const val KEY_POSITION = "position_ms"
        const val MIN_POSITION_DELTA_MS = 5_000L
    }
}
