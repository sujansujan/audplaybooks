package com.example.myapplication.audiobooks.torrent

import com.example.myapplication.audiobooks.torrent.TorrentCacheWindow.PiecePriority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentCacheWindowTest {

    private val oneMb = 1024 * 1024

    @Test
    fun `wifi queues entire book sequentially and prioritizes immediate buffer plus m4b tail`() {
        val pieces = (0 until 250).toList()
        val plan = TorrentCacheWindow.computePlan(
            orderedAudioPieces = pieces,
            pieceLength = oneMb,
            currentPiece = 0,
            isWifi = true,
            tailPieces = setOf(248, 249),
        )

        assertEquals(0, plan.state.startIndex)
        assertEquals(250, plan.state.endIndexExclusive)
        assertTrue(plan.state.isWifi)
        // First 4 MB + 2 tail pieces get TOP priority
        for (p in 0..3) assertEquals(PiecePriority.TOP, plan.priorities[p])
        assertEquals(PiecePriority.TOP, plan.priorities[248])
        assertEquals(PiecePriority.TOP, plan.priorities[249])
        // All other pieces in the entire 250 MB book stay active (DEFAULT) on Wi-Fi
        for (p in 4..247) assertEquals(PiecePriority.DEFAULT, plan.priorities[p])
    }

    @Test
    fun `cellular caps window at 100 MB and refills another 100 MB when under 25 MB remains`() {
        val pieces = (0 until 300).toList()

        // Initial start at 0 MB -> window [0, 100)
        val initial = TorrentCacheWindow.computePlan(
            orderedAudioPieces = pieces,
            pieceLength = oneMb,
            currentPiece = 0,
            isWifi = false,
        )
        assertEquals(100, initial.state.endIndexExclusive)
        assertEquals(PiecePriority.TOP, initial.priorities[0])
        assertEquals(PiecePriority.TOP, initial.priorities[3])
        assertEquals(PiecePriority.DEFAULT, initial.priorities[99])
        assertEquals(PiecePriority.IGNORE, initial.priorities[100])
        assertEquals(PiecePriority.IGNORE, initial.priorities[299])

        // At 60 MB (40 MB left >= 25 MB threshold) -> keep window at 100 MB
        val mid = TorrentCacheWindow.computePlan(
            orderedAudioPieces = pieces,
            pieceLength = oneMb,
            currentPiece = 60,
            isWifi = false,
            previousState = initial.state,
        )
        assertEquals(100, mid.state.endIndexExclusive)
        assertEquals(PiecePriority.IGNORE, mid.priorities[100])

        // At 76 MB (24 MB left < 25 MB threshold) -> advance window by 100 MB to 176 MB
        val refill = TorrentCacheWindow.computePlan(
            orderedAudioPieces = pieces,
            pieceLength = oneMb,
            currentPiece = 76,
            isWifi = false,
            previousState = mid.state,
        )
        assertEquals(176, refill.state.endIndexExclusive)
        assertEquals(PiecePriority.DEFAULT, refill.priorities[175])
        assertEquals(PiecePriority.IGNORE, refill.priorities[176])
    }

    @Test
    fun `cellular preserves already downloaded pieces and resets window on seek`() {
        val pieces = (0 until 300).toList()
        val initial = TorrentCacheWindow.computePlan(pieces, oneMb, currentPiece = 0, isWifi = false)

        val afterSeek = TorrentCacheWindow.computePlan(
            orderedAudioPieces = pieces,
            pieceLength = oneMb,
            currentPiece = 150,
            isWifi = false,
            previousState = initial.state,
            alreadyDownloaded = { p -> p in 0..10 },
        )

        assertEquals(150, afterSeek.state.startIndex)
        assertEquals(250, afterSeek.state.endIndexExclusive)
        // Downloaded pieces stay DEFAULT; uncached pieces behind seek point stay IGNORE
        assertEquals(PiecePriority.DEFAULT, afterSeek.priorities[5])
        assertEquals(PiecePriority.IGNORE, afterSeek.priorities[50])
        assertEquals(PiecePriority.TOP, afterSeek.priorities[150])
        assertEquals(PiecePriority.DEFAULT, afterSeek.priorities[249])
        assertEquals(PiecePriority.IGNORE, afterSeek.priorities[250])
    }
}
