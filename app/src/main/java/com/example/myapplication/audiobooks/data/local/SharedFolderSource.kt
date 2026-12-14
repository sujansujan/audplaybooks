package com.example.myapplication.audiobooks.data.local

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.domain.model.AudioTrack
import com.example.myapplication.audiobooks.domain.model.Chapter
import com.example.myapplication.audiobooks.domain.model.MediaManifest
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.source.AudiobookSource
import com.example.myapplication.audiobooks.domain.source.BookLanguage
import com.example.myapplication.audiobooks.domain.source.FailureKind
import com.example.myapplication.audiobooks.domain.source.NaturalAudioOrder
import com.example.myapplication.audiobooks.domain.source.SourceBook
import com.example.myapplication.audiobooks.domain.source.SourceBookDetails
import com.example.myapplication.audiobooks.domain.source.SourceBookRef
import com.example.myapplication.audiobooks.domain.source.SourceId
import com.example.myapplication.audiobooks.domain.source.SourceResult
import com.example.myapplication.audiobooks.torrent.TorrentFiles
import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer

/**
 * Discovers and serves external audiobook folders placed directly inside [AudiobookStorageFolder]
 * (outside books managed by AudPlayBooks downloads) so users can drop folders from a PC or another
 * app and play them seamlessly.
 */
@UnstableApi
class SharedFolderSource(
    context: Context,
    private val storageFolder: AudiobookStorageFolder,
) : AudiobookSource {
    private val appContext = context.applicationContext
    data class ScanResult(val imported: Int, val removed: Int)

    override val id = SourceId(SOURCE_ID)
    override val displayName = "Shared Folder"
    override val languages = setOf(BookLanguage.EN)
    override val infrastructureGroup = "local_shared"

    private val indexStore = JsonMapFileStore(
        File(context.filesDir, "audiobooks/shared_folder_index.json"),
        String.serializer(),
        "SharedFolderIndex",
    )

    override suspend fun search(query: String, page: Int): SourceResult<List<SourceBook>> =
        SourceResult.Ok(emptyList())

    override suspend fun details(ref: SourceBookRef): SourceResult<SourceBookDetails> = withContext(Dispatchers.IO) {
        indexStore.ensureLoaded()
        val dirPath = indexStore[ref.key] ?: return@withContext SourceResult.Failed(FailureKind.PARSE)
        val dir = File(dirPath).takeIf { it.isDirectory } ?: return@withContext SourceResult.Failed(FailureKind.PARSE)
        val files = collectAudioFiles(dir)
        if (files.isEmpty()) return@withContext SourceResult.Failed(FailureKind.PARSE)
        val meta = readBookMetadata(dir, files)
        val durationsSec = meta.chapters.map { c -> c.durationMs?.div(1000L) }
        val totalSec = meta.tracks.sumOf { it.durationMs ?: 0L }.takeIf { it > 0L }?.div(1000L)
        SourceResult.Ok(
            SourceBookDetails(
                book = SourceBook(
                    ref = ref,
                    title = meta.title,
                    authors = meta.authors,
                    narrators = meta.narrators,
                    coverUrl = meta.coverUrl,
                    durationSec = totalSec,
                ),
                description = "Imported from ${dir.absolutePath}",
                chapterDurationsSec = durationsSec,
            ),
        )
    }

    override fun supports(variant: VariantId): Boolean = variant.value.startsWith("$SOURCE_ID:")

    override suspend fun refresh(variant: VariantId): MediaManifest = withContext(Dispatchers.IO) {
        val key = variant.value.removePrefix("$SOURCE_ID:")
        indexStore.ensureLoaded()
        val path = indexStore[key] ?: throw FileNotFoundException("Shared folder entry missing for $key")
        val dir = File(path).takeIf { it.isDirectory }
            ?: throw FileNotFoundException("Shared folder removed: $path")
        val files = collectAudioFiles(dir)
        if (files.isEmpty()) throw FileNotFoundException("No playable audio files in $path")
        val meta = readBookMetadata(dir, files)
        MediaManifest(variant, meta.tracks, meta.chapters, System.currentTimeMillis(), null)
    }

    suspend fun folderOf(variantId: VariantId): File? = withContext(Dispatchers.IO) {
        if (!supports(variantId)) return@withContext null
        val key = variantId.value.removePrefix("$SOURCE_ID:")
        indexStore.ensureLoaded()
        indexStore[key]?.let(::File)?.takeIf { it.isDirectory }
    }

    suspend fun deleteFolder(variantId: VariantId): Boolean = withContext(Dispatchers.IO) {
        val key = variantId.value.removePrefix("$SOURCE_ID:")
        if (key == variantId.value) return@withContext false
        indexStore.ensureLoaded()
        val path = indexStore[key]
        indexStore.update { it - key }
        val deleted = path?.let { p -> runCatching { File(p).deleteRecursively() }.getOrDefault(false) } ?: false
        storageFolder.refreshState()
        deleted
    }

    suspend fun scanAndImport(
        repository: AudiobookRepository,
        managedFolderPaths: Set<String>,
    ): ScanResult = withContext(Dispatchers.IO) {
        storageFolder.refreshState()
        indexStore.ensureLoaded()

        var removed = 0
        val existingEntries = repository.variantsOfSource(SOURCE_ID)
        for ((variantId, workId) in existingEntries) {
            val key = variantId.value.removePrefix("$SOURCE_ID:")
            val path = indexStore[key]
            val dir = path?.let(::File)
            val missing = dir == null || !dir.isDirectory || collectAudioFiles(dir).isEmpty()
            if (missing) {
                indexStore.update { it - key }
                repository.deleteWork(workId)
                removed++
            }
        }
        val staleKeys = indexStore.value.entries
            .filter { (_, path) ->
                val dir = File(path)
                !dir.isDirectory || collectAudioFiles(dir).isEmpty()
            }
            .map { it.key }
        if (staleKeys.isNotEmpty()) {
            indexStore.update { it - staleKeys.toSet() }
        }

        val root = storageFolder.currentRoot()
        if (!root.isDirectory) return@withContext ScanResult(imported = 0, removed = removed)

        val managedCanonical = managedFolderPaths.mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }.toSet()
        val candidateDirs = root.listFiles()?.filter { it.isDirectory }?.sortedWith(compareBy(NaturalAudioOrder) { it.name }).orEmpty()

        var imported = 0
        val pendingIndexUpdates = mutableMapOf<String, String>()
        for (dir in candidateDirs) {
            val canon = runCatching { dir.canonicalPath }.getOrNull() ?: dir.absolutePath
            if (canon in managedCanonical) continue
            val key = sha1(canon)
            val variantId = VariantId("$SOURCE_ID:$key")
            if (indexStore[key] == canon && repository.localBook(variantId) != null) continue
            val files = collectAudioFiles(dir)
            if (files.isEmpty()) continue
            pendingIndexUpdates[key] = canon
            if (repository.localBook(variantId) != null) continue

            val meta = readBookMetadata(dir, files)
            val totalSec = meta.tracks.sumOf { it.durationMs ?: 0L }.takeIf { it > 0L }?.div(1000L)
            val details = SourceBookDetails(
                book = SourceBook(
                    ref = SourceBookRef(id, key),
                    title = meta.title,
                    authors = meta.authors,
                    narrators = meta.narrators,
                    coverUrl = meta.coverUrl,
                    durationSec = totalSec,
                ),
                description = "Imported from ${dir.absolutePath}",
                chapterDurationsSec = meta.chapters.map { it.durationMs?.div(1000L) },
            )
            val opened = repository.saveOpened(this@SharedFolderSource, details)
            repository.setInLibrary(opened.workId, true)
            imported++
        }
        if (pendingIndexUpdates.isNotEmpty()) {
            indexStore.update { it + pendingIndexUpdates }
        }
        ScanResult(imported = imported, removed = removed)
    }

    private fun collectAudioFiles(dir: File): List<File> =
        dir.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".part", ignoreCase = true) && TorrentFiles.isAudio(it.name) && it.length() > 0L }
            .sortedWith(compareBy(NaturalAudioOrder) { it.relativeTo(dir).path })
            .toList()

    private data class FolderBookMeta(
        val title: String,
        val authors: List<String>,
        val narrators: List<String>,
        val coverUrl: String?,
        val tracks: List<AudioTrack>,
        val chapters: List<Chapter>,
    )

    private fun readBookMetadata(dir: File, files: List<File>): FolderBookMeta {
        val tracks = ArrayList<AudioTrack>(files.size)
        val chapters = ArrayList<Chapter>(files.size)
        var albumTitle: String? = null
        var authorTag: String? = null
        var startMs: Long? = 0L

        for ((idx, file) in files.withIndex()) {
            var durMs: Long? = null
            var trackTitle: String? = null
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(file.absolutePath)
                durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0L }
                trackTitle = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()?.takeIf { it.isNotEmpty() }
                if (albumTitle == null) {
                    albumTitle = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()?.takeIf { it.isNotEmpty() }
                }
                if (authorTag == null) {
                    authorTag = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                        ?: mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
                        ?.trim()?.takeIf { it.isNotEmpty() }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { mmr.release() }
            }

            tracks += AudioTrack(
                index = idx,
                url = Uri.fromFile(file).toString(),
                mimeType = TorrentFiles.mimeOf(file.name),
                durationMs = durMs,
                sizeBytes = file.length(),
            )
            val currentStart = startMs
            if (currentStart != null) {
                val probeEmbedded = files.size == 1 || file.extension.lowercase() in EmbeddedChapterReader.MP4_FORMATS
                val embedded = if (probeEmbedded) EmbeddedChapterReader.readChapters(appContext, file, durMs) else emptyList()
                if (embedded.isEmpty()) {
                    val label = trackTitle ?: file.nameWithoutExtension
                    chapters += Chapter(chapters.size, label, currentStart, durMs)
                } else {
                    for (ch in embedded) {
                        chapters += Chapter(chapters.size, ch.title, currentStart + ch.startMs, ch.durationMs)
                    }
                }
            }
            startMs = if (currentStart != null && durMs != null) currentStart + durMs else null
        }

        val images = dir.listFiles()?.filter {
            it.isFile && it.extension.lowercase() in COVER_EXTENSIONS
        }.orEmpty()
        val coverFile = images.firstOrNull { it.name.lowercase() in COVER_FILE_NAMES }
            ?: images.singleOrNull()
        val resolvedCover = coverFile?.let { Uri.fromFile(it).toString() }
            ?: extractEmbeddedCover(dir, files)
        return FolderBookMeta(
            title = albumTitle ?: dir.name,
            authors = listOfNotNull(authorTag),
            narrators = emptyList(),
            coverUrl = resolvedCover,
            tracks = tracks,
            chapters = chapters,
        )
    }

    private fun extractEmbeddedCover(dir: File, files: List<File>): String? {
        val coverDir = File(appContext.filesDir, "audiobooks/covers").apply { mkdirs() }
        val cached = File(coverDir, "shared-${sha1(dir.absolutePath)}.img")
        if (cached.isFile && cached.length() > 0L) return Uri.fromFile(cached).toString()
        val picture = files.take(3).firstNotNullOfOrNull { audio ->
            runCatching {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(audio.absolutePath)
                    mmr.embeddedPicture?.takeIf { it.size in 1..MAX_EMBEDDED_ART_BYTES }
                } finally {
                    runCatching { mmr.release() }
                }
            }.getOrNull()
        } ?: return null
        return runCatching {
            cached.writeBytes(picture)
            Uri.fromFile(cached).toString()
        }.getOrNull()
    }

    private fun sha1(input: String): String =
        MessageDigest.getInstance("SHA-1")
            .digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val SOURCE_ID = "shared-dir"
        private const val MAX_EMBEDDED_ART_BYTES = 8 * 1024 * 1024
        private val COVER_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
        private val COVER_FILE_NAMES = setOf("cover.jpg", "cover.jpeg", "cover.png", "folder.jpg", "folder.png")
    }
}
