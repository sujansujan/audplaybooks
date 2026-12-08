package com.example.myapplication.audiobooks.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.example.myapplication.audiobooks.domain.model.AudioTrack
import com.example.myapplication.audiobooks.domain.model.MediaManifest
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.source.AudiobookSearch
import com.example.myapplication.audiobooks.domain.source.AudiobookSource
import com.example.myapplication.audiobooks.domain.source.BookLanguage
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.domain.source.SourceBook
import com.example.myapplication.audiobooks.domain.source.SourceBookDetails
import com.example.myapplication.audiobooks.domain.source.SourceBookRef
import com.example.myapplication.audiobooks.domain.source.SourceId
import com.example.myapplication.audiobooks.domain.source.SourceResult
import com.example.myapplication.data.local.AudiobookDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

class NarrationChainFailoverTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: AudiobookRepository

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AudiobookDatabase.Schema.create(driver).value
        repository = AudiobookRepository(AudiobookDatabase(driver))
    }

    @After
    fun tearDown() {
        driver.close()
    }

    @Test
    fun `next deprioritizes mirrors sharing a failed infrastructureGroup`() = runBlocking {
        val primary = fakeSource("s1", "shared-cdn")
        val sameGroupMirror = fakeSource("s2", "shared-cdn")
        val otherGroupMirror = fakeSource("s3", "independent-cdn")
        val sources = listOf(primary, sameGroupMirror, otherGroupMirror)
        val resolver = ManifestResolver(sources)
        val chain = NarrationChain(repository, sources, AudiobookSearch(sources), resolver)

        val d1 = details("s1", "k1")
        val d2 = details("s2", "k2")
        val d3 = details("s3", "k3")
        val opened = repository.saveOpened(primary, d1)
        repository.saveOpened(sameGroupMirror, d2)
        repository.saveOpened(otherGroupMirror, d3)

        val next = chain.next(
            narrationId = opened.narrationId,
            tried = setOf(VariantId("s1:k1")),
            failedGroups = setOf("shared-cdn"),
        )
        assertNotNull(next)
        assertEquals(SourceId("s3"), next!!.link.source.id)
    }

    private fun details(sourceId: String, key: String): SourceBookDetails {
        val book = SourceBook(
            ref = SourceBookRef(SourceId(sourceId), key),
            title = "Dune",
            authors = listOf("Frank Herbert"),
            narrators = listOf("Scott Brick"),
            coverUrl = null,
            durationSec = 3600,
        )
        return SourceBookDetails(book = book, description = null, chapterDurationsSec = listOf(3600))
    }

    private fun fakeSource(id: String, group: String): AudiobookSource = object : AudiobookSource {
        override val id = SourceId(id)
        override val displayName = id
        override val languages = setOf(BookLanguage.EN)
        override val infrastructureGroup = group

        override suspend fun search(query: String, page: Int) = SourceResult.Ok(emptyList<SourceBook>())

        override suspend fun details(ref: SourceBookRef) = SourceResult.Ok(details(id, ref.key))

        override fun supports(variant: VariantId): Boolean = variant.value.startsWith("$id:")

        override suspend fun refresh(variant: VariantId) = MediaManifest(
            variant = variant,
            tracks = listOf(AudioTrack(0, "https://$group.example/$id.mp3")),
            chapters = emptyList(),
            resolvedAt = 0L,
            expiresAt = null,
        )
    }
}
