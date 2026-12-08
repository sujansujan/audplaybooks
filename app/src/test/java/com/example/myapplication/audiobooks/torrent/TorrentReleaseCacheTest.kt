package com.example.myapplication.audiobooks.torrent

import com.example.myapplication.audiobooks.domain.source.SourceId
import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TorrentReleaseCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `stores and restores magnet release by source and key`() = runBlocking {
        val file = File(tmp.root, "torrent_releases.json")
        val store1 = JsonMapFileStore(file, CachedTorrentRelease.serializer(), "TorrentReleases")
        val cache1 = TorrentReleaseCache(store1)
        val source = SourceId("audiobookbay")
        val magnet = TorrentLink.magnet(
            hash = "ad5fae5ffda056f9f45131045d140326bbafc4dc",
            name = "Project Hail Mary",
            trackers = listOf("udp://tracker.opentrackr.org:1337/announce"),
        )
        cache1.put(source, "hail-mary", TorrentRelease(magnet, bitrateKbps = 128, totalSec = 57600L))

        val store2 = JsonMapFileStore(file, CachedTorrentRelease.serializer(), "TorrentReleases")
        val cache2 = TorrentReleaseCache(store2)
        val loaded = cache2.get(source, "hail-mary")
        assertNotNull(loaded)
        assertEquals("ad5fae5ffda056f9f45131045d140326bbafc4dc", loaded!!.link.hash)
        assertEquals(128, loaded.bitrateKbps)
        assertEquals(57600L, loaded.totalSec)
        assertNull(cache2.get(source, "missing"))
    }
}
