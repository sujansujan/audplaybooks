package com.example.myapplication.audiobooks.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadDeduplicationTest {

    @Test
    fun `collapses items sharing the same local folder path and merges metadata`() {
        val hash = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2"
        val abb = BookDownloadState(
            variantId = "audiobookbay:last-ride-craig-alanson",
            status = DownloadStatus.COMPLETED,
            downloadedBytes = 1_032_100_000L,
            totalBytes = 1_032_100_000L,
            progress = 1f,
            title = "Last Ride",
            author = "Craig Alanson",
            coverUrl = "https://example.com/cover.jpg",
            localPath = "/storage/emulated/0/Audiobooks/AudPlayBooks/Last Ride",
        )
        val magnet = BookDownloadState(
            variantId = "magnet:$hash",
            status = DownloadStatus.COMPLETED,
            downloadedBytes = 1_032_100_000L,
            totalBytes = 1_032_100_000L,
            progress = 1f,
            title = "Last Ride",
            author = "",
            coverUrl = null,
            localPath = "/storage/emulated/0/Audiobooks/AudPlayBooks/Last Ride/",
        )
        val primalA = BookDownloadState(
            variantId = "audiobookbay:primal-hunter-16",
            status = DownloadStatus.COMPLETED,
            downloadedBytes = 1_099_600_000L,
            title = "The Primal Hunter 16",
            author = "Zogarth",
            localPath = "/storage/emulated/0/Audiobooks/AudPlayBooks/The Primal Hunter Book 16",
        )
        val primalB = BookDownloadState(
            variantId = "magnet:f1e2d3c4b5a6f1e2d3c4b5a6f1e2d3c4b5a6f1e2",
            status = DownloadStatus.COMPLETED,
            downloadedBytes = 1_099_600_000L,
            title = "The Primal Hunter Book 16",
            author = "Zogarth",
            coverUrl = "https://example.com/ph16.jpg",
            localPath = "/storage/emulated/0/Audiobooks/AudPlayBooks/The Primal Hunter Book 16",
        )

        val deduped = AudiobookDownloadManager.deduplicateStates(listOf(abb, magnet, primalA, primalB))
        assertEquals(2, deduped.size)
        assertEquals("Last Ride", deduped[0].title)
        assertEquals("https://example.com/cover.jpg", deduped[0].coverUrl)
        assertEquals("Craig Alanson", deduped[0].author)
        assertEquals(primalB.variantId, deduped[1].variantId)
        assertEquals("https://example.com/ph16.jpg", deduped[1].coverUrl)
    }

    @Test
    fun `collapses items sharing the same torrent hash even without local paths`() {
        val hash = "0123456789abcdef0123456789abcdef01234567"
        val hashes = mapOf(
            "audiobookbay:some-book" to hash,
            "magnet:$hash" to hash,
        )
        val paused = BookDownloadState(
            variantId = "audiobookbay:some-book",
            status = DownloadStatus.PAUSED,
            title = "Some Book",
        )
        val active = BookDownloadState(
            variantId = "magnet:$hash",
            status = DownloadStatus.DOWNLOADING,
            title = "Some Book",
            author = "Author",
        )

        val deduped = AudiobookDownloadManager.deduplicateStates(listOf(paused, active)) { id -> hashes[id] }
        assertEquals(1, deduped.size)
        assertEquals(DownloadStatus.DOWNLOADING, deduped.single().status)
        assertEquals("magnet:$hash", deduped.single().variantId)
    }
}
