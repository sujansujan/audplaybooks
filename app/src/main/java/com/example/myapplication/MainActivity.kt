package com.example.myapplication

import android.graphics.Color as AndroidGraphicsColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.ui.AudiobookPlayerHost
import com.example.myapplication.audiobooks.ui.AudiobookPlayerState
import com.example.myapplication.audiobooks.ui.AudiobookSettingsSheet
import com.example.myapplication.audiobooks.ui.BookSearchOverlay
import com.example.myapplication.audiobooks.ui.details.BookDetailsScreen
import com.example.myapplication.data.local.AppLanguagePrefs
import com.example.myapplication.data.local.AppTheme
import com.example.myapplication.data.local.AppThemePrefs
import com.example.myapplication.ui.shared.LocalAdaptiveGlassEnabled
import com.example.myapplication.ui.shared.LocalFullBleedCards
import com.example.myapplication.ui.shared.LocalModernUi
import com.example.myapplication.ui.shared.back.LocalExteraBackEnabled
import com.example.myapplication.ui.shared.back.ProvideExteraBack
import com.example.myapplication.ui.shared.mininotif.MiniNotifHost
import com.example.myapplication.ui.shared.theme.OneUiTheme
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
            val language by remember { AppLanguagePrefs.flow(settingsStore) }
                .collectAsStateWithLifecycle(initialValue = AppLanguagePrefs.DEFAULT)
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
                val bookStack = remember { mutableStateListOf<BookRoute>() }
                var searchOpen by remember { mutableStateOf(false) }
                val settingsVisible = remember { MutableTransitionState(false) }

                BackHandler(enabled = bookStack.isNotEmpty() || searchOpen) {
                    if (bookStack.isNotEmpty()) {
                        bookStack.removeAt(bookStack.lastIndex)
                    } else if (searchOpen) {
                        searchOpen = false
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
                            val bottomInset = if (playerState.book != null) 96.dp else 0.dp

                            BooksScreen(
                                language = language,
                                bottomInset = bottomInset,
                                onOpenBook = { source, key, title, cover ->
                                    bookStack += BookRoute(source, key, title, cover)
                                },
                                onOpenSearch = { searchOpen = true },
                                onOpenSettings = { settingsVisible.targetState = true },
                            )

                            AnimatedVisibility(
                                visible = searchOpen,
                                enter = fadeIn(),
                                exit = fadeOut(),
                            ) {
                                BookSearchOverlay(
                                    language = language,
                                    onClose = { searchOpen = false },
                                    onOpenBook = { sourceBook ->
                                        bookStack += BookRoute(
                                            source = sourceBook.ref.source.value,
                                            key = sourceBook.ref.key,
                                            title = sourceBook.title,
                                            cover = sourceBook.coverUrl,
                                        )
                                    },
                                )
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

                            AudiobookPlayerHost()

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
