package com.example.myapplication.audiobooks.data.local

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.Chapter as MediaChapter
import androidx.media3.inspector.MetadataRetriever
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.TimeUnit

data class EmbeddedChapter(
    val title: String,
    val startMs: Long,
    val durationMs: Long?,
)

/**
 * Extracts embedded chapter markers from `.m4b`, `.m4a`, and `.mp3` files via Media3
 * [MetadataRetriever] and fills missing chapter durations from consecutive chapter offsets or
 * track duration.
 */
@UnstableApi
object EmbeddedChapterReader {
    val CHAPTER_FORMATS = setOf("mp3", "m4b", "m4a", "mp4")
    val MP4_FORMATS = setOf("m4b", "m4a", "mp4")
    private const val INSPECT_TIMEOUT_SECONDS = 15L

    fun readChapters(
        context: Context,
        file: File,
        trackDurationMs: Long? = null,
    ): List<EmbeddedChapter> {
        val ext = file.extension.lowercase()
        if (ext in MP4_FORMATS) {
            val mp4Chapters = Mp4ChapterParser.parse(file)
            if (mp4Chapters.isNotEmpty()) {
                return normalizeChapters(mp4Chapters, trackDurationMs)
            }
        }
        return readChapters(context, Uri.fromFile(file), file.name, trackDurationMs)
    }

    fun readChapters(
        context: Context,
        uri: Uri,
        fileName: String,
        trackDurationMs: Long? = null,
    ): List<EmbeddedChapter> {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext !in CHAPTER_FORMATS) return emptyList()
        if (ext in MP4_FORMATS) {
            val mp4Chapters = when (uri.scheme?.lowercase()) {
                "file" -> uri.path?.let(::File)?.takeIf { it.isFile }?.let(Mp4ChapterParser::parse).orEmpty()
                "content" -> runCatching {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        FileInputStream(pfd.fileDescriptor).channel.use(Mp4ChapterParser::parse)
                    }.orEmpty()
                }.getOrDefault(emptyList())
                else -> emptyList()
            }
            if (mp4Chapters.isNotEmpty()) {
                return normalizeChapters(mp4Chapters, trackDurationMs)
            }
        }
        val raw = runCatching {
            MetadataRetriever.Builder(context, MediaItem.fromUri(uri)).build().use { retriever ->
                val groups = retriever.retrieveTrackGroups().get(INSPECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                val found = ArrayList<EmbeddedChapter>()
                for (groupIndex in 0 until groups.length) {
                    val group = groups[groupIndex]
                    for (formatIndex in 0 until group.length) {
                        val entries = group.getFormat(formatIndex)
                            .metadata
                            ?.getEntriesOfType(MediaChapter::class.java)
                            .orEmpty()
                        for (entry in entries) {
                            val start = entry.startTimeMs
                            if (start == C.TIME_UNSET || start < 0) continue
                            val end = entry.endTimeMs.takeIf { it != C.TIME_UNSET && it >= start }
                            found += EmbeddedChapter(
                                title = entry.title?.value?.takeIf { it.isNotBlank() }
                                    ?: "Chapter ${found.size + 1}",
                                startMs = start,
                                durationMs = end?.minus(start),
                            )
                        }
                    }
                }
                found
            }
        }.getOrDefault(emptyList())
        return normalizeChapters(raw, trackDurationMs)
    }

    fun inspectLocalFile(
        context: Context,
        file: File,
        fallbackDurationMs: Long? = null,
    ): Pair<Long?, List<EmbeddedChapter>> {
        var durationMs: Long? = null
        runCatching {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(file.absolutePath)
                durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
            } finally {
                mmr.release()
            }
        }
        val effectiveDuration = durationMs ?: fallbackDurationMs
        val chapters = readChapters(context, file, effectiveDuration)
        return effectiveDuration to chapters
    }

    internal fun normalizeChapters(
        raw: List<EmbeddedChapter>,
        trackDurationMs: Long?,
    ): List<EmbeddedChapter> {
        if (raw.isEmpty()) return emptyList()
        val sorted = raw
            .filter { it.startMs >= 0L }
            .sortedBy { it.startMs }
            .distinctBy { it.startMs }
        if (sorted.isEmpty()) return emptyList()
        return sorted.mapIndexed { idx, chapter ->
            val validDur = chapter.durationMs?.takeIf { it > 0L }
            val computed = validDur ?: run {
                val nextStart = sorted.getOrNull(idx + 1)?.startMs
                when {
                    nextStart != null -> (nextStart - chapter.startMs).takeIf { it > 0L }
                    trackDurationMs != null -> (trackDurationMs - chapter.startMs).takeIf { it > 0L }
                    else -> null
                }
            }
            chapter.copy(durationMs = computed)
        }
    }
}
