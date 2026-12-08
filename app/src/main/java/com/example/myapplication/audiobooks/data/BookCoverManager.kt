package com.example.myapplication.audiobooks.data

import com.example.myapplication.utils.runSuspendCatching
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Log
import com.example.myapplication.audiobooks.domain.enrichment.BookCoverFinder
import com.example.myapplication.audiobooks.domain.enrichment.CoverOption
import com.example.myapplication.audiobooks.domain.model.WorkId
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class BookCoverManager(
    private val context: Context,
    private val repository: AudiobookRepository,
    private val finder: BookCoverFinder,
) {
    sealed interface Result {
        /** Обложка заменена (адрес сайта или файл в облаке). */
        data class Changed(val coverUrl: String) : Result

        /** Импорт удался, но облако недоступно: обложка видна только на этом устройстве. */
        data class ChangedOnDevice(val coverUrl: String) : Result

        /** Других подходящих картинок нет; следующее нажатие начнёт поиск заново. */
        data object NothingNew : Result

        data object Failed : Result
    }

    /** Адреса, которые по произведению уже показывали в этом запуске: «обновить» не ходит по кругу. */
    private val shown = mutableMapOf<String, MutableSet<String>>()

    /** Другая обложка: сайты-источники, витрина Apple, Open Library и Google Books, в том числе по английским названиям. */
    suspend fun reload(workId: WorkId): Result = withContext(Dispatchers.IO) {
        val info = repository.coverInfo(workId) ?: return@withContext Result.Failed
        val seen = shown.getOrPut(workId.value) { mutableSetOf() }
        info.coverUrl?.let { seen += it }

        val candidates = runSuspendCatching { finder.candidates(info.title, info.authors) }
            .onFailure { Log.w(TAG, "cover search failed: ${it.message}") }.getOrDefault(emptyList())

        val next = pickNextCover(candidates, seen, MAX_CHECKS) { url ->
            // Негодный адрес запоминаем сразу: иначе каждое нажатие проверяло бы его заново.
            finder.isImage(url).also { if (!it) seen += url }
        }
        if (next == null) {
            // Круг пройден: следующее нажатие начнёт его заново с текущей обложки.
            seen.clear()
            return@withContext Result.NothingNew
        }
        seen += next
        repository.setCover(workId, next)
        release(info.coverUrl)
        Result.Changed(next)
    }

    /**
     * Обложки для ручного выбора: то, что подошло по названию, результаты по запросу пользователя
     * ([query] — можно вписать английское название) и другие книги автора.
     */
    suspend fun options(workId: WorkId, query: String? = null): List<CoverOption> = withContext(Dispatchers.IO) {
        val info = repository.coverInfo(workId) ?: return@withContext emptyList()
        runSuspendCatching { finder.options(info.title, info.authors, query) }
            .onFailure { Log.w(TAG, "cover options failed: ${it.message}") }
            .getOrDefault(emptyList())
    }

    /** Выбранная из списка обложка: проверяем, что адрес открывается, и записываем. */
    suspend fun choose(workId: WorkId, url: String): Result = withContext(Dispatchers.IO) {
        val previous = repository.coverInfo(workId)?.coverUrl
        if (url == previous) return@withContext Result.Changed(url)
        if (!finder.isImage(url)) return@withContext Result.Failed
        repository.setCover(workId, url)
        release(previous, keep = url)
        Result.Changed(url)
    }

    /** Обложка из файла пользователя: сжатие, загрузка в облако, запись в `cover_url`. */
    suspend fun import(workId: WorkId, source: Uri): Result = withContext(Dispatchers.IO) {
        val raw = runCatching { context.contentResolver.openInputStream(source)?.use { it.readAtMost(MAX_IMPORT_BYTES) } }
            .onFailure { Log.w(TAG, "cover read failed: ${it.message}") }
            .getOrNull()
        if (raw == null || raw.isEmpty() || !looksLikeImage(raw)) {
            return@withContext Result.Failed
        }
        val previous = repository.coverInfo(workId)?.coverUrl
        val webp = encodeWebp(raw) ?: return@withContext Result.Failed
        val file = File(context.filesDir, "$LOCAL_DIR/${workId.value}-${System.currentTimeMillis()}.webp")
        val saved = runCatching { file.parentFile?.mkdirs(); file.writeBytes(webp) }.isSuccess
        if (!saved) return@withContext Result.Failed
        val url = Uri.fromFile(file).toString()
        repository.setCover(workId, url)
        release(previous, keep = url)
        Result.ChangedOnDevice(url)
    }

    private fun encodeWebp(raw: ByteArray): ByteArray? = runCatching {
        val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return null
        try {
            val out = ByteArrayOutputStream()
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            bitmap.compress(format, 85, out)
            out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }.getOrNull()

    private suspend fun release(previous: String?, keep: String? = null) {
        if (previous == null || previous == keep) return
        if (previous.startsWith("file:")) {
            runCatching {
                val file = File(requireNotNull(Uri.parse(previous).path))
                if (file.parentFile?.name == File(LOCAL_DIR).name) file.delete()
            }
        }
    }

    private fun looksLikeImage(bytes: ByteArray): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    private companion object {
        const val TAG = "BookCover"
        const val CLOUD_PREFIX = "collection-attachment://"
        const val LOCAL_DIR = "audiobooks/covers"
        const val MAX_IMPORT_BYTES = 25 * 1024 * 1024

        /** Сколько адресов проверяем за одно нажатие: каждый — сетевой запрос. */
        const val MAX_CHECKS = 8
    }
}

/** Чистая часть выбора «другой обложки»: порядок кандидатов сохраняется, повторы и увиденное пропускаются. */
internal suspend fun pickNextCover(
    candidates: List<String>,
    seen: Set<String>,
    maxChecks: Int,
    usable: suspend (String) -> Boolean,
): String? {
    var checks = 0
    for (url in candidates.distinct()) {
        if (url in seen || !(url.startsWith("http://") || url.startsWith("https://"))) continue
        if (checks++ >= maxChecks) return null
        if (usable(url)) return url
    }
    return null
}
