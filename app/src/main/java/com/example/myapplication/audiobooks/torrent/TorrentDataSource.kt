package com.example.myapplication.audiobooks.torrent

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.io.RandomAccessFile
import org.libtorrent4j.TorrentHandle

/**
 * Звук из раздачи прямо во время загрузки: адрес трека `vetro-torrent://<хеш>/<индекс файла>`.
 * Чтение просит у движка нужный кусок и следующие за ним с дедлайном и ждёт, пока они придут;
 * раздача молчит дольше [STALL_MS] — ошибка чтения, и плеер переходит к следующему звену цепочки.
 */
@UnstableApi
class TorrentDataSource(private val engine: TorrentEngine) : BaseDataSource(true) {

    private var uri: Uri? = null
    private var hashHex: String = ""
    private var completedOnDisk: Boolean = false
    private var handle: TorrentHandle? = null
    private var file: RandomAccessFile? = null
    private var fileIndex = 0
    private var fileOffset = 0L
    private var pieceLength = 0
    private var position = 0L
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        val u = dataSpec.uri
        uri = u
        val hash = u.host ?: throw IOException("torrent uri without hash")
        hashHex = hash.lowercase()
        completedOnDisk = false
        fileIndex = u.lastPathSegment?.toIntOrNull() ?: throw IOException("torrent uri without file")
        transferInitializing(dataSpec)
        engine.completedAudioFileOnDisk(hashHex, fileIndex)?.let { completedFile ->
            val size = completedFile.length()
            position = dataSpec.position
            if (position > size) throw IOException("position beyond file")
            file = RandomAccessFile(completedFile, "r")
            completedOnDisk = true
            handle = null
            remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else size - position
            transferStarted(dataSpec)
            return remaining
        }
        val info = engine.cached(hashHex) ?: throw IOException("torrent metadata is not cached")
        val files = info.files()
        val audio = (0 until info.numFiles()).filter { TorrentFiles.isAudio(files.fileName(it)) }.toSet() + fileIndex
        val h = engine.ensure(info, audio)
        engine.focus(h, fileIndex)
        handle = h
        fileOffset = files.fileOffset(fileIndex)
        pieceLength = info.pieceLength()
        val size = files.fileSize(fileIndex)
        position = dataSpec.position
        if (position > size) throw IOException("position beyond file")
        val initialPiece = if (pieceLength > 0) ((fileOffset + position) / pieceLength).toInt() else 0
        engine.updateStreamingWindow(h, currentPiece = initialPiece, fileIndex = fileIndex, audioFiles = audio)
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else size - position
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        if (!completedOnDisk && (engine.isMarkedCompleted(hashHex) || handle?.isValid != true)) {
            engine.completedAudioFileOnDisk(hashHex, fileIndex)?.let { diskFile ->
                runCatching { file?.close() }
                file = RandomAccessFile(diskFile, "r")
                completedOnDisk = true
                handle = null
            }
        }
        if (completedOnDisk) {
            val raf = file ?: throw IOException("completed file not opened")
            raf.seek(position)
            val n = minOf(length.toLong(), remaining).toInt()
            val read = raf.read(buffer, offset, n)
            if (read < 0) return C.RESULT_END_OF_INPUT
            position += read
            remaining -= read
            bytesTransferred(read)
            return read
        }
        val h = handle ?: throw IOException("not opened")
        val absolute = fileOffset + position
        val piece = (absolute / pieceLength).toInt()
        engine.updateStreamingWindow(h, currentPiece = piece, fileIndex = fileIndex)
        awaitPiece(h, piece)
        val pieceEnd = (piece + 1).toLong() * pieceLength
        val n = minOf(length.toLong(), remaining, pieceEnd - absolute).toInt()
        val raf = file ?: RandomAccessFile(engine.fileOnDisk(h, fileIndex), "r").also { file = it }
        raf.seek(position)
        val read = raf.read(buffer, offset, n)
        if (read < 0) throw IOException("torrent file shorter than expected")
        position += read
        remaining -= read
        bytesTransferred(read)
        return read
    }

    /**
     * Кусок нужен сейчас, несколько следующих — чуть позже; ждём, пока придёт. Запрос повторяется
     * каждые [REASK_MS]: блок, отданный молчащему пиру, иначе ждёт своего таймаута, а плеер всё это
     * время молчит.
     */
    private fun awaitPiece(h: TorrentHandle, piece: Int) {
        if (h.havePiece(piece)) return
        requestAhead(h, piece)
        val started = System.currentTimeMillis()
        val deadline = started + STALL_MS
        var asked = started
        while (!h.havePiece(piece)) {
            val now = System.currentTimeMillis()
            if (now > deadline) throw IOException("torrent stalled on piece $piece")
            if (now - asked >= REASK_MS) {
                asked = now
                requestAhead(h, piece)
            }
            try {
                engine.awaitPieceUpdate(WAIT_SLICE_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("interrupted", e)
            }
        }
    }

    private fun requestAhead(h: TorrentHandle, piece: Int) {
        val last = h.torrentFile().numPieces() - 1
        for (k in 0..READ_AHEAD_PIECES) {
            val p = piece + k
            if (p > last) break
            if (!h.havePiece(p)) h.setPieceDeadline(p, k * DEADLINE_STEP_MS)
        }
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        hashHex = ""
        completedOnDisk = false
        runCatching { file?.close() }
        file = null
        if (handle != null) {
            handle = null
            transferEnded()
        }
    }

    class Factory(private val engine: TorrentEngine) : DataSource.Factory {
        override fun createDataSource(): DataSource = TorrentDataSource(engine)
    }

    private companion object {
        const val READ_AHEAD_PIECES = 8
        const val DEADLINE_STEP_MS = 400
        const val WAIT_SLICE_MS = 250L
        const val REASK_MS = 3_000L
        const val STALL_MS = 60_000L
    }
}

/** Какие файлы раздачи — звук, и в каком порядке их слушать. */
object TorrentFiles {
    private val AUDIO = setOf("mp3", "m4b", "m4a", "aac", "ogg", "opus", "flac", "wav")

    fun isAudio(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in AUDIO

    fun mimeOf(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "mp3" -> "audio/mpeg"
        "m4b", "m4a", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        else -> null
    }
}
