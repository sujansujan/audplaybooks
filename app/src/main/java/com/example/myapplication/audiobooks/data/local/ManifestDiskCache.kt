package com.example.myapplication.audiobooks.data.local

import android.content.Context
import android.net.Uri
import com.example.myapplication.audiobooks.domain.model.AudioTrack
import com.example.myapplication.audiobooks.domain.model.Chapter
import com.example.myapplication.audiobooks.domain.model.MediaManifest
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import kotlinx.serialization.Serializable

@Serializable
data class CachedTrack(
    val index: Int,
    val url: String,
    val mimeType: String? = null,
    val durationMs: Long? = null,
    val sizeBytes: Long? = null,
)

@Serializable
data class CachedChapter(
    val index: Int,
    val title: String,
    val startMs: Long,
    val durationMs: Long? = null,
)

@Serializable
data class CachedManifest(
    val variant: String,
    val tracks: List<CachedTrack>,
    val chapters: List<CachedChapter>,
    val resolvedAt: Long,
    val schemaVersion: Int = 1,
)

/**
 * Persistent disk cache for non-expiring [MediaManifest]s (local folders, shared folders, and
 * resolved torrents) so cold-starting playback never blocks on re-scanning audio metadata/chapters.
 */
class ManifestDiskCache(
    private val store: JsonMapFileStore<CachedManifest>,
    private val verifyFileUriExists: (String) -> Boolean = { raw ->
        if (!raw.startsWith("file:", ignoreCase = true)) {
            true
        } else {
            runCatching {
                val path = Uri.parse(raw).path
                path != null && File(path).isFile
            }.getOrDefault(false)
        }
    },
) {
    constructor(context: Context) : this(
        JsonMapFileStore(
            File(context.filesDir, "audiobooks/manifest_cache.json"),
            CachedManifest.serializer(),
            "ManifestDiskCache",
        ),
    )

    suspend fun get(variant: VariantId): MediaManifest? {
        store.ensureLoaded()
        val cached = store[variant.value] ?: return null
        if (cached.schemaVersion < CURRENT_SCHEMA_VERSION || cached.tracks.isEmpty()) {
            store.update { it - variant.value }
            return null
        }
        val firstUrl = cached.tracks.first().url
        val lastUrl = cached.tracks.last().url
        if (!verifyFileUriExists(firstUrl) || !verifyFileUriExists(lastUrl)) {
            store.update { it - variant.value }
            return null
        }
        return MediaManifest(
            variant = variant,
            tracks = cached.tracks.map {
                AudioTrack(
                    index = it.index,
                    url = it.url,
                    mimeType = it.mimeType,
                    durationMs = it.durationMs,
                    sizeBytes = it.sizeBytes,
                )
            },
            chapters = cached.chapters.map {
                Chapter(
                    index = it.index,
                    title = it.title,
                    startMs = it.startMs,
                    durationMs = it.durationMs,
                )
            },
            resolvedAt = cached.resolvedAt,
            expiresAt = null,
        )
    }

    suspend fun put(manifest: MediaManifest) {
        if (manifest.expiresAt != null || manifest.tracks.isEmpty()) return
        store.ensureLoaded()
        val entry = CachedManifest(
            variant = manifest.variant.value,
            tracks = manifest.tracks.map {
                CachedTrack(
                    index = it.index,
                    url = it.url,
                    mimeType = it.mimeType,
                    durationMs = it.durationMs,
                    sizeBytes = it.sizeBytes,
                )
            },
            chapters = manifest.chapters.map {
                CachedChapter(
                    index = it.index,
                    title = it.title,
                    startMs = it.startMs,
                    durationMs = it.durationMs,
                )
            },
            resolvedAt = manifest.resolvedAt,
            schemaVersion = CURRENT_SCHEMA_VERSION,
        )
        store.update { it + (manifest.variant.value to entry) }
    }

    suspend fun remove(variant: VariantId) {
        store.ensureLoaded()
        if (store[variant.value] != null) {
            store.update { it - variant.value }
        }
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
    }
}
