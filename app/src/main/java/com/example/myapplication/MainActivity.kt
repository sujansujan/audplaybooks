package com.example.myapplication

import android.content.Intent
import android.graphics.Color as AndroidGraphicsColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.integration.NocturneAutoDownloadService
import com.example.myapplication.audiobooks.integration.NocturneBridgePrefs
import com.example.myapplication.audiobooks.integration.NocturneContentProviderSync
import com.example.myapplication.audiobooks.integration.NocturneDownloadWorker
import com.example.myapplication.audiobooks.integration.NocturnePeriodicSyncWorker
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.DownloadStatus
import com.example.myapplication.audiobooks.playback.NetworkState
import com.example.myapplication.audiobooks.ui.AudiobookPlayerHost
import com.example.myapplication.audiobooks.ui.AudiobookPlayerState
import com.example.myapplication.audiobooks.ui.AudiobookSettingsSheet
import com.example.myapplication.audiobooks.ui.BookSearchOverlay
import com.example.myapplication.audiobooks.ui.DownloadsScreen
import com.example.myapplication.audiobooks.ui.MiniPlayerClearance
import com.example.myapplication.audiobooks.ui.details.BookDetailsScreen
import com.example.myapplication.data.local.AppTheme
import com.example.myapplication.data.local.AppThemePrefs
import com.example.myapplication.network.AppLanguage
import com.example.myapplication.ui.shared.LocalAdaptiveGlassEnabled
import com.example.myapplication.ui.shared.LocalFullBleedCards
import com.example.myapplication.ui.shared.LocalModernUi
import com.example.myapplication.ui.shared.back.LocalExteraBackEnabled
import com.example.myapplication.ui.shared.back.ProvideExteraBack
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.mininotif.MiniNotifHost
import com.example.myapplication.ui.shared.theme.AlucardBackgroundDeep
import com.example.myapplication.ui.shared.theme.DraculaBackgroundDeep
import com.example.myapplication.ui.shared.theme.OneUiTheme
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.iosOverscrollFactory
import com.example.myapplication.ui.workspace.BooksScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.compose.koinInject
import org.koin.core.qualifier.named

private data class BookRoute(
    val source: String,
    val key: String,
    val title: String,
    val cover: String?,
)

private enum class HomeTab {
    LIBRARY,
    SEARCH,
    DOWNLOADS,
}

@UnstableApi
class MainActivity : FragmentActivity() {
    private val settingsStore: DataStore<Preferences> by inject(named("settings"))
    private val nocturnePrefs: NocturneBridgePrefs by inject()
    private val audiobookRepository: AudiobookRepository by inject()
    private val downloadManager: AudiobookDownloadManager by inject()
    private val pendingOpenRoute = MutableStateFlow<BookRoute?>(null)
    private val requestedTab = MutableStateFlow<HomeTab?>(null)
    private var lastNocturnePullAtMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                AndroidGraphicsColor.TRANSPARENT,
                AndroidGraphicsColor.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.auto(
                AndroidGraphicsColor.TRANSPARENT,
                AndroidGraphicsColor.TRANSPARENT,
            ),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        handleIncomingIntent(intent)

        setContent {
            val isSystemDark = isSystemInDarkTheme()
            val language = AppLanguage.EN
            val theme by remember { AppThemePrefs.flow(settingsStore) }
                .collectAsStateWithLifecycle(initialValue = AppTheme.SYSTEM)

            val useDarkTheme = when (theme) {
                AppTheme.LIGHT -> false
                AppTheme.DARK -> true
                AppTheme.SYSTEM -> isSystemDark
            }

            OneUiTheme(darkTheme = useDarkTheme) {
                val view = LocalView.current
                SideEffect {
                    val window = (view.context as? ComponentActivity)?.window ?: return@SideEffect
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = !useDarkTheme
                        isAppearanceLightNavigationBars = !useDarkTheme
                    }
                }

                val overscrollFactory = remember { iosOverscrollFactory(this@MainActivity) }
                val playerState: AudiobookPlayerState = koinInject()
                val downloadManager: AudiobookDownloadManager = koinInject()
                val downloadsMap by downloadManager.downloads.collectAsStateWithLifecycle()
                val activeDownloads = remember(downloadsMap) {
                    AudiobookDownloadManager.deduplicateStates(downloadsMap.values) { id -> downloadManager.hashOf(id) }
                        .count {
                            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.CONNECTING
                        }
                }

                val bookStack = remember { mutableStateListOf<BookRoute>() }
                var selectedTab by remember { mutableStateOf(HomeTab.LIBRARY) }
                val settingsVisible = remember { MutableTransitionState(false) }

                val openRoute by pendingOpenRoute.collectAsStateWithLifecycle()
                LaunchedEffect(openRoute) {
                    openRoute?.let { route ->
                        bookStack += route
                        pendingOpenRoute.value = null
                    }
                }

                val nextTab by requestedTab.collectAsStateWithLifecycle()
                LaunchedEffect(nextTab) {
                    nextTab?.let { tab ->
                        selectedTab = tab
                        requestedTab.value = null
                    }
                }

                BackHandler(enabled = bookStack.isNotEmpty() || selectedTab != HomeTab.LIBRARY) {
                    if (bookStack.isNotEmpty()) {
                        bookStack.removeAt(bookStack.lastIndex)
                    } else if (selectedTab != HomeTab.LIBRARY) {
                        selectedTab = HomeTab.LIBRARY
                    }
                }

                CompositionLocalProvider(
                    LocalAdaptiveGlassEnabled provides false,
                    LocalModernUi provides true,
                    LocalFullBleedCards provides false,
                    LocalExteraBackEnabled provides false,
                    LocalOverscrollFactory provides overscrollFactory,
                ) {
                    ProvideExteraBack(enabled = false) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                            contentColor = MaterialTheme.colorScheme.onBackground,
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                val bottomInset = if (playerState.book != null) 88.dp else 16.dp
                                val density = LocalDensity.current
                                val navBottomPx = WindowInsets.navigationBars.getBottom(density)
                                val showBottomBar = bookStack.isEmpty()
                                DisposableEffect(showBottomBar) {
                                    if (!showBottomBar) MiniPlayerClearance.clear("main_nav")
                                    onDispose { MiniPlayerClearance.clear("main_nav") }
                                }

                                Column(Modifier.fillMaxSize()) {
                                    Box(Modifier.weight(1f)) {
                                        when (selectedTab) {
                                            HomeTab.LIBRARY -> BooksScreen(
                                                language = language,
                                                bottomInset = bottomInset,
                                                onOpenBook = { source, key, title, cover ->
                                                    bookStack += BookRoute(source, key, title, cover)
                                                },
                                                onOpenSearch = { selectedTab = HomeTab.SEARCH },
                                                onOpenSettings = { settingsVisible.targetState = true },
                                            )
                                            HomeTab.SEARCH -> BookSearchOverlay(
                                                language = language,
                                                showBackButton = false,
                                                onClose = { selectedTab = HomeTab.LIBRARY },
                                                onOpenBook = { sourceBook ->
                                                    bookStack += BookRoute(
                                                        source = sourceBook.ref.source.value,
                                                        key = sourceBook.ref.key,
                                                        title = sourceBook.title,
                                                        cover = sourceBook.coverUrl,
                                                    )
                                                },
                                            )
                                            HomeTab.DOWNLOADS -> DownloadsScreen(
                                                bottomInset = bottomInset,
                                                onOpenBook = { source, key, title, cover ->
                                                    bookStack += BookRoute(source, key, title, cover)
                                                },
                                                onOpenSearch = { selectedTab = HomeTab.SEARCH },
                                                onOpenSettings = { settingsVisible.targetState = true },
                                            )
                                        }
                                    }

                                    if (showBottomBar) {
                                        NavigationBar(
                                            containerColor = if (useDarkTheme) DraculaBackgroundDeep else AlucardBackgroundDeep,
                                            tonalElevation = 0.dp,
                                            modifier = Modifier.onSizeChanged { size ->
                                                val barOnlyPx = (size.height - navBottomPx).coerceAtLeast(0)
                                                MiniPlayerClearance.set("main_nav", with(density) { barOnlyPx.toDp() })
                                            },
                                        ) {
                                            val primary = MaterialTheme.colorScheme.primary
                                            val onPrimary = MaterialTheme.colorScheme.onPrimary
                                            val muted = MaterialTheme.colorScheme.onSurfaceVariant
                                            val itemColors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = primary,
                                                selectedTextColor = primary,
                                                unselectedIconColor = muted,
                                                unselectedTextColor = muted,
                                                indicatorColor = primary.copy(alpha = 0.18f),
                                            )
                                            NavigationBarItem(
                                                selected = selectedTab == HomeTab.LIBRARY,
                                                onClick = { selectedTab = HomeTab.LIBRARY },
                                                icon = { Icon(Icons.Rounded.LibraryMusic, contentDescription = "Library") },
                                                label = { Text("Library", fontFamily = SnProFamily) },
                                                colors = itemColors,
                                            )
                                            NavigationBarItem(
                                                selected = selectedTab == HomeTab.SEARCH,
                                                onClick = { selectedTab = HomeTab.SEARCH },
                                                icon = { Icon(Icons.Rounded.Search, contentDescription = "Search") },
                                                label = { Text("Search", fontFamily = SnProFamily) },
                                                colors = itemColors,
                                            )
                                            NavigationBarItem(
                                                selected = selectedTab == HomeTab.DOWNLOADS,
                                                onClick = { selectedTab = HomeTab.DOWNLOADS },
                                                icon = {
                                                    BadgedBox(
                                                        badge = {
                                                            if (activeDownloads > 0) {
                                                                Badge(containerColor = primary, contentColor = onPrimary) {
                                                                    Text("$activeDownloads")
                                                                }
                                                            }
                                                        },
                                                    ) {
                                                        Icon(Icons.Rounded.Download, contentDescription = "Downloads")
                                                    }
                                                },
                                                label = { Text("Downloads", fontFamily = SnProFamily) },
                                                colors = itemColors,
                                            )
                                        }
                                    }
                                }

                                bookStack.lastOrNull()?.let { route ->
                                    BookDetailsScreen(
                                        source = route.source,
                                        key = route.key,
                                        title = route.title,
                                        cover = route.cover,
                                        language = language,
                                        onBack = {
                                            if (bookStack.isNotEmpty()) bookStack.removeAt(bookStack.lastIndex)
                                        },
                                        onOpenBook = { nextBook ->
                                            bookStack += BookRoute(
                                                source = nextBook.ref.source.value,
                                                key = nextBook.ref.key,
                                                title = nextBook.title,
                                                cover = nextBook.coverUrl,
                                            )
                                        },
                                    )
                                }

                                AudiobookPlayerHost(language = language)

                                if (settingsVisible.currentState || settingsVisible.targetState) {
                                    AudiobookSettingsSheet(
                                        visible = settingsVisible,
                                        language = language,
                                        theme = theme,
                                        onDismiss = { settingsVisible.targetState = false },
                                    )
                                }

                                MiniNotifHost()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        NocturnePeriodicSyncWorker.ensureScheduled(this)
        lifecycleScope.launch {
            nocturnePrefs.refreshPendingCount()
            val now = android.os.SystemClock.elapsedRealtime()
            val added = if (now - lastNocturnePullAtMs >= 30_000L) {
                lastNocturnePullAtMs = now
                NocturneContentProviderSync.pullAndSchedule(
                    context = this@MainActivity,
                    bridgePrefs = nocturnePrefs,
                    downloadManager = downloadManager,
                    repository = audiobookRepository,
                    forceCellular = false,
                )
            } else 0
            if (added > 0) {
                MiniNotif.show(this@MainActivity, "Synced $added release(s) from NocturneTXT")
            } else if (nocturnePrefs.pendingCount.value > 0) {
                if (NetworkState.isUnmeteredWifi(this@MainActivity)) {
                    NocturneDownloadWorker.enqueueNow(this@MainActivity, forceCellular = false)
                } else {
                    NocturneDownloadWorker.enqueueOnWifi(this@MainActivity)
                }
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val data = intent.data
        if (data?.scheme.equals("magnet", ignoreCase = true)) {
            val uriString = intent.dataString ?: data.toString()
            NocturneAutoDownloadService.startMagnetDownload(
                context = this,
                magnetUri = uriString,
                title = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_TITLE).orEmpty(),
                authors = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_AUTHORS).orEmpty(),
                narrators = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_NARRATORS).orEmpty(),
                coverUrl = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_COVER_URL).orEmpty(),
                asin = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_ASIN).orEmpty(),
                forceCellular = true,
            )
            requestedTab.value = HomeTab.DOWNLOADS
            MiniNotif.show(this, "Added magnet — downloading sequentially…")
            intent.data = null
            return
        }
        val openSource = intent.getStringExtra(EXTRA_OPEN_SOURCE)
        val openKey = intent.getStringExtra(EXTRA_OPEN_KEY)
        if (!openSource.isNullOrBlank() && !openKey.isNullOrBlank()) {
            val openTitle = intent.getStringExtra(EXTRA_OPEN_TITLE).orEmpty().ifBlank { "Audiobook" }
            val openCover = intent.getStringExtra(EXTRA_OPEN_COVER)
            pendingOpenRoute.value = BookRoute(openSource, openKey, openTitle, openCover)
            intent.removeExtra(EXTRA_OPEN_SOURCE)
            intent.removeExtra(EXTRA_OPEN_KEY)
        }
    }

    companion object {
        const val EXTRA_OPEN_SOURCE = "open_source"
        const val EXTRA_OPEN_KEY = "open_key"
        const val EXTRA_OPEN_TITLE = "open_title"
        const val EXTRA_OPEN_COVER = "open_cover"
    }
}
