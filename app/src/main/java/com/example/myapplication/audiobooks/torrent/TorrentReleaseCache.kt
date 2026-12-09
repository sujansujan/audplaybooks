package com.example.myapplication.audiobooks.torrent

import android.content.Context
import com.example.myapplication.audiobooks.domain.source.SourceId
import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import kotlinx.serialization.Serializable

@Serializable
data class CachedTorrentRelease(
    val magnetUri: String,
    val hash: String,
    val bitrateKbps: Int? = null,
    val totalSec: Long? = null,
)

/**
 * Persistent cache of resolved torrent magnet URIs / info-hashes so reopening or streaming a
 * book from AudioBookBay / PirateBay / pasted magnets never re-fetches the tracker website.
 */
class TorrentReleaseCache(
    private val store: JsonMapFileStore<CachedTorrentRelease>,
) {
    constructor(context: Context) : this(
        JsonMapFileStore(
            File(context.filesDir, "audiobooks/torrent_releases.json"),
            CachedTorrentRelease.serializer(),
            "TorrentReleases",
        ),
    )

    suspend fun get(source: SourceId, key: String): TorrentRelease? {
        store.ensureLoaded()
        val entry = store[cacheKey(source, key)] ?: return null
        val link = TorrentLink.Magnet(entry.magnetUri)
        if (link.hash == null) return null
        return TorrentRelease(link, entry.bitrateKbps, entry.totalSec)
    }

    suspend fun put(source: SourceId, key: String, release: TorrentRelease) {
        val magnet = release.link as? TorrentLink.Magnet ?: return
        val hash = magnet.hash ?: return
        store.update { current ->
            current + (
                cacheKey(source, key) to CachedTorrentRelease(
                    magnetUri = magnet.uri,
                    hash = hash,
                    bitrateKbps = release.bitrateKbps,
                    totalSec = release.totalSec,
                )
            )
        }
    }

    suspend fun exportAll(): Map<String, CachedTorrentRelease> {
        store.ensureLoaded()
        return store.value
    }

    suspend fun importAll(entries: Map<String, CachedTorrentRelease>) {
        if (entries.isEmpty()) return
        store.ensureLoaded()
        store.update { current -> entries + current }
    }

    private fun cacheKey(source: SourceId, key: String): String = "${source.value}:$key"
}
