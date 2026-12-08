package com.example.myapplication.ui.workspace

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.ui.home.BooksHomeScreen
import com.example.myapplication.network.AppLanguage

@UnstableApi
@Composable
fun BooksScreen(
    language: AppLanguage,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
    onOverlayVisibleChange: (Boolean) -> Unit = {},
    onOpenBook: (source: String, key: String, title: String, cover: String?) -> Unit = { _, _, _, _ -> },
    onOpenSearch: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
) {
    BooksHomeScreen(
        language = language,
        bottomInset = bottomInset,
        onOverlayVisibleChange = onOverlayVisibleChange,
        onOpenBook = onOpenBook,
        modifier = modifier,
        onOpenSearch = onOpenSearch,
        onOpenSettings = onOpenSettings,
    )
}
