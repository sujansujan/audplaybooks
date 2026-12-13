package com.example.myapplication.di

import com.example.myapplication.audiobooks.AudiobookFeatureGate
import com.example.myapplication.audiobooks.data.AudiobookBackupManager
import com.example.myapplication.audiobooks.data.AudiobookDeleter
import com.example.myapplication.audiobooks.data.AudiobookMarkerStore
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.data.PositionHistoryStore
import com.example.myapplication.audiobooks.data.BookCoverManager
import com.example.myapplication.audiobooks.data.BookPeopleOverrides
import com.example.myapplication.audiobooks.data.BookSearchAdder
import com.example.myapplication.audiobooks.data.BooksCatalog
import com.example.myapplication.audiobooks.data.CachedShelf
import com.example.myapplication.audiobooks.data.NarrationChain
import com.example.myapplication.audiobooks.data.local.AudiobookStorageFolder
import com.example.myapplication.audiobooks.data.local.EmbeddedChapterReader
import com.example.myapplication.audiobooks.data.local.LocalFolderSource
import com.example.myapplication.audiobooks.data.local.LocalLibraryImporter
import com.example.myapplication.audiobooks.data.local.ManifestDiskCache
import com.example.myapplication.audiobooks.data.local.SharedFolderSource
import com.example.myapplication.audiobooks.data.remote.InternetArchiveSource
import com.example.myapplication.audiobooks.data.remote.IpaudioWpSource
import com.example.myapplication.audiobooks.data.remote.RealAudiobooksSource
import com.example.myapplication.audiobooks.data.remote.web.SourceHttp
import com.example.myapplication.audiobooks.domain.enrichment.BookAiIdentity
import com.example.myapplication.audiobooks.domain.enrichment.BookCoverFinder
import com.example.myapplication.audiobooks.domain.enrichment.BookTitleAlternatives
import com.example.myapplication.audiobooks.domain.enrichment.BookWorkEnrichment
import com.example.myapplication.audiobooks.domain.source.AudiobookSearch
import com.example.myapplication.audiobooks.domain.source.AudiobookSource
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.domain.source.OffMainSource
import com.example.myapplication.audiobooks.integration.NocturneBridgePrefs
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.AudiobookLauncher
import com.example.myapplication.audiobooks.playback.NetworkState
import com.example.myapplication.audiobooks.torrent.AudioBookBaySource
import com.example.myapplication.audiobooks.torrent.MagnetTorrentSource
import com.example.myapplication.audiobooks.torrent.PirateBaySource
import com.example.myapplication.audiobooks.torrent.TorrentEngine
import com.example.myapplication.audiobooks.torrent.TorrentReleaseCache
import com.example.myapplication.audiobooks.ui.AudiobookPlayerState
import com.example.myapplication.audiobooks.ui.details.BookDetailsViewModel
import com.example.myapplication.audiobooks.ui.home.BooksHomeViewModel
import com.example.myapplication.data.local.JsonMapFileStore
import com.example.myapplication.network.TokenBucketRateLimiter
import com.phnem.vetro.BuildConfig
import java.io.File
import kotlinx.serialization.serializer
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

val audiobookModule = module {
    single { AudiobookFeatureGate(enabled = BuildConfig.AUDIOBOOKS_ENABLED) }
    single { LocalFolderSource(get()) }
    single { AudiobookStorageFolder(androidContext()) }
    single { SharedFolderSource(androidContext(), get()) }
    single {
        val ctx = androidContext()
        TorrentEngine(ctx, isWifi = { NetworkState.isUnmeteredWifi(ctx) }, storageFolder = get())
    }
    single { AudiobookMarkerStore(get()) }
    single { PositionHistoryStore(androidContext()) }
    single { TorrentReleaseCache(androidContext()) }
    single { NocturneBridgePrefs(androidContext()) }
    single { AudiobookBackupManager(androidContext(), get(), get(), get()) }
    single {
        val ctx = androidContext()
        val inspector = { file: File, fallbackMs: Long? ->
            EmbeddedChapterReader.inspectLocalFile(ctx, file, fallbackMs)
        }
        MagnetTorrentSource(site(get()), get(), get(), localAudioInspector = inspector)
    }

    single(named(AUDIOBOOK_SOURCES)) {
        val ctx = androidContext()
        val http = get<OkHttpClient>()
        val releases = get<TorrentReleaseCache>()
        val nocturnePrefs = get<NocturneBridgePrefs>()
        val inspector = { file: File, fallbackMs: Long? ->
            EmbeddedChapterReader.inspectLocalFile(ctx, file, fallbackMs)
        }
        buildList<AudiobookSource> {
            // AudioBookBay is #1 priority; if it fails or has no match, fallback to other English sources.
            if (TorrentEngine.isSupported) {
                add(
                    AudioBookBaySource(
                        abbSite(http),
                        get<TorrentEngine>(),
                        releases,
                        baseUrls = { nocturnePrefs.activeAbbMirrors() },
                        localAudioInspector = inspector,
                    ),
                )
                add(get<MagnetTorrentSource>())
                add(PirateBaySource(site(http), get<TorrentEngine>(), releases, localAudioInspector = inspector))
            }
            add(RealAudiobooksSource(site(http)))
            IpaudioWpSource.SITES.forEach { (id, name, base) -> add(IpaudioWpSource(site(http), id, name, base)) }
            add(InternetArchiveSource(site(http)))
            add(get<SharedFolderSource>())
        }.map { OffMainSource(it) }
    }

    single { AudiobookSearch(get(named(AUDIOBOOK_SOURCES))) }

    single {
        BookSearchAdder(
            sources = get(named(AUDIOBOOK_SOURCES)),
            search = get(),
            repository = get(),
            alternatives = get(),
            magnetSource = get(),
        )
    }

    single { NarrationChain(get(), get(named(AUDIOBOOK_SOURCES)), get(), get()) }
    single { ManifestDiskCache(androidContext()) }
    single {
        ManifestResolver(
            sources = get<List<AudiobookSource>>(named(AUDIOBOOK_SOURCES)) + get<LocalFolderSource>(),
            diskCache = get(),
        )
    }

    single {
        BookPeopleOverrides(
            JsonMapFileStore(
                File(androidContext().filesDir, "audiobooks/people.json"),
                serializer<List<String>>(),
                "BookPeople",
            ),
        )
    }
    single { AudiobookRepository(get(), get()) }
    single { BookCoverManager(androidContext(), get(), get()) }

    single { BookAiIdentity(ask = null) }
    single { BookTitleAlternatives(get(), get(), get()) }
    single { BookWorkEnrichment(get(), get()) }
    single {
        BookCoverFinder(
            search = get(),
            openLibrary = get(),
            googleBooks = get(),
            itunes = get(),
            alternatives = get(),
            client = get<OkHttpClient>(),
            wikidata = get(),
            identity = get(),
        )
    }

    single {
        BooksCatalog(
            sources = get(named(AUDIOBOOK_SOURCES)),
            store = JsonMapFileStore(
                File(androidContext().filesDir, "audiobooks/catalog.json"),
                CachedShelf.serializer(),
                "BooksCatalog",
            ),
            search = get(),
        )
    }

    single { AudiobookPlayerState() }
    single {
        val ctx = androidContext()
        AudiobookDownloadManager(ctx, get(), get(), get(), get(), get(), get(), isWifi = { NetworkState.isUnmeteredWifi(ctx) }, covers = get())
    }
    single { AudiobookLauncher(androidContext(), get(named(AUDIOBOOK_SOURCES)), get(), get(), get(), get(), get(), downloadManager = get()) }
    single { LocalLibraryImporter(get(), get(), get(), get(named(AUDIOBOOK_SOURCES)), get(), get()) }
    single { AudiobookDeleter(get(), get(), get(), get(), get(), get()) }

    viewModel { BooksHomeViewModel(get(), get(), get(), get(), get(), sharedFolderSource = get(), downloadManager = get(), deleter = get(), covers = get(), resolver = get()) }
    viewModel { (source: String, key: String, title: String) ->
        BookDetailsViewModel(
            source,
            key,
            title,
            get(named(AUDIOBOOK_SOURCES)),
            get(),
            get(),
            get(),
            workEnrichment = get(),
            coverFinder = get(),
            covers = get(),
            resolver = get(),
            downloadManager = get(),
            nocturnePrefs = get(),
            markerStore = get(),
            deleter = get(),
            language = { com.example.myapplication.network.AppLanguage.EN },
        )
    }
}

internal const val AUDIOBOOK_SOURCES = "audiobook_sources"

private fun site(http: OkHttpClient) =
    SourceHttp(http, TokenBucketRateLimiter(maxTokens = 3.0, refillTokensPerSecond = 2.0))

private fun abbSite(http: OkHttpClient) =
    SourceHttp(http, TokenBucketRateLimiter(maxTokens = 1.0, refillTokensPerSecond = 0.25))
