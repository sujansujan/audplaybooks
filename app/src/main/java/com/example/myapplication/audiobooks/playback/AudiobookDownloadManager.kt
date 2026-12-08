package com.example.myapplication.audiobooks.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.data.local.AudiobookStorageFolder
import com.example.myapplication.audiobooks.domain.model.MediaManifest
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.model.WorkId
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.domain.source.SourceId
import com.example.myapplication.audiobooks.torrent.TorrentDownloadSnapshot
import com.example.myapplication.audiobooks.torrent.TorrentEngine
import com.example.myapplication.audiobooks.torrent.TorrentFiles
import com.example.myapplication.audiobooks.torrent.TorrentReleaseCache
import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import java.io.FileOutputStream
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
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request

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
    val title: String = "",
    val author: String = "",
    val coverUrl: String? = null,
    val source: String = "",
    val key: String = "",
    val localPath: String? = null,
)

@Serializable
data class DownloadedHttpBook(
    val title: String,
    val author: String,
    val coverUrl: String? = null,
    val source: String,
    val key: String,
    val folderPath: String,
    val tracks: Map<Int, String> = emptyMap(),
    val totalBytes: Long = 0L,
    val completed: Boolean = false,
)

@Serializable
data class DownloadedTorrentRecord(
    val hash: String,
    val title: String,
    val author: String,
    val coverUrl: String? = null,
    val source: String,
    val key: String,
)

/**
 * Coordinates sequential downloads for both BitTorrent audiobooks (AudioBookBay / PirateBay / magnets)
 * and HTTP audiobook streams directly into [AudiobookStorageFolder] so files are playable locally
 * inside AudPlayBooks and accessible to other audiobook apps.
 */
@UnstableApi
class AudiobookDownloadManager(
    private val context: Context,
    private val resolver: ManifestResolver,
    private val torrents: TorrentEngine,
    private val okHttpClient: OkHttpClient,
    private val repository: AudiobookRepository,
    private val storageFolder: AudiobookStorageFolder,
    private val releaseCache: TorrentReleaseCache? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val torrentHashes = ConcurrentHashMap<String, String>()
    private val httpStore = JsonMapFileStore(
        File(context.filesDir, "audiobooks/downloaded_http.json"),
        DownloadedHttpBook.serializer(),
        "DownloadedHttp",
    )
    private val torrentRecordStore = JsonMapFileStore(
        File(context.filesDir, "audiobooks/downloaded_torrents.json"),
        DownloadedTorrentRecord.serializer(),
        "DownloadedTorrents",
    )
    private val _downloads = MutableStateFlow<Map<String, BookDownloadState>>(emptyMap())
    val downloads: StateFlow<Map<String, BookDownloadState>> = _downloads.asStateFlow()

    init {
        scope.launch { restoreSavedDownloads() }
    }

    private suspend fun restoreSavedDownloads() {
        httpStore.ensureLoaded()
        torrentRecordStore.ensureLoaded()
        httpStore.value.forEach { (vid, entry) ->
            val existingTracks = entry.tracks.filterValues { path -> File(path).let { it.isFile && it.length() > 0L } }
            if (existingTracks.isNotEmpty()) {
                val diskBytes = existingTracks.values.sumOf { File(it).length() }
                val status = if (entry.completed) DownloadStatus.COMPLETED else DownloadStatus.PAUSED
                setState(
                    BookDownloadState(
                        variantId = vid,
                        status = status,
                        downloadedBytes = diskBytes,
                        totalBytes = maxOf(entry.totalBytes, diskBytes),
                        progress = if (entry.completed) 1f else if (entry.totalBytes > 0L) (diskBytes.toFloat() / entry.totalBytes).coerceIn(0f, 0.99f) else 0f,
                        streamReady = true,
                        title = entry.title,
                        author = entry.author,
                        coverUrl = entry.coverUrl,
                        source = entry.source,
                        key = entry.key,
                        localPath = entry.folderPath,
                    ),
                )
            }
        }
        torrentRecordStore.value.forEach { (vid, rec) ->
            torrentHashes[vid] = rec.hash
            val snap = torrents.snapshot(rec.hash) ?: return@forEach
            publishTorrentSnapshot(
                key = vid,
                snap = snap,
                title = rec.title,
                author = rec.author,
                coverUrl = rec.coverUrl,
                source = rec.source,
                bookKey = rec.key,
            )
            if (!snap.isFinished && !snap.isPaused && jobs[vid]?.isActive != true) {
                watchTorrent(vid, rec.hash, rec.title, rec.author, rec.coverUrl, rec.source, rec.key)
            }
        }
    }

    fun localTrackFile(variantId: VariantId, trackIndex: Int): File? {
        val entry = httpStore[variantId.value] ?: return null
        val path = entry.tracks[trackIndex] ?: return null
        return File(path).takeIf { it.isFile && it.length() > 0L }
    }

    fun refreshState(variantId: VariantId) {
        val key = variantId.value
        val existing = _downloads.value[key]
        val knownHash = torrentHashes[key]
        if (knownHash != null) {
            torrents.snapshot(knownHash)?.let { snap ->
                publishTorrentSnapshot(
                    key, snap,
                    title = existing?.title.orEmpty(),
                    author = existing?.author.orEmpty(),
                    coverUrl = existing?.coverUrl,
                    source = existing?.source ?: key.substringBefore(':'),
                    bookKey = existing?.key ?: key.substringAfter(':'),
                )
            }
            return
        }
        scope.launch {
            val source = key.substringBefore(':')
            val itemKey = key.substringAfter(':')
            val hash = torrentHashes[key]
                ?: releaseCache?.get(SourceId(source), itemKey)?.link?.hash?.also { torrentHashes[key] = it }
                ?: if (source == "magnet" && HASH_REGEX.matches(itemKey)) {
                    itemKey.lowercase().also { torrentHashes[key] = it }
                } else {
                    null
                }
            if (hash != null) {
                val snap = torrents.snapshot(hash)
                if (snap != null) {
                    val bookMeta = repository.localBook(variantId)
                    val title = bookMeta?.title ?: existing?.title.orEmpty()
                    val author = bookMeta?.authors?.joinToString(", ") ?: existing?.author.orEmpty()
                    val cover = bookMeta?.coverUrl ?: existing?.coverUrl
                    publishTorrentSnapshot(key, snap, title, author, cover, source, itemKey)
                    if (!snap.isFinished && !snap.isPaused && jobs[key]?.isActive != true) {
                        watchTorrent(key, hash, title, author, cover, source, itemKey)
                    }
                }
            }
        }
    }

    fun startDownload(variantId: VariantId, workId: WorkId) {
        val key = variantId.value
        val sourceId = key.substringBefore(':')
        val itemKey = key.substringAfter(':')
        jobs[key]?.cancel()
        setState(
            BookDownloadState(
                variantId = key,
                status = DownloadStatus.CONNECTING,
                source = sourceId,
                key = itemKey,
            ),
        )
        jobs[key] = scope.launch {
            try {
                repository.setInLibrary(workId, true)
                val meta = repository.localBook(variantId)
                val title = meta?.title.orEmpty().ifBlank { "Audiobook" }
                val author = meta?.authors?.joinToString(", ").orEmpty()
                val coverUrl = meta?.coverUrl
                setState(
                    BookDownloadState(
                        variantId = key,
                        status = DownloadStatus.CONNECTING,
                        title = title,
                        author = author,
                        coverUrl = coverUrl,
                        source = sourceId,
                        key = itemKey,
                    ),
                )
                val manifest = resolver.manifest(variantId)
                val firstUrl = manifest.tracks.firstOrNull()?.url
                    ?: throw IllegalStateException("No playable audio tracks found")
                if (firstUrl.startsWith("vetro-torrent://")) {
                    val hash = firstUrl.removePrefix("vetro-torrent://").substringBefore('/').lowercase()
                    torrentHashes[key] = hash
                    torrentRecordStore.update {
                        it + (key to DownloadedTorrentRecord(hash, title, author, coverUrl, sourceId, itemKey))
                    }
                    val info = torrents.cached(hash)
                        ?: throw IllegalStateException("Torrent metadata not cached")
                    val files = info.files()
                    val audioIndices = (0 until info.numFiles())
                        .filter { TorrentFiles.isAudio(files.fileName(it)) }
                        .toSet()
                    torrents.startSequentialDownload(info, audioIndices, bookTitle = title)
                    watchTorrentLoop(key, hash, title, author, coverUrl, sourceId, itemKey)
                } else if (firstUrl.startsWith("http://") || firstUrl.startsWith("https://")) {
                    downloadHttpSequentially(variantId, manifest, title, author, coverUrl, sourceId, itemKey)
                } else {
                    setState(
                        BookDownloadState(
                            variantId = key,
                            status = DownloadStatus.COMPLETED,
                            progress = 1f,
                            streamReady = true,
                            title = title,
                            author = author,
                            coverUrl = coverUrl,
                            source = sourceId,
                            key = itemKey,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val prev = _downloads.value[key]
                setState(
                    (prev ?: BookDownloadState(key)).copy(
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
            val prev = _downloads.value[key]
            torrents.snapshot(hash)?.let { snap ->
                publishTorrentSnapshot(
                    key, snap,
                    title = prev?.title.orEmpty(),
                    author = prev?.author.orEmpty(),
                    coverUrl = prev?.coverUrl,
                    source = prev?.source ?: key.substringBefore(':'),
                    bookKey = prev?.key ?: key.substringAfter(':'),
                )
            }
            return
        }
        val prev = _downloads.value[key] ?: return
        setState(prev.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L))
    }

    fun resumeDownload(variantId: VariantId, workId: WorkId) {
        val key = variantId.value
        val hash = torrentHashes[key]
        if (hash != null && torrents.cached(hash) != null) {
            val prev = _downloads.value[key]
            jobs[key]?.cancel()
            torrents.resumeTorrent(hash)
            watchTorrent(
                key, hash,
                title = prev?.title.orEmpty(),
                author = prev?.author.orEmpty(),
                coverUrl = prev?.coverUrl,
                source = prev?.source ?: key.substringBefore(':'),
                bookKey = prev?.key ?: key.substringAfter(':'),
            )
        } else {
            startDownload(variantId, workId)
        }
    }

    fun deleteDownload(variantId: VariantId) {
        val key = variantId.value
        jobs.remove(key)?.cancel()
        torrentHashes.remove(key)?.let { torrents.deleteTorrent(it) }
        scope.launch {
            httpStore[key]?.folderPath?.let { path ->
                runCatching { File(path).deleteRecursively() }
            }
            httpStore.update { it - key }
            torrentRecordStore.update { it - key }
        }
        _downloads.update { it - key }
    }

    private fun watchTorrent(
        key: String,
        hash: String,
        title: String,
        author: String,
        coverUrl: String?,
        source: String,
        bookKey: String,
    ) {
        jobs[key]?.cancel()
        jobs[key] = scope.launch {
            watchTorrentLoop(key, hash, title, author, coverUrl, source, bookKey)
        }
    }

    private suspend fun watchTorrentLoop(
        key: String,
        hash: String,
        title: String,
        author: String,
        coverUrl: String?,
        source: String,
        bookKey: String,
    ) {
        while (scope.isActive) {
            val snap = torrents.snapshot(hash) ?: break
            publishTorrentSnapshot(key, snap, title, author, coverUrl, source, bookKey)
            if (snap.isFinished || snap.isPaused) break
            delay(POLL_MS)
        }
    }

    private fun publishTorrentSnapshot(
        key: String,
        snap: TorrentDownloadSnapshot,
        title: String,
        author: String,
        coverUrl: String?,
        source: String,
        bookKey: String,
    ) {
        val prev = _downloads.value[key]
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
                title = title.ifBlank { prev?.title.orEmpty() },
                author = author.ifBlank { prev?.author.orEmpty() },
                coverUrl = coverUrl ?: prev?.coverUrl,
                source = source.ifBlank { prev?.source.orEmpty() },
                key = bookKey.ifBlank { prev?.key.orEmpty() },
                localPath = snap.savePath ?: prev?.localPath,
            ),
        )
    }

    private suspend fun downloadHttpSequentially(
        variantId: VariantId,
        manifest: MediaManifest,
        title: String,
        author: String,
        coverUrl: String?,
        source: String,
        bookKey: String,
    ) {
        val key = variantId.value
        val tracks = manifest.tracks
        val bookDir = storageFolder.bookDir(title, bookKey)
        val estimatedTotal = tracks.sumOf { it.sizeBytes ?: 0L }
        val existingRecord = httpStore[key]
        val savedTracks = existingRecord?.tracks.orEmpty().toMutableMap()

        var accumulatedBytes = 0L
        tracks.forEachIndexed { index, track ->
            val trackFile = savedTracks[index]?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
            if (trackFile != null) {
                accumulatedBytes += trackFile.length()
                return@forEachIndexed
            }

            val resolved = resolver.resolve(variantId, index)
            val ext = extensionOf(resolved.url, track.mimeType)
            val chapterLabel = manifest.chapters.getOrNull(index)?.title
                ?.let { AudiobookStorageFolder.sanitizeFolderName(it, "Chapter ${index + 1}") }
                ?: "Chapter ${index + 1}"
            val outName = "%02d - %s.%s".format(index + 1, chapterLabel, ext)
            val outFile = File(bookDir, outName)
            val partFile = File(bookDir, "$outName.part")

            val reqBuilder = Request.Builder().url(resolved.url)
            resolved.headers.forEach { (h, v) -> reqBuilder.header(h, v) }
            val startAt = if (partFile.isFile) partFile.length() else 0L
            if (startAt > 0L) reqBuilder.header("Range", "bytes=$startAt-")

            val response = okHttpClient.newCall(reqBuilder.build()).execute()
            response.use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IllegalStateException("HTTP ${resp.code} while downloading track ${index + 1}")
                }
                val append = resp.code == 206 && startAt > 0L
                val existingPart = if (append) startAt else 0L
                val body = resp.body
                val bodyLen = body.contentLength().takeIf { it > 0L }
                var writtenForTrack = existingPart
                val buf = ByteArray(HTTP_BUFFER_BYTES)
                var lastEmitMs = 0L
                var windowBytes = 0L
                var windowStartMs = System.currentTimeMillis()
                var speedBps = 0L

                FileOutputStream(partFile, append).use { fos ->
                    body.byteStream().use { input ->
                        while (scope.isActive) {
                            val n = input.read(buf)
                            if (n < 0) break
                            fos.write(buf, 0, n)
                            writtenForTrack += n
                            windowBytes += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 400L) {
                                val dt = (now - windowStartMs).coerceAtLeast(1L)
                                speedBps = (windowBytes * 1000L) / dt
                                if (dt >= 2_000L) {
                                    windowBytes = 0L
                                    windowStartMs = now
                                }
                                lastEmitMs = now
                                val totalDown = accumulatedBytes + writtenForTrack
                                val totalEst = maxOf(
                                    estimatedTotal,
                                    if (bodyLen != null) accumulatedBytes + existingPart + bodyLen else totalDown,
                                )
                                val progress = if (totalEst > 0L) {
                                    (totalDown.toFloat() / totalEst).coerceIn(0f, 0.99f)
                                } else {
                                    ((index + 0.5f) / tracks.size.coerceAtLeast(1)).coerceIn(0f, 0.99f)
                                }
                                setState(
                                    BookDownloadState(
                                        variantId = key,
                                        status = DownloadStatus.DOWNLOADING,
                                        downloadedBytes = totalDown,
                                        totalBytes = totalEst,
                                        progress = progress,
                                        speedBytesPerSec = speedBps,
                                        streamReady = totalDown >= STREAM_READY_BYTES || index > 0,
                                        title = title,
                                        author = author,
                                        coverUrl = coverUrl,
                                        source = source,
                                        key = bookKey,
                                        localPath = bookDir.absolutePath,
                                    ),
                                )
                            }
                        }
                    }
                }
                if (outFile.exists()) outFile.delete()
                if (!partFile.renameTo(outFile)) {
                    throw IllegalStateException("Could not save $outName to ${bookDir.absolutePath}")
                }
                storageFolder.notifyMediaScanner(outFile)
                savedTracks[index] = outFile.absolutePath
                accumulatedBytes += outFile.length()
                httpStore.update {
                    it + (
                        key to DownloadedHttpBook(
                            title = title,
                            author = author,
                            coverUrl = coverUrl,
                            source = source,
                            key = bookKey,
                            folderPath = bookDir.absolutePath,
                            tracks = savedTracks.toMap(),
                            totalBytes = maxOf(estimatedTotal, accumulatedBytes),
                            completed = false,
                        )
                    )
                }
            }
        }

        val finalTotal = maxOf(estimatedTotal, accumulatedBytes)
        httpStore.update {
            it + (
                key to DownloadedHttpBook(
                    title = title,
                    author = author,
                    coverUrl = coverUrl,
                    source = source,
                    key = bookKey,
                    folderPath = bookDir.absolutePath,
                    tracks = savedTracks.toMap(),
                    totalBytes = finalTotal,
                    completed = true,
                )
            )
        }
        storageFolder.notifyMediaScanner(bookDir)
        setState(
            BookDownloadState(
                variantId = key,
                status = DownloadStatus.COMPLETED,
                downloadedBytes = accumulatedBytes,
                totalBytes = finalTotal,
                progress = 1f,
                streamReady = true,
                title = title,
                author = author,
                coverUrl = coverUrl,
                source = source,
                key = bookKey,
                localPath = bookDir.absolutePath,
            ),
        )
    }

    private fun extensionOf(url: String, mimeType: String?): String {
        val clean = url.substringBefore('?').substringBefore('#')
        val fromUrl = clean.substringAfterLast('.', "").lowercase()
        if (fromUrl in TorrentFiles.let { setOf("mp3", "m4b", "m4a", "aac", "ogg", "opus", "flac", "wav") }) {
            return fromUrl
        }
        return when (mimeType?.lowercase()) {
            "audio/mp4", "audio/m4a", "audio/x-m4b" -> "m4a"
            "audio/ogg", "audio/opus" -> "ogg"
            "audio/flac" -> "flac"
            else -> "mp3"
        }
    }

    private fun setState(state: BookDownloadState) {
        _downloads.update { it + (state.variantId to state) }
    }

    private companion object {
        val HASH_REGEX = Regex("""^[0-9a-fA-F]{40}$""")
        const val POLL_MS = 1_000L
        const val HTTP_BUFFER_BYTES = 64 * 1024
        const val STREAM_READY_BYTES = 1L * 1024 * 1024
    }
}
