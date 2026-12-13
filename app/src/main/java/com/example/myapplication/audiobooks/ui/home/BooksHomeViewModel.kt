package com.example.myapplication.audiobooks.ui.home

import android.os.SystemClock
import com.example.myapplication.utils.runSuspendCatching
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.data.AudiobookDeleter
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.data.BookCoverManager
import com.example.myapplication.audiobooks.data.BooksCatalog
import com.example.myapplication.audiobooks.data.CachedBook
import com.example.myapplication.audiobooks.data.CachedShelf
import com.example.myapplication.audiobooks.data.CatalogShelf
import com.example.myapplication.audiobooks.data.ContinueItem
import com.example.myapplication.audiobooks.data.LibraryBook
import com.example.myapplication.audiobooks.data.ListeningStatsSummary
import com.example.myapplication.audiobooks.data.OpenedBook
import com.example.myapplication.audiobooks.data.local.LocalLibraryImporter
import com.example.myapplication.audiobooks.data.local.SharedFolderSource
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.AudiobookLauncher
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Дом «Книги»: «Продолжить» из БД, витрина и полки из кэша каталога с обновлением в фоне. */
@UnstableApi
class BooksHomeViewModel(
    private val catalog: BooksCatalog,
    private val repository: AudiobookRepository,
    private val launcher: AudiobookLauncher,
    private val importer: LocalLibraryImporter,
    private val adder: com.example.myapplication.audiobooks.data.BookSearchAdder,
    private val sharedFolderSource: SharedFolderSource? = null,
    private val downloadManager: AudiobookDownloadManager? = null,
    private val deleter: AudiobookDeleter? = null,
    private val covers: BookCoverManager? = null,
    private val resolver: ManifestResolver? = null,
) : ViewModel() {

    private val _scanningShared = MutableStateFlow(false)
    val scanningShared: StateFlow<Boolean> = _scanningShared.asStateFlow()

    private val _stats = MutableStateFlow<ListeningStatsSummary?>(null)
    val stats: StateFlow<ListeningStatsSummary?> = _stats.asStateFlow()

    /** Сколько папок сейчас добавляется (0 — ничего): для строки «Добавляю…» под заголовком. */
    private val _importing = MutableStateFlow(0)
    val importing: StateFlow<Int> = _importing.asStateFlow()

    private val _importProblem = MutableStateFlow<LocalLibraryImporter.ImportResult?>(null)
    /** Часть папки не добавилась: сколько удалось и сколько нет. null — сообщать нечего. */
    val importProblem: StateFlow<LocalLibraryImporter.ImportResult?> = _importProblem.asStateFlow()

    /**
     * Библиотека пользователя (свои папки и избранное). null — ещё не прочитана: пока так, дом не
     * решает, что показывать, и не мигает витриной у того, у кого библиотека есть.
     */
    val library: StateFlow<List<LibraryBook>?> = repository.library()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val shelves: List<CatalogShelf> = catalog.shelves

    val continueItems: StateFlow<List<ContinueItem>> = repository.continueListening()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val finishedWorks: StateFlow<Set<String>> = repository.finishedWorkIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private var lastScanAtMs = 0L

    private val _content = MutableStateFlow<Map<String, CachedShelf>>(emptyMap())
    /** Ключ — `BooksCatalog.SHOWCASE_KEY` или ключ полки. */
    val content: StateFlow<Map<String, CachedShelf>> = _content.asStateFlow()

    /** Полки, которые не удалось загрузить: карточка говорит об этом и повторяет по нажатию. */
    private val _failed = MutableStateFlow<Set<String>>(emptySet())
    val failed: StateFlow<Set<String>> = _failed.asStateFlow()

    private val _weekListenedMs = MutableStateFlow(0L)
    val weekListenedMs: StateFlow<Long> = _weekListenedMs.asStateFlow()

    private val _launch = MutableStateFlow<LaunchState>(LaunchState.Idle)
    val launch: StateFlow<LaunchState> = _launch.asStateFlow()

    private val coverSemaphore = Semaphore(2)
    private var prewarmedVariant: String? = null

    init {
        viewModelScope.launch { scanSharedFolder() }
        refreshStats()
        viewModelScope.launch {
            library.collect { list ->
                if (!list.isNullOrEmpty()) {
                    ensureMissingCovers(list)
                }
            }
        }
        viewModelScope.launch {
            continueItems.collect { list ->
                val vid = list.firstOrNull()?.variantId ?: return@collect
                if (prewarmedVariant != vid.value) {
                    prewarmedVariant = vid.value
                    viewModelScope.launch(Dispatchers.IO) {
                        runSuspendCatching { resolver?.manifest(vid) }
                    }
                }
            }
        }
    }

    fun refreshStats() {
        viewModelScope.launch {
            runSuspendCatching { repository.listeningStats() }
                .onSuccess { summary ->
                    _stats.value = summary
                    _weekListenedMs.value = summary.weekMs
                }
        }
    }

    fun scanSharedFolder(force: Boolean = false) {
        if (_scanningShared.value) return
        val now = SystemClock.elapsedRealtime()
        if (!force && lastScanAtMs > 0L && now - lastScanAtMs < SCAN_DEBOUNCE_MS) return
        lastScanAtMs = now
        _scanningShared.value = true
        viewModelScope.launch {
            try {
                runSuspendCatching {
                    downloadManager?.pruneDeletedFromDisk()
                    val managed = downloadManager?.trackedLocalPaths().orEmpty()
                    sharedFolderSource?.scanAndImport(repository, managed)
                    ensureMissingCovers(library.value.orEmpty())
                }
            } finally {
                _scanningShared.value = false
            }
        }
    }

    fun deleteBook(book: LibraryBook, deleteFiles: Boolean = true) {
        viewModelScope.launch {
            runSuspendCatching {
                deleter?.deleteBook(book.workId, deleteLocalFiles = deleteFiles)
                    ?: repository.deleteWork(book.workId)
            }
        }
    }

    private fun ensureMissingCovers(books: List<LibraryBook>) {
        val mgr = covers ?: return
        val missing = books.filter { b ->
            val url = b.coverUrl
            url.isNullOrBlank() || (url.startsWith("file:", ignoreCase = true) &&
                runCatching { android.net.Uri.parse(url).path?.let(::File)?.isFile != true }.getOrDefault(true))
        }
        if (missing.isEmpty()) return
        for (book in missing) {
            viewModelScope.launch(Dispatchers.IO) {
                coverSemaphore.withPermit {
                    val dir = downloadManager?.localFolderOf(book.variantId)
                        ?: book.variantId?.let { sharedFolderSource?.folderOf(it) }
                    mgr.ensureCover(book.workId, dir)
                }
            }
        }
    }

    fun consumeImportProblem() {
        _importProblem.value = null
    }

    /** Папка из системного выбора: книги из неё — в библиотеку, с добором метаданных у источников. */
    fun importFolder(uri: android.net.Uri) {
        _importing.update { it + 1 }
        viewModelScope.launch {
            try {
                com.example.myapplication.utils.runSuspendCatching { importer.importTree(uri) }
                    .onSuccess { if (it.failed > 0) _importProblem.value = it }
                    // Папку не удалось прочитать вовсе.
                    .onFailure { _importProblem.value = LocalLibraryImporter.ImportResult(0, 0) }
            } finally {
                _importing.update { (it - 1).coerceAtLeast(0) }
            }
        }
    }

    /** Своя книга с полки: играет сразу, в полном плеере. */
    fun playLibrary(book: LibraryBook) {
        val narration = book.narrationId ?: return
        val variant = book.variantId ?: return
        if (_launch.value is LaunchState.Starting) return
        start(variant.value) { launcher.playLocal(OpenedBook(book.workId, narration, variant)) }
    }

    fun retry(key: String) = Unit

    fun play(book: CachedBook) {
        if (!book.playable || _launch.value is LaunchState.Starting) return
        start(book.key) { launcher.play(book.toSourceBook()) }
    }

    fun resume(item: ContinueItem, expand: Boolean = false) {
        val variant = item.variantId?.value ?: return
        if (_launch.value is LaunchState.Starting) return
        val variantId = com.example.myapplication.audiobooks.domain.model.VariantId(variant)
        if (variant.startsWith(com.example.myapplication.audiobooks.data.local.LocalFolderSource.PREFIX)) {
            start(variant) { launcher.playLocal(OpenedBook(item.workId, item.narrationId, variantId), expand = expand) }
            return
        }
        start(variant) {
            if (repository.localBook(variantId) != null) {
                launcher.playLocal(OpenedBook(item.workId, item.narrationId, variantId), expand = expand)
            } else {
                val source = variant.substringBefore(':')
                val key = variant.substringAfter(':')
                val book = CachedBook(source, key, item.title, item.authors, item.narrators, item.coverUrl, null, 1)
                launcher.play(book.toSourceBook(), expand = expand)
            }
        }
    }

    fun consumeLaunch() {
        if (_launch.value !is LaunchState.Starting) _launch.value = LaunchState.Idle
    }

    private fun start(key: String, block: suspend () -> AudiobookLauncher.Result) {
        _launch.value = LaunchState.Starting(key)
        viewModelScope.launch {
            _launch.value = when (runSuspendCatching { block() }.getOrNull()) {
                AudiobookLauncher.Result.Started -> LaunchState.Started
                AudiobookLauncher.Result.Restricted -> LaunchState.Restricted
                else -> LaunchState.Unavailable
            }
        }
    }

    private fun put(key: String, shelf: CachedShelf) = _content.update { it + (key to shelf) }

    sealed interface LaunchState {
        data object Idle : LaunchState
        data class Starting(val key: String) : LaunchState
        data object Started : LaunchState
        data object Restricted : LaunchState
        data object Unavailable : LaunchState
    }

    private companion object {
        const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L
        const val SCAN_DEBOUNCE_MS = 30_000L
    }
}
