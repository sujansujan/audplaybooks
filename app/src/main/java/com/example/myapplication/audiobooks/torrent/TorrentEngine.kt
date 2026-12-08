package com.example.myapplication.audiobooks.torrent

import android.content.Context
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
class TorrentEngine(
    private val root: File,
    private val isWifi: () -> Boolean = { true },
) {
    constructor(context: Context, isWifi: () -> Boolean = { true }) :
        this(File(context.filesDir, "audiobooks/torrents"), isWifi)

    private val metaDir = File(root, ".meta").apply { mkdirs() }
    private val infos = ConcurrentHashMap<String, TorrentInfo>()
    private val windowStates = ConcurrentHashMap<String, TorrentCacheWindow.State>()
    private val windowAudioIndices = ConcurrentHashMap<String, Set<Int>>()
    private val windowLastPiece = ConcurrentHashMap<String, Int>()
    private val pieceWaitLock = ReentrantLock()
    private val pieceFinishedCondition = pieceWaitLock.newCondition()

    private val session: SessionManager by lazy {
        SessionManager(false).apply {
            addListener(object : AlertListener {
                override fun types(): IntArray = intArrayOf(AlertType.PIECE_FINISHED.swig())
                override fun alert(alert: Alert<*>) {
                    pieceWaitLock.withLock { pieceFinishedCondition.signalAll() }
                }
            })
            val settings = SettingsPack()
                .uploadRateLimit(UPLOAD_LIMIT_BYTES)
                .activeDownloads(3)
                .activeSeeds(2)
                .connectionsLimit(200)
            // Запрошенный блок молчащий пир держит 50 с (по умолчанию) — для потокового чтения это
            // минута тишины в книге; через 10 с блок уходит другому.
            settings.setInteger(settings_pack.int_types.request_timeout.swigValue(), REQUEST_TIMEOUT_SEC)
            start(SessionParams(settings))
        }
    }

    /** Файл торрента — из кэша, по magnet (DHT и трекеры) или готовые байты `.torrent`. */
    suspend fun metadata(link: TorrentLink, fetchFile: suspend (TorrentLink.File) -> ByteArray?): TorrentInfo =
        withContext(Dispatchers.IO) {
            link.hash?.let { cached(it) }?.let { return@withContext it }
            val bytes = when (link) {
                is TorrentLink.Magnet -> session.fetchMagnet(link.uri, MAGNET_TIMEOUT_SEC, metaDir)
                is TorrentLink.File -> fetchFile(link)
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
    fun ensure(info: TorrentInfo, audio: Set<Int>): TorrentHandle {
        val hash = info.infoHash()
        val hex = hash.toHex()
        trimStorage(activeHash = hex)
        windowAudioIndices[hex] = audio
        val existing = session.find(hash)?.takeIf { it.isValid }
        if (existing != null) {
            updateStreamingWindow(existing, currentPiece = windowLastPiece[hex] ?: -1, audioFiles = audio)
            return existing
        }
        val priorities = Array(info.numFiles()) { if (it in audio) Priority.DEFAULT else Priority.IGNORE }
        val dir = File(root, hex).apply { mkdirs() }
        session.download(info, dir, null, priorities, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
        val handle = session.find(hash) ?: throw IOException("torrent did not start")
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
        val wifi = isWifi()
        if (prevState != null && prevState.isWifi == wifi && windowLastPiece[hex] == activePiece) {
            return
        }
        windowLastPiece[hex] = activePiece

        val plan = TorrentCacheWindow.computePlan(
            orderedAudioPieces = orderedPieces,
            pieceLength = pieceLength,
            currentPiece = activePiece,
            isWifi = wifi,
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
        for (hex in windowAudioIndices.keys.toList()) {
            val hash = runCatching { Sha1Hash.parseHex(hex) }.getOrNull() ?: continue
            val handle = session.find(hash)?.takeIf { it.isValid } ?: continue
            val piece = windowLastPiece[hex] ?: -1
            updateStreamingWindow(handle, currentPiece = piece)
        }
    }

    fun awaitPieceUpdate(timeoutMs: Long) {
        pieceWaitLock.withLock {
            pieceFinishedCondition.await(timeoutMs, TimeUnit.MILLISECONDS)
        }
    }

    fun storageBytes(): Long =
        root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    @Synchronized
    fun trimStorage(maxBytes: Long = DEFAULT_QUOTA_BYTES, activeHash: String? = null) {
        val dirs = root.listFiles()?.filter { it.isDirectory && it.name != ".meta" } ?: return
        var total = dirs.sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        if (total <= maxBytes) return
        val active = activeHash?.lowercase()
        for (dir in dirs.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            if (dir.name.lowercase() == active) continue
            runCatching {
                val hash = Sha1Hash.parseHex(dir.name)
                session.find(hash)?.takeIf { it.isValid }?.let { session.remove(it) }
            }
            val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            if (dir.deleteRecursively()) {
                File(metaDir, "${dir.name}.torrent").delete()
                infos.remove(dir.name.lowercase())
                windowStates.remove(dir.name.lowercase())
                windowAudioIndices.remove(dir.name.lowercase())
                windowLastPiece.remove(dir.name.lowercase())
                total -= size
            }
        }
    }

    @Synchronized
    fun clearAll() {
        val dirs = root.listFiles()?.filter { it.isDirectory && it.name != ".meta" } ?: return
        for (dir in dirs) {
            runCatching {
                val hash = Sha1Hash.parseHex(dir.name)
                session.find(hash)?.takeIf { it.isValid }?.let { session.remove(it) }
            }
            dir.deleteRecursively()
        }
        metaDir.listFiles()?.forEach { it.delete() }
        infos.clear()
        windowStates.clear()
        windowAudioIndices.clear()
        windowLastPiece.clear()
    }

    /** Файл [index] сейчас слушают: он важнее остальных. */
    fun focus(handle: TorrentHandle, index: Int) {
        if (handle.filePriority(index) != Priority.TOP_PRIORITY) handle.filePriority(index, Priority.TOP_PRIORITY)
    }

    /** Где на диске лежит файл раздачи (куски пишутся на свои места по мере загрузки). */
    fun fileOnDisk(handle: TorrentHandle, index: Int): File =
        File(handle.savePath(), handle.torrentFile().files().filePath(index))

    /** Раздача скачана целиком — её можно слушать без сети. */
    fun isComplete(hash: String): Boolean =
        runCatching { session.find(Sha1Hash.parseHex(hash))?.status()?.isFinished == true }.getOrDefault(false)

    companion object {
        private const val UPLOAD_LIMIT_BYTES = 64 * 1024
        private const val MAGNET_TIMEOUT_SEC = 45
        private const val REQUEST_TIMEOUT_SEC = 10
        private const val DEFAULT_QUOTA_BYTES = 2L * 1024 * 1024 * 1024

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
