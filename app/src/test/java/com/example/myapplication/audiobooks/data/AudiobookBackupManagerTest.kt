package com.example.myapplication.audiobooks.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.example.myapplication.audiobooks.domain.model.NarrationId
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.model.WorkId
import com.example.myapplication.audiobooks.domain.source.SourceId
import com.example.myapplication.audiobooks.torrent.CachedTorrentRelease
import com.example.myapplication.audiobooks.torrent.TorrentLink
import com.example.myapplication.audiobooks.torrent.TorrentRelease
import com.example.myapplication.audiobooks.torrent.TorrentReleaseCache
import com.example.myapplication.data.local.AudiobookDatabase
import com.example.myapplication.data.local.Audiobook_progress
import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

class AudiobookBackupManagerTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var db: AudiobookDatabase
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AudiobookDatabase.Schema.create(driver).value
        db = AudiobookDatabase(driver)
        tempDir = kotlin.io.path.createTempDirectory("audplaybooks_backup_test").toFile()
    }

    @After
    fun tearDown() {
        driver.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun `backup JSON round-trip preserves works, newer progress, bookmarks, torrents, and player prefs`() = runBlocking {
        val repo = AudiobookRepository(db) { 10_000L }
        val markerStore = AudiobookMarkerStore(db)
        val sourceCache = TorrentReleaseCache(
            JsonMapFileStore(
                File(tempDir, "src_releases.json"),
                CachedTorrentRelease.serializer(),
                "SrcReleases",
            ),
        )

        val workId = repo.saveCatalogWork("Project Hail Mary", listOf("Andy Weir"), 2021, null, com.example.myapplication.audiobooks.domain.source.BookLanguage.EN)
        repo.setInLibrary(workId, true)
        repo.setFavorite(workId, true)
        val q = db.audiobookQueries
        val narrationId = NarrationId("11111111-1111-4111-8111-111111111111")
        q.upsertNarration(
            com.example.myapplication.data.local.Audiobook_narration(
                narration_id = narrationId.value,
                work_id = workId.value,
                cluster_fingerprint = "fp-n",
                narrators_json = """["Ray Porter"]""",
                kind = "SOLO",
                duration_ms = 500_000L,
                chapter_count = 10L,
            ),
        )
        q.upsertVariant(
            com.example.myapplication.data.local.Audiobook_variant(
                variant_id = VariantId("audiobookbay:123").value,
                narration_id = narrationId.value,
                source_id = "audiobookbay",
                source_url = "123",
                duration_ms = 500_000L,
                chapter_count = 10L,
                availability = "AVAILABLE",
                infrastructure = "bittorrent",
                last_verified_at = 10_000L,
                user_pinned = 0L,
            ),
        )
        q.upsertProgress(
            Audiobook_progress(
                narration_id = narrationId.value,
                work_id = workId.value,
                variant_id = "audiobookbay:123",
                global_ms = 120_000L,
                chapter_idx = 2L,
                chapter_offset_ms = 15_000L,
                total_ms = 500_000L,
                speed = 1.5,
                finished = 0L,
                updated_at = 20_000L,
            ),
        )
        markerStore.add(narrationId.value, globalMs = 95_000L, chapterIndex = 1, chapterOffsetMs = 5_000L)
        sourceCache.put(
            SourceId("audiobookbay"),
            "123",
            TorrentRelease(
                TorrentLink.Magnet("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=PHM"),
                bitrateKbps = 64,
                totalSec = 500L,
            ),
        )

        val payload = AudiobookBackupManager.exportPayload(
            db = db,
            releaseCache = sourceCache,
            playerPrefs = BackupPlayerPrefs(
                globalSpeed = 1.5f,
                perNarrationSpeed = mapOf(narrationId.value to 1.75f),
                skipSilenceLevel = 2,
                voiceBoost = true,
                eqPreset = 1,
                smartRewind = true,
                shakeToExtend = false,
            ),
            exportedAt = 30_000L,
        )
        val raw = AudiobookBackupManager.backupJson.encodeToString(AudPlayBooksBackup.serializer(), payload)
        val decoded = AudiobookBackupManager.backupJson.decodeFromString(AudPlayBooksBackup.serializer(), raw)

        // Restore into a fresh in-memory database + cache
        val destDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            AudiobookDatabase.Schema.create(destDriver).value
            val destDb = AudiobookDatabase(destDriver)
            val destCache = TorrentReleaseCache(
                JsonMapFileStore(
                    File(tempDir, "dest_releases.json"),
                    CachedTorrentRelease.serializer(),
                    "DestReleases",
                ),
            )
            val summary = AudiobookBackupManager.importPayload(destDb, destCache, decoded)

            assertEquals(1, summary.worksRestored)
            assertEquals(1, summary.progressRestored)
            assertEquals(1, summary.bookmarksRestored)
            assertEquals(1, summary.torrentsRestored)

            val restoredProgress = destDb.audiobookQueries.progressByNarration(narrationId.value).executeAsOneOrNull()
            assertNotNull(restoredProgress)
            assertEquals(120_000L, restoredProgress?.global_ms)
            assertEquals(1, destDb.audiobookQueries.allBookmarks().executeAsList().size)
            assertNotNull(destCache.get(SourceId("audiobookbay"), "123"))
            assertEquals(1, decoded.playerPrefs.eqPreset)
            assertEquals(1.75f, decoded.playerPrefs.perNarrationSpeed[narrationId.value])
        } finally {
            destDriver.close()
        }
    }
}
