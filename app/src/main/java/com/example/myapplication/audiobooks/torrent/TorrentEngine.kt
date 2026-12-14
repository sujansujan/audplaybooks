package com.example.myapplication.audiobooks.torrent

import android.content.Context
import com.example.myapplication.audiobooks.data.local.AudiobookStorageFolder
import com.example.myapplication.audiobooks.domain.source.NaturalAudioOrder
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.swig.settings_pack

/**
 * Торрент-движок аудиокниг (libtorrent). Раздача качается в папку приложения по порядку файлов,
 * слушать можно сразу: [TorrentDataSource] просит нужные куски с дедлайном и ждёт их. Скачанное
 * остаётся на устройстве — книга потом играет без сети.
 *
 * Отдача ограничена: протокол требует делиться, но трафик пользователя не должен уходить на чужие
 * загрузки.
 */
data class TorrentDownloadSnapshot(
    val hash: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val progress: Float,
    val downloadRateBytesPerSec: Int,
    val numPeers: Int,
    val isFinished: Boolean,
    val isPaused: Boolean,
    val streamReady: Boolean,
    val savePath: String? = null,
)

/**
 * Sequential BitTorrent audiobook engine powered by libtorrent4j.
 */
class TorrentEngine(
    private val root: File,
    private val isWifi: () -> Boolean = { true },
    private val storageFolder: AudiobookStorageFolder? = null,
) {
    constructor(
        context: Context,
        isWifi: () -> Boolean = { true },
        storageFolder: AudiobookStorageFolder? = null,
    ) : this(File(context.filesDir, "audiobooks/torrents"), isWifi, storageFolder)

    private val metaDir = File(root, ".meta").apply { mkdirs() }
    private val pinnedFile = File(root, ".pinned")
    private val pathsFile = File(root, ".paths")
    private val completedFile = File(root, ".completed")
    private val infos = ConcurrentHashMap<String, TorrentInfo>()
    private val pinnedHashes: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply {
        if (pinnedFile.isFile) {
            runCatching { pinnedFile.readLines().map { it.trim().lowercase() }.filter { it.isNotEmpty() } }
                .getOrNull()?.let(::addAll)
        }
    }
    private val completedHashes: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply {
        if (completedFile.isFile) {
            runCatching { completedFile.readLines().map { it.trim().lowercase() }.filter { it.isNotEmpty() } }
                .getOrNull()?.let(::addAll)
        }
    }
    private val savedPaths = ConcurrentHashMap<String, String>().apply {
        if (pathsFile.isFile) {
            runCatching {
                pathsFile.readLines().forEach { line ->
                    val sep = line.indexOf('=')
                    if (sep > 0) {
                        val h = line.substring(0, sep).trim().lowercase()
                        val p = line.substring(sep + 1).trim()
                        if (h.isNotEmpty() && p.isNotEmpty()) put(h, p)
                    }
                }
            }
        }
    }
    private val pausedHashes = ConcurrentHashMap.newKeySet<String>()
    private val scannedHashes = ConcurrentHashMap.newKeySet<String>()
    private val activeSessionHashes = ConcurrentHashMap.newKeySet<String>()
    private val windowStates = ConcurrentHashMap<String, TorrentCacheWindow.State>()
    private val windowAudioIndices = ConcurrentHashMap<String, Set<Int>>()
    private val windowLastPiece = ConcurrentHashMap<String, Int>()
    private val pieceWaitLock = ReentrantLock()
    private val pieceFinishedCondition = pieceWaitLock.newCondition()
    private val sessionLock = Any()

    @Volatile
    private var sessionInstance: SessionManager? = null
    private var activeMetadataFetches = 0

    fun isSessionRunning(): Boolean = activeSessionOrNull() != null

    private fun activeSessionOrNull(): SessionManager? = synchronized(sessionLock) {
        sessionInstance?.takeIf { it.isRunning() }
    }

    private fun getOrStartSession(): SessionManager = synchronized(sessionLock) {
        sessionInstance?.takeIf { it.isRunning() }?.let { return it }
        return SessionManager(false).apply {
            addListener(object : AlertListener {
                override fun types(): IntArray = intArrayOf(AlertType.PIECE_FINISHED.swig())
                override fun alert(alert: Alert<*>) {
                    pieceWaitLock.withLock { pieceFinishedCondition.signalAll() }
                }
            })
            val settings = SettingsPack()
                .uploadRateLimit(UPLOAD_LIMIT_BYTES)
                .activeDownloads(2)
                .activeSeeds(0)
                .connectionsLimit(48)
                .setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), false)
                .setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), false)
                .setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
            // Release unresponsive peer block requests faster for streaming seeks.
            settings.setInteger(settings_pack.int_types.request_timeout.swigValue(), REQUEST_TIMEOUT_SEC)
            start(SessionParams(settings))
        }.also { sessionInstance = it }
    }

    fun stopIfIdle() {
        val toStop = synchronized(sessionLock) {
            if (activeMetadataFetches > 0 || activeSessionHashes.isNotEmpty()) return
            sessionInstance?.also { sessionInstance = null }
        } ?: return
        runCatching { toStop.stop() }
        pieceWaitLock.withLock { pieceFinishedCondition.signalAll() }
    }

    /** Файл торрента — из кэша, по magnet (DHT и трекеры) или готовые байты `.torrent`. */
    suspend fun metadata(link: TorrentLink, fetchFile: suspend (TorrentLink.File) -> ByteArray?): TorrentInfo =
        withContext(Dispatchers.IO) {
            link.hash?.let { cached(it) }?.let { return@withContext it }
            synchronized(sessionLock) { activeMetadataFetches++ }
            val bytes = try {
                when (link) {
                    is TorrentLink.Magnet -> getOrStartSession().fetchMagnet(link.uri, MAGNET_TIMEOUT_SEC, metaDir)
                    is TorrentLink.File -> fetchFile(link)
                }
            } finally {
                synchronized(sessionLock) {
                    activeMetadataFetches = (activeMetadataFetches - 1).coerceAtLeast(0)
                }
                stopIfIdle()
            } ?: throw IOException("torrent metadata unavailable")
            val info = TorrentInfo(bytes)
            val hash = info.infoHash().toHex()
            File(metaDir, "$hash.torrent").writeBytes(bytes)
            infos[hash] = info
            info
        }

    /** Уже известный торрент по хешу (кэш в памяти или на диске). */
    fun cached(hash: String): TorrentInfo? {
        val key = hash.lowercase()
        infos[key]?.let { return it }
        val file = File(metaDir, "$key.torrent").takeIf { it.isFile } ?: return null
        return runCatching { TorrentInfo(file) }.getOrNull()?.also { infos[key] = it }
    }

    /**
     * Раздача запущена: аудиофайлы качаются по порядку ([audio] — их индексы), остальное (картинки,
     * тексты) — нет. Повторный вызов возвращает ту же раздачу.
     */
    @Synchronized
    fun ensure(info: TorrentInfo, audio: Set<Int>, bookTitle: String? = null): TorrentHandle {
        val hash = info.infoHash()
        val hex = hash.toHex().lowercase()
        trimStorage(activeHash = hex)
        windowAudioIndices[hex] = audio
        activeSessionHashes.add(hex)
        val s = getOrStartSession()
        val existing = s.find(hash)?.takeIf { it.isValid }
        if (existing != null) {
            updateStreamingWindow(existing, currentPiece = windowLastPiece[hex] ?: -1, audioFiles = audio)
            return existing
        }
        val priorities = Array(info.numFiles()) { if (it in audio) Priority.DEFAULT else Priority.IGNORE }
        val dir = resolveSaveDir(hex, bookTitle ?: info.name().orEmpty())
        s.download(info, dir, null, priorities, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
        val handle = s.find(hash) ?: run {
            activeSessionHashes.remove(hex)
            stopIfIdle()
            throw IOException("torrent did not start")
        }
        updateStreamingWindow(handle, currentPiece = -1, audioFiles = audio)
        return handle
    }

    @Synchronized
    fun updateStreamingWindow(
        handle: TorrentHandle,
        currentPiece: Int,
        fileIndex: Int? = null,
        audioFiles: Set<Int>? = null,
    ) {
        if (!handle.isValid) return
        val info = runCatching { handle.torrentFile() }.getOrNull() ?: return
        val hex = info.infoHash().toHex()
        val pieceLength = info.pieceLength()
        val numPieces = info.numPieces()
        if (pieceLength <= 0 || numPieces <= 0) return

        val files = info.files()
        val audio = audioFiles ?: windowAudioIndices[hex]
            ?: (0 until info.numFiles()).filter { TorrentFiles.isAudio(files.fileName(it)) }.toSet()
        if (audio.isEmpty()) return
        windowAudioIndices[hex] = audio

        val orderedAudioFiles = audio.sortedWith { a, b ->
            NaturalAudioOrder.compare(files.filePath(a), files.filePath(b))
        }
        val orderedPieces = ArrayList<Int>(numPieces)
        val seenPieces = HashSet<Int>(numPieces)
        val tailPieces = HashSet<Int>()

        for (idx in orderedAudioFiles) {
            val size = files.fileSize(idx)
            if (size <= 0) continue
            val offset = files.fileOffset(idx)
            val firstPiece = (offset / pieceLength).toInt().coerceIn(0, numPieces - 1)
            val lastPiece = ((offset + size - 1L) / pieceLength).toInt().coerceIn(firstPiece, numPieces - 1)
            for (p in firstPiece..lastPiece) {
                if (seenPieces.add(p)) orderedPieces += p
            }
            val lowerName = files.fileName(idx).lowercase()
            if ((fileIndex == null || fileIndex == idx) && (lowerName.endsWith(".m4b") || lowerName.endsWith(".m4a"))) {
                for (p in (lastPiece - 1).coerceAtLeast(firstPiece)..lastPiece) {
                    tailPieces += p
                }
            }
        }
        if (orderedPieces.isEmpty()) return

        val activePiece = if (currentPiece in 0 until numPieces) currentPiece else orderedPieces.first()
        val prevState = windowStates[hex]
        val fullBookMode = isWifi() || (hex in pinnedHashes)
        if (prevState != null && prevState.isWifi == fullBookMode && windowLastPiece[hex] == activePiece) {
            return
        }
        windowLastPiece[hex] = activePiece

        val plan = TorrentCacheWindow.computePlan(
            orderedAudioPieces = orderedPieces,
            pieceLength = pieceLength,
            currentPiece = activePiece,
            isWifi = fullBookMode,
            previousState = prevState,
            tailPieces = tailPieces,
            alreadyDownloaded = { p -> handle.havePiece(p) },
        )
        windowStates[hex] = plan.state

        val currentPriorities = handle.piecePriorities()
        if (currentPriorities.size == numPieces) {
            var changed = false
            val next = Array(numPieces) { p ->
                val target = when (plan.priorities[p]) {
                    TorrentCacheWindow.PiecePriority.TOP -> Priority.TOP_PRIORITY
                    TorrentCacheWindow.PiecePriority.DEFAULT -> Priority.DEFAULT
                    TorrentCacheWindow.PiecePriority.IGNORE -> Priority.IGNORE
                    null -> if (handle.havePiece(p)) Priority.DEFAULT else Priority.IGNORE
                }
                if (currentPriorities[p] != target) changed = true
                target
            }
            if (changed) handle.prioritizePieces(next)
        }
        plan.deadlinePieces.forEachIndexed { index, piece ->
            if (!handle.havePiece(piece)) {
                handle.setPieceDeadline(piece, index * 150)
            }
        }
    }

    /** Re-evaluates active torrents when network connectivity changes (e.g. Cellular <-> Wi-Fi). */
    fun refreshActiveWindows() {
        val s = activeSessionOrNull() ?: return
        for (hex in windowAudioIndices.keys.toList()) {
            val hash = runCatching { Sha1Hash.parseHex(hex) }.getOrNull() ?: continue
            val handle = s.find(hash)?.takeIf { it.isValid } ?: continue
            val piece = windowLastPiece[hex] ?: -1
            updateStreamingWindow(handle, currentPiece = piece)
        }
    }

    fun awaitPieceUpdate(timeoutMs: Long) {
        pieceWaitLock.withLock {
            pieceFinishedCondition.await(timeoutMs, TimeUnit.MILLISECONDS)
        }
    }

    fun storageBytes(): Long {
        val trackedDirs = savedPaths.values.map(::File).filter { it.isDirectory }
        val legacyDirs = root.listFiles()?.filter { it.isDirectory && it.name != ".meta" }.orEmpty()
        return (trackedDirs + legacyDirs)
            .distinctBy { it.absolutePath }
            .sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
    }

    @Synchronized
    fun trimStorage(maxBytes: Long = DEFAULT_QUOTA_BYTES, activeHash: String? = null) {
        val entries = buildList<Pair<String, File>> {
            savedPaths.forEach { (h, p) -> add(h to File(p)) }
            root.listFiles()?.filter { it.isDirectory && it.name != ".meta" }?.forEach { d ->
                val h = d.name.lowercase()
                if (!savedPaths.containsKey(h)) add(h to d)
            }
        }.filter { it.second.isDirectory }
        var total = entries.distinctBy { it.second.absolutePath }
            .sumOf { (_, d) -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        if (total <= maxBytes) return
        val active = activeHash?.lowercase()
        val s = activeSessionOrNull()
        for ((dirHex, dir) in entries.sortedBy { it.second.lastModified() }) {
            if (total <= maxBytes) break
            if (dirHex == active || dirHex in pinnedHashes) continue
            runCatching {
                val hash = Sha1Hash.parseHex(dirHex)
                s?.find(hash)?.takeIf { it.isValid }?.let { s.remove(it) }
            }
            val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            if (dir.deleteRecursively()) {
                File(metaDir, "$dirHex.torrent").delete()
                activeSessionHashes.remove(dirHex)
                savedPaths.remove(dirHex)
                infos.remove(dirHex)
                windowStates.remove(dirHex)
                windowAudioIndices.remove(dirHex)
                windowLastPiece.remove(dirHex)
                total -= size
            }
        }
        savePaths()
        stopIfIdle()
    }

    @Synchronized
    fun clearAll() {
        val allDirs = buildList<Pair<String, File>> {
            savedPaths.forEach { (h, p) -> add(h to File(p)) }
            root.listFiles()?.filter { it.isDirectory && it.name != ".meta" }?.forEach { d ->
                add(d.name.lowercase() to d)
            }
        }
        val s = activeSessionOrNull()
        for ((hex, dir) in allDirs) {
            runCatching {
                val hash = Sha1Hash.parseHex(hex)
                s?.find(hash)?.takeIf { it.isValid }?.let { s.remove(it) }
            }
            dir.deleteRecursively()
        }
        metaDir.listFiles()?.forEach { it.delete() }
        infos.clear()
        pinnedHashes.clear()
        completedHashes.clear()
        pausedHashes.clear()
        scannedHashes.clear()
        activeSessionHashes.clear()
        savedPaths.clear()
        savePinned()
        saveCompleted()
        savePaths()
        windowStates.clear()
        windowAudioIndices.clear()
        windowLastPiece.clear()
        stopIfIdle()
    }

    @Synchronized
    fun startSequentialDownload(
        info: TorrentInfo,
        audio: Set<Int>,
        bookTitle: String? = null,
        pinFullBook: Boolean = true,
    ): TorrentHandle {
        val hex = info.infoHash().toHex().lowercase()
        if (pinFullBook) {
            pinnedHashes.add(hex)
            savePinned()
        }
        pausedHashes.remove(hex)
        val handle = ensure(info, audio, bookTitle)
        handle.resume()
        windowStates.remove(hex)
        updateStreamingWindow(handle, currentPiece = windowLastPiece[hex] ?: -1, audioFiles = audio)
        return handle
    }

    @Synchronized
    fun pauseTorrent(hash: String) {
        val hex = hash.lowercase()
        pausedHashes.add(hex)
        activeSessionHashes.remove(hex)
        runCatching {
            activeSessionOrNull()?.find(Sha1Hash.parseHex(hex))?.takeIf { it.isValid }?.pause()
        }
        stopIfIdle()
    }

    @Synchronized
    fun resumeTorrent(hash: String) {
        val hex = hash.lowercase()
        pausedHashes.remove(hex)
        val info = cached(hex) ?: return
        val audio = windowAudioIndices[hex]
            ?: (0 until info.numFiles()).filter { TorrentFiles.isAudio(info.files().fileName(it)) }.toSet()
        val handle = ensure(info, audio)
        handle.resume()
        windowStates.remove(hex)
        updateStreamingWindow(handle, currentPiece = windowLastPiece[hex] ?: -1, audioFiles = audio)
    }

    @Synchronized
    fun deleteTorrent(hash: String) {
        val hex = hash.lowercase()
        pinnedHashes.remove(hex)
        completedHashes.remove(hex)
        pausedHashes.remove(hex)
        scannedHashes.remove(hex)
        activeSessionHashes.remove(hex)
        savePinned()
        saveCompleted()
        runCatching {
            activeSessionOrNull()?.let { s ->
                s.find(Sha1Hash.parseHex(hex))?.takeIf { it.isValid }?.let { s.remove(it) }
            }
        }
        savedPaths.remove(hex)?.let { File(it).deleteRecursively() }
        savePaths()
        File(root, hex).deleteRecursively()
        File(metaDir, "$hex.torrent").delete()
        infos.remove(hex)
        windowStates.remove(hex)
        windowAudioIndices.remove(hex)
        windowLastPiece.remove(hex)
        stopIfIdle()
    }

    fun savePathOf(hash: String): String? = savedPaths[hash.lowercase()]

    fun localDirOf(hash: String): File? {
        val hex = hash.lowercase()
        return savedPaths[hex]?.let(::File)?.takeIf { it.isDirectory }
            ?: File(root, hex).takeIf { it.isDirectory }
    }

    fun isMarkedCompleted(hash: String): Boolean = hash.lowercase() in completedHashes

    fun markCompletedIfVerified(hash: String) {
        val hex = hash.lowercase()
        if (hex.isNotEmpty() && completedHashes.add(hex)) {
            saveCompleted()
        }
    }

    /**
     * Fast direct-file lookup by naturally ordered [trackIndex] for verified-completed torrents.
     * Does not touch libtorrent [session] so offline playback starts immediately.
     */
    fun completedTrackFileOnDisk(hash: String, trackIndex: Int): File? {
        val hex = hash.lowercase()
        if (hex !in completedHashes) return null
        val info = cached(hex) ?: return null
        val files = info.files()
        val audio = (0 until info.numFiles())
            .filter { TorrentFiles.isAudio(files.fileName(it)) }
            .sortedWith { a, b -> NaturalAudioOrder.compare(files.filePath(a), files.filePath(b)) }
        val fileIndex = audio.getOrNull(trackIndex) ?: return null
        val expectedSize = files.fileSize(fileIndex)
        if (expectedSize <= 0L) return null
        val dir = localDirOf(hex) ?: return null
        val candidate = File(dir, files.filePath(fileIndex))
        return candidate.takeIf { it.isFile && it.length() >= expectedSize }
    }

    fun snapshot(hash: String): TorrentDownloadSnapshot? {
        val hex = hash.lowercase()
        if (hex in completedHashes) {
            val dir = localDirOf(hex)
            val info = cached(hex)
            if (dir != null && info != null) {
                val files = info.files()
                val totalAudio = (0 until info.numFiles())
                    .filter { TorrentFiles.isAudio(files.fileName(it)) }
                    .sumOf { files.fileSize(it) }
                val firstFile = (0 until info.numFiles())
                    .filter { TorrentFiles.isAudio(files.fileName(it)) }
                    .map { File(dir, files.filePath(it)) }
                    .firstOrNull { it.isFile && it.length() > 0L }
                if (totalAudio > 0L && firstFile != null) {
                    return TorrentDownloadSnapshot(
                        hash = hex,
                        downloadedBytes = totalAudio,
                        totalBytes = totalAudio,
                        progress = 1f,
                        downloadRateBytesPerSec = 0,
                        numPeers = 0,
                        isFinished = true,
                        isPaused = false,
                        streamReady = true,
                        savePath = dir.absolutePath,
                    )
                }
            }
        }
        val parsed = runCatching { Sha1Hash.parseHex(hex) }.getOrNull() ?: return null
        val activeSession = activeSessionOrNull()
        val handle = activeSession?.find(parsed)?.takeIf { it.isValid }
        if (handle != null) {
            val status = handle.status()
            val totalWanted = status.totalWanted().coerceAtLeast(0L)
            val done = status.totalWantedDone().coerceIn(0L, totalWanted.coerceAtLeast(Long.MAX_VALUE))
            val info = runCatching { handle.torrentFile() }.getOrNull()
            val firstPieceReady = info?.let { ti ->
                val files = ti.files()
                val pl = ti.pieceLength()
                val audioFirst = (0 until ti.numFiles())
                    .filter { TorrentFiles.isAudio(files.fileName(it)) }
                    .minWithOrNull { a, b -> NaturalAudioOrder.compare(files.filePath(a), files.filePath(b)) }
                if (audioFirst != null && pl > 0) {
                    val p = (files.fileOffset(audioFirst) / pl).toInt().coerceIn(0, ti.numPieces() - 1)
                    handle.havePiece(p)
                } else false
            } ?: false
            val finished = status.isFinished || (totalWanted > 0L && done >= totalWanted)
            val saveDir = handle.savePath().takeIf { it.isNotBlank() } ?: savedPaths[hex]
            if (finished) {
                markCompletedIfVerified(hex)
                if (saveDir != null && scannedHashes.add(hex)) {
                    storageFolder?.notifyMediaScanner(File(saveDir))
                }
                activeSessionHashes.remove(hex)
                windowStates.remove(hex)
                windowAudioIndices.remove(hex)
                windowLastPiece.remove(hex)
                runCatching { activeSession.remove(handle) }
                stopIfIdle()
            }
            val progress = if (totalWanted > 0L) (done.toFloat() / totalWanted.toFloat()).coerceIn(0f, 1f) else status.progress()
            return TorrentDownloadSnapshot(
                hash = hex,
                downloadedBytes = done,
                totalBytes = totalWanted,
                progress = progress,
                downloadRateBytesPerSec = if (finished) 0 else status.downloadRate(),
                numPeers = if (finished) 0 else status.numPeers(),
                isFinished = finished,
                isPaused = !finished && (hex in pausedHashes),
                streamReady = finished || firstPieceReady || done >= STREAM_READY_BYTES,
                savePath = saveDir,
            )
        }
        val info = cached(hex) ?: return null
        val files = info.files()
        val totalAudio = (0 until info.numFiles())
            .filter { TorrentFiles.isAudio(files.fileName(it)) }
            .sumOf { files.fileSize(it) }
        val dir = savedPaths[hex]?.let(::File)?.takeIf { it.isDirectory }
            ?: File(root, hex).takeIf { it.isDirectory }
            ?: return null
        val onDisk = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }.coerceAtMost(totalAudio)
        if (onDisk <= 0L && hex !in pinnedHashes) return null
        val finished = totalAudio > 0L && onDisk >= totalAudio
        if (finished) {
            markCompletedIfVerified(hex)
        }
        return TorrentDownloadSnapshot(
            hash = hex,
            downloadedBytes = onDisk,
            totalBytes = totalAudio,
            progress = if (totalAudio > 0L) (onDisk.toFloat() / totalAudio.toFloat()).coerceIn(0f, 1f) else 0f,
            downloadRateBytesPerSec = 0,
            numPeers = 0,
            isFinished = finished,
            isPaused = !finished,
            streamReady = finished || onDisk >= STREAM_READY_BYTES,
            savePath = dir.absolutePath,
        )
    }

    private fun resolveSaveDir(hex: String, bookTitle: String): File {
        val existingPath = savedPaths[hex]
        if (existingPath != null) {
            val f = File(existingPath)
            if (f.exists() || f.mkdirs()) return f
        }
        val legacyDir = File(root, hex)
        if (legacyDir.isDirectory && legacyDir.list()?.isNotEmpty() == true) {
            savedPaths[hex] = legacyDir.absolutePath
            savePaths()
            return legacyDir
        }
        val target = storageFolder?.bookDir(bookTitle, hex) ?: legacyDir.apply { mkdirs() }
        savedPaths[hex] = target.absolutePath
        savePaths()
        return target
    }

    private fun savePinned() {
        runCatching {
            root.mkdirs()
            pinnedFile.writeText(pinnedHashes.sorted().joinToString("\n"))
        }
    }

    private fun saveCompleted() {
        runCatching {
            root.mkdirs()
            completedFile.writeText(completedHashes.sorted().joinToString("\n"))
        }
    }

    private fun savePaths() {
        runCatching {
            root.mkdirs()
            pathsFile.writeText(savedPaths.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}=${it.value}" })
        }
    }

    /** Файл [index] сейчас слушают: он важнее остальных. */
    fun focus(handle: TorrentHandle, index: Int) {
        if (handle.filePriority(index) != Priority.TOP_PRIORITY) handle.filePriority(index, Priority.TOP_PRIORITY)
    }

    /** Где на диске лежит файл раздачи (куски пишутся на свои места по мере загрузки). */
    fun fileOnDisk(handle: TorrentHandle, index: Int): File =
        File(handle.savePath(), handle.torrentFile().files().filePath(index))

    /**
     * Returns the on-disk file for [fileIndex] only when that file has finished downloading and is
     * non-empty, making it safe to inspect embedded metadata/chapters (e.g. `.m4b` `moov` atoms).
     */
    fun completedAudioFileOnDisk(hash: String, fileIndex: Int): File? {
        val hex = hash.lowercase()
        val parsed = runCatching { Sha1Hash.parseHex(hex) }.getOrNull()
        val handle = parsed?.let { activeSessionOrNull()?.find(it)?.takeIf { h -> h.isValid } }
        val info = runCatching { handle?.torrentFile() }.getOrNull() ?: cached(hex) ?: return null
        val files = info.files()
        if (fileIndex !in 0 until info.numFiles()) return null
        val expectedSize = files.fileSize(fileIndex)
        if (expectedSize <= 0L) return null
        val isFileDone = if (handle != null) {
            val status = handle.status()
            if (status.isFinished) {
                true
            } else {
                val progress = runCatching { handle.fileProgress() }.getOrNull()
                progress != null && fileIndex < progress.size && progress[fileIndex] >= expectedSize
            }
        } else {
            snapshot(hex)?.isFinished == true
        }
        if (!isFileDone) return null
        val baseDir = handle?.savePath()?.takeIf { it.isNotBlank() }?.let(::File)
            ?: savedPaths[hex]?.let(::File)?.takeIf { it.isDirectory }
            ?: File(root, hex).takeIf { it.isDirectory }
            ?: return null
        val candidate = File(baseDir, files.filePath(fileIndex))
        return candidate.takeIf { it.isFile && it.length() >= expectedSize }
    }

    fun isPinned(hash: String): Boolean = hash.lowercase() in pinnedHashes

    /** Раздача скачана целиком — её можно слушать без сети. */
    fun isComplete(hash: String): Boolean {
        val hex = hash.lowercase()
        if (hex in completedHashes) return true
        return runCatching {
            activeSessionOrNull()?.find(Sha1Hash.parseHex(hex))?.takeIf { it.isValid }?.status()?.isFinished == true
        }.getOrDefault(false)
    }

    companion object {
        private const val UPLOAD_LIMIT_BYTES = 64 * 1024
        private const val MAGNET_TIMEOUT_SEC = 90
        private const val REQUEST_TIMEOUT_SEC = 10
        private const val DEFAULT_QUOTA_BYTES = 2L * 1024 * 1024 * 1024
        private const val STREAM_READY_BYTES = 2L * 1024 * 1024

        /**
         * Есть ли libtorrent под этот телефон. В APK движок только для arm64-v8a (и x86_64 в debug
         * для эмулятора): 32-битная сборка весила 13 МБ ради почти исчезнувших устройств.
         */
        val isSupported: Boolean by lazy {
            runCatching { System.loadLibrary("torrent4j") }.isSuccess
        }
    }
}

/** Где взять торрент: magnet (с хешем) или файл `.torrent` по ссылке. */
sealed interface TorrentLink {
    val hash: String?

    data class Magnet(val uri: String) : TorrentLink {
        override val hash: String? =
            Regex("""urn:btih:([0-9a-fA-F]{40})""").find(uri)?.groupValues?.get(1)?.lowercase()
    }

    data class File(val url: String, val headers: Map<String, String> = emptyMap(), override val hash: String? = null) : TorrentLink

    companion object {
        /** Magnet из хеша и трекеров со страницы (как у AudioBookBay). */
        fun magnet(hash: String, name: String?, trackers: List<String>): Magnet {
            val dn = name?.let { "&dn=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
            val tr = trackers.joinToString("") { "&tr=" + java.net.URLEncoder.encode(it, "UTF-8") }
            return Magnet("magnet:?xt=urn:btih:${hash.lowercase()}$dn$tr")
        }
    }
}
