package com.example.myapplication.audiobooks.torrent

import com.example.myapplication.audiobooks.data.local.EmbeddedChapter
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
import java.io.File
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
class AudioBookBaySource(
    web: SourceHttp,
    engine: TorrentEngine,
    private val releaseCache: TorrentReleaseCache? = null,
    private val baseUrls: () -> List<String> = { DEFAULT_MIRRORS },
    localAudioInspector: ((File, Long?) -> Pair<Long?, List<EmbeddedChapter>>)? = null,
) : TorrentAudiobookSource(web, engine, localAudioInspector = localAudioInspector) {
    override val id = SourceId("audiobookbay")
    override val displayName = "AudioBookBay"
    override val languages = setOf(BookLanguage.EN)
    override val infrastructureGroup = "bittorrent"

    override suspend fun search(query: String, page: Int): SourceResult<List<SourceBook>> {
        val q = URLEncoder.encode(query.trim().lowercase(), "UTF-8")
        val path = if (page > 0) "/page/${page + 1}/?s=$q&tt=1" else "/?s=$q&tt=1"
        return getWithFallback(path).mapOk { (base, html) -> AudioBookBayParser.parseSearch(html, id, base) }
    }

    override suspend fun details(ref: SourceBookRef): SourceResult<SourceBookDetails> = topic(ref.key).mapOk { it.details }

    override suspend fun release(key: String): SourceResult<TorrentRelease> {
        releaseCache?.get(id, key)?.let { return SourceResult.Ok(it) }
        return topic(key).parseOk { topic ->
            val hash = topic.hash ?: return@parseOk SourceResult.Failed(FailureKind.PARSE)
            val trackers = (topic.trackers + PirateBayParser.TRACKERS).distinct()
            val rel = TorrentRelease(TorrentLink.magnet(hash, topic.details.book.title, trackers), topic.kbps)
            releaseCache?.put(id, key, rel)
            SourceResult.Ok(rel)
        }
    }

    private suspend fun topic(key: String): SourceResult<AudioBookBayParser.Topic> =
        getWithFallback("/abss/$key/").parseOk { (base, html) ->
            val parsed = AudioBookBayParser.parseTopic(html, id, key, base) ?: return@parseOk SourceResult.Failed(FailureKind.PARSE)
            parsed.hash?.let { hash ->
                val trackers = (parsed.trackers + PirateBayParser.TRACKERS).distinct()
                releaseCache?.put(id, key, TorrentRelease(TorrentLink.magnet(hash, parsed.details.book.title, trackers), parsed.kbps))
            }
            SourceResult.Ok(parsed)
        }

    private suspend fun getWithFallback(path: String): SourceResult<Pair<String, String>> {
        var lastFailure: SourceResult<Pair<String, String>> = SourceResult.Failed(FailureKind.NETWORK)
        for (rawBase in baseUrls().ifEmpty { DEFAULT_MIRRORS }) {
            val base = rawBase.trim().trimEnd('/')
            when (val res = web.get("$base$path")) {
                is SourceResult.Ok -> return SourceResult.Ok(base to res.value)
                is SourceResult.Restricted -> return res
                is SourceResult.Failed -> lastFailure = res
            }
        }
        return lastFailure
    }

    companion object {
        const val BASE = "https://audiobookbay.lu"
        val DEFAULT_MIRRORS = listOf(
            "https://audiobookbay.lu",
            "https://audiobookbay.is",
            "https://audiobookbay.li",
        )
    }
}

internal object AudioBookBayParser {
    data class Topic(val details: SourceBookDetails, val hash: String?, val trackers: List<String>, val kbps: Int?)

    fun keyOf(href: String): String? = Regex("""/abss/([^/?#]+)/?""").find(href)?.groupValues?.get(1)

    fun parseSearch(html: String, source: SourceId, baseUrl: String = AudioBookBaySource.BASE): List<SourceBook> =
        Jsoup.parse(html, baseUrl).select("div.post").mapNotNull { post ->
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

    fun parseTopic(html: String, source: SourceId, key: String, baseUrl: String = AudioBookBaySource.BASE): Topic? {
        val doc = Jsoup.parse(html, baseUrl)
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
class PirateBaySource(
    web: SourceHttp,
    engine: TorrentEngine,
    private val releaseCache: TorrentReleaseCache? = null,
    localAudioInspector: ((File, Long?) -> Pair<Long?, List<EmbeddedChapter>>)? = null,
) : TorrentAudiobookSource(web, engine, localAudioInspector = localAudioInspector) {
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

    override suspend fun release(key: String): SourceResult<TorrentRelease> {
        releaseCache?.get(id, key)?.let { return SourceResult.Ok(it) }
        return torrent(key).mapOk { (details, hash) ->
            val rel = TorrentRelease(TorrentLink.magnet(hash, details.book.title, PirateBayParser.TRACKERS))
            releaseCache?.put(id, key, rel)
            rel
        }
    }

    private suspend fun torrent(key: String): SourceResult<Pair<SourceBookDetails, String>> =
        web.get("$API/t.php?id=$key").parseOk { body ->
            val parsed = PirateBayParser.parseTorrent(body, id, key) ?: return@parseOk SourceResult.Failed(FailureKind.PARSE)
            releaseCache?.put(
                id,
                key,
                TorrentRelease(TorrentLink.magnet(parsed.second, parsed.first.book.title, PirateBayParser.TRACKERS)),
            )
            SourceResult.Ok(parsed)
        }

    companion object {
        const val API = "https://apibay.org"
    }
}

/**
 * Direct magnet URI or 40-char SHA-1 info-hash source: uses DHT + trackers via [TorrentEngine]
 * directly without touching AudioBookBay or any HTTP tracker site.
 */
class MagnetTorrentSource(
    web: SourceHttp,
    private val engine: TorrentEngine,
    private val releaseCache: TorrentReleaseCache,
    localAudioInspector: ((File, Long?) -> Pair<Long?, List<EmbeddedChapter>>)? = null,
) : TorrentAudiobookSource(web, engine, localAudioInspector = localAudioInspector) {
    override val id = SourceId("magnet")
    override val displayName = "Magnet / Torrent"
    override val languages = setOf(BookLanguage.EN)
    override val infrastructureGroup = "bittorrent"

    override suspend fun search(query: String, page: Int): SourceResult<List<SourceBook>> =
        SourceResult.Ok(emptyList())

    override suspend fun details(ref: SourceBookRef): SourceResult<SourceBookDetails> {
        val rel = releaseCache.get(id, ref.key)
            ?: TorrentRelease(TorrentLink.magnet(ref.key, null, PirateBayParser.TRACKERS))
        return detailsFromRelease(ref.key, rel)
            ?.let { SourceResult.Ok(it) }
            ?: SourceResult.Failed(FailureKind.NETWORK)
    }

    override suspend fun release(key: String): SourceResult<TorrentRelease> {
        val cached = releaseCache.get(id, key)
        if (cached != null) return SourceResult.Ok(cached)
        val hash = key.lowercase().takeIf { HASH_REGEX.matches(it) } ?: return SourceResult.Failed(FailureKind.PARSE)
        val rel = TorrentRelease(TorrentLink.magnet(hash, null, PirateBayParser.TRACKERS))
        releaseCache.put(id, hash, rel)
        return SourceResult.Ok(rel)
    }

    suspend fun importMagnetOrHash(
        rawInput: String,
        titleOverride: String? = null,
        authorsOverride: List<String> = emptyList(),
        narratorsOverride: List<String> = emptyList(),
        coverUrlOverride: String? = null,
    ): SourceBookDetails? {
        val trimmed = rawInput.trim()
        val link = when {
            trimmed.startsWith("magnet:?", ignoreCase = true) -> {
                val parsed = TorrentLink.Magnet(trimmed)
                val hash = parsed.hash ?: return null
                // Append fallback public trackers if magnet only had a bare hash or few trackers
                val existingTrackers = Regex("""[?&]tr=([^&]+)""")
                    .findAll(trimmed)
                    .mapNotNull { runCatching { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }.getOrNull() }
                    .toList()
                val trackers = (existingTrackers + PirateBayParser.TRACKERS).distinct()
                val dn = titleOverride?.takeIf { it.isNotBlank() }
                    ?: Regex("""[?&]dn=([^&]+)""")
                        .find(trimmed)?.groupValues?.get(1)
                        ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                TorrentLink.magnet(hash, dn, trackers)
            }
            HASH_REGEX.matches(trimmed) -> TorrentLink.magnet(
                trimmed.lowercase(),
                titleOverride?.takeIf { it.isNotBlank() },
                PirateBayParser.TRACKERS,
            )
            else -> return null
        }
        val hash = link.hash ?: return null
        val release = TorrentRelease(link)
        releaseCache.put(id, hash, release)
        return detailsFromRelease(
            hash = hash,
            release = release,
            titleOverride = titleOverride,
            authorsOverride = authorsOverride,
            narratorsOverride = narratorsOverride,
            coverUrlOverride = coverUrlOverride,
        )
    }

    private suspend fun detailsFromRelease(
        hash: String,
        release: TorrentRelease,
        titleOverride: String? = null,
        authorsOverride: List<String> = emptyList(),
        narratorsOverride: List<String> = emptyList(),
        coverUrlOverride: String? = null,
    ): SourceBookDetails? {
        val info = runCatching { engine.metadata(release.link) { null } }.getOrNull() ?: return null
        val files = info.files()
        val totalBytes = (0 until info.numFiles())
            .filter { TorrentFiles.isAudio(files.fileName(it)) }
            .sumOf { files.fileSize(it) }
        val durationSec = (totalBytes * 8L / (64L * 1000L)).takeIf { it > 0 }
        val parsed = TorrentTitle.parse(info.name().orEmpty().ifBlank { "Audiobook $hash" })
        val resolvedTitle = titleOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: parsed.title.ifBlank { "Audiobook" }
        val resolvedAuthors = authorsOverride.filter { it.isNotBlank() }.ifEmpty { parsed.authors }
        val resolvedNarrators = narratorsOverride.filter { it.isNotBlank() }
        val resolvedCover = coverUrlOverride?.trim()?.takeIf { it.isNotEmpty() }
        return SourceBookDetails(
            book = SourceBook(
                ref = SourceBookRef(id, hash),
                title = resolvedTitle,
                authors = resolvedAuthors,
                narrators = resolvedNarrators,
                coverUrl = resolvedCover,
                durationSec = durationSec,
                year = parsed.year,
            ),
            description = null,
            chapterDurationsSec = emptyList(),
        )
    }

    companion object {
        private val HASH_REGEX = Regex("""^[0-9a-fA-F]{40}$""")

        fun extractInfoHash(input: String): String? {
            val s = input.trim()
            return when {
                s.startsWith("magnet:?", ignoreCase = true) -> TorrentLink.Magnet(s).hash
                HASH_REGEX.matches(s) -> s.lowercase()
                else -> null
            }
        }

        fun looksLikeMagnetOrHash(input: String): Boolean = extractInfoHash(input) != null
    }
}

internal object PirateBayParser {
    private val json = Json { ignoreUnknownKeys = true }

    /** Открытые трекеры, которые сайт сам подставляет в magnet. */
    val TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "http://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
        "udp://explodie.org:6969/announce",
        "udp://tracker.tiny-vps.com:6969/announce",
        "udp://tracker.bittor.pw:1337/announce",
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
