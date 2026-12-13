package com.example.myapplication.audiobooks.data.local

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SeekableByteChannel
import java.nio.charset.Charset

/**
 * Zero-copy fast MP4/M4B chapter parser supporting QuickTime `text`/`sbtl` chapter tracks
 * (both `tref/chap`-referenced and unreferenced tracks) as well as Nero `udta/chpl` chapters.
 * Walks container boxes by seeking past `mdat` and audio `minf` tables so multi-gigabyte
 * audiobooks parse in a few milliseconds.
 */
object Mp4ChapterParser {

    private const val MAX_CHAPTERS = 2_000
    private const val MAX_SAMPLE_READ_BYTES = 4_096
    private const val MAX_STBL_BOX_BYTES = 1_048_576
    private const val MAX_BOX_HEADER_BYTES = 16

    private data class BoxHeader(
        val type: String,
        val boxStart: Long,
        val payloadStart: Long,
        val boxEnd: Long,
    )

    private data class SttsEntry(val sampleCount: Long, val sampleDelta: Long)
    private data class StscEntry(val firstChunk: Int, val samplesPerChunk: Int)

    private class ParsedTrack(
        var trackId: Long = 0L,
        var trackTimescale: Long = 0L,
        var handlerType: String = "",
        var editOffsetMs: Long = 0L,
        var stts: List<SttsEntry> = emptyList(),
        var stsc: List<StscEntry> = emptyList(),
        var uniformSampleSize: Int = 0,
        var sampleSizes: IntArray = IntArray(0),
        var totalStszSamples: Int = 0,
        var chunkOffsets: LongArray = LongArray(0),
        var chapters: List<EmbeddedChapter> = emptyList(),
    )

    fun parse(file: File): List<EmbeddedChapter> = runCatching {
        if (!file.isFile || file.length() < 8L) return emptyList()
        RandomAccessFile(file, "r").channel.use { parse(it) }
    }.getOrDefault(emptyList())

    fun parse(channel: SeekableByteChannel): List<EmbeddedChapter> = runCatching {
        val fileSize = channel.size()
        if (fileSize < 8L) return emptyList()

        var movieTimescale = 0L
        val referencedChapterIds = LinkedHashSet<Long>()
        val tracks = ArrayList<ParsedTrack>()
        var neroChapters: List<EmbeddedChapter> = emptyList()

        walkBoxes(channel, 0L, fileSize) { top ->
            if (top.type == "moov") {
                walkBoxes(channel, top.payloadStart, top.boxEnd) { child ->
                    when (child.type) {
                        "mvhd" -> {
                            movieTimescale = parseTimescaleBox(channel, child)
                        }
                        "trak" -> {
                            val track = parseTrak(channel, child, movieTimescale, referencedChapterIds)
                            if (track != null) tracks += track
                        }
                        "udta" -> {
                            val chpl = findAndParseChpl(channel, child)
                            if (chpl.isNotEmpty() && neroChapters.isEmpty()) {
                                neroChapters = chpl
                            }
                        }
                    }
                }
            }
        }

        val textTracks = tracks.filter { it.handlerType == "text" || it.handlerType == "sbtl" }
        val referenced = textTracks.firstOrNull { it.trackId in referencedChapterIds && it.chapters.isNotEmpty() }
        if (referenced != null) return referenced.chapters

        val multiUnreferenced = textTracks.firstOrNull { it.chapters.size >= 2 }
        if (multiUnreferenced != null) return multiUnreferenced.chapters

        if (neroChapters.isNotEmpty()) return neroChapters

        return textTracks.firstOrNull { it.chapters.isNotEmpty() }?.chapters ?: emptyList()
    }.getOrDefault(emptyList())

    private fun parseTrak(
        channel: SeekableByteChannel,
        trakBox: BoxHeader,
        movieTimescale: Long,
        referencedChapterIds: MutableSet<Long>,
    ): ParsedTrack? {
        val track = ParsedTrack()
        var pendingMinf: BoxHeader? = null

        walkBoxes(channel, trakBox.payloadStart, trakBox.boxEnd) { box ->
            when (box.type) {
                "tkhd" -> {
                    track.trackId = parseTrackId(channel, box)
                }
                "tref" -> {
                    walkBoxes(channel, box.payloadStart, box.boxEnd) { ref ->
                        if (ref.type == "chap") {
                            val buf = readBytes(channel, ref.payloadStart, ref.boxEnd, 1024)
                            if (buf != null) {
                                var i = 0
                                while (i + 4 <= buf.size) {
                                    referencedChapterIds += readUInt32(buf, i)
                                    i += 4
                                }
                            }
                        }
                    }
                }
                "edts" -> {
                    walkBoxes(channel, box.payloadStart, box.boxEnd) { edtsChild ->
                        if (edtsChild.type == "elst" && movieTimescale > 0L) {
                            track.editOffsetMs = parseFirstEmptyEditMs(channel, edtsChild, movieTimescale)
                        }
                    }
                }
                "mdia" -> {
                    walkBoxes(channel, box.payloadStart, box.boxEnd) { mdiaChild ->
                        when (mdiaChild.type) {
                            "mdhd" -> track.trackTimescale = parseTimescaleBox(channel, mdiaChild)
                            "hdlr" -> track.handlerType = parseHandlerType(channel, mdiaChild)
                            "minf" -> pendingMinf = mdiaChild
                        }
                    }
                }
            }
        }

        if (track.handlerType != "text" && track.handlerType != "sbtl") {
            return null
        }

        val minf = pendingMinf ?: return track
        walkBoxes(channel, minf.payloadStart, minf.boxEnd) { minfChild ->
            if (minfChild.type == "stbl") {
                parseChapterStbl(channel, minfChild, track)
            }
        }
        track.chapters = extractTextChapters(channel, track)
        return track
    }

    private fun parseChapterStbl(channel: SeekableByteChannel, stbl: BoxHeader, track: ParsedTrack) {
        walkBoxes(channel, stbl.payloadStart, stbl.boxEnd) { box ->
            when (box.type) {
                "stts" -> {
                    val buf = readBytes(channel, box.payloadStart, box.boxEnd, MAX_STBL_BOX_BYTES) ?: return@walkBoxes
                    if (buf.size < 8) return@walkBoxes
                    val count = readUInt32(buf, 4).coerceAtMost(MAX_CHAPTERS.toLong()).toInt()
                    val entries = ArrayList<SttsEntry>(count)
                    var off = 8
                    for (i in 0 until count) {
                        if (off + 8 > buf.size) break
                        entries += SttsEntry(readUInt32(buf, off), readUInt32(buf, off + 4))
                        off += 8
                    }
                    track.stts = entries
                }
                "stsc" -> {
                    val buf = readBytes(channel, box.payloadStart, box.boxEnd, MAX_STBL_BOX_BYTES) ?: return@walkBoxes
                    if (buf.size < 8) return@walkBoxes
                    val count = readUInt32(buf, 4).coerceAtMost(MAX_CHAPTERS.toLong()).toInt()
                    val entries = ArrayList<StscEntry>(count)
                    var off = 8
                    for (i in 0 until count) {
                        if (off + 12 > buf.size) break
                        val firstChunk = readUInt32(buf, off).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
                        val perChunk = readUInt32(buf, off + 4).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                        entries += StscEntry(firstChunk, perChunk)
                        off += 12
                    }
                    track.stsc = entries
                }
                "stsz" -> {
                    val buf = readBytes(channel, box.payloadStart, box.boxEnd, MAX_STBL_BOX_BYTES) ?: return@walkBoxes
                    if (buf.size < 12) return@walkBoxes
                    val uniform = readUInt32(buf, 4).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    val count = readUInt32(buf, 8).coerceAtMost(MAX_CHAPTERS.toLong()).toInt()
                    track.uniformSampleSize = uniform
                    track.totalStszSamples = count
                    if (uniform == 0 && count > 0) {
                        val sizes = IntArray(count)
                        var off = 12
                        var parsed = 0
                        for (i in 0 until count) {
                            if (off + 4 > buf.size) break
                            sizes[i] = readUInt32(buf, off).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                            off += 4
                            parsed++
                        }
                        track.sampleSizes = if (parsed == count) sizes else sizes.copyOf(parsed)
                        track.totalStszSamples = track.sampleSizes.size
                    }
                }
                "stco" -> {
                    val buf = readBytes(channel, box.payloadStart, box.boxEnd, MAX_STBL_BOX_BYTES) ?: return@walkBoxes
                    if (buf.size < 8) return@walkBoxes
                    val count = readUInt32(buf, 4).coerceAtMost(MAX_CHAPTERS.toLong()).toInt()
                    val offsets = LongArray(count)
                    var off = 8
                    var parsed = 0
                    for (i in 0 until count) {
                        if (off + 4 > buf.size) break
                        offsets[i] = readUInt32(buf, off)
                        off += 4
                        parsed++
                    }
                    track.chunkOffsets = if (parsed == count) offsets else offsets.copyOf(parsed)
                }
                "co64" -> {
                    val buf = readBytes(channel, box.payloadStart, box.boxEnd, MAX_STBL_BOX_BYTES) ?: return@walkBoxes
                    if (buf.size < 8) return@walkBoxes
                    val count = readUInt32(buf, 4).coerceAtMost(MAX_CHAPTERS.toLong()).toInt()
                    val offsets = LongArray(count)
                    var off = 8
                    var parsed = 0
                    for (i in 0 until count) {
                        if (off + 8 > buf.size) break
                        offsets[i] = readInt64(buf, off)
                        off += 8
                        parsed++
                    }
                    track.chunkOffsets = if (parsed == count) offsets else offsets.copyOf(parsed)
                }
            }
        }
    }

    private fun extractTextChapters(channel: SeekableByteChannel, track: ParsedTrack): List<EmbeddedChapter> {
        val timescale = track.trackTimescale
        val chunkCount = track.chunkOffsets.size
        if (timescale <= 0L || chunkCount == 0 || track.stts.isEmpty()) return emptyList()

        val sttsTotal = track.stts.sumOf { it.sampleCount }.coerceAtMost(MAX_CHAPTERS.toLong()).toInt()
        val totalSamples = minOf(
            if (track.totalStszSamples > 0) track.totalStszSamples else sttsTotal,
            MAX_CHAPTERS,
        )
        if (totalSamples <= 0) return emptyList()

        val sampleFileOffsets = LongArray(totalSamples)
        val sampleByteLengths = IntArray(totalSamples)
        var sampleIdx = 0

        if (track.stsc.isEmpty()) {
            // Defensive fallback: assume 1 sample per chunk when stsc is absent.
            while (sampleIdx < totalSamples && sampleIdx < chunkCount) {
                sampleFileOffsets[sampleIdx] = track.chunkOffsets[sampleIdx]
                sampleByteLengths[sampleIdx] = sampleByteSize(track, sampleIdx)
                sampleIdx++
            }
        } else {
            val stsc = track.stsc
            for (entryIdx in stsc.indices) {
                if (sampleIdx >= totalSamples) break
                val startChunkZeroBased = (stsc[entryIdx].firstChunk - 1).coerceAtLeast(0)
                val endChunkExclusive = stsc.getOrNull(entryIdx + 1)
                    ?.let { (it.firstChunk - 1).coerceAtMost(chunkCount) }
                    ?: chunkCount
                val perChunk = stsc[entryIdx].samplesPerChunk
                if (perChunk <= 0) continue

                for (chunkIdx in startChunkZeroBased until endChunkExclusive) {
                    if (sampleIdx >= totalSamples || chunkIdx >= chunkCount) break
                    var cursor = track.chunkOffsets[chunkIdx]
                    for (k in 0 until perChunk) {
                        if (sampleIdx >= totalSamples) break
                        val len = sampleByteSize(track, sampleIdx)
                        sampleFileOffsets[sampleIdx] = cursor
                        sampleByteLengths[sampleIdx] = len
                        cursor += len.coerceAtLeast(0)
                        sampleIdx++
                    }
                }
            }
        }

        val mappedCount = sampleIdx
        if (mappedCount <= 0) return emptyList()

        val chapters = ArrayList<EmbeddedChapter>(mappedCount)
        val fileSize = channel.size()
        var sttsIdx = 0
        var remainingInStts = track.stts[0].sampleCount
        var cumTicks = 0L

        for (i in 0 until mappedCount) {
            while (remainingInStts <= 0L && sttsIdx + 1 < track.stts.size) {
                sttsIdx++
                remainingInStts = track.stts[sttsIdx].sampleCount
            }
            val deltaTicks = if (sttsIdx < track.stts.size && remainingInStts > 0L) {
                remainingInStts--
                track.stts[sttsIdx].sampleDelta
            } else {
                0L
            }

            val startMs = track.editOffsetMs + (cumTicks * 1_000L) / timescale
            val durMs = if (deltaTicks > 0L) (deltaTicks * 1_000L) / timescale else null
            cumTicks += deltaTicks

            val off = sampleFileOffsets[i]
            val len = sampleByteLengths[i]
            val title = if (off in 0 until fileSize && len > 0) {
                val readLen = len.coerceAtMost(MAX_SAMPLE_READ_BYTES)
                val raw = readBytesExact(channel, off, readLen)
                decodeQuickTimeTextSample(raw, i)
            } else {
                "Chapter ${i + 1}"
            }
            chapters += EmbeddedChapter(title = title, startMs = startMs.coerceAtLeast(0L), durationMs = durMs?.takeIf { it > 0L })
        }
        return chapters
    }

    private fun sampleByteSize(track: ParsedTrack, index: Int): Int {
        if (track.uniformSampleSize > 0) return track.uniformSampleSize
        return track.sampleSizes.getOrNull(index) ?: 0
    }

    private fun decodeQuickTimeTextSample(raw: ByteArray?, index: Int): String {
        if (raw == null || raw.size < 2) return "Chapter ${index + 1}"
        val textLen = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
        if (textLen <= 0 || raw.size <= 2) return "Chapter ${index + 1}"
        val end = minOf(2 + textLen, raw.size)
        val decoded = decodeTextBytes(raw, 2, end)
            .replace("\u0000", "")
            .trim()
        return decoded.ifBlank { "Chapter ${index + 1}" }
    }

    private fun decodeTextBytes(bytes: ByteArray, start: Int, end: Int): String {
        val len = end - start
        if (len <= 0) return ""
        return when {
            len >= 2 && bytes[start] == 0xFE.toByte() && bytes[start + 1] == 0xFF.toByte() ->
                String(bytes, start + 2, len - 2, Charsets.UTF_16BE)
            len >= 2 && bytes[start] == 0xFF.toByte() && bytes[start + 1] == 0xFE.toByte() ->
                String(bytes, start + 2, len - 2, Charsets.UTF_16LE)
            else -> String(bytes, start, len, Charset.forName("UTF-8"))
        }
    }

    private fun findAndParseChpl(channel: SeekableByteChannel, udta: BoxHeader): List<EmbeddedChapter> {
        var found: List<EmbeddedChapter> = emptyList()
        walkBoxes(channel, udta.payloadStart, udta.boxEnd) { box ->
            if (box.type == "chpl" && found.isEmpty()) {
                found = parseChpl(channel, box)
            }
        }
        return found
    }

    private fun parseChpl(channel: SeekableByteChannel, box: BoxHeader): List<EmbeddedChapter> {
        val buf = readBytes(channel, box.payloadStart, box.boxEnd, MAX_STBL_BOX_BYTES) ?: return emptyList()
        if (buf.size < 9) return emptyList()
        val version = buf[0].toInt() and 0xFF
        val count: Int
        var off: Int
        if (version == 1) {
            count = (buf[8].toInt() and 0xFF).coerceAtMost(MAX_CHAPTERS)
            off = 9
        } else {
            count = readUInt32(buf, 4).coerceAtMost(MAX_CHAPTERS.toLong()).toInt()
            off = 8
        }
        if (count <= 0) return emptyList()
        val out = ArrayList<EmbeddedChapter>(count)
        for (i in 0 until count) {
            if (off + 9 > buf.size) break
            val start100ns = readInt64(buf, off)
            val titleLen = buf[off + 8].toInt() and 0xFF
            off += 9
            val avail = minOf(titleLen, buf.size - off)
            val rawTitle = if (avail > 0) String(buf, off, avail, Charsets.UTF_8) else ""
            off += avail
            val title = rawTitle.replace("\u0000", "").trim().ifBlank { "Chapter ${i + 1}" }
            out += EmbeddedChapter(
                title = title,
                startMs = (start100ns / 10_000L).coerceAtLeast(0L),
                durationMs = null,
            )
        }
        return out
    }

    private fun parseTimescaleBox(channel: SeekableByteChannel, box: BoxHeader): Long {
        val buf = readBytes(channel, box.payloadStart, box.boxEnd, 64) ?: return 0L
        if (buf.size < 16) return 0L
        val version = buf[0].toInt() and 0xFF
        val offset = if (version == 1) 20 else 12
        if (offset + 4 > buf.size) return 0L
        return readUInt32(buf, offset)
    }

    private fun parseTrackId(channel: SeekableByteChannel, box: BoxHeader): Long {
        val buf = readBytes(channel, box.payloadStart, box.boxEnd, 64) ?: return 0L
        if (buf.size < 16) return 0L
        val version = buf[0].toInt() and 0xFF
        val offset = if (version == 1) 20 else 12
        if (offset + 4 > buf.size) return 0L
        return readUInt32(buf, offset)
    }

    private fun parseHandlerType(channel: SeekableByteChannel, box: BoxHeader): String {
        val buf = readBytes(channel, box.payloadStart, box.boxEnd, 32) ?: return ""
        if (buf.size < 12) return ""
        return String(buf, 8, 4, Charsets.ISO_8859_1)
    }

    private fun parseFirstEmptyEditMs(channel: SeekableByteChannel, box: BoxHeader, movieTimescale: Long): Long {
        val buf = readBytes(channel, box.payloadStart, box.boxEnd, 128) ?: return 0L
        if (buf.size < 20) return 0L
        val version = buf[0].toInt() and 0xFF
        val entryCount = readUInt32(buf, 4)
        if (entryCount <= 0L) return 0L
        val segmentDuration: Long
        val mediaTime: Long
        if (version == 1) {
            if (buf.size < 24) return 0L
            segmentDuration = readInt64(buf, 8)
            mediaTime = readInt64(buf, 16)
        } else {
            segmentDuration = readUInt32(buf, 8)
            mediaTime = ByteBuffer.wrap(buf, 12, 4).order(ByteOrder.BIG_ENDIAN).int.toLong()
        }
        return if (mediaTime == -1L && segmentDuration > 0L) {
            (segmentDuration * 1_000L) / movieTimescale
        } else {
            0L
        }
    }

    private inline fun walkBoxes(
        channel: SeekableByteChannel,
        start: Long,
        end: Long,
        onBox: (BoxHeader) -> Unit,
    ) {
        val headerBuf = ByteBuffer.allocate(MAX_BOX_HEADER_BYTES).order(ByteOrder.BIG_ENDIAN)
        var pos = start
        while (pos + 8L <= end) {
            channel.position(pos)
            headerBuf.clear()
            headerBuf.limit(8)
            if (readFully(channel, headerBuf) < 8) break
            headerBuf.flip()
            val rawSize = headerBuf.int.toLong() and 0xFFFFFFFFL
            val typeBytes = ByteArray(4)
            headerBuf.get(typeBytes)
            val type = String(typeBytes, Charsets.ISO_8859_1)

            var headerSize = 8L
            val boxSize: Long = when (rawSize) {
                0L -> end - pos
                1L -> {
                    if (pos + 16L > end) break
                    headerBuf.clear()
                    headerBuf.limit(8)
                    if (readFully(channel, headerBuf) < 8) break
                    headerBuf.flip()
                    headerSize = 16L
                    headerBuf.long
                }
                else -> rawSize
            }
            if (boxSize < headerSize) break
            val boxEnd = (pos + boxSize).coerceAtMost(end)
            onBox(BoxHeader(type = type, boxStart = pos, payloadStart = pos + headerSize, boxEnd = boxEnd))
            if (boxEnd <= pos) break
            pos = boxEnd
        }
    }

    private fun readBytes(channel: SeekableByteChannel, start: Long, end: Long, maxBytes: Int): ByteArray? {
        val len = (end - start).coerceAtMost(maxBytes.toLong()).toInt()
        if (len <= 0) return null
        return readBytesExact(channel, start, len)
    }

    private fun readBytesExact(channel: SeekableByteChannel, offset: Long, length: Int): ByteArray? {
        if (length <= 0) return null
        channel.position(offset)
        val buf = ByteBuffer.allocate(length)
        val read = readFully(channel, buf)
        if (read <= 0) return null
        return if (read == length) buf.array() else buf.array().copyOf(read)
    }

    private fun readFully(channel: SeekableByteChannel, buf: ByteBuffer): Int {
        var total = 0
        while (buf.hasRemaining()) {
            val n = channel.read(buf)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun readUInt32(buf: ByteArray, offset: Int): Long =
        ((buf[offset].toLong() and 0xFFL) shl 24) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 8) or
            (buf[offset + 3].toLong() and 0xFFL)

    private fun readInt64(buf: ByteArray, offset: Int): Long =
        ByteBuffer.wrap(buf, offset, 8).order(ByteOrder.BIG_ENDIAN).long
}
