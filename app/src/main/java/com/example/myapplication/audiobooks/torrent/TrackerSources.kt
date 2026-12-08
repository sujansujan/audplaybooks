package com.example.myapplication.audiobooks.torrent

import com.example.myapplication.audiobooks.data.remote.web.SiteText
import com.example.myapplication.audiobooks.data.remote.web.SourceHttp
import com.example.myapplication.audiobooks.data.remote.web.mapOk
import com.example.myapplication.audiobooks.data.remote.web.parseOk
import com.example.myapplication.audiobooks.domain.source.BookLanguage
import com.example.myapplication.audiobooks.domain.source.FailureKind
import com.example.myapplication.audiobooks.domain.source.SourceBook
import com.example.myapplication.audiobooks.domain.source.SourceBookDetails
import com.example.myapplication.audiobooks.domain.source.SourceBookRef
import com.example.myapplication.audiobooks.domain.source.SourceId
import com.example.myapplication.audiobooks.domain.source.SourceResult
import com.example.myapplication.audiobooks.domain.source.SourceShelf
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/** Название раздачи «Автор - Название [пометки] (год) MP3» по частям. */
data class TorrentTitle(val authors: List<String>, val title: String, val year: Int?, val notes: List<String>) {
    companion object {
        private val FORMAT = Regex("""\s*\b(?:MP3|M4B|M4A|AAC|OGG|OPUS|FLAC)\b.*$""", RegexOption.IGNORE_CASE)

        fun parse(raw: String): TorrentTitle {
            var t = raw.trim()
            val year = Regex("""\((\d{4})(?:\s*[-–]\s*\d{4})?\)""").find(t)?.groupValues?.get(1)?.toIntOrNull()
            val notes = Regex("""\[([^\]]*)]""").findAll(t).map { it.groupValues[1].trim() }.toList()
            t = t.replace(Regex("""\[[^\]]*]"""), " ")
                .replace(Regex("""\(\d{4}(?:\s*[-–]\s*\d{4})?\)"""), " ")
                .replace(FORMAT, "")
                .replace(Regex("""\s+"""), " ")
                .trim()
            // «Автор - Название»: у трекеров автор слева от первого тире (у сайтов наоборот).
            val dash = Regex("""\s[-–—]\s""").find(t)
            val author = dash?.let { t.substring(0, it.range.first).trim() }?.takeIf { it.isNotEmpty() }
            val title = dash?.let { t.substring(it.range.last + 1).trim() } ?: t
            return TorrentTitle(listOfNotNull(author), title, year, notes)
        }

        /** Раздача — звук, а не книга в FB2/EPUB/PDF или фильм. */
        fun isAudio(raw: String): Boolean =
            Regex("""\b(?:MP3|M4B|AAC|OGG|OPUS|FLAC)\b""", RegexOption.IGNORE_CASE).containsMatchIn(raw) ||
                raw.contains("аудиокниг", ignoreCase = true) || raw.contains("аудиоспектакл", ignoreCase = true)
    }
}

private val CYRILLIC_REGEX = Regex("""\p{IsCyrillic}""")

internal fun containsCyrillic(text: String): Boolean = CYRILLIC_REGEX.containsMatchIn(text)

// ---------- AudioBookBay ----------

/**
 * AudioBookBay — крупнейший англоязычный трекер аудиокниг. На странице — Info Hash и список
 * трекеров, из них собирается magnet; формат и битрейт — в описании.
 */
class AudioBookBaySource(web: SourceHttp, engine: TorrentEngine) : TorrentAudiobookSource(web, engine) {
    override val id = SourceId("audiobookbay")
    override val displayName = "AudioBookBay"
    override val languages = setOf(BookLanguage.EN)
    override val infrastructureGroup = "bittorrent"
    override val shelves = listOf(
        SourceShelf("latest", "AudioBookBay: Latest", "Recent English audiobook torrents"),
        SourceShelf("scifi", "AudioBookBay: Sci-Fi", "Science fiction & cyberpunk audiobooks"),
        SourceShelf("fantasy", "AudioBookBay: Fantasy", "Fantasy audiobooks"),
    )

    override suspend fun search(query: String, page: Int): SourceResult<List<SourceBook>> {
        val q = URLEncoder.encode(query.trim().lowercase(), "UTF-8")
        val path = if (page > 0) "/page/${page + 1}/?s=$q&tt=1" else "/?s=$q&tt=1"
        return web.get(BASE + path).mapOk { AudioBookBayParser.parseSearch(it, id) }
    }

    override suspend fun shelf(id: String, page: Int): SourceResult<List<SourceBook>> {
        val path = when (id) {
            "latest" -> if (page > 0) "/page/${page + 1}/" else "/"
            "scifi" -> if (page > 0) "/audio-books/type/sci-fi/page/${page + 1}/" else "/audio-books/type/sci-fi/"
            "fantasy" -> if (page > 0) "/audio-books/type/fantasy/page/${page + 1}/" else "/audio-books/type/fantasy/"
            else -> return super.shelf(id, page)
        }
        return web.get(BASE + path).mapOk { AudioBookBayParser.parseSearch(it, this.id) }
    }

    override suspend fun details(ref: SourceBookRef): SourceResult<SourceBookDetails> = topic(ref.key).mapOk { it.details }

    override suspend fun release(key: String): SourceResult<TorrentRelease> = topic(key).parseOk { topic ->
        val hash = topic.hash ?: return@parseOk SourceResult.Failed(FailureKind.PARSE)
        val trackers = (topic.trackers + PirateBayParser.TRACKERS).distinct()
        SourceResult.Ok(TorrentRelease(TorrentLink.magnet(hash, topic.details.book.title, trackers), topic.kbps))
    }

    private suspend fun topic(key: String): SourceResult<AudioBookBayParser.Topic> =
        web.get("$BASE/abss/$key/").parseOk { html ->
            AudioBookBayParser.parseTopic(html, id, key)?.let { SourceResult.Ok(it) } ?: SourceResult.Failed(FailureKind.PARSE)
        }

    companion object {
        const val BASE = "https://audiobookbay.lu"
    }
}

internal object AudioBookBayParser {
    data class Topic(val details: SourceBookDetails, val hash: String?, val trackers: List<String>, val kbps: Int?)

    fun keyOf(href: String): String? = Regex("""/abss/([^/?#]+)/?""").find(href)?.groupValues?.get(1)

    fun parseSearch(html: String, source: SourceId): List<SourceBook> =
        Jsoup.parse(html, AudioBookBaySource.BASE).select("div.post").mapNotNull { post ->
            val link = post.selectFirst(".postTitle a[href]") ?: return@mapNotNull null
            val key = keyOf(link.attr("href")) ?: return@mapNotNull null
            val infoText = post.selectFirst(".postInfo")?.text().orEmpty()
            val langSection = infoText.substringAfter("Language:", "").substringBefore("Keywords:").trim()
            if (langSection.isNotEmpty() && !langSection.startsWith("English", ignoreCase = true)) return@mapNotNull null
            val (title, author) = SiteText.splitTitleAuthor(link.text())
            if (title.isEmpty() || containsCyrillic(title)) return@mapNotNull null
            SourceBook(
                ref = SourceBookRef(source, key),
                title = title,
                authors = listOfNotNull(author),
                narrators = emptyList(),
                coverUrl = post.selectFirst(".postContent img[src]")?.absUrl("src")?.takeIf { it.isNotBlank() },
                durationSec = null,
                genres = infoText.substringAfter("Category:", "").substringBefore("Language")
                    .split(Regex("""[\s\u00A0]+""")).map { it.trim() }.filter { it.length > 2 }.take(2),
            )
        }

    fun parseTopic(html: String, source: SourceId, key: String): Topic? {
        val doc = Jsoup.parse(html, AudioBookBaySource.BASE)
        val heading = doc.selectFirst(".postTitle h1, h1")?.text()?.trim() ?: return null
        val (title, authorFromTitle) = SiteText.splitTitleAuthor(heading)
        val rows = doc.select("table.torrent_info tr, tr").mapNotNull { tr ->
            val cells = tr.select("td")
            if (cells.size < 2) null else cells[0].text().trim().trimEnd(':') to cells[1].text().trim()
        }
        val hash = rows.firstOrNull { it.first.equals("Info Hash", true) }?.second
            ?.takeIf { Regex("""^[0-9a-fA-F]{40}$""").matches(it) }
        val trackers = rows.filter { it.first.equals("Tracker", true) }.map { it.second }.filter { "://" in it }
        val desc = doc.selectFirst(".desc")
        val text = desc?.text().orEmpty()
        val authors = desc?.select(".author")?.map { it.text().trim() }.orEmpty().ifEmpty { listOfNotNull(authorFromTitle) }
        val narrators = desc?.select(".narrator")?.map { it.text().trim() }.orEmpty().ifEmpty {
            listOfNotNull(Regex("""(?:Narrator|Narrated by|Read by)\s*:?\s*([^\n:]{3,60}?)(?=\s+(?:Format|Bitrate|Unabridged|Abridged|Synopsis|Ripped|Written)|$)""")
                .find(text)?.groupValues?.get(1)?.trim())
        }
        val kbps = Regex("""Bitrate\s*:?\s*(\d{2,3})\s*K""", RegexOption.IGNORE_CASE).find(doc.text())?.groupValues?.get(1)?.toIntOrNull()
        return Topic(
            details = SourceBookDetails(
                book = SourceBook(
                    ref = SourceBookRef(source, key),
                    title = title,
                    authors = authors,
                    narrators = narrators,
                    coverUrl = doc.selectFirst("img[itemprop=image]")?.absUrl("src")?.takeIf { it.isNotBlank() },
                    durationSec = null,
                ),
                description = Regex("""Synopsis\s*:?\s*(.+)""").find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.length > 20 },
                chapterDurationsSec = emptyList(),
                authorShelfId = authors.firstOrNull()?.let { "author:$it" },
            ),
            hash = hash?.lowercase(),
            trackers = trackers,
            kbps = kbps,
        )
    }
}

// ---------- The Pirate Bay (apibay) ----------

/**
 * The Pirate Bay через открытый JSON apibay: раздел «Audio books» (102). Хеш и сидеры есть сразу в
 * выдаче, описание — `t.php`. Magnet собирается из хеша и открытых трекеров.
 */
class PirateBaySource(web: SourceHttp, engine: TorrentEngine) : TorrentAudiobookSource(web, engine) {
    override val id = SourceId("piratebay")
    override val displayName = "The Pirate Bay"
    override val languages = setOf(BookLanguage.EN)
    override val infrastructureGroup = "bittorrent"

    override suspend fun search(query: String, page: Int): SourceResult<List<SourceBook>> {
        if (page > 0) return SourceResult.Ok(emptyList())
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return web.get("$API/q.php?q=$q&cat=102").mapOk { PirateBayParser.parseSearch(it, id) }
    }

    override suspend fun details(ref: SourceBookRef): SourceResult<SourceBookDetails> = torrent(ref.key).mapOk { it.first }

    override suspend fun release(key: String): SourceResult<TorrentRelease> = torrent(key).mapOk { (details, hash) ->
        TorrentRelease(TorrentLink.magnet(hash, details.book.title, PirateBayParser.TRACKERS))
    }

    private suspend fun torrent(key: String): SourceResult<Pair<SourceBookDetails, String>> =
        web.get("$API/t.php?id=$key").parseOk { body ->
            PirateBayParser.parseTorrent(body, id, key)?.let { SourceResult.Ok(it) } ?: SourceResult.Failed(FailureKind.PARSE)
        }

    companion object {
        const val API = "https://apibay.org"
    }
}

internal object PirateBayParser {
    private val json = Json { ignoreUnknownKeys = true }

    /** Открытые трекеры, которые сайт сам подставляет в magnet. */
    val TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
    )

    fun parseSearch(body: String, source: SourceId): List<SourceBook> {
        val items = runCatching { json.parseToJsonElement(body) as JsonArray }.getOrNull().orEmpty()
        return items.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.str("id")?.takeIf { it != "0" } ?: return@mapNotNull null
            if ((o.str("seeders")?.toIntOrNull() ?: 0) <= 0) return@mapNotNull null
            val rawName = o.str("name") ?: return@mapNotNull null
            if (containsCyrillic(rawName)) return@mapNotNull null
            val parsed = TorrentTitle.parse(rawName)
            SourceBook(
                ref = SourceBookRef(source, id),
                title = parsed.title.takeIf { it.isNotEmpty() && !containsCyrillic(it) } ?: return@mapNotNull null,
                authors = parsed.authors,
                narrators = emptyList(),
                coverUrl = null,
                durationSec = null,
                year = parsed.year,
            )
        }
    }

    fun parseTorrent(body: String, source: SourceId, key: String): Pair<SourceBookDetails, String>? {
        val o = runCatching { json.parseToJsonElement(body) as JsonObject }.getOrNull() ?: return null
        val hash = o.str("info_hash")?.lowercase()?.takeIf { Regex("""^[0-9a-f]{40}$""").matches(it) && it.any { c -> c != '0' } }
            ?: return null
        val parsed = TorrentTitle.parse(o.str("name") ?: return null)
        val descr = o.str("descr").orEmpty()
        val narrator = Regex("""(?:Narrated by|Narrator|Read by)\s*:?\s*([A-Z][\p{L}.'\-]+(?:\s+[A-Z][\p{L}.'\-]+){0,3})""").find(descr)
            ?.groupValues?.get(1)
        return SourceBookDetails(
            book = SourceBook(
                ref = SourceBookRef(source, key),
                title = parsed.title,
                authors = parsed.authors,
                narrators = listOfNotNull(narrator),
                coverUrl = null,
                durationSec = null,
                year = parsed.year,
            ),
            description = descr.takeIf { it.length > 20 },
            chapterDurationsSec = emptyList(),
            authorShelfId = parsed.authors.firstOrNull()?.let { "author:$it" },
        ) to hash
    }

    private fun JsonObject.str(name: String): String? = (get(name) as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
}
