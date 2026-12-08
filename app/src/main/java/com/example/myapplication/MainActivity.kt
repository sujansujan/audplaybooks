package com.example.myapplication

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
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.DownloadStatus
import com.example.myapplication.audiobooks.ui.AudiobookPlayerHost
import com.example.myapplication.audiobooks.ui.AudiobookPlayerState
import com.example.myapplication.audiobooks.ui.AudiobookSettingsSheet
import com.example.myapplication.audiobooks.ui.BookSearchOverlay
import com.example.myapplication.audiobooks.ui.DownloadsScreen
import com.example.myapplication.audiobooks.ui.details.BookDetailsScreen
import com.example.myapplication.data.local.AppTheme
import com.example.myapplication.data.local.AppThemePrefs
import com.example.myapplication.network.AppLanguage
import com.example.myapplication.ui.shared.LocalAdaptiveGlassEnabled
import com.example.myapplication.ui.shared.LocalFullBleedCards
import com.example.myapplication.ui.shared.LocalModernUi
import com.example.myapplication.ui.shared.back.LocalExteraBackEnabled
import com.example.myapplication.ui.shared.back.ProvideExteraBack
import com.example.myapplication.ui.shared.mininotif.MiniNotifHost
import com.example.myapplication.ui.shared.theme.AlucardBackgroundDeep
import com.example.myapplication.ui.shared.theme.DraculaBackgroundDeep
import com.example.myapplication.ui.shared.theme.OneUiTheme
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.iosOverscrollFactory
import com.example.myapplication.ui.workspace.BooksScreen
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
                    downloadsMap.values.count {
                        it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.CONNECTING
                    }
                }

                val bookStack = remember { mutableStateListOf<BookRoute>() }
                var selectedTab by remember { mutableStateOf(HomeTab.LIBRARY) }
                val settingsVisible = remember { MutableTransitionState(false) }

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
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background),
                        ) {
                            val bottomInset = if (playerState.book != null) 96.dp else 12.dp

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

                                if (bookStack.isEmpty()) {
                                    NavigationBar(
                                        containerColor = if (useDarkTheme) DraculaBackgroundDeep else AlucardBackgroundDeep,
                                        tonalElevation = 0.dp,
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
