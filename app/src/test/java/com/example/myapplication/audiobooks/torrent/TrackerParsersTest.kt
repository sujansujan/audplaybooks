package com.example.myapplication.audiobooks.torrent

import com.example.myapplication.audiobooks.domain.source.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Трекеры — живые страницы от 2026-09-26. Движок libtorrent здесь не участвует. */
class TrackerParsersTest {

    private fun fixture(path: String): String =
        checkNotNull(javaClass.classLoader?.getResource("audiobooks/$path")) { path }.readText()

    @Test
    fun `torrent titles`() {
        val t = TorrentTitle.parse("Станислав Лем - Солярис [аудиоспектакль] (2007) MP3")
        assertEquals(listOf("Станислав Лем"), t.authors)
        assertEquals("Солярис", t.title)
        assertEquals(2007, t.year)
        assertEquals(listOf("аудиоспектакль"), t.notes)
        assertEquals("Project Hail Mary", TorrentTitle.parse("Andy Weir - Project Hail Mary").title)
        assertTrue(TorrentTitle.isAudio("Andy Weir - Project Hail Mary MP3"))
        assertFalse(TorrentTitle.isAudio("Andy Weir - Project Hail Mary EPUB"))
    }

    @Test
    fun `audiobookbay search and topic give a magnet`() {
        val source = SourceId("audiobookbay")
        val hits = AudioBookBayParser.parseSearch(fixture("audiobookbay/search-hail-mary.html"), source)
        assertTrue(hits.isNotEmpty())
        assertEquals("Project Hail Mary", hits.first().title)
        assertEquals(listOf("Andy Weir"), hits.first().authors)

        val topic = AudioBookBayParser.parseTopic(fixture("audiobookbay/topic.html"), source, "x")!!
        assertEquals("ad5fae5ffda056f9f45131045d140326bbafc4dc", topic.hash)
        assertTrue(topic.trackers.isNotEmpty())
        assertEquals(128, topic.kbps)
        assertEquals(listOf("Ray Porter"), topic.details.book.narrators)
        val magnet = TorrentLink.magnet(topic.hash!!, "Project Hail Mary", topic.trackers)
        assertEquals("ad5fae5ffda056f9f45131045d140326bbafc4dc", magnet.hash)
    }

    @Test
    fun `pirate bay json`() {
        val source = SourceId("piratebay")
        val hits = PirateBayParser.parseSearch(fixture("apibay/search-hail-mary.json"), source)
        assertEquals("Project Hail Mary", hits.single().title)
        assertEquals(listOf("Andy Weir"), hits.single().authors)
        assertTrue(PirateBayParser.parseSearch(fixture("apibay/search-empty.json"), source).isEmpty())
        val (details, hash) = PirateBayParser.parseTorrent(fixture("apibay/torrent.json"), source, "45465717")!!
        assertEquals("40", hash.length.toString())
        assertNotNull(details.description)
    }

    @Test
    fun `audiobookbay filters out non-english and cyrillic results`() {
        val source = SourceId("audiobookbay")
        val html = """
            <div class="post">
              <div class="postTitle"><h2><a href="/abss/dune-en/">Dune - Frank Herbert</a></h2></div>
              <div class="postInfo">Category: Sci-Fi Language: English<span>Keywords: Dune</span></div>
            </div>
            <div class="post">
              <div class="postTitle"><h2><a href="/abss/dune-es/">Dune - Frank Herbert</a></h2></div>
              <div class="postInfo">Category: Sci-Fi Language: Spanish<span>Keywords: Dune</span></div>
            </div>
            <div class="post">
              <div class="postTitle"><h2><a href="/abss/dune-ru/">Дюна - Фрэнк Герберт</a></h2></div>
              <div class="postInfo">Category: Sci-Fi Language: English</div>
            </div>
        """.trimIndent()
        val hits = AudioBookBayParser.parseSearch(html, source)
        assertEquals(listOf("dune-en"), hits.map { it.ref.key })
    }

    @Test
    fun `pirate bay filters out cyrillic releases`() {
        val source = SourceId("piratebay")
        val json = """
            [
              {"id":"101","name":"Dune - Frank Herbert [MP3]","seeders":"12"},
              {"id":"102","name":"Дюна - Фрэнк Герберт [MP3]","seeders":"25"}
            ]
        """.trimIndent()
        val hits = PirateBayParser.parseSearch(json, source)
        assertEquals(listOf("101"), hits.map { it.ref.key })
    }

    @Test
    fun `magnet and bare hash detector accepts valid inputs only`() {
        assertTrue(MagnetTorrentSource.looksLikeMagnetOrHash("ad5fae5ffda056f9f45131045d140326bbafc4dc"))
        assertTrue(MagnetTorrentSource.looksLikeMagnetOrHash("magnet:?xt=urn:btih:ad5fae5ffda056f9f45131045d140326bbafc4dc&dn=Dune"))
        assertFalse(MagnetTorrentSource.looksLikeMagnetOrHash("Dune Frank Herbert"))
        assertFalse(MagnetTorrentSource.looksLikeMagnetOrHash("magnet:?dn=Dune"))
    }
}
