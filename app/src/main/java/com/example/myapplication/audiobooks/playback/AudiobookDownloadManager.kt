package com.example.myapplication.audiobooks.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.data.BookCoverManager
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    val isPinnedFullBook: Boolean = true,
    val isCellularWindowLimited: Boolean = false,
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
 * Unified sequential download-and-stream coordinator for BitTorrent (AudioBookBay / PirateBay / magnets)
 * and HTTP audiobooks. Writes straight into [AudiobookStorageFolder] so audio is streamable immediately
 * while downloading and remains locally available to AudPlayBooks and other apps without duplicate caching.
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
    private val isWifi: () -> Boolean = { true },
    private val covers: BookCoverManager? = null,
) {
    private data class PlaybackCursor(
        val trackIndex: Int,
        val positionMs: Long,
        val durationMs: Long,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val torrentHashes = ConcurrentHashMap<String, String>()
    private val activeHttpTracks = ConcurrentHashMap<String, ProgressiveTrackHandle>()
    private val pinnedVariants = ConcurrentHashMap.newKeySet<String>()
    private val playbackCursor = ConcurrentHashMap<String, PlaybackCursor>()
    private val windowWake = ConcurrentHashMap<String, Channel<Unit>>()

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

        val seenPaths = HashSet<String>()
        val dedupedHttp = linkedMapOf<String, DownloadedHttpBook>()
        for ((vid, entry) in httpStore.value) {
            val pathKey = canonicalPathKey(entry.folderPath)
            if (pathKey != null && !seenPaths.add(pathKey)) continue
            dedupedHttp[vid] = entry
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
        if (dedupedHttp.size != httpStore.value.size) {
            httpStore.update { dedupedHttp }
        }

        // Collapse duplicate torrent records sharing the same hash or save directory.
        val dedupedTorrents = linkedMapOf<String, DownloadedTorrentRecord>()
        val byIdentity = LinkedHashMap<String, MutableList<Pair<String, DownloadedTorrentRecord>>>()
        for ((vid, rec) in torrentRecordStore.value) {
            val hex = rec.hash.lowercase()
            torrentHashes[vid] = hex
            val pathKey = canonicalPathKey(torrents.savePathOf(hex) ?: torrents.localDirOf(hex)?.absolutePath)
            val idKey = pathKey ?: "hash:$hex"
            byIdentity.getOrPut(idKey) { mutableListOf() }.add(vid to rec)
        }
        val toWatch = ArrayList<Pair<String, DownloadedTorrentRecord>>()
        for ((_, group) in byIdentity) {
            var chosen = group.first()
            var chosenInLib = repository.localBook(VariantId(chosen.first)) != null
            for (cand in group.drop(1)) {
                val candInLib = repository.localBook(VariantId(cand.first)) != null
                val candBetter = when {
                    candInLib != chosenInLib -> candInLib
                    !cand.second.coverUrl.isNullOrBlank() && chosen.second.coverUrl.isNullOrBlank() -> true
                    cand.first.startsWith("magnet:") && !chosen.first.startsWith("magnet:") &&
                        chosen.second.coverUrl.isNullOrBlank() == cand.second.coverUrl.isNullOrBlank() -> true
                    else -> false
                }
                if (candBetter) {
                    chosen = cand
                    chosenInLib = candInLib
                }
            }
            val mergedRec = group.fold(chosen.second) { acc, (_, r) ->
                acc.copy(
                    title = acc.title.ifBlank { r.title },
                    author = acc.author.ifBlank { r.author },
                    coverUrl = acc.coverUrl?.takeIf { it.isNotBlank() } ?: r.coverUrl,
                )
            }
            dedupedTorrents[chosen.first] = mergedRec
            val hex = mergedRec.hash.lowercase()
            val snap = torrents.snapshot(hex) ?: continue
            publishTorrentSnapshot(
                key = chosen.first,
                snap = snap,
                title = mergedRec.title,
                author = mergedRec.author,
                coverUrl = mergedRec.coverUrl,
                source = mergedRec.source,
                bookKey = mergedRec.key,
            )
            if (!snap.isFinished && !snap.isPaused && jobs[chosen.first]?.isActive != true) {
                toWatch += chosen.first to mergedRec
            }
        }
        if (dedupedTorrents.size != torrentRecordStore.value.size) {
            torrentRecordStore.update { dedupedTorrents }
        }
        toWatch.forEach { (vid, rec) ->
            watchTorrent(vid, rec.hash, rec.title, rec.author, rec.coverUrl, rec.source, rec.key)
        }
        pruneDeletedFromDisk()
    }

    /** Reconciles stored HTTP & torrent downloads when their audio files were removed outside the app. */
    suspend fun pruneDeletedFromDisk(): Int = withContext(Dispatchers.IO) {
        httpStore.ensureLoaded()
        torrentRecordStore.ensureLoaded()
        var removed = 0

        for ((vid, entry) in httpStore.value.toMap()) {
            val status = _downloads.value[vid]?.status
            if (jobs[vid]?.isActive == true || status == DownloadStatus.CONNECTING || status == DownloadStatus.DOWNLOADING) {
                continue
            }
            val dir = File(entry.folderPath)
            val hasAudio = dir.isDirectory && entry.tracks.values.any { path ->
                File(path).let { f -> f.isFile && f.length() > 0L }
            }
            if (!hasAudio) {
                jobs.remove(vid)?.cancel()
                pinnedVariants.remove(vid)
                playbackCursor.remove(vid)
                windowWake.remove(vid)
                cancelActiveHandlesForVariant(vid)
                httpStore.update { it - vid }
                _downloads.update { it - vid }
                repository.localBook(VariantId(vid))?.opened?.workId?.let { repository.deleteWork(it) }
                removed++
            }
        }

        for ((vid, rec) in torrentRecordStore.value.toMap()) {
            val status = _downloads.value[vid]?.status
            if (jobs[vid]?.isActive == true || status == DownloadStatus.CONNECTING || status == DownloadStatus.DOWNLOADING) {
                continue
            }
            val savePath = torrents.savePathOf(rec.hash) ?: _downloads.value[vid]?.localPath ?: continue
            val dir = File(savePath)
            val hasAudio = dir.isDirectory && dir.walkTopDown().any { f ->
                f.isFile && !f.name.endsWith(".part", ignoreCase = true) && TorrentFiles.isAudio(f.name) && f.length() > 0L
            }
            if (!hasAudio) {
                jobs.remove(vid)?.cancel()
                pinnedVariants.remove(vid)
                playbackCursor.remove(vid)
                windowWake.remove(vid)
                cancelActiveHandlesForVariant(vid)
                torrentHashes.remove(vid)
                torrents.deleteTorrent(rec.hash)
                torrentRecordStore.update { it - vid }
                _downloads.update { it - vid }
                repository.localBook(VariantId(vid))?.opened?.workId?.let { repository.deleteWork(it) }
                removed++
            }
        }

        if (removed > 0) storageFolder.refreshState()
        removed
    }

    fun localTrackFile(variantId: VariantId, trackIndex: Int): File? {
        val httpEntry = httpStore[variantId.value]
        if (httpEntry != null) {
            val path = httpEntry.tracks[trackIndex]
            if (path != null) {
                File(path).takeIf { it.isFile && it.length() > 0L }?.let { return it }
            }
        }
        val hash = torrentHashes[variantId.value]
            ?: variantId.value.removePrefix("magnet:").takeIf {
                variantId.value.startsWith("magnet:") && it.length == 40
            }
            ?: return null
        val isCompleted = _downloads.value[variantId.value]?.status == DownloadStatus.COMPLETED ||
            torrents.isMarkedCompleted(hash)
        if (!isCompleted) return null
        return torrents.completedTrackFileOnDisk(hash, trackIndex)
    }

    fun localFolderOf(variantId: VariantId?): File? {
        if (variantId == null) return null
        val key = variantId.value
        httpStore[key]?.folderPath?.let(::File)?.takeIf { it.isDirectory }?.let { return it }
        val hash = torrentHashes[key]
            ?: key.removePrefix("magnet:").takeIf { key.startsWith("magnet:") && it.length == 40 }
        if (hash != null) {
            torrents.localDirOf(hash)?.let { return it }
        }
        return _downloads.value[key]?.localPath?.let(::File)?.takeIf { it.isDirectory }
    }

    fun activeHttpTrack(variantId: VariantId, trackIndex: Int): ProgressiveTrackHandle? =
        activeHttpTracks[trackHandleKey(variantId.value, trackIndex)]

    fun onPlaybackProgress(variantId: VariantId, trackIndex: Int, positionMs: Long, durationMs: Long) {
        val key = variantId.value
        playbackCursor[key] = PlaybackCursor(
            trackIndex = trackIndex.coerceAtLeast(0),
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
        )
        windowWake[key]?.trySend(Unit)
    }

    fun hashOf(variantId: String): String? = extractHash(variantId) { torrentHashes[it] }

    fun stateFor(map: Map<String, BookDownloadState>, variantId: String): BookDownloadState? {
        map[variantId]?.let { return it }
        val hash = hashOf(variantId) ?: return null
        return map.entries.firstOrNull { (k, _) -> hashOf(k) == hash }?.value
    }

    private fun findCanonicalVariantFor(variantKey: String, hash: String?, localPath: String?): String? {
        val targetHash = hash?.lowercase()?.takeIf { it.isNotEmpty() } ?: hashOf(variantKey)
        val targetPath = canonicalPathKey(localPath)
        val map = _downloads.value
        if (map.containsKey(variantKey)) return variantKey
        if (targetHash != null) {
            map.keys.firstOrNull { hashOf(it) == targetHash }?.let { return it }
            torrentRecordStore.value.entries.firstOrNull { it.value.hash.equals(targetHash, ignoreCase = true) }
                ?.let { return it.key }
        }
        if (targetPath != null) {
            map.entries.firstOrNull { canonicalPathKey(it.value.localPath) == targetPath }?.let { return it.key }
        }
        return null
    }

    fun refreshState(variantId: VariantId) {
        val key = variantId.value
        val existing = stateFor(_downloads.value, key)
        val knownHash = torrentHashes[key]
        if (knownHash != null) {
            val targetKey = findCanonicalVariantFor(key, knownHash, existing?.localPath) ?: key
            torrents.snapshot(knownHash)?.let { snap ->
                publishTorrentSnapshot(
                    targetKey, snap,
                    title = existing?.title.orEmpty(),
                    author = existing?.author.orEmpty(),
                    coverUrl = existing?.coverUrl,
                    source = existing?.source ?: targetKey.substringBefore(':'),
                    bookKey = existing?.key ?: targetKey.substringAfter(':'),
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
                    val targetKey = findCanonicalVariantFor(key, hash, snap.savePath) ?: key
                    val existingTarget = stateFor(_downloads.value, targetKey)
                    val bookMeta = repository.localBook(variantId)
                    val title = bookMeta?.title ?: existingTarget?.title.orEmpty()
                    val author = bookMeta?.authors?.joinToString(", ") ?: existingTarget?.author.orEmpty()
                    val cover = bookMeta?.coverUrl ?: existingTarget?.coverUrl
                    publishTorrentSnapshot(targetKey, snap, title, author, cover, targetKey.substringBefore(':'), targetKey.substringAfter(':'))
                    if (!snap.isFinished && !snap.isPaused && jobs[targetKey]?.isActive != true) {
                        watchTorrent(targetKey, hash, title, author, cover, targetKey.substringBefore(':'), targetKey.substringAfter(':'))
                    }
                }
            }
        }
    }

    fun trackedLocalPaths(): Set<String> =
        buildSet {
            httpStore.value.values.mapTo(this) { it.folderPath }
            _downloads.value.values.mapNotNullTo(this) { it.localPath }
            torrentHashes.values.mapNotNullTo(this) { torrents.savePathOf(it) }
        }

    fun pinFullBook(variantId: VariantId, workId: WorkId) {
        startDownload(variantId, workId, pinFullBook = true)
    }

    fun startDownload(variantId: VariantId, workId: WorkId, pinFullBook: Boolean = true) {
        val key = variantId.value
        if (key.startsWith("local:") || key.startsWith("shared-dir:")) return

        if (pinFullBook) {
            pinnedVariants.add(key)
        }
        windowWake.computeIfAbsent(key) { Channel(Channel.CONFLATED) }.trySend(Unit)

        if (stateFor(_downloads.value, key)?.status == DownloadStatus.COMPLETED) {
            return
        }

        if (jobs[key]?.isActive == true) {
            if (pinFullBook) {
                val hash = torrentHashes[key]
                if (hash != null) {
                    torrents.cached(hash)?.let { info ->
                        val files = info.files()
                        val audioIndices = (0 until info.numFiles())
                            .filter { TorrentFiles.isAudio(files.fileName(it)) }
                            .toSet()
                        torrents.startSequentialDownload(info, audioIndices, pinFullBook = true)
                    }
                }
            }
            return
        }

        val sourceId = key.substringBefore(':')
        val itemKey = key.substringAfter(':')
        val existing = _downloads.value[key]
        setState(
            (existing ?: BookDownloadState(variantId = key)).copy(
                status = DownloadStatus.CONNECTING,
                error = null,
                source = existing?.source?.ifBlank { sourceId } ?: sourceId,
                key = existing?.key?.ifBlank { itemKey } ?: itemKey,
            ),
        )
        jobs[key] = scope.launch {
            try {
                repository.setInLibrary(workId, true)
                val meta = repository.localBook(variantId)
                val title = meta?.title.orEmpty().ifBlank { existing?.title.orEmpty().ifBlank { "Audiobook" } }
                val author = meta?.authors?.joinToString(", ").orEmpty().ifBlank { existing?.author.orEmpty() }
                val coverUrl = meta?.coverUrl ?: existing?.coverUrl
                setState(
                    (existing ?: BookDownloadState(variantId = key)).copy(
                        status = DownloadStatus.CONNECTING,
                        error = null,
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
                    torrentRecordStore.ensureLoaded()
                    val existingCanonical = findCanonicalVariantFor(key, hash, torrents.savePathOf(hash))
                        ?.takeIf { it != key }
                    var activeKey = key
                    var mergedTitle = title
                    var mergedAuthor = author
                    var mergedCover = coverUrl
                    if (existingCanonical != null) {
                        val oldRec = torrentRecordStore[existingCanonical]
                        val oldState = _downloads.value[existingCanonical]
                        mergedTitle = mergedTitle.ifBlank { oldRec?.title ?: oldState?.title.orEmpty() }
                        mergedAuthor = mergedAuthor.ifBlank { oldRec?.author ?: oldState?.author.orEmpty() }
                        mergedCover = mergedCover ?: oldRec?.coverUrl ?: oldState?.coverUrl
                        if (key.startsWith("magnet:") && !existingCanonical.startsWith("magnet:")) {
                            jobs.remove(existingCanonical)?.cancel()
                            torrentRecordStore.update { it - existingCanonical }
                            _downloads.update { it - existingCanonical }
                            activeKey = key
                        } else {
                            jobs[key]?.cancel()
                            _downloads.update { it - key }
                            activeKey = existingCanonical
                        }
                    }
                    torrentRecordStore.update {
                        it + (activeKey to DownloadedTorrentRecord(hash, mergedTitle, mergedAuthor, mergedCover, activeKey.substringBefore(':'), activeKey.substringAfter(':')))
                    }
                    val info = torrents.cached(hash)
                        ?: throw IllegalStateException("Torrent metadata not cached")
                    val files = info.files()
                    val audioIndices = (0 until info.numFiles())
                        .filter { TorrentFiles.isAudio(files.fileName(it)) }
                        .toSet()
                    torrents.startSequentialDownload(
                        info = info,
                        audio = audioIndices,
                        bookTitle = mergedTitle,
                        pinFullBook = pinFullBook || (activeKey in pinnedVariants) || (key in pinnedVariants),
                    )
                    watchTorrentLoop(activeKey, hash, mergedTitle, mergedAuthor, mergedCover, activeKey.substringBefore(':'), activeKey.substringAfter(':'))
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
                        speedBytesPerSec = 0L,
                        error = e.message ?: "Download failed",
                    ),
                )
            }
        }
    }

    fun pauseDownload(variantId: VariantId) {
        val key = variantId.value
        jobs.remove(key)?.cancel()
        cancelActiveHandlesForVariant(key)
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
        pinnedVariants.add(key)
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
            startDownload(variantId, workId, pinFullBook = true)
        }
    }

    fun deleteDownload(variantId: VariantId) {
        scope.launch { deleteDownloadBlocking(variantId) }
    }

    suspend fun deleteDownloadBlocking(variantId: VariantId) = withContext(Dispatchers.IO) {
        val key = variantId.value
        httpStore.ensureLoaded()
        torrentRecordStore.ensureLoaded()
        val targetHash = hashOf(key) ?: torrentRecordStore[key]?.hash?.lowercase()
        val targetPath = canonicalPathKey(
            _downloads.value[key]?.localPath
                ?: httpStore[key]?.folderPath
                ?: targetHash?.let { torrents.savePathOf(it) },
        )
        val siblingKeys = (_downloads.value.keys + torrentRecordStore.value.keys + httpStore.value.keys + torrentHashes.keys)
            .filterTo(LinkedHashSet()) { k ->
                k == key ||
                    (targetHash != null && (hashOf(k) == targetHash || torrentRecordStore[k]?.hash?.equals(targetHash, ignoreCase = true) == true)) ||
                    (targetPath != null && canonicalPathKey(_downloads.value[k]?.localPath ?: httpStore[k]?.folderPath) == targetPath)
            }
        for (alias in siblingKeys) {
            jobs.remove(alias)?.cancel()
            pinnedVariants.remove(alias)
            playbackCursor.remove(alias)
            windowWake.remove(alias)
            cancelActiveHandlesForVariant(alias)
            torrentHashes.remove(alias)
        }
        targetHash?.let { torrents.deleteTorrent(it) }
        siblingKeys.forEach { alias ->
            httpStore[alias]?.folderPath?.let { path ->
                runCatching { File(path).deleteRecursively() }
            }
        }
        httpStore.update { it - siblingKeys }
        torrentRecordStore.update { it - siblingKeys }
        _downloads.update { it - siblingKeys }
        storageFolder.refreshState()
    }

    suspend fun clearAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        pinnedVariants.clear()
        playbackCursor.clear()
        windowWake.clear()
        activeHttpTracks.values.forEach { it.markCancelled() }
        activeHttpTracks.clear()
        torrentHashes.clear()
        torrents.clearAll()
        httpStore.ensureLoaded()
        httpStore.value.values.forEach { entry ->
            runCatching { File(entry.folderPath).deleteRecursively() }
        }
        httpStore.update { emptyMap() }
        torrentRecordStore.update { emptyMap() }
        _downloads.value = emptyMap()
    }

    fun totalStorageBytes(): Long {
        val sharedRoot = runCatching { storageFolder.currentRoot().canonicalFile }.getOrNull()
        val seen = HashSet<String>()
        var total = 0L
        if (sharedRoot != null && sharedRoot.isDirectory) {
            sharedRoot.walkTopDown().filter { it.isFile }.forEach { f ->
                val canon = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                if (seen.add(canon)) total += f.length()
            }
        }
        val legacyRoot = File(context.filesDir, "audiobooks/torrents")
        if (legacyRoot.isDirectory) {
            legacyRoot.walkTopDown().filter { it.isFile && !it.path.contains("/.meta/") }.forEach { f ->
                val canon = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                if (seen.add(canon)) total += f.length()
            }
        }
        return total
    }

    private fun cancelActiveHandlesForVariant(variantKey: String) {
        val prefix = "$variantKey#"
        activeHttpTracks.entries.filter { it.key.startsWith(prefix) }.forEach { (handleKey, handle) ->
            handle.markCancelled()
            activeHttpTracks.remove(handleKey)
        }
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
            if (snap.isFinished) {
                resolver.invalidate(VariantId(key))
                ensureCoverForCompleted(VariantId(key))
                torrents.stopIfIdle()
                break
            }
            if (snap.isPaused) {
                torrents.stopIfIdle()
                break
            }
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
        val isPinned = (key in pinnedVariants) || torrents.isPinned(snap.hash)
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
                isPinnedFullBook = isPinned,
                isCellularWindowLimited = !isPinned && !isWifi() && status != DownloadStatus.COMPLETED,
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
        httpStore.ensureLoaded()
        val existingRecord = httpStore[key]
        val savedTracks = existingRecord?.tracks.orEmpty().toMutableMap()

        var completedTrackBytes = tracks.indices.sumOf { i ->
            savedTracks[i]?.let(::File)?.takeIf { it.isFile && it.length() > 0L }?.length() ?: 0L
        }

        for (index in tracks.indices) {
            val track = tracks[index]
            val existingFile = savedTracks[index]?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
            if (existingFile != null) {
                continue
            }

            val ext = extensionOf(track.url, track.mimeType)
            val chapterLabel = manifest.chapters.getOrNull(index)?.title
                ?.let { AudiobookStorageFolder.sanitizeFolderName(it, "Chapter ${index + 1}") }
                ?: "Chapter ${index + 1}"
            val outName = "%02d - %s.%s".format(index + 1, chapterLabel, ext)
            val outFile = File(bookDir, outName)
            val partFile = File(bookDir, "$outName.part")
            val handleKey = trackHandleKey(key, index)
            val trackHandle = ProgressiveTrackHandle(
                partFile = partFile,
                finalFile = outFile,
                initialTotalBytes = track.sizeBytes ?: C.LENGTH_UNSET.toLong(),
                onReaderNeedsMore = { windowWake.computeIfAbsent(key) { Channel(Channel.CONFLATED) }.trySend(Unit) },
            )
            activeHttpTracks[handleKey] = trackHandle

            try {
                var trackFinished = false
                while (!trackFinished && scope.isActive) {
                    val existingPartLen = if (partFile.isFile) partFile.length() else 0L

                    // Respect Cellular 100 MB rolling buffer when not explicitly pinned or on Wi-Fi.
                    if (shouldThrottleCellular(key, index, existingPartLen, savedTracks, manifest)) {
                        val totalDown = completedTrackBytes + existingPartLen
                        val totalEst = maxOf(estimatedTotal, totalDown)
                        setState(
                            BookDownloadState(
                                variantId = key,
                                status = DownloadStatus.DOWNLOADING,
                                downloadedBytes = totalDown,
                                totalBytes = totalEst,
                                progress = if (totalEst > 0L) (totalDown.toFloat() / totalEst).coerceIn(0f, 0.99f) else 0f,
                                speedBytesPerSec = 0L,
                                streamReady = true,
                                title = title,
                                author = author,
                                coverUrl = coverUrl,
                                source = source,
                                key = bookKey,
                                localPath = bookDir.absolutePath,
                                isPinnedFullBook = false,
                                isCellularWindowLimited = true,
                            ),
                        )
                        val wake = windowWake.computeIfAbsent(key) { Channel(Channel.CONFLATED) }
                        while (scope.isActive && shouldThrottleCellular(key, index, existingPartLen, savedTracks, manifest)) {
                            withTimeoutOrNull(CELLULAR_FALLBACK_POLL_MS) { wake.receive() }
                        }
                        continue
                    }

                    val resolved = resolver.resolve(variantId, index)
                    val startAt = if (partFile.isFile) partFile.length() else 0L
                    trackHandle.onBytesWritten(startAt, track.sizeBytes ?: -1L)

                    val reqBuilder = Request.Builder().url(resolved.url)
                    resolved.headers.forEach { (h, v) -> reqBuilder.header(h, v) }
                    if (startAt > 0L) reqBuilder.header("Range", "bytes=$startAt-")

                    val response = okHttpClient.newCall(reqBuilder.build()).execute()
                    var pausedForWindow = false
                    response.use { resp ->
                        if (!resp.isSuccessful && resp.code != 206) {
                            throw IllegalStateException("HTTP ${resp.code} while downloading track ${index + 1}")
                        }
                        val rangeAccepted = resp.code == 206 && startAt > 0L
                        val body = resp.body
                        val contentLen = body.contentLength().takeIf { it > 0L }
                        val knownTrackTotal = when {
                            rangeAccepted && contentLen != null -> startAt + contentLen
                            !rangeAccepted && contentLen != null -> contentLen
                            else -> track.sizeBytes ?: -1L
                        }
                        var writtenForTrack = startAt
                        val buf = ByteArray(HTTP_BUFFER_BYTES)
                        var lastEmitMs = 0L
                        var bytesSinceFlush = 0L
                        var lastFlushMs = System.currentTimeMillis()
                        var windowBytes = 0L
                        var windowStartMs = System.currentTimeMillis()
                        var speedBps = 0L

                        FileOutputStream(partFile, startAt > 0L).use { fos ->
                            body.byteStream().use { input ->
                                // If server ignored Range and sent from 0, skip already written prefix safely.
                                if (!rangeAccepted && startAt > 0L) {
                                    var remainingToSkip = startAt
                                    while (remainingToSkip > 0L && scope.isActive) {
                                        val skipRead = input.read(buf, 0, minOf(remainingToSkip, buf.size.toLong()).toInt())
                                        if (skipRead < 0) break
                                        remainingToSkip -= skipRead
                                    }
                                }

                                while (scope.isActive) {
                                    if (shouldThrottleCellular(key, index, writtenForTrack, savedTracks, manifest)) {
                                        pausedForWindow = true
                                        break
                                    }
                                    val n = input.read(buf)
                                    if (n < 0) {
                                        trackFinished = true
                                        break
                                    }
                                    fos.write(buf, 0, n)
                                    writtenForTrack += n
                                    bytesSinceFlush += n
                                    val now = System.currentTimeMillis()
                                    if (bytesSinceFlush >= HTTP_FLUSH_BYTES || now - lastFlushMs >= 400L) {
                                        fos.flush()
                                        bytesSinceFlush = 0L
                                        lastFlushMs = now
                                    }
                                    trackHandle.onBytesWritten(writtenForTrack, knownTrackTotal)
                                    windowBytes += n

                                    if (now - lastEmitMs >= 400L) {
                                        val dt = (now - windowStartMs).coerceAtLeast(1L)
                                        speedBps = (windowBytes * 1000L) / dt
                                        if (dt >= 2_000L) {
                                            windowBytes = 0L
                                            windowStartMs = now
                                        }
                                        lastEmitMs = now
                                        val totalDown = completedTrackBytes + writtenForTrack
                                        val totalEst = maxOf(
                                            estimatedTotal,
                                            if (knownTrackTotal > 0L) completedTrackBytes + knownTrackTotal else totalDown,
                                        )
                                        val progress = if (totalEst > 0L) {
                                            (totalDown.toFloat() / totalEst).coerceIn(0f, 0.99f)
                                        } else {
                                            ((index + 0.5f) / tracks.size.coerceAtLeast(1)).coerceIn(0f, 0.99f)
                                        }
                                        val isPinned = key in pinnedVariants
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
                                                isPinnedFullBook = isPinned,
                                                isCellularWindowLimited = !isPinned && !isWifi(),
                                            ),
                                        )
                                    }
                                }
                                fos.flush()
                            }
                        }
                    }

                    if (!pausedForWindow && !trackFinished && !scope.isActive) {
                        throw CancellationException("Download job cancelled")
                    }
                }

                if (outFile.exists()) outFile.delete()
                if (!partFile.renameTo(outFile)) {
                    partFile.copyTo(outFile, overwrite = true)
                    partFile.delete()
                }
                val finalTrackLen = outFile.length()
                storageFolder.notifyMediaScanner(outFile)
                savedTracks[index] = outFile.absolutePath
                completedTrackBytes += finalTrackLen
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
                            totalBytes = maxOf(estimatedTotal, completedTrackBytes),
                            completed = false,
                        )
                    )
                }
                trackHandle.markCompleted(finalTrackLen)
                activeHttpTracks.remove(handleKey)
            } catch (e: CancellationException) {
                trackHandle.markCancelled()
                activeHttpTracks.remove(handleKey)
                throw e
            } catch (e: Exception) {
                trackHandle.markFailed()
                activeHttpTracks.remove(handleKey)
                throw e
            }
        }

        val finalTotal = maxOf(estimatedTotal, completedTrackBytes)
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
                downloadedBytes = completedTrackBytes,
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
        ensureCoverForCompleted(variantId)
    }

    private fun ensureCoverForCompleted(variantId: VariantId) {
        val mgr = covers ?: return
        scope.launch {
            val workId = repository.localBook(variantId)?.opened?.workId ?: return@launch
            mgr.ensureCover(workId, localFolderOf(variantId))
        }
    }

    private fun shouldThrottleCellular(
        variantKey: String,
        downloadingTrackIndex: Int,
        writtenInCurrentTrack: Long,
        savedTracks: Map<Int, String>,
        manifest: MediaManifest,
    ): Boolean {
        if (variantKey in pinnedVariants || isWifi()) return false
        val cursor = playbackCursor[variantKey] ?: PlaybackCursor(trackIndex = 0, positionMs = 0L, durationMs = 0L)
        if (downloadingTrackIndex < cursor.trackIndex) return false
        val ahead = computeAheadBytes(cursor, downloadingTrackIndex, writtenInCurrentTrack, savedTracks, manifest)
        return ahead >= CELLULAR_WINDOW_BYTES
    }

    private fun computeAheadBytes(
        cursor: PlaybackCursor,
        downloadingTrackIndex: Int,
        writtenInCurrentTrack: Long,
        savedTracks: Map<Int, String>,
        manifest: MediaManifest,
    ): Long {
        var ahead = 0L
        for (i in cursor.trackIndex until downloadingTrackIndex) {
            val fileLen = savedTracks[i]?.let(::File)?.takeIf { it.isFile }?.length()
                ?: manifest.tracks.getOrNull(i)?.sizeBytes
                ?: 0L
            ahead += if (i == cursor.trackIndex && cursor.durationMs > 0L) {
                val frac = (cursor.positionMs.toDouble() / cursor.durationMs.toDouble()).coerceIn(0.0, 1.0)
                (fileLen * (1.0 - frac)).toLong().coerceAtLeast(0L)
            } else {
                fileLen
            }
        }
        ahead += if (downloadingTrackIndex == cursor.trackIndex && cursor.durationMs > 0L) {
            val trackEst = manifest.tracks.getOrNull(downloadingTrackIndex)?.sizeBytes ?: writtenInCurrentTrack
            val playedBytes = (trackEst * (cursor.positionMs.toDouble() / cursor.durationMs.toDouble()).coerceIn(0.0, 1.0)).toLong()
            (writtenInCurrentTrack - playedBytes).coerceAtLeast(0L)
        } else {
            writtenInCurrentTrack
        }
        return ahead
    }

    private fun extensionOf(url: String, mimeType: String?): String {
        val clean = url.substringBefore('?').substringBefore('#')
        val fromUrl = clean.substringAfterLast('.', "").lowercase()
        if (fromUrl in AUDIO_EXTENSIONS) return fromUrl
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

    companion object {
        private val HASH_REGEX = Regex("""^[0-9a-fA-F]{40}$""")
        private val AUDIO_EXTENSIONS = setOf("mp3", "m4b", "m4a", "aac", "ogg", "opus", "flac", "wav")
        private const val POLL_MS = 2_000L
        private const val CELLULAR_FALLBACK_POLL_MS = 15_000L
        private const val HTTP_BUFFER_BYTES = 64 * 1024
        private const val HTTP_FLUSH_BYTES = 262_144L
        private const val STREAM_READY_BYTES = 256L * 1024
        private const val CELLULAR_WINDOW_BYTES = 100L * 1024 * 1024
        private const val CELLULAR_REFILL_BYTES = 25L * 1024 * 1024

        private fun trackHandleKey(variantKey: String, trackIndex: Int): String = "$variantKey#$trackIndex"

        private fun statusRank(status: DownloadStatus): Int = when (status) {
            DownloadStatus.DOWNLOADING, DownloadStatus.CONNECTING -> 4
            DownloadStatus.COMPLETED -> 3
            DownloadStatus.PAUSED -> 2
            DownloadStatus.FAILED -> 1
            DownloadStatus.IDLE -> 0
        }

        private fun isBetterState(candidate: BookDownloadState, incumbent: BookDownloadState): Boolean {
            val sr = statusRank(candidate.status).compareTo(statusRank(incumbent.status))
            if (sr != 0) return sr > 0
            val cMeta = (if (!candidate.coverUrl.isNullOrBlank()) 2 else 0) +
                (if (candidate.author.isNotBlank()) 1 else 0) +
                (if (candidate.title.isNotBlank()) 1 else 0)
            val iMeta = (if (!incumbent.coverUrl.isNullOrBlank()) 2 else 0) +
                (if (incumbent.author.isNotBlank()) 1 else 0) +
                (if (incumbent.title.isNotBlank()) 1 else 0)
            if (cMeta != iMeta) return cMeta > iMeta
            if (candidate.downloadedBytes != incumbent.downloadedBytes) {
                return candidate.downloadedBytes > incumbent.downloadedBytes
            }
            val cMagnet = candidate.variantId.startsWith("magnet:")
            val iMagnet = incumbent.variantId.startsWith("magnet:")
            if (cMagnet != iMagnet) return cMagnet
            return false
        }

        private fun mergeStates(primary: BookDownloadState, other: BookDownloadState): BookDownloadState =
            primary.copy(
                title = primary.title.ifBlank { other.title },
                author = primary.author.ifBlank { other.author },
                coverUrl = primary.coverUrl?.takeIf { it.isNotBlank() } ?: other.coverUrl,
                localPath = primary.localPath ?: other.localPath,
                downloadedBytes = maxOf(primary.downloadedBytes, other.downloadedBytes),
                totalBytes = maxOf(primary.totalBytes, other.totalBytes),
                isPinnedFullBook = primary.isPinnedFullBook || other.isPinnedFullBook,
            )

        internal fun canonicalPathKey(path: String?): String? {
            val trimmed = path?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val canon = runCatching { File(trimmed).canonicalPath }.getOrDefault(trimmed)
            return canon.trimEnd('/')
        }

        internal fun extractHash(variantId: String, hashLookup: (String) -> String? = { null }): String? {
            hashLookup(variantId)?.lowercase()?.takeIf { HASH_REGEX.matches(it) }?.let { return it }
            if (variantId.startsWith("magnet:")) {
                val h = variantId.removePrefix("magnet:").lowercase()
                if (HASH_REGEX.matches(h)) return h
            }
            return null
        }

        internal fun deduplicateStates(
            items: Collection<BookDownloadState>,
            hashLookup: (String) -> String? = { null },
        ): List<BookDownloadState> {
            val result = ArrayList<BookDownloadState>(items.size)
            val hashToIndex = HashMap<String, Int>()
            val pathToIndex = HashMap<String, Int>()
            for (item in items) {
                val h = extractHash(item.variantId, hashLookup)
                val p = canonicalPathKey(item.localPath)
                val existingIdx = h?.let { hashToIndex[it] } ?: p?.let { pathToIndex[it] }
                if (existingIdx == null) {
                    val idx = result.size
                    result += item
                    if (h != null) hashToIndex[h] = idx
                    if (p != null) pathToIndex[p] = idx
                } else {
                    val current = result[existingIdx]
                    val merged = if (isBetterState(item, current)) {
                        mergeStates(item, current)
                    } else {
                        mergeStates(current, item)
                    }
                    result[existingIdx] = merged
                    if (h != null) hashToIndex[h] = existingIdx
                    if (p != null) pathToIndex[p] = existingIdx
                }
            }
            return result
        }
    }
}
