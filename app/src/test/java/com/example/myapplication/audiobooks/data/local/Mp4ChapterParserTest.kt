package com.example.myapplication.audiobooks.data.local

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SeekableByteChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Mp4ChapterParserTest {

    @Test
    fun `parses QuickTime tref-chap text track placed after mdat including UTF-16BE and multi-sample chunks`() {
        val sample1 = qtTextSample("Opening Credits".toByteArray(Charsets.UTF_8))
        val utf16BeBytes = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "Chapter 1: Dawn".toByteArray(Charsets.UTF_16BE)
        val sample2 = qtTextSample(utf16BeBytes)
        val sample3 = qtTextSample("Epilogue".toByteArray(Charsets.UTF_8))

        val ftyp = box("ftyp", "M4B ".toByteArray(Charsets.ISO_8859_1) + ByteArray(4))
        // Place chapter samples separated inside mdat; chunk 1 holds samples 1+2 back-to-back, chunk 2 holds sample 3
        val mdatPayload = ByteArray(16) + sample1 + sample2 + ByteArray(8) + sample3
        val mdat = box("mdat", mdatPayload)

        val mdatDataStart = ftyp.size.toLong() + 8L
        val chunk1Offset = mdatDataStart + 16L
        val chunk2Offset = chunk1Offset + sample1.size + sample2.size + 8L

        val mvhd = fullBox("mvhd", 0, ByteArray(8) + uint32(1_000) + ByteArray(84))
        val audioTrak = box(
            "trak",
            tkhd(trackId = 1),
            box("tref", box("chap", uint32(2))),
            box(
                "mdia",
                mdhd(timescale = 44_100),
                hdlr("soun"),
                box("minf", box("stbl")),
            ),
        )
        val chapterTrak = box(
            "trak",
            tkhd(trackId = 2),
            box(
                "mdia",
                mdhd(timescale = 1_000),
                hdlr("text"),
                box(
                    "minf",
                    box(
                        "stbl",
                        stts(listOf(2L to 60_000L, 1L to 45_000L)),
                        stsc(listOf(1 to 2, 2 to 1)),
                        stsz(listOf(sample1.size, sample2.size, sample3.size)),
                        stco(listOf(chunk1Offset, chunk2Offset)),
                    ),
                ),
            ),
        )
        val moov = box("moov", mvhd, audioTrak, chapterTrak)
        val bytes = ftyp + mdat + moov

        val chapters = Mp4ChapterParser.parse(ByteArraySeekableChannel(bytes))

        assertEquals(3, chapters.size)
        assertEquals("Opening Credits", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals(60_000L, chapters[0].durationMs)

        assertEquals("Chapter 1: Dawn", chapters[1].title)
        assertEquals(60_000L, chapters[1].startMs)
        assertEquals(60_000L, chapters[1].durationMs)

        assertEquals("Epilogue", chapters[2].title)
        assertEquals(120_000L, chapters[2].startMs)
        assertEquals(45_000L, chapters[2].durationMs)
    }

    @Test
    fun `parses unreferenced QuickTime text track when tref-chap is omitted`() {
        val sample1 = qtTextSample("Part I".toByteArray(Charsets.UTF_8))
        val sample2 = qtTextSample("Part II".toByteArray(Charsets.UTF_8))

        val ftyp = box("ftyp", "M4B ".toByteArray(Charsets.ISO_8859_1) + ByteArray(4))
        val mdat = box("mdat", sample1 + sample2)
        val baseOff = ftyp.size.toLong() + 8L

        val moov = box(
            "moov",
            fullBox("mvhd", 0, ByteArray(8) + uint32(1_000) + ByteArray(84)),
            box(
                "trak",
                tkhd(trackId = 1),
                box("mdia", mdhd(44_100), hdlr("soun"), box("minf", box("stbl"))),
            ),
            box(
                "trak",
                tkhd(trackId = 2),
                box(
                    "mdia",
                    mdhd(1_000),
                    hdlr("text"),
                    box(
                        "minf",
                        box(
                            "stbl",
                            stts(listOf(1L to 120_000L, 1L to 180_000L)),
                            stsc(listOf(1 to 1)),
                            stsz(listOf(sample1.size, sample2.size)),
                            stco(listOf(baseOff, baseOff + sample1.size)),
                        ),
                    ),
                ),
            ),
        )

        val chapters = Mp4ChapterParser.parse(ByteArraySeekableChannel(ftyp + mdat + moov))

        assertEquals(2, chapters.size)
        assertEquals("Part I", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals("Part II", chapters[1].title)
        assertEquals(120_000L, chapters[1].startMs)
    }

    @Test
    fun `parses Nero udta-chpl version 1 chapters`() {
        val entries = ByteArrayOutputStream().apply {
            write(ByteArray(4)) // 4-byte reserved in chpl v1
            write(3) // 1-byte count
            fun writeEntry(startMs: Long, title: String) {
                val start100ns = startMs * 10_000L
                write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(start100ns).array())
                val t = title.toByteArray(Charsets.UTF_8)
                write(t.size)
                write(t)
            }
            writeEntry(0L, "Prologue")
            writeEntry(95_000L, "Chapter One")
            writeEntry(310_000L, "Chapter Two")
        }.toByteArray()

        val moov = box(
            "moov",
            fullBox("mvhd", 0, ByteArray(8) + uint32(1_000) + ByteArray(84)),
            box("udta", fullBox("chpl", 1, entries)),
        )
        val ftyp = box("ftyp", "M4B ".toByteArray(Charsets.ISO_8859_1) + ByteArray(4))

        val chapters = Mp4ChapterParser.parse(ByteArraySeekableChannel(ftyp + moov))

        assertEquals(3, chapters.size)
        assertEquals("Prologue", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals("Chapter One", chapters[1].title)
        assertEquals(95_000L, chapters[1].startMs)
        assertEquals("Chapter Two", chapters[2].title)
        assertEquals(310_000L, chapters[2].startMs)
    }

    @Test
    fun `returns empty list safely on corrupt or truncated input`() {
        assertTrue(Mp4ChapterParser.parse(ByteArraySeekableChannel(ByteArray(0))).isEmpty())
        assertTrue(Mp4ChapterParser.parse(ByteArraySeekableChannel(byteArrayOf(0, 0, 0, 2, 'm'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 'v'.code.toByte()))).isEmpty())
        assertTrue(Mp4ChapterParser.parse(ByteArraySeekableChannel("not an mp4 file".toByteArray())).isEmpty())
    }

    private fun qtTextSample(textBytes: ByteArray): ByteArray {
        val lenHeader = byteArrayOf(((textBytes.size shr 8) and 0xFF).toByte(), (textBytes.size and 0xFF).toByte())
        // Append trailing modifier atom ('encd') just like QuickTime chapter samples in real .m4b files
        val trailer = box("encd", uint32(0x00000100))
        return lenHeader + textBytes + trailer
    }

    private fun box(type: String, vararg children: ByteArray): ByteArray {
        val totalPayload = children.sumOf { it.size }
        val out = ByteBuffer.allocate(8 + totalPayload).order(ByteOrder.BIG_ENDIAN)
        out.putInt(8 + totalPayload)
        out.put(type.toByteArray(Charsets.ISO_8859_1))
        children.forEach { out.put(it) }
        return out.array()
    }

    private fun fullBox(type: String, version: Int, bodyAfterFlags: ByteArray): ByteArray {
        val flagsAndVersion = ByteArray(4).apply { this[0] = version.toByte() }
        return box(type, flagsAndVersion, bodyAfterFlags)
    }

    private fun tkhd(trackId: Long): ByteArray =
        fullBox("tkhd", 0, ByteArray(8) + uint32(trackId) + ByteArray(68))

    private fun mdhd(timescale: Long): ByteArray =
        fullBox("mdhd", 0, ByteArray(8) + uint32(timescale) + ByteArray(12))

    private fun hdlr(handler: String): ByteArray =
        fullBox("hdlr", 0, ByteArray(4) + handler.toByteArray(Charsets.ISO_8859_1) + ByteArray(12))

    private fun stts(entries: List<Pair<Long, Long>>): ByteArray {
        val buf = ByteBuffer.allocate(4 + entries.size * 8).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(entries.size)
        entries.forEach { (c, d) -> buf.putInt(c.toInt()); buf.putInt(d.toInt()) }
        return fullBox("stts", 0, buf.array())
    }

    private fun stsc(entries: List<Pair<Int, Int>>): ByteArray {
        val buf = ByteBuffer.allocate(4 + entries.size * 12).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(entries.size)
        entries.forEach { (first, per) ->
            buf.putInt(first)
            buf.putInt(per)
            buf.putInt(1)
        }
        return fullBox("stsc", 0, buf.array())
    }

    private fun stsz(sizes: List<Int>): ByteArray {
        val buf = ByteBuffer.allocate(8 + sizes.size * 4).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0)
        buf.putInt(sizes.size)
        sizes.forEach { buf.putInt(it) }
        return fullBox("stsz", 0, buf.array())
    }

    private fun stco(offsets: List<Long>): ByteArray {
        val buf = ByteBuffer.allocate(4 + offsets.size * 4).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(offsets.size)
        offsets.forEach { buf.putInt(it.toInt()) }
        return fullBox("stco", 0, buf.array())
    }

    private fun uint32(value: Long): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value.toInt()).array()

    private class ByteArraySeekableChannel(private val data: ByteArray) : SeekableByteChannel {
        private var pos = 0L
        private var open = true

        override fun isOpen(): Boolean = open
        override fun close() { open = false }
        override fun position(): Long = pos
        override fun position(newPosition: Long): SeekableByteChannel {
            pos = newPosition.coerceAtLeast(0L)
            return this
        }
        override fun size(): Long = data.size.toLong()
        override fun read(dst: ByteBuffer): Int {
            if (pos >= data.size) return -1
            val n = minOf(dst.remaining(), (data.size - pos).toInt())
            dst.put(data, pos.toInt(), n)
            pos += n
            return n
        }
        override fun write(src: ByteBuffer): Int = throw UnsupportedOperationException()
        override fun truncate(size: Long): SeekableByteChannel = throw UnsupportedOperationException()
    }
}
