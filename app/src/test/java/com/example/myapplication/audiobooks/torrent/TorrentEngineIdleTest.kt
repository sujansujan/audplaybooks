package com.example.myapplication.audiobooks.torrent

import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentEngineIdleTest {
    @Test
    fun `idle operations do not start libtorrent session`() {
        val dir = Files.createTempDirectory("torrent_idle_test").toFile()
        try {
            val engine = TorrentEngine(root = dir, isWifi = { true })
            val hash = "0123456789abcdef0123456789abcdef01234567"

            assertFalse(engine.isSessionRunning())
            assertNull(engine.snapshot(hash))
            assertFalse(engine.isComplete(hash))
            assertNull(engine.completedAudioFileOnDisk(hash, 0))

            engine.pauseTorrent(hash)
            engine.refreshActiveWindows()
            engine.stopIfIdle()
            assertFalse(engine.isSessionRunning())

            engine.markCompletedIfVerified(hash)
            assertTrue(engine.isComplete(hash))
            assertFalse(engine.isSessionRunning())
        } finally {
            dir.deleteRecursively()
        }
    }
}
