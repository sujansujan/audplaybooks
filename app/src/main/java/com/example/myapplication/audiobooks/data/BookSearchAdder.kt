package com.example.myapplication.audiobooks.data

import com.example.myapplication.utils.runSuspendCatching
import com.example.myapplication.audiobooks.catalog.BookNorm
import com.example.myapplication.audiobooks.domain.enrichment.BookTitleAlternatives
import com.example.myapplication.audiobooks.domain.source.AudiobookSearch
import com.example.myapplication.audiobooks.domain.source.AudiobookSource
import com.example.myapplication.audiobooks.domain.source.SourceBook
import com.example.myapplication.audiobooks.domain.source.SourceResult
import com.example.myapplication.audiobooks.domain.source.WorkMatch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

enum class SearchScope(val label: String) {
    ALL("All"),
    AUDIOBOOKBAY("AudioBookBay"),
    TORRENTS("Torrents"),
    WEB("Web"),
    ARCHIVE("Archive"),
    ;

    fun matches(source: AudiobookSource): Boolean = when (this) {
        ALL -> true
        AUDIOBOOKBAY -> source.id.value == "audiobookbay"
        TORRENTS -> source.infrastructureGroup == "bittorrent"
        WEB -> source.id.value == "realaudiobooks" || source.infrastructureGroup == "ipaudio"
        ARCHIVE -> source.id.value == "archive_org"
    }
}

/**
 * Searches English audiobook sources and adds books to the local library.
 */
class BookSearchAdder(
    private val sources: List<AudiobookSource>,
    private val search: AudiobookSearch,
    private val repository: AudiobookRepository,
    private val alternatives: BookTitleAlternatives? = null,
    private val magnetSource: com.example.myapplication.audiobooks.torrent.MagnetTorrentSource? = null,
) {
    suspend fun search(query: String): List<SourceBook> = search(query, SearchScope.ALL)

    suspend fun search(query: String, scope: SearchScope): List<SourceBook> = searchAudio(query, scope)

    private suspend fun searchAudio(query: String, scope: SearchScope): List<SourceBook> {
        val filteredSources = if (scope == SearchScope.ALL) sources else sources.filter { scope.matches(it) }
        if (filteredSources.isEmpty()) return emptyList()
        val activeSearch = if (scope == SearchScope.ALL) search else AudiobookSearch(filteredSources)
        val plain = WorkMatch.normalize(query)
        val hasCyrillic = BookNorm.hasCyrillic(query)
        val (found, englishQuery, englishFound) = coroutineScope {
            val raw = async { activeSearch.searchAll(query, pages = PAGES) }
            val cleaned = if (plain.isNotBlank() && plain != query.trim().lowercase()) async { activeSearch.searchAll(plain, pages = PAGES) } else null
            val english = if (hasCyrillic) {
                async {
                    val alt = withTimeoutOrNull(ALTERNATIVE_TIMEOUT_MS) { alternatives?.english(query)?.firstOrNull() }
                        ?: return@async null to emptyList<SourceBook>()
                    alt to activeSearch.searchAll(alt, pages = 1)
                }
            } else {
                null
            }
            val (altQuery, altFound) = english?.await() ?: (null to emptyList())
            Triple(raw.await() + cleaned?.await().orEmpty(), altQuery, altFound)
        }
        val ranked = BookSearchRanking.rank(query, found) +
            if (englishQuery != null) BookSearchRanking.rank(englishQuery, englishFound) else emptyList()
        return ranked
            .filterNot { BookNorm.hasCyrillic(it.title) }
            .distinctBy {
                it.ref.source.value + "|" + key(it.title) + "|" + WorkMatch.words(it.authors).sorted() + "|" + WorkMatch.words(it.narrators).sorted()
            }
    }

    /** Названия произведений библиотеки — чтобы кнопка у уже добавленной книги стояла «✓». */
    val libraryTitles: Flow<Set<String>> = repository.library().map { books -> books.map { key(it.title) }.toSet() }

    fun key(title: String): String = WorkMatch.titleKey(title)

    suspend fun importMagnet(rawInput: String): SourceBook? {
        val mag = magnetSource ?: return null
        val details = mag.importMagnetOrHash(rawInput) ?: return null
        val opened = repository.saveOpened(mag, details)
        repository.setInLibrary(opened.workId, true)
        return details.book
    }

    /** Fetches book details from source and saves it into the user's library. */
    suspend fun add(book: SourceBook): Boolean {
        val source = sources.firstOrNull { it.id == book.ref.source } ?: return false
        val details = (source.details(book.ref) as? SourceResult.Ok)?.value ?: return false
        val opened = repository.saveOpened(source, details)
        repository.setInLibrary(opened.workId, true)
        return true
    }
}

private const val PAGES = 2
private const val ALTERNATIVE_TIMEOUT_MS = 8_000L

/**
 * Порядок выдачи по смыслу запроса, а не по тому, что вернул сайт: «Марсианин» должен стоять выше
 * «Последнего марсианина», а книга, где название не совпало, но автор — по имени автора.
 */
internal object BookSearchRanking {
    /** Лучшие первыми; при равенстве остаётся порядок источников (приоритет). Книги без единого совпадения отбрасываются. */
    fun rank(query: String, books: List<SourceBook>): List<SourceBook> {
        val q = tokens(query)
        if (q.isEmpty()) return books
        return books.map { it to score(q, it) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second } // sortedBy стабилен
            .map { it.first }
    }

    internal fun score(q: List<String>, book: SourceBook): Int {
        val title = tokens(WorkMatch.titleKey(book.title))
        val authors = tokens(book.authors.joinToString(" "))
        val abbBoost = if (book.ref.source.value == "audiobookbay") 25 else 0
        if (title == q) return 1000 + abbBoost
        val inTitle = q.count { qt -> title.any { it == qt } }
        val inTitleStem = q.count { qt -> title.any { stem(it) == stem(qt) } }
        val inAuthor = q.count { qt -> authors.any { stem(it) == stem(qt) } }
        val covered = q.indices.count { i -> title.any { stem(it) == stem(q[i]) } || authors.any { stem(it) == stem(q[i]) } }
        if (covered == 0) return 0
        var s = covered * 100 + inTitle * 20 + (inTitleStem - inTitle) * 10 + inAuthor * 10 + abbBoost
        if (covered == q.size) s += 200
        // Лишние слова в названии («Последний марсианин» на запрос «марсианин») — чуть ниже точного.
        s -= (title.size - inTitleStem).coerceAtLeast(0) * 5
        if (title.take(q.size) == q) s += 50
        return s
    }

    private fun tokens(s: String): List<String> = WorkMatch.normalize(s).split(' ').filter { it.length > 1 }

    /** Грубая основа слова для русских окончаний: «марсианина» ≈ «марсианин». */
    private fun stem(w: String): String = if (w.length > 5) w.dropLast(2) else if (w.length > 3) w.dropLast(1) else w
}
