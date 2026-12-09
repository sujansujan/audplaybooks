package com.example.myapplication.audiobooks.data

import android.content.Context
import android.net.Uri
import com.example.myapplication.audiobooks.data.local.AudiobookStorageFolder
import com.example.myapplication.audiobooks.torrent.CachedTorrentRelease
import com.example.myapplication.audiobooks.torrent.TorrentReleaseCache
import com.example.myapplication.data.local.AudiobookDatabase
import com.example.myapplication.data.local.Audiobook_bookmark
import com.example.myapplication.data.local.Audiobook_narration
import com.example.myapplication.data.local.Audiobook_progress
import com.example.myapplication.data.local.Audiobook_variant
import com.example.myapplication.data.local.Audiobook_work
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class BackupWork(
    val workId: String,
    val clusterFingerprint: String,
    val collectionId: String? = null,
    val title: String,
    val titleOriginal: String? = null,
    val authorsJson: String,
    val seriesTitle: String? = null,
    val seriesIndex: Double? = null,
    val description: String? = null,
    val genresJson: String = "[]",
    val language: String,
    val year: Long? = null,
    val isCollection: Long = 0L,
    val coverUrl: String? = null,
    val coverPaletteJson: String? = null,
    val coverBlurhash: String? = null,
    val selectedNarrationId: String? = null,
    val updatedAt: Long,
    val isFavorite: Long = 0L,
    val inLibrary: Long = 0L,
)

@Serializable
data class BackupNarration(
    val narrationId: String,
    val workId: String,
    val clusterFingerprint: String,
    val narratorsJson: String,
    val kind: String,
    val durationMs: Long? = null,
    val chapterCount: Long? = null,
)

@Serializable
data class BackupVariant(
    val variantId: String,
    val narrationId: String,
    val sourceId: String,
    val sourceUrl: String,
    val durationMs: Long? = null,
    val chapterCount: Long? = null,
    val availability: String,
    val infrastructure: String? = null,
    val lastVerifiedAt: Long? = null,
    val userPinned: Long = 0L,
)

@Serializable
data class BackupProgress(
    val narrationId: String,
    val workId: String,
    val variantId: String? = null,
    val globalMs: Long,
    val chapterIdx: Long,
    val chapterOffsetMs: Long,
    val totalMs: Long? = null,
    val speed: Double = 1.0,
    val finished: Long = 0L,
    val updatedAt: Long,
)

@Serializable
data class BackupBookmark(
    val id: String,
    val narrationId: String,
    val globalMs: Long,
    val chapterIdx: Long,
    val chapterOffsetMs: Long,
    val note: String? = null,
    val createdAt: Long,
)

@Serializable
data class BackupPlayerPrefs(
    val globalSpeed: Float = 1f,
    val perNarrationSpeed: Map<String, Float> = emptyMap(),
    val skipSilenceLevel: Int = 0,
    val voiceBoost: Boolean = false,
    val eqPreset: Int = 0,
    val smartRewind: Boolean = true,
    val shakeToExtend: Boolean = true,
)

@Serializable
data class AudPlayBooksBackup(
    val version: Int = 1,
    val exportedAt: Long,
    val works: List<BackupWork> = emptyList(),
    val narrations: List<BackupNarration> = emptyList(),
    val variants: List<BackupVariant> = emptyList(),
    val progress: List<BackupProgress> = emptyList(),
    val bookmarks: List<BackupBookmark> = emptyList(),
    val torrentReleases: Map<String, CachedTorrentRelease> = emptyMap(),
    val playerPrefs: BackupPlayerPrefs = BackupPlayerPrefs(),
)

data class BackupFileInfo(
    val filePath: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
)

data class BackupExportSummary(
    val filePath: String,
    val worksCount: Int,
    val progressCount: Int,
    val bookmarksCount: Int,
    val sizeBytes: Long,
)

data class BackupRestoreSummary(
    val worksRestored: Int,
    val progressRestored: Int,
    val bookmarksRestored: Int,
    val torrentsRestored: Int,
)

/**
 * Exports and restores AudPlayBooks library metadata, listening positions, bookmarks, cached
 * torrent magnet releases, and audio settings to/from `audplaybooks_backup.json` in the user's
 * shared audiobook folder or a chosen document URI.
 */
class AudiobookBackupManager(
    private val context: Context,
    private val db: AudiobookDatabase,
    private val storageFolder: AudiobookStorageFolder,
    private val releaseCache: TorrentReleaseCache,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    fun defaultBackupFile(): File = File(storageFolder.currentRoot(), BACKUP_FILENAME)

    fun existingBackupInfo(): BackupFileInfo? {
        val f = defaultBackupFile()
        if (!f.isFile || f.length() <= 0L) return null
        return BackupFileInfo(
            filePath = f.absolutePath,
            sizeBytes = f.length(),
            lastModifiedMs = f.lastModified(),
        )
    }

    suspend fun createBackupPayload(): AudPlayBooksBackup = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PLAYER_PREFS_NAME, Context.MODE_PRIVATE)
        val perNarration = prefs.all.entries.mapNotNull { (k, v) ->
            if (k.startsWith(KEY_SPEED_PREFIX) && v is Float) {
                k.removePrefix(KEY_SPEED_PREFIX) to v
            } else null
        }.toMap()
        val playerPrefs = BackupPlayerPrefs(
            globalSpeed = prefs.getFloat(KEY_GLOBAL_SPEED, 1f),
            perNarrationSpeed = perNarration,
            skipSilenceLevel = prefs.getInt(KEY_SKIP_SILENCE_LEVEL, 0),
            voiceBoost = prefs.getBoolean(KEY_VOICE_BOOST, false),
            eqPreset = prefs.getInt(KEY_EQ_PRESET, 0),
            smartRewind = prefs.getBoolean(KEY_SMART_REWIND, true),
            shakeToExtend = prefs.getBoolean(KEY_SHAKE_TO_EXTEND, true),
        )
        exportPayload(db = db, releaseCache = releaseCache, playerPrefs = playerPrefs, exportedAt = nowMs())
    }

    suspend fun exportToSharedFolder(): Result<BackupExportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val root = storageFolder.currentRoot()
            if (!root.exists()) root.mkdirs()
            val payload = createBackupPayload()
            val encoded = backupJson.encodeToString(AudPlayBooksBackup.serializer(), payload)
            val target = defaultBackupFile()
            val tmp = File(root, "$BACKUP_FILENAME.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            storageFolder.notifyMediaScanner(target)
            BackupExportSummary(
                filePath = target.absolutePath,
                worksCount = payload.works.size,
                progressCount = payload.progress.size,
                bookmarksCount = payload.bookmarks.size,
                sizeBytes = target.length(),
            )
        }
    }

    suspend fun restoreFromSharedFolder(): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        val file = defaultBackupFile()
        if (!file.isFile) {
            return@withContext Result.failure(IllegalStateException("No backup found at ${file.absolutePath}"))
        }
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrElse { return@withContext Result.failure(it) }
        restoreFromJson(raw)
    }

    suspend fun restoreFromUri(uri: Uri): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("Unable to read selected backup file")
        }.getOrElse { return@withContext Result.failure(it) }
        restoreFromJson(raw)
    }

    suspend fun restoreFromJson(rawJson: String): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val backup = backupJson.decodeFromString(AudPlayBooksBackup.serializer(), rawJson)
            val summary = importPayload(db = db, releaseCache = releaseCache, backup = backup)

            val editor = context.getSharedPreferences(PLAYER_PREFS_NAME, Context.MODE_PRIVATE).edit()
            editor.putFloat(KEY_GLOBAL_SPEED, backup.playerPrefs.globalSpeed.coerceIn(0.5f, 3.0f))
            backup.playerPrefs.perNarrationSpeed.forEach { (id, spd) ->
                editor.putFloat("$KEY_SPEED_PREFIX$id", spd.coerceIn(0.5f, 3.0f))
            }
            editor.putInt(KEY_SKIP_SILENCE_LEVEL, backup.playerPrefs.skipSilenceLevel)
            editor.putBoolean(KEY_VOICE_BOOST, backup.playerPrefs.voiceBoost)
            editor.putInt(KEY_EQ_PRESET, backup.playerPrefs.eqPreset)
            editor.putBoolean(KEY_SMART_REWIND, backup.playerPrefs.smartRewind)
            editor.putBoolean(KEY_SHAKE_TO_EXTEND, backup.playerPrefs.shakeToExtend)
            editor.apply()

            summary
        }
    }

    companion object {
        const val BACKUP_FILENAME = "audplaybooks_backup.json"
        private const val PLAYER_PREFS_NAME = "audiobook_player_options"
        private const val KEY_GLOBAL_SPEED = "global_speed"
        private const val KEY_SPEED_PREFIX = "speed_"
        private const val KEY_SKIP_SILENCE_LEVEL = "skip_silence_level"
        private const val KEY_VOICE_BOOST = "voice_boost"
        private const val KEY_EQ_PRESET = "eq_preset"
        private const val KEY_SMART_REWIND = "smart_rewind"
        private const val KEY_SHAKE_TO_EXTEND = "shake_to_extend"

        internal val backupJson = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        internal suspend fun exportPayload(
            db: AudiobookDatabase,
            releaseCache: TorrentReleaseCache,
            playerPrefs: BackupPlayerPrefs = BackupPlayerPrefs(),
            exportedAt: Long = System.currentTimeMillis(),
        ): AudPlayBooksBackup {
            val q = db.audiobookQueries
            val works = q.syncableWorks().executeAsList()
            val narrations = ArrayList<BackupNarration>()
            val variants = ArrayList<BackupVariant>()

            for (work in works) {
                val workNarrations = q.narrationsByWork(work.work_id).executeAsList()
                for (n in workNarrations) {
                    narrations += BackupNarration(
                        narrationId = n.narration_id,
                        workId = n.work_id,
                        clusterFingerprint = n.cluster_fingerprint,
                        narratorsJson = n.narrators_json,
                        kind = n.kind,
                        durationMs = n.duration_ms,
                        chapterCount = n.chapter_count,
                    )
                    val navVariants = q.variantsByNarration(n.narration_id).executeAsList()
                    for (v in navVariants) {
                        variants += BackupVariant(
                            variantId = v.variant_id,
                            narrationId = v.narration_id,
                            sourceId = v.source_id,
                            sourceUrl = v.source_url,
                            durationMs = v.duration_ms,
                            chapterCount = v.chapter_count,
                            availability = v.availability,
                            infrastructure = v.infrastructure,
                            lastVerifiedAt = v.last_verified_at,
                            userPinned = v.user_pinned,
                        )
                    }
                }
            }

            val progress = q.allProgress().executeAsList().map { p ->
                BackupProgress(
                    narrationId = p.narration_id,
                    workId = p.work_id,
                    variantId = p.variant_id,
                    globalMs = p.global_ms,
                    chapterIdx = p.chapter_idx,
                    chapterOffsetMs = p.chapter_offset_ms,
                    totalMs = p.total_ms,
                    speed = p.speed,
                    finished = p.finished,
                    updatedAt = p.updated_at,
                )
            }

            val bookmarks = q.allBookmarks().executeAsList().map { b ->
                BackupBookmark(
                    id = b.id,
                    narrationId = b.narration_id,
                    globalMs = b.global_ms,
                    chapterIdx = b.chapter_idx,
                    chapterOffsetMs = b.chapter_offset_ms,
                    note = b.note,
                    createdAt = b.created_at,
                )
            }

            return AudPlayBooksBackup(
                version = 1,
                exportedAt = exportedAt,
                works = works.map { w ->
                    BackupWork(
                        workId = w.work_id,
                        clusterFingerprint = w.cluster_fingerprint,
                        collectionId = w.collection_id,
                        title = w.title,
                        titleOriginal = w.title_original,
                        authorsJson = w.authors_json,
                        seriesTitle = w.series_title,
                        seriesIndex = w.series_index,
                        description = w.description,
                        genresJson = w.genres_json,
                        language = w.language,
                        year = w.year,
                        isCollection = w.is_collection,
                        coverUrl = w.cover_url,
                        coverPaletteJson = w.cover_palette_json,
                        coverBlurhash = w.cover_blurhash,
                        selectedNarrationId = w.selected_narration_id,
                        updatedAt = w.updated_at,
                        isFavorite = w.is_favorite,
                        inLibrary = w.in_library,
                    )
                },
                narrations = narrations,
                variants = variants,
                progress = progress,
                bookmarks = bookmarks,
                torrentReleases = releaseCache.exportAll(),
                playerPrefs = playerPrefs,
            )
        }

        internal suspend fun importPayload(
            db: AudiobookDatabase,
            releaseCache: TorrentReleaseCache,
            backup: AudPlayBooksBackup,
        ): BackupRestoreSummary {
            val q = db.audiobookQueries
            var progressRestored = 0
            var bookmarksRestored = 0

            q.transaction {
                for (w in backup.works) {
                    val existing = q.workById(w.workId).executeAsOneOrNull()
                    if (existing == null || w.updatedAt > existing.updated_at) {
                        q.upsertWork(
                            Audiobook_work(
                                work_id = w.workId,
                                cluster_fingerprint = w.clusterFingerprint,
                                collection_id = w.collectionId ?: existing?.collection_id,
                                title = w.title,
                                title_original = w.titleOriginal ?: existing?.title_original,
                                authors_json = w.authorsJson,
                                series_title = w.seriesTitle ?: existing?.series_title,
                                series_index = w.seriesIndex ?: existing?.series_index,
                                description = w.description ?: existing?.description,
                                genres_json = w.genresJson,
                                language = w.language,
                                year = w.year ?: existing?.year,
                                is_collection = w.isCollection,
                                cover_url = existing?.cover_url ?: w.coverUrl,
                                cover_palette_json = w.coverPaletteJson ?: existing?.cover_palette_json,
                                cover_blurhash = w.coverBlurhash ?: existing?.cover_blurhash,
                                selected_narration_id = existing?.selected_narration_id ?: w.selectedNarrationId,
                                updated_at = maxOf(w.updatedAt, existing?.updated_at ?: 0L),
                                is_favorite = maxOf(w.isFavorite, existing?.is_favorite ?: 0L),
                                in_library = maxOf(w.inLibrary, existing?.in_library ?: 0L),
                            ),
                        )
                    } else {
                        q.upsertWork(
                            existing.copy(
                                is_favorite = maxOf(existing.is_favorite, w.isFavorite),
                                in_library = maxOf(existing.in_library, w.inLibrary),
                            ),
                        )
                    }
                }

                for (n in backup.narrations) {
                    if (q.workById(n.workId).executeAsOneOrNull() == null) continue
                    val existing = q.narrationById(n.narrationId).executeAsOneOrNull()
                    if (existing == null) {
                        q.upsertNarration(
                            Audiobook_narration(
                                narration_id = n.narrationId,
                                work_id = n.workId,
                                cluster_fingerprint = n.clusterFingerprint,
                                narrators_json = n.narratorsJson,
                                kind = n.kind,
                                duration_ms = n.durationMs,
                                chapter_count = n.chapterCount,
                            ),
                        )
                    }
                }

                for (v in backup.variants) {
                    if (q.narrationById(v.narrationId).executeAsOneOrNull() == null) continue
                    val existing = q.variantById(v.variantId).executeAsOneOrNull()
                    if (existing == null) {
                        q.upsertVariant(
                            Audiobook_variant(
                                variant_id = v.variantId,
                                narration_id = v.narrationId,
                                source_id = v.sourceId,
                                source_url = v.sourceUrl,
                                duration_ms = v.durationMs,
                                chapter_count = v.chapterCount,
                                availability = v.availability,
                                infrastructure = v.infrastructure,
                                last_verified_at = v.lastVerifiedAt,
                                user_pinned = v.userPinned,
                            ),
                        )
                    }
                }

                for (p in backup.progress) {
                    if (q.workById(p.workId).executeAsOneOrNull() == null) continue
                    if (q.narrationById(p.narrationId).executeAsOneOrNull() == null) continue
                    val existing = q.progressByNarration(p.narrationId).executeAsOneOrNull()
                    if (existing == null || p.updatedAt >= existing.updated_at) {
                        q.upsertProgress(
                            Audiobook_progress(
                                narration_id = p.narrationId,
                                work_id = p.workId,
                                variant_id = p.variantId ?: existing?.variant_id,
                                global_ms = p.globalMs,
                                chapter_idx = p.chapterIdx,
                                chapter_offset_ms = p.chapterOffsetMs,
                                total_ms = p.totalMs ?: existing?.total_ms,
                                speed = p.speed,
                                finished = p.finished,
                                updated_at = p.updatedAt,
                            ),
                        )
                        progressRestored++
                    }
                }

                for (b in backup.bookmarks) {
                    if (q.narrationById(b.narrationId).executeAsOneOrNull() == null) continue
                    q.upsertBookmark(
                        Audiobook_bookmark(
                            id = b.id,
                            narration_id = b.narrationId,
                            global_ms = b.globalMs,
                            chapter_idx = b.chapterIdx,
                            chapter_offset_ms = b.chapterOffsetMs,
                            note = b.note,
                            created_at = b.createdAt,
                        ),
                    )
                    bookmarksRestored++
                }
            }

            releaseCache.importAll(backup.torrentReleases)

            return BackupRestoreSummary(
                worksRestored = backup.works.size,
                progressRestored = progressRestored,
                bookmarksRestored = bookmarksRestored,
                torrentsRestored = backup.torrentReleases.size,
            )
        }
    }
}
