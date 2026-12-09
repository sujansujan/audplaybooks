package com.example.myapplication.audiobooks.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.example.myapplication.audiobooks.data.BookSearchAdder
import com.example.myapplication.audiobooks.data.SearchScope
import com.example.myapplication.audiobooks.domain.source.SourceBook
import com.example.myapplication.audiobooks.torrent.MagnetTorrentSource
import com.example.myapplication.network.AppLanguage
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.theme.IosDesign
import com.example.myapplication.ui.shared.theme.IosScroll
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.appTertiary
import com.example.myapplication.ui.shared.theme.appTextFieldColors
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun BookSearchOverlay(
    language: AppLanguage,
    onClose: () -> Unit,
    onOpenBook: (SourceBook) -> Unit,
    modifier: Modifier = Modifier,
    showBackButton: Boolean = true,
) {
    val adder: BookSearchAdder = koinInject()
    val libraryTitles by adder.libraryTitles.collectAsStateWithLifecycle(initialValue = emptySet())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isDark = isAppInDarkTheme()

    var query by remember { mutableStateOf("") }
    var selectedScope by remember { mutableStateOf(SearchScope.ALL) }
    var results by remember { mutableStateOf<List<SourceBook>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchedOnce by remember { mutableStateOf(false) }
    var addingKey by remember { mutableStateOf<String?>(null) }
    var importingMagnet by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val isMagnetQuery = remember(query) { MagnetTorrentSource.looksLikeMagnetOrHash(query) }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    fun runMagnetImport() {
        val q = query.trim()
        if (!MagnetTorrentSource.looksLikeMagnetOrHash(q) || importingMagnet) return
        scope.launch {
            importingMagnet = true
            try {
                val imported = adder.importMagnet(q)
                if (imported != null) {
                    MiniNotif.show(context, "Added torrent audiobook to library")
                    onOpenBook(imported)
                } else {
                    MiniNotif.show(context, "Could not fetch torrent metadata yet")
                }
            } finally {
                importingMagnet = false
            }
        }
    }

    fun runSearch(targetScope: SearchScope = selectedScope) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (MagnetTorrentSource.looksLikeMagnetOrHash(q)) {
            runMagnetImport()
            return
        }
        scope.launch {
            searching = true
            searchedOnce = true
            results = try {
                adder.search(q, targetScope)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            } finally {
                searching = false
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(IosDesign.screenGradient(isDark))
            .statusBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (showBackButton) {
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
                singleLine = true,
                placeholder = {
                    Text(
                        text = "Title, author, narrator, or magnet/hash",
                        fontFamily = SnProFamily,
                    )
                },
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = null)
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search query")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                shape = RoundedCornerShape(16.dp),
                colors = appTextFieldColors(isDark),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SearchScope.entries.forEach { entry ->
                val selected = entry == selectedScope
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else IosDesign.groupRowBackground(isDark),
                        )
                        .border(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                            CircleShape,
                        )
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = {
                                selectedScope = entry
                                if (query.isNotBlank()) runSearch(entry)
                            },
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = entry.label,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onBackground,
                        fontFamily = SnProFamily,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = 13.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        when {
            isMagnetQuery -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(horizontal = 24.dp),
                    ) {
                        Text(
                            text = "Magnet / Info-hash detected",
                            color = MaterialTheme.colorScheme.onBackground,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                        )
                        Text(
                            text = "Resolve metadata with the built-in BitTorrent client and stream sequentially without connecting to AudioBookBay.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = SnProFamily,
                            fontSize = 14.sp,
                        )
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable(enabled = !importingMagnet) { runMagnetImport() }
                                .padding(horizontal = 22.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (importingMagnet) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                    Text("Fetching torrent metadata…", color = MaterialTheme.colorScheme.onPrimary, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                }
                            } else {
                                Text("Add via Built-in Torrent Client", color = MaterialTheme.colorScheme.onPrimary, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
            searching -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
            searchedOnce && results.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No English audiobooks found in ${selectedScope.label}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = SnProFamily,
                        fontSize = 15.sp,
                    )
                }
            }
            !searchedOnce -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Search AudioBookBay (#1 priority) with fallback to Pirate Bay, Web & Archive.org — or paste a magnet / info-hash",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = SnProFamily,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            }
            else -> {
                LazyColumn(
                    flingBehavior = IosScroll.flingBehavior(),
                    contentPadding = PaddingValues(bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(results, key = { "${it.ref.source.value}:${it.ref.key}" }) { book ->
                        val inLibrary = adder.key(book.title) in libraryTitles
                        val bookKey = "${book.ref.source.value}:${book.ref.key}"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(IosDesign.groupRowBackground(isDark))
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                                .clickable { onOpenBook(book) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(
                                model = book.coverUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                                Text(
                                    text = book.title,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    fontFamily = SnProFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val isAbb = book.ref.source.value == "audiobookbay"
                                val sourceLabel = if (isAbb) "AudioBookBay" else book.ref.source.value
                                val meta = listOfNotNull(
                                    book.authors.joinToString(", ").takeIf { it.isNotBlank() },
                                    book.narrators.joinToString(", ").takeIf { it.isNotBlank() },
                                ).joinToString(" · ")
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(top = 4.dp),
                                ) {
                                    val cyan = appTertiary(isDark)
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(
                                                if (isAbb) cyan.copy(alpha = 0.18f)
                                                else MaterialTheme.colorScheme.surfaceVariant,
                                            )
                                            .padding(horizontal = 7.dp, vertical = 3.dp),
                                    ) {
                                        Text(
                                            text = sourceLabel,
                                            color = if (isAbb) cyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontFamily = SnProFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                        )
                                    }
                                    if (meta.isNotBlank()) {
                                        Text(
                                            text = meta,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontFamily = SnProFamily,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            val primary = MaterialTheme.colorScheme.primary
                            val onPrimary = MaterialTheme.colorScheme.onPrimary
                            val addDesc = if (inLibrary) "${book.title} already in library" else "Add ${book.title} to library"
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(if (inLibrary) primary.copy(alpha = 0.18f) else primary)
                                    .clickable(enabled = !inLibrary && addingKey != bookKey, onClickLabel = addDesc) {
                                        addingKey = bookKey
                                        scope.launch {
                                            val ok = adder.add(book)
                                            addingKey = null
                                            MiniNotif.show(
                                                context,
                                                if (ok) "Added to library" else "Could not add book",
                                            )
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (addingKey == bookKey) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = onPrimary,
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (inLibrary) Icons.Rounded.Check else Icons.Rounded.Add,
                                        contentDescription = addDesc,
                                        tint = if (inLibrary) primary else onPrimary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
