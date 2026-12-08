package com.example.myapplication.audiobooks.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.domain.model.MediaManifest
import com.example.myapplication.audiobooks.domain.model.TrackUriCodec
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.model.WorkId
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.domain.source.SourceId
import com.example.myapplication.audiobooks.torrent.TorrentEngine
import com.example.myapplication.audiobooks.torrent.TorrentFiles
import com.example.myapplication.audiobooks.torrent.TorrentReleaseCache
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient

enum class DownloadStatus {
    IDLE,
    CONNECTING,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
}

data class BookDownloadState(
    val variantId: String,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progress: Float = 0f,
    val speedBytesPerSec: Long = 0L,
    val peers: Int = 0,
    val streamReady: Boolean = false,
    val error: String? = null,
)

/**
 * Coordinates sequential downloads for both BitTorrent audiobooks (AudioBookBay / PirateBay / magnets)
 * and HTTP audiobook streams so the user can tap Listen immediately while downloading continues.
 */
@UnstableApi
class AudiobookDownloadManager(
    private val context: Context,
    private val resolver: ManifestResolver,
    private val torrents: TorrentEngine,
    private val streamCache: AudiobookStreamCache,
    private val okHttpClient: OkHttpClient,
    private val repository: AudiobookRepository,
    private val releaseCache: TorrentReleaseCache? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val torrentHashes = ConcurrentHashMap<String, String>()
    private val _downloads = MutableStateFlow<Map<String, BookDownloadState>>(emptyMap())
    val downloads: StateFlow<Map<String, BookDownloadState>> = _downloads.asStateFlow()

    fun refreshState(variantId: VariantId) {
        val key = variantId.value
        val knownHash = torrentHashes[key]
        if (knownHash != null) {
            torrents.snapshot(knownHash)?.let { snap -> publishTorrentSnapshot(key, snap) }
            return
        }
        scope.launch {
            val source = key.substringBefore(':')
            val itemKey = key.substringAfter(':')
            val hash = torrentHashes[key]
                ?: releaseCache?.get(SourceId(source), itemKey)?.link?.hash?.also { torrentHashes[key] = it }
                ?: if (source == "magnet" && Regex("^[0-9a-fA-F]{40}$").matches(itemKey)) {
                    itemKey.lowercase().also { torrentHashes[key] = it }
                } else {
                    null
                }
            if (hash != null) {
                val snap = torrents.snapshot(hash)
                if (snap != null) {
                    publishTorrentSnapshot(key, snap)
                    if (!snap.isFinished && !snap.isPaused && jobs[key]?.isActive != true) {
                        watchTorrent(key, hash)
                    }
                }
            }
        }
    }

    fun startDownload(variantId: VariantId, workId: WorkId) {
        val key = variantId.value
        jobs[key]?.cancel()
        setState(BookDownloadState(variantId = key, status = DownloadStatus.CONNECTING))
        jobs[key] = scope.launch {
            try {
                repository.setInLibrary(workId, true)
                val manifest = resolver.manifest(variantId)
                val firstUrl = manifest.tracks.firstOrNull()?.url
                    ?: throw IllegalStateException("No playable audio tracks found")
                if (firstUrl.startsWith("vetro-torrent://")) {
                    val hash = firstUrl.removePrefix("vetro-torrent://").substringBefore('/').lowercase()
                    torrentHashes[key] = hash
                    val info = torrents.cached(hash)
                        ?: throw IllegalStateException("Torrent metadata not cached")
                    val files = info.files()
                    val audioIndices = (0 until info.numFiles())
                        .filter { TorrentFiles.isAudio(files.fileName(it)) }
                        .toSet()
                    torrents.startSequentialDownload(info, audioIndices)
                    watchTorrentLoop(key, hash)
                } else if (firstUrl.startsWith("http://") || firstUrl.startsWith("https://")) {
                    downloadHttpSequentially(variantId, manifest)
                } else {
                    setState(BookDownloadState(key, status = DownloadStatus.COMPLETED, progress = 1f, streamReady = true))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState(
                    BookDownloadState(
                        variantId = key,
                        status = DownloadStatus.FAILED,
                        error = e.message ?: "Download failed",
                    ),
                )
            }
        }
    }

    fun pauseDownload(variantId: VariantId) {
        val key = variantId.value
        jobs.remove(key)?.cancel()
        torrentHashes[key]?.let { hash ->
            torrents.pauseTorrent(hash)
            torrents.snapshot(hash)?.let { publishTorrentSnapshot(key, it) }
            return
        }
        val prev = _downloads.value[key] ?: return
        setState(prev.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L))
    }

    fun resumeDownload(variantId: VariantId, workId: WorkId) {
        val key = variantId.value
        val hash = torrentHashes[key]
        if (hash != null && torrents.cached(hash) != null) {
            jobs[key]?.cancel()
            torrents.resumeTorrent(hash)
            watchTorrent(key, hash)
        } else {
            startDownload(variantId, workId)
        }
    }

    fun deleteDownload(variantId: VariantId) {
        val key = variantId.value
        jobs.remove(key)?.cancel()
        torrentHashes.remove(key)?.let { torrents.deleteTorrent(it) }
        _downloads.update { it - key }
    }

    private fun watchTorrent(key: String, hash: String) {
        jobs[key]?.cancel()
        jobs[key] = scope.launch {
            watchTorrentLoop(key, hash)
        }
    }

    private suspend fun watchTorrentLoop(key: String, hash: String) {
        while (scope.isActive) {
            val snap = torrents.snapshot(hash) ?: break
            publishTorrentSnapshot(key, snap)
            if (snap.isFinished || snap.isPaused) break
            delay(POLL_MS)
        }
    }

    private fun publishTorrentSnapshot(key: String, snap: com.example.myapplication.audiobooks.torrent.TorrentDownloadSnapshot) {
        val status = when {
            snap.isFinished -> DownloadStatus.COMPLETED
            snap.isPaused -> DownloadStatus.PAUSED
            else -> DownloadStatus.DOWNLOADING
        }
        setState(
            BookDownloadState(
                variantId = key,
                status = status,
                downloadedBytes = snap.downloadedBytes,
                totalBytes = snap.totalBytes,
                progress = snap.progress,
                speedBytesPerSec = snap.downloadRateBytesPerSec.toLong(),
                peers = snap.numPeers,
                streamReady = snap.streamReady,
            ),
        )
    }

    private suspend fun downloadHttpSequentially(variantId: VariantId, manifest: MediaManifest) {
        val key = variantId.value
        val tracks = manifest.tracks
        val estimatedTotal = tracks.sumOf { it.sizeBytes ?: 0L }
        val okHttpFactory = OkHttpDataSource.Factory(okHttpClient as Call.Factory)
        val cacheDataSource = CacheDataSource.Factory()
            .setCache(streamCache.cache)
            .setUpstreamDataSourceFactory(okHttpFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()

        var accumulatedBytes = 0L
        var lastEmitMs = 0L
        tracks.forEachIndexed { index, _ ->
            val trackKey = TrackUriCodec.encode(variantId, index)
            val resolved = resolver.resolve(variantId, index)
            val knownLen = ContentMetadata.getContentLength(streamCache.cache.getContentMetadata(trackKey))
            if (knownLen > 0L && streamCache.cache.getCachedBytes(trackKey, 0L, knownLen) >= knownLen) {
                accumulatedBytes += knownLen
                val total = maxOf(estimatedTotal, accumulatedBytes)
                setState(
                    BookDownloadState(
                        variantId = key,
                        status = DownloadStatus.DOWNLOADING,
                        downloadedBytes = accumulatedBytes,
                        totalBytes = total,
                        progress = if (total > 0L) (accumulatedBytes.toFloat() / total).coerceIn(0f, 0.99f) else (index + 1).toFloat() / tracks.size,
                        streamReady = true,
                    ),
                )
                return@forEachIndexed
            }

            val dataSpec = DataSpec.Builder()
                .setUri(resolved.url)
                .setKey(trackKey)
                .setHttpRequestHeaders(resolved.headers)
                .setPosition(0L)
                .setLength(C.LENGTH_UNSET.toLong())
                .build()

            var trackCached = 0L
            CacheWriter(cacheDataSource, dataSpec, ByteArray(HTTP_BUFFER_BYTES)) { requestLength, bytesCached, _ ->
                trackCached = bytesCached
                val now = System.currentTimeMillis()
                if (now - lastEmitMs >= 500L) {
                    lastEmitMs = now
                    val totalDownloaded = accumulatedBytes + bytesCached
                    val total = maxOf(estimatedTotal, if (requestLength != C.LENGTH_UNSET.toLong()) totalDownloaded else 0L)
                    val progress = if (total > 0L) {
                        (totalDownloaded.toFloat() / total).coerceIn(0f, 0.99f)
                    } else {
                        ((index + 0.5f) / tracks.size.coerceAtLeast(1)).coerceIn(0f, 0.99f)
                    }
                    setState(
                        BookDownloadState(
                            variantId = key,
                            status = DownloadStatus.DOWNLOADING,
                            downloadedBytes = totalDownloaded,
                            totalBytes = total,
                            progress = progress,
                            streamReady = totalDownloaded >= STREAM_READY_BYTES || index > 0,
                        ),
                    )
                }
            }.cache()
            val finalTrackLen = ContentMetadata.getContentLength(streamCache.cache.getContentMetadata(trackKey))
            accumulatedBytes += if (finalTrackLen > 0L) finalTrackLen else trackCached
        }

        val finalTotal = maxOf(estimatedTotal, accumulatedBytes)
        setState(
            BookDownloadState(
                variantId = key,
                status = DownloadStatus.COMPLETED,
                downloadedBytes = accumulatedBytes,
                totalBytes = finalTotal,
                progress = 1f,
                streamReady = true,
            ),
        )
    }

    private fun setState(state: BookDownloadState) {
        _downloads.update { it + (state.variantId to state) }
    }

    private companion object {
        const val POLL_MS = 1_000L
        const val HTTP_BUFFER_BYTES = 128 * 1024
        const val STREAM_READY_BYTES = 2L * 1024 * 1024
    }
}
