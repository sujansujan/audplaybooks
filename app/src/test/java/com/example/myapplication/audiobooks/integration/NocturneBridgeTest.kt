package com.example.myapplication.audiobooks.integration

import com.example.myapplication.audiobooks.torrent.MagnetTorrentSource
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NocturneBridgeTest {

    @Test
    fun `extractInfoHash parses magnet URI and 40-char hash`() {
        val magnet = "magnet:?xt=urn:btih:0123456789ABCDEF0123456789ABCDEF01234567&dn=Book%2013"
        assertEquals("0123456789abcdef0123456789abcdef01234567", MagnetTorrentSource.extractInfoHash(magnet))
        assertEquals(
            "abcdef0123456789abcdef0123456789abcdef01",
            MagnetTorrentSource.extractInfoHash("ABCDEF0123456789ABCDEF0123456789ABCDEF01"),
        )
        assertNull(MagnetTorrentSource.extractInfoHash("not a magnet"))
    }

    @Test
    fun `PendingNocturneMagnet round-trips through kotlinx serialization`() {
        val item = PendingNocturneMagnet(
            hash = "0123456789abcdef0123456789abcdef01234567",
            magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            title = "Divine Apostasy Book 13",
            authors = "A.F. Kay",
            narrators = "Travis Baldree",
            coverUrl = "https://example.com/cover.jpg",
            asin = "B0TEST1234",
            queuedAtMs = 1700000000000L,
        )
        val encoded = Json.encodeToString(item)
        val decoded = Json.decodeFromString<PendingNocturneMagnet>(encoded)
        assertEquals(item, decoded)
        assertTrue(MagnetTorrentSource.looksLikeMagnetOrHash(decoded.magnetUri))
    }

    @Test
    fun `normalizeMirrorUrl normalizes hosts and rejects invalid inputs`() {
        assertEquals("https://audiobookbay.lu", NocturneBridgePrefs.normalizeMirrorUrl("audiobookbay.lu/"))
        assertEquals("http://my.mirror.org", NocturneBridgePrefs.normalizeMirrorUrl("http://my.mirror.org/"))
        assertEquals("", NocturneBridgePrefs.normalizeMirrorUrl("   "))
        assertEquals("", NocturneBridgePrefs.normalizeMirrorUrl("ftp://bad.mirror.org"))
        assertEquals("", NocturneBridgePrefs.normalizeMirrorUrl("not a host"))
    }

    @Test
    fun `activeAbbMirrors prioritizes custom and synced mirrors without duplicates`() {
        val list = NocturneBridgePrefs.activeAbbMirrors(
            customMirror = "audiobookbay.is/",
            syncedMirror = "https://abb.custom.example",
        )
        assertEquals(
            listOf(
                "https://audiobookbay.is",
                "https://abb.custom.example",
                "https://audiobookbay.lu",
                "https://audiobookbay.li",
            ),
            list,
        )
    }

    @Test
    fun `PendingNocturneMagnet round-trips retry metadata and mergePendingItem preserves progress`() {
        val existing = PendingNocturneMagnet(
            hash = "0123456789abcdef0123456789abcdef01234567",
            magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            title = "Existing Book",
            authors = "Author One",
            queuedAtMs = 1_000L,
            forceCellular = false,
            attempts = 3,
            lastError = "Metadata timed out",
        )
        val encoded = Json.encodeToString(existing)
        val decoded = Json.decodeFromString<PendingNocturneMagnet>(encoded)
        assertEquals(existing, decoded)

        // Incoming sync with richer trackers preserves existing attempt count if background
        val richerSync = PendingNocturneMagnet(
            hash = existing.hash,
            magnetUri = "${existing.magnetUri}&tr=udp://tracker.opentrackr.org:1337/announce",
            title = "",
            abbMirror = "https://audiobookbay.is",
            forceCellular = false,
        )
        val mergedBg = NocturneBridgePrefs.mergePendingItem(existing, richerSync)
        assertEquals(richerSync.magnetUri, mergedBg.magnetUri)
        assertEquals("Existing Book", mergedBg.title)
        assertEquals("https://audiobookbay.is", mergedBg.abbMirror)
        assertEquals(3, mergedBg.attempts)

        // Manual resend resets attempts and elevates forceCellular
        val manualResend = richerSync.copy(forceCellular = true)
        val mergedManual = NocturneBridgePrefs.mergePendingItem(mergedBg, manualResend)
        assertTrue(mergedManual.forceCellular)
        assertEquals(0, mergedManual.attempts)
    }
}
