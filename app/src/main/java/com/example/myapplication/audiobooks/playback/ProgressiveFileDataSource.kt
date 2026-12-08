package com.example.myapplication.audiobooks.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.example.myapplication.audiobooks.domain.model.VariantId
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Coordinates one actively downloading HTTP audiobook track file so [ProgressiveFileDataSource]
 * can stream sequential bytes straight from the file on disk as they arrive.
 */
class ProgressiveTrackHandle(
    val partFile: File,
    val finalFile: File,
    initialTotalBytes: Long = C.LENGTH_UNSET.toLong(),
    val onReaderNeedsMore: () -> Unit = {},
) {
    val writtenBytes = AtomicLong(if (partFile.isFile) partFile.length() else if (finalFile.isFile) finalFile.length() else 0L)
    val totalBytes = AtomicLong(initialTotalBytes)
    val completed = AtomicBoolean(false)
    val failed = AtomicBoolean(false)
    val cancelled = AtomicBoolean(false)

    private val lock = ReentrantLock()
    private val dataCondition = lock.newCondition()

    fun onBytesWritten(totalWritten: Long, knownTotal: Long = -1L) {
        if (knownTotal > 0L) {
            totalBytes.compareAndSet(C.LENGTH_UNSET.toLong(), knownTotal)
            if (totalBytes.get() < totalWritten) totalBytes.set(knownTotal)
        }
        writtenBytes.set(totalWritten)
        lock.withLock { dataCondition.signalAll() }
    }

    fun markCompleted(finalSize: Long) {
        if (finalSize > 0L) {
            totalBytes.set(finalSize)
            writtenBytes.set(finalSize)
        }
        completed.set(true)
        lock.withLock { dataCondition.signalAll() }
    }

    fun markFailed() {
        failed.set(true)
        lock.withLock { dataCondition.signalAll() }
    }

    fun markCancelled() {
        cancelled.set(true)
        lock.withLock { dataCondition.signalAll() }
    }

    fun awaitBytes(minPosition: Long, timeoutMs: Long): Boolean {
        if (writtenBytes.get() > minPosition || completed.get() || failed.get() || cancelled.get()) {
            return true
        }
        onReaderNeedsMore()
        lock.withLock {
            if (writtenBytes.get() > minPosition || completed.get() || failed.get() || cancelled.get()) {
                return true
            }
            dataCondition.await(timeoutMs, TimeUnit.MILLISECONDS)
        }
        return writtenBytes.get() > minPosition || completed.get()
    }

    fun resolveReadableFile(): File = when {
        partFile.isFile -> partFile
        finalFile.isFile -> finalFile
        else -> partFile
    }
}

/**
 * Media3 [DataSource] that reads sequential bytes from an actively downloading track file
 * addressed as `vetro-file-stream://<encodedVariantId>/<trackIndex>`.
 */
@UnstableApi
class ProgressiveFileDataSource(
    private val lookup: (VariantId, Int) -> ProgressiveTrackHandle?,
) : BaseDataSource(/* isNetwork = */ false) {

    private var uri: Uri? = null
    private var handle: ProgressiveTrackHandle? = null
    private var raf: RandomAccessFile? = null
    private var openedFile: File? = null
    private var position = 0L
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var opened = false
    private var hasDataSpec = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        return openRaw(
            uriString = dataSpec.uri.toString(),
            requestedPosition = dataSpec.position,
            requestedLength = dataSpec.length,
            dataSpec = dataSpec,
        )
    }

    internal fun openRaw(
        uriString: String,
        requestedPosition: Long = 0L,
        requestedLength: Long = C.LENGTH_UNSET.toLong(),
        dataSpec: DataSpec? = null,
    ): Long {
        val (variantId, trackIndex) = parse(uriString)
            ?: throw IOException("Invalid progressive stream URI: $uriString")
        val trackHandle = lookup(variantId, trackIndex)
            ?: throw IOException("No active progressive download for ${variantId.value}#$trackIndex")
        handle = trackHandle
        if (dataSpec != null) {
            hasDataSpec = true
            transferInitializing(dataSpec)
        } else {
            hasDataSpec = false
        }

        val startWaitMs = System.currentTimeMillis()
        while (true) {
            if (trackHandle.failed.get() || trackHandle.cancelled.get()) {
                throw IOException("Progressive download aborted before open")
            }
            val candidate = trackHandle.resolveReadableFile()
            if (candidate.isFile && (trackHandle.writtenBytes.get() > requestedPosition || trackHandle.completed.get())) {
                break
            }
            if (System.currentTimeMillis() - startWaitMs > OPEN_TIMEOUT_MS) {
                throw IOException("Timed out waiting for sequential download start")
            }
            try {
                trackHandle.awaitBytes(requestedPosition, WAIT_SLICE_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Interrupted waiting for sequential download", e)
            }
        }

        val fileToOpen = trackHandle.resolveReadableFile()
        val openedRaf = RandomAccessFile(fileToOpen, "r")
        openedFile = fileToOpen
        openedRaf.seek(requestedPosition)
        raf = openedRaf
        position = requestedPosition

        val knownTotal = trackHandle.totalBytes.get()
        bytesRemaining = if (requestedLength != C.LENGTH_UNSET.toLong()) {
            requestedLength
        } else if (knownTotal > 0L) {
            (knownTotal - position).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }

        opened = true
        if (dataSpec != null) {
            transferStarted(dataSpec)
        }
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val trackHandle = handle ?: throw IOException("ProgressiveFileDataSource not opened")

        var waitStartMs = 0L
        while (position >= trackHandle.writtenBytes.get()) {
            if (trackHandle.completed.get()) {
                return C.RESULT_END_OF_INPUT
            }
            if (trackHandle.failed.get() || trackHandle.cancelled.get()) {
                throw IOException("Sequential download interrupted")
            }
            val now = System.currentTimeMillis()
            if (waitStartMs == 0L) waitStartMs = now
            if (now - waitStartMs > READ_STALL_TIMEOUT_MS) {
                throw IOException("Timed out waiting for sequential download")
            }
            try {
                trackHandle.awaitBytes(position, WAIT_SLICE_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Interrupted reading sequential download", e)
            }
        }

        val currentFile = trackHandle.resolveReadableFile()
        if (currentFile != openedFile && currentFile.isFile) {
            runCatching { raf?.close() }
            raf = RandomAccessFile(currentFile, "r").apply { seek(position) }
            openedFile = currentFile
        }
        val activeRaf = raf ?: throw IOException("Sequential file handle closed")

        val available = (trackHandle.writtenBytes.get() - position).coerceAtMost(length.toLong())
        val toRead = if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            minOf(available, bytesRemaining).toInt()
        } else {
            available.toInt()
        }
        if (toRead <= 0) return C.RESULT_END_OF_INPUT

        val read = activeRaf.read(buffer, offset, toRead)
        if (read < 0) {
            return if (trackHandle.completed.get()) {
                C.RESULT_END_OF_INPUT
            } else {
                0
            }
        }
        position += read
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= read
        }
        if (hasDataSpec) bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        handle = null
        openedFile = null
        runCatching { raf?.close() }
        raf = null
        if (opened) {
            opened = false
            if (hasDataSpec) transferEnded()
            hasDataSpec = false
        }
    }

    class Factory(
        private val lookup: (VariantId, Int) -> ProgressiveTrackHandle?,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = ProgressiveFileDataSource(lookup)
    }

    companion object {
        const val SCHEME = "vetro-file-stream"
        private const val WAIT_SLICE_MS = 250L
        private const val OPEN_TIMEOUT_MS = 15_000L
        private const val READ_STALL_TIMEOUT_MS = 30_000L

        fun trackUri(variantId: VariantId, trackIndex: Int): String =
            "$SCHEME://${URLEncoder.encode(variantId.value, StandardCharsets.UTF_8.name())}/$trackIndex"

        fun parse(uri: Uri): Pair<VariantId, Int>? = parse(uri.toString())

        fun parse(uriString: String): Pair<VariantId, Int>? {
            val parsed = runCatching { URI(uriString) }.getOrNull() ?: return null
            if (!SCHEME.equals(parsed.scheme, ignoreCase = true)) return null
            val rawHost = parsed.rawAuthority ?: return null
            val variantValue = URLDecoder.decode(rawHost, StandardCharsets.UTF_8.name())
            val index = parsed.path?.trim('/')?.toIntOrNull() ?: return null
            return VariantId(variantValue) to index
        }
    }
}
