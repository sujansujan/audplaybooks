package com.example.myapplication.di

import android.content.Context
import com.example.myapplication.AppScope
import com.example.myapplication.audiobooks.AudiobookFeatureGate
import com.example.myapplication.audiobooks.catalog.BookCatalog
import com.example.myapplication.audiobooks.catalog.BookCatalogApi
import com.example.myapplication.audiobooks.catalog.BookCatalogConfig
import com.example.myapplication.audiobooks.catalog.BookIndexStore
import com.example.myapplication.audiobooks.catalog.access.CatalogAccess
import com.example.myapplication.audiobooks.catalog.access.CatalogAuthInterceptor
import com.example.myapplication.audiobooks.data.AudiobookMarkerStore
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.data.BookCoverManager
import com.example.myapplication.audiobooks.data.BookPeopleOverrides
import com.example.myapplication.audiobooks.data.BookSearchAdder
import com.example.myapplication.audiobooks.data.BooksCatalog
import com.example.myapplication.audiobooks.data.CachedShelf
import com.example.myapplication.audiobooks.data.NarrationChain
import com.example.myapplication.audiobooks.data.PendingCatalogAudio
import com.example.myapplication.data.local.AppLanguagePrefs
import com.example.myapplication.audiobooks.data.local.LocalFolderSource
import com.example.myapplication.audiobooks.data.local.LocalLibraryImporter
import com.example.myapplication.audiobooks.data.remote.Aknigi24Source
import com.example.myapplication.audiobooks.data.remote.AudiobookshelfSource
import com.example.myapplication.audiobooks.data.remote.AudioknigaOneSource
import com.example.myapplication.audiobooks.data.remote.AudioknigiFunSource
import com.example.myapplication.audiobooks.data.remote.BazaKnigSource
import com.example.myapplication.audiobooks.data.remote.InternetArchiveSource
import com.example.myapplication.audiobooks.data.remote.IpaudioWpSource
import com.example.myapplication.audiobooks.data.remote.IzibSource
import com.example.myapplication.audiobooks.data.remote.KnigavuheMetadata
import com.example.myapplication.audiobooks.data.remote.KnigavuheSource
import com.example.myapplication.audiobooks.data.remote.RealAudiobooksSource
import com.example.myapplication.audiobooks.data.remote.SlushatKnigiSource
import com.example.myapplication.audiobooks.data.remote.SubsonicSource
import com.example.myapplication.audiobooks.data.remote.YaknigaSource
import com.example.myapplication.audiobooks.data.remote.web.SourceHttp
import com.example.myapplication.audiobooks.domain.enrichment.BookAiIdentity
import com.example.myapplication.audiobooks.domain.enrichment.BookCoverFinder
import com.example.myapplication.audiobooks.domain.enrichment.BookTitleAlternatives
import com.example.myapplication.audiobooks.domain.enrichment.BookWorkEnrichment
import com.example.myapplication.audiobooks.domain.source.AudiobookSearch
import com.example.myapplication.audiobooks.domain.source.AudiobookSource
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.domain.source.OffMainSource
import com.example.myapplication.audiobooks.playback.AudiobookLauncher
import com.example.myapplication.audiobooks.playback.AudiobookStreamCache
import com.example.myapplication.audiobooks.torrent.AudioBookBaySource
import com.example.myapplication.audiobooks.torrent.AudiobooSource
import com.example.myapplication.audiobooks.torrent.PirateBaySource
import com.example.myapplication.audiobooks.torrent.RutorSource
import com.example.myapplication.audiobooks.torrent.TorrentEngine
import com.example.myapplication.audiobooks.ui.AudiobookPlayerState
import com.example.myapplication.audiobooks.ui.details.BookDetailsViewModel
import com.example.myapplication.audiobooks.ui.home.BooksHomeViewModel
import com.example.myapplication.data.local.JsonMapFileStore
import com.example.myapplication.media.source.PlaybackSourceConfigStore
import com.example.myapplication.media.source.UserAccountKind
import com.example.myapplication.network.TokenBucketRateLimiter
import com.phnem.vetro.BuildConfig
import java.io.File
import kotlinx.serialization.serializer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

val audiobookModule = module {
    single { AudiobookFeatureGate(enabled = BuildConfig.AUDIOBOOKS_ENABLED) }
    single { LocalFolderSource(get()) }
    single { TorrentEngine(androidContext()) }
    single { AudiobookStreamCache(androidContext()) }
    single { AudiobookMarkerStore(get()) }
    single { KnigavuheMetadata(get(), TokenBucketRateLimiter(maxTokens = 2.0, refillTokensPerSecond = 1.0)) }

    single {
        val http = get<OkHttpClient>()
        val accounts = get<PlaybackSourceConfigStore>()
        AudiobookshelfSource(site(http), account = { accounts.account(UserAccountKind.AUDIOBOOKSHELF) })
    }

    single(named(AUDIOBOOK_SOURCES)) {
        val http = get<OkHttpClient>()
        val accounts = get<PlaybackSourceConfigStore>()
        buildList<AudiobookSource> {
            add(SubsonicSource(site(http), account = { accounts.account(UserAccountKind.SUBSONIC) }))
            add(get<AudiobookshelfSource>())
            // RU
            add(Aknigi24Source(http, TokenBucketRateLimiter(maxTokens = 3.0, refillTokensPerSecond = 2.0)))
            add(YaknigaSource(site(http)))
            add(AudioknigaOneSource(site(http)))
            add(IzibSource(site(http)))
            add(KnigavuheSource(site(http)))
            add(BazaKnigSource(site(http)))
            add(SlushatKnigiSource(site(http)))
            add(AudioknigiFunSource(site(http)))
            // EN (+ Internet Archive)
            add(InternetArchiveSource(site(http)))
            add(RealAudiobooksSource(site(http)))
            IpaudioWpSource.SITES.forEach { (id, name, base) -> add(IpaudioWpSource(site(http), id, name, base)) }
            if (TorrentEngine.isSupported) {
                val torrents = get<TorrentEngine>()
                add(RutorSource(site(http), torrents))
                add(AudiobooSource(site(http), torrents))
                add(AudioBookBaySource(site(http), torrents))
                add(PirateBaySource(site(http), torrents))
            }
        }.map { OffMainSource(it) }
    }

    single { AudiobookSearch(get(named(AUDIOBOOK_SOURCES))) }

    single {
        CatalogAccess(
            File(androidContext().filesDir, "audiobooks"),
            get<OkHttpClient>(),
            catalogApiBase(androidContext()),
        )
    }
    single(named(CATALOG_HTTP)) {
        get<OkHttpClient>().newBuilder()
            .addInterceptor(CatalogAuthInterceptor(get(), catalogApiBase(androidContext()).toHttpUrl().host))
            .build()
    }
    single {
        BookIndexStore(
            File(androidContext().filesDir, "audiobooks/bookindex"),
            get<OkHttpClient>(named(CATALOG_HTTP)),
            catalogApiBase(androidContext()),
        )
    }
    single { BookCatalogApi(get<OkHttpClient>(named(CATALOG_HTTP)), catalogApiBase(androidContext())) }
    single { BookCatalog(get(), get(), get<AppScope>()) }

    single {
        BookSearchAdder(
            get(named(AUDIOBOOK_SOURCES)),
            get(),
            get(),
            alternatives = get(),
            catalog = get(),
            pending = JsonMapFileStore(
                File(androidContext().filesDir, "audiobooks/catalog_pending.json"),
                PendingCatalogAudio.serializer(),
                "CatalogPending",
            ),
        )
    }

    single { NarrationChain(get(), get(named(AUDIOBOOK_SOURCES)), get(), get()) }
    single { ManifestResolver(sources = get<List<AudiobookSource>>(named(AUDIOBOOK_SOURCES)) + get<LocalFolderSource>()) }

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
    single { BookWorkEnrichment(get(), get(), catalog = get()) }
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
            metadata = get(),
            search = get(),
        )
    }

    single { AudiobookPlayerState() }
    single { AudiobookLauncher(androidContext(), get(named(AUDIOBOOK_SOURCES)), get(), get(), get(), get(), get()) }
    single {
        LocalLibraryImporter(
            local = get(),
            resolver = get(),
            search = get(),
            sources = get(named(AUDIOBOOK_SOURCES)),
            repository = get(),
            coverFinder = get(),
        )
    }

    viewModel { BooksHomeViewModel(get(), get(), get(), get(), get()) }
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
            language = { AppLanguagePrefs.current(get(named("settings"))) },
        )
    }
}

internal const val AUDIOBOOK_SOURCES = "audiobook_sources"
const val CATALOG_HTTP = "catalogHttp"

private fun catalogApiBase(context: Context): String =
    (if (BuildConfig.DEBUG) File(context.filesDir, "audiobooks/api-base.txt").takeIf { it.isFile }?.readText()?.trim() else null)
        ?.takeIf { it.startsWith("http") }
        ?: BookCatalogConfig.API_V1

private fun site(http: OkHttpClient) =
    SourceHttp(http, TokenBucketRateLimiter(maxTokens = 3.0, refillTokensPerSecond = 2.0))
