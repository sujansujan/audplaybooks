package com.example.myapplication.audiobooks.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import com.example.myapplication.audiobooks.data.ContinueItem
import com.example.myapplication.audiobooks.data.LOCAL_SOURCE_ID
import com.example.myapplication.audiobooks.data.LibraryBook
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.BookDownloadState
import com.example.myapplication.audiobooks.playback.DownloadStatus
import com.example.myapplication.audiobooks.ui.ListeningStatsSheet
import com.example.myapplication.audiobooks.ui.formatDurationCompact
import com.example.myapplication.audiobooks.ui.speedAdjustedMs
import com.example.myapplication.network.AppLanguage
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.theme.AppAlertDialog
import com.example.myapplication.ui.shared.theme.IosDesign
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.appSuccess
import com.example.myapplication.ui.shared.theme.appTextFieldColors
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

private enum class LibraryFilter(val label: String) {
    ALL("All"),
    DOWNLOADED("Offline"),
    IN_PROGRESS("In Progress"),
    FINISHED("Finished"),
}

private enum class LibrarySort(val label: String) {
    RECENT("Recent"),
    TITLE("A–Z"),
    AUTHOR("Author");

    fun next(): LibrarySort = entries[(ordinal + 1) % entries.size]
}

@OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
fun BooksHomeScreen(
    language: AppLanguage,
    bottomInset: Dp,
    onOverlayVisibleChange: (Boolean) -> Unit,
    onOpenBook: (source: String, key: String, title: String, cover: String?) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSearch: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
) {
    val vm: BooksHomeViewModel = koinViewModel()
    val downloadManager: AudiobookDownloadManager = koinInject()
    val strings = remember(language) { booksHomeStrings(language) }
    val isDark = isAppInDarkTheme()
    val ink = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val context = LocalContext.current

    val library by vm.library.collectAsStateWithLifecycle()
    val continueItems by vm.continueItems.collectAsStateWithLifecycle()
    val weekMs by vm.weekListenedMs.collectAsStateWithLifecycle()
    val launch by vm.launch.collectAsStateWithLifecycle()
    val importing by vm.importing.collectAsStateWithLifecycle()
    val importProblem by vm.importProblem.collectAsStateWithLifecycle()
    val scanningShared by vm.scanningShared.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val finishedWorks by vm.finishedWorks.collectAsStateWithLifecycle()
    val downloadsMap by downloadManager.downloads.collectAsStateWithLifecycle()

    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var sort by remember { mutableStateOf(LibrarySort.RECENT) }
    var groupBySeries by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var pendingDeleteBook by remember { mutableStateOf<LibraryBook?>(null) }
    val statsVisible = remember { MutableTransitionState(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.scanSharedFolder()
                vm.refreshStats()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    pendingDeleteBook?.let { target ->
        val deletesDisk = !target.local
        AppAlertDialog(
            onDismissRequest = { pendingDeleteBook = null },
            title = { Text("Delete audiobook?") },
            text = {
                Text(
                    if (deletesDisk) {
                        "Remove \"${target.title}\" from your library and delete its audio files from storage?"
                    } else {
                        "Remove \"${target.title}\" from your AudPlayBooks library?"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteBook(target, deleteFiles = deletesDisk)
                        MiniNotif.show(context, "Deleted \"${target.title}\"")
                        pendingDeleteBook = null
                    },
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteBook = null }) { Text("Cancel") }
            },
        )
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> uri?.let(vm::importFolder) }

    LaunchedEffect(Unit) { onOverlayVisibleChange(false) }

    LaunchedEffect(importProblem) {
        val problem = importProblem ?: return@LaunchedEffect
        MiniNotif.show(
            context,
            when {
                problem.failed == 0 -> "Could not read the folder"
                else -> "Books added: ${problem.added}, failed: ${problem.failed}."
            },
        )
        vm.consumeImportProblem()
    }

    LaunchedEffect(launch) {
        val text = when (launch) {
            BooksHomeViewModel.LaunchState.Restricted -> strings.restricted
            BooksHomeViewModel.LaunchState.Unavailable -> strings.unavailable
            else -> null
        }
        if (text != null) MiniNotif.show(context, text)
        vm.consumeLaunch()
    }

    val continueByVariant = remember(continueItems) {
        continueItems.mapNotNull { item -> item.variantId?.value?.let { it to item } }.toMap()
    }

    val books = library.orEmpty()
    val filteredBooks = remember(books, filter, sort, searchQuery, downloadsMap, continueByVariant, finishedWorks) {
        val query = searchQuery.trim().lowercase()
        val byFilter = when (filter) {
            LibraryFilter.ALL -> books
            LibraryFilter.DOWNLOADED -> books.filter { b ->
                val vid = b.variantId?.value
                b.local ||
                    vid?.startsWith("shared-dir:") == true ||
                    vid?.let { downloadManager.stateFor(downloadsMap, it)?.status == DownloadStatus.COMPLETED } == true
            }
            LibraryFilter.IN_PROGRESS -> books.filter { b ->
                b.variantId?.value?.let { continueByVariant.containsKey(it) } == true
            }
            LibraryFilter.FINISHED -> books.filter { b -> b.workId.value in finishedWorks }
        }
        val byQuery = if (query.isEmpty()) byFilter else byFilter.filter { b ->
            b.title.contains(query, ignoreCase = true) ||
                b.authors.any { it.contains(query, ignoreCase = true) } ||
                b.seriesTitle.orEmpty().contains(query, ignoreCase = true)
        }
        when (sort) {
            LibrarySort.RECENT -> byQuery
            LibrarySort.TITLE -> byQuery.sortedBy { it.title.lowercase() }
            LibrarySort.AUTHOR -> byQuery.sortedWith(
                compareBy<LibraryBook> { it.authors.firstOrNull()?.lowercase().orEmpty() }
                    .thenBy { it.title.lowercase() },
            )
        }
    }
    val hasSeriesGroups = remember(filteredBooks) {
        filteredBooks.any { !it.seriesTitle.isNullOrBlank() }
    }
    val groupedSeries: List<Pair<String, List<LibraryBook>>> = remember(filteredBooks, groupBySeries, hasSeriesGroups) {
        if (!groupBySeries || !hasSeriesGroups) emptyList()
        else {
            val withSeries = filteredBooks.filter { !it.seriesTitle.isNullOrBlank() }
                .groupBy { it.seriesTitle!!.trim() }
                .toSortedMap(String.CASE_INSENSITIVE_ORDER)
                .map { it.key to it.value }
            val standalone = filteredBooks.filter { it.seriesTitle.isNullOrBlank() }
            if (standalone.isNotEmpty()) withSeries + ("Standalone" to standalone) else withSeries
        }
    }

    fun openDetails(b: LibraryBook) {
        val variant = b.variantId?.value.orEmpty()
        when {
            b.local && b.variantId != null -> onOpenBook(LOCAL_SOURCE_ID, b.variantId.value, b.title, b.coverUrl)
            variant.contains(':') -> onOpenBook(variant.substringBefore(':'), variant.substringAfter(':'), b.title, b.coverUrl)
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(IosDesign.screenGradient(isDark)),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomInset + 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header") {
                Column(Modifier.statusBarsPadding().padding(top = 14.dp, bottom = 4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "AudPlayBooks",
                            color = ink,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 30.sp,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { heading() },
                        )
                        RoundBarButton(
                            icon = Icons.Rounded.BarChart,
                            description = "Listening stats",
                            isDark = isDark,
                            onClick = {
                                vm.refreshStats()
                                statsVisible.targetState = true
                            },
                        )
                        RoundBarButton(
                            icon = Icons.Rounded.Refresh,
                            description = if (scanningShared) "Scanning shared folder" else "Scan shared folder",
                            isDark = isDark,
                            onClick = {
                                if (!scanningShared) {
                                    vm.scanSharedFolder(force = true)
                                    MiniNotif.show(context, "Scanning shared audiobook folder…")
                                }
                            },
                        )
                        RoundBarButton(
                            icon = Icons.Rounded.CreateNewFolder,
                            description = strings.addFolder,
                            isDark = isDark,
                            onClick = { runCatching { folderPicker.launch(null) } },
                        )
                        if (onOpenSettings != null) {
                            RoundBarButton(
                                icon = Icons.Rounded.Settings,
                                description = "Settings",
                                isDark = isDark,
                                onClick = onOpenSettings,
                            )
                        }
                    }
                    val subtitle = when {
                        scanningShared -> "Scanning shared folder…"
                        importing > 0 -> strings.adding
                        continueItems.isNotEmpty() -> strings.inProgress(continueItems.size)
                        weekMs >= 60_000 -> strings.thisWeek(strings.duration(weekMs / 1000))
                        books.isNotEmpty() -> "${books.size} books cached locally"
                        else -> "Your offline-first audiobook library"
                    }
                    Text(subtitle, color = muted, fontFamily = SnProFamily, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }

            continueItems.firstOrNull()?.let { first ->
                item(key = "continue") {
                    ContinueBannerCard(
                        item = first,
                        strings = strings,
                        isDark = isDark,
                        onResume = { vm.resume(first, expand = true) },
                        onOpen = {
                            val variant = first.variantId?.value.orEmpty()
                            if (variant.startsWith(com.example.myapplication.audiobooks.data.local.LocalFolderSource.PREFIX)) {
                                onOpenBook(LOCAL_SOURCE_ID, variant, first.title, first.coverUrl)
                            } else if (variant.contains(':')) {
                                onOpenBook(variant.substringBefore(':'), variant.substringAfter(':'), first.title, first.coverUrl)
                            }
                        },
                    )
                }
            }

            if (books.isNotEmpty()) {
                item(key = "library-search") {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        placeholder = { Text("Filter library by title, author, or series", fontSize = 14.sp) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Rounded.Clear, contentDescription = "Clear filter")
                                }
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = appTextFieldColors(isDark),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item(key = "filters") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val primary = MaterialTheme.colorScheme.primary
                        val onPrimary = MaterialTheme.colorScheme.onPrimary
                        LibraryFilter.entries.forEach { entry ->
                            val selected = entry == filter
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 44.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) primary else IosDesign.groupRowBackground(isDark))
                                    .border(
                                        width = 1.dp,
                                        color = if (selected) primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                                        shape = CircleShape,
                                    )
                                    .selectable(selected = selected, role = Role.Tab, onClick = { filter = entry })
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = entry.label,
                                    color = if (selected) onPrimary else ink,
                                    fontFamily = SnProFamily,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    fontSize = 14.sp,
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .clip(CircleShape)
                                .background(IosDesign.groupRowBackground(isDark))
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                                    shape = CircleShape,
                                )
                                .clickable(onClickLabel = "Cycle library sort") { sort = sort.next() }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Sort: ${sort.label}",
                                color = ink,
                                fontFamily = SnProFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .clip(CircleShape)
                                .background(if (groupBySeries) primary else IosDesign.groupRowBackground(isDark))
                                .border(
                                    width = 1.dp,
                                    color = if (groupBySeries) primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                                    shape = CircleShape,
                                )
                                .selectable(selected = groupBySeries, role = Role.Switch, onClick = { groupBySeries = !groupBySeries })
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "By Series",
                                color = if (groupBySeries) onPrimary else ink,
                                fontFamily = SnProFamily,
                                fontWeight = if (groupBySeries) FontWeight.SemiBold else FontWeight.Medium,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
            }

            if (groupBySeries && groupedSeries.isNotEmpty()) {
                groupedSeries.forEach { (seriesName, seriesBooks) ->
                    item(key = "series_$seriesName") {
                        Text(
                            text = "$seriesName (${seriesBooks.size})",
                            color = MaterialTheme.colorScheme.primary,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            modifier = Modifier
                                .padding(top = 6.dp, bottom = 2.dp, start = 4.dp)
                                .semantics { heading() },
                        )
                    }
                    items(seriesBooks, key = { "${seriesName}_${it.workId.value}" }) { book ->
                        val vid = book.variantId?.value
                        val dl = vid?.let { downloadManager.stateFor(downloadsMap, it) }
                        val prog = vid?.let { continueByVariant[it] }
                        LibraryBookCard(
                            book = book,
                            download = dl,
                            progress = prog,
                            finished = book.workId.value in finishedWorks,
                            strings = strings,
                            isDark = isDark,
                            onClick = { openDetails(book) },
                            onPlay = { vm.playLibrary(book) },
                            onDelete = { pendingDeleteBook = book },
                        )
                    }
                }
            } else {
                items(filteredBooks, key = { it.workId.value }) { book ->
                    val vid = book.variantId?.value
                    val dl = vid?.let { downloadManager.stateFor(downloadsMap, it) }
                    val prog = vid?.let { continueByVariant[it] }
                    LibraryBookCard(
                        book = book,
                        download = dl,
                        progress = prog,
                        finished = book.workId.value in finishedWorks,
                        strings = strings,
                        isDark = isDark,
                        onClick = { openDetails(book) },
                        onPlay = { vm.playLibrary(book) },
                        onDelete = { pendingDeleteBook = book },
                    )
                }
            }

            if (library != null && books.isEmpty()) {
                item(key = "empty-library") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(IosDesign.groupRowBackground(isDark))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Your library is empty",
                            color = ink,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = "Search AudioBookBay or other English sources, paste a magnet/hash, or import a local folder. Books you add stay cached here with zero background scraping.",
                            color = muted,
                            fontFamily = SnProFamily,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (onOpenSearch != null) {
                                Button(
                                    onClick = onOpenSearch,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ),
                                    shape = CircleShape,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                ) {
                                    Text("Search AudioBookBay", fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            OutlinedButton(
                                onClick = { runCatching { folderPicker.launch(null) } },
                                shape = CircleShape,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ink),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text("Import Folder", fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        if (statsVisible.currentState || statsVisible.targetState) {
            ListeningStatsSheet(
                visible = statsVisible,
                stats = stats,
                onOpenBook = { entry ->
                    statsVisible.targetState = false
                    val vid = entry.variantId.orEmpty()
                    if (vid.startsWith(com.example.myapplication.audiobooks.data.local.LocalFolderSource.PREFIX)) {
                        onOpenBook(LOCAL_SOURCE_ID, vid, entry.title, entry.coverUrl)
                    } else if (vid.contains(':')) {
                        onOpenBook(vid.substringBefore(':'), vid.substringAfter(':'), entry.title, entry.coverUrl)
                    }
                },
                onDismiss = { statsVisible.targetState = false },
            )
        }
    }
}

@Composable
private fun ContinueBannerCard(
    item: ContinueItem,
    strings: BooksHomeStrings,
    isDark: Boolean,
    onResume: () -> Unit,
    onOpen: () -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val fraction = item.totalMs?.takeIf { it > 0L }?.let { (item.globalMs.toFloat() / it).coerceIn(0f, 1f) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(IosDesign.groupRowBackground(isDark))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
            .clickable(onClick = onOpen)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AsyncImage(
                model = item.coverUrl,
                contentDescription = "${item.title} cover",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(
                    text = "CONTINUE LISTENING",
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                )
                Text(
                    text = item.title,
                    color = ink,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val remainingStr = item.totalMs?.takeIf { it > 0L }?.let { total ->
                    val adjLeft = speedAdjustedMs((total - item.globalMs).coerceAtLeast(0L), item.speed)
                    "${formatDurationCompact(adjLeft)} left"
                }
                val sub = listOfNotNull(
                    item.authors.joinToString(", ").takeIf { it.isNotBlank() },
                    strings.chapter(item.chapterIndex.coerceAtLeast(0) + 1),
                    remainingStr,
                ).joinToString(" · ")
                Text(sub, color = muted, fontFamily = SnProFamily, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(onClickLabel = "Resume ${item.title}", onClick = onResume),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume ${item.title}", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(24.dp))
            }
        }
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(CircleShape)
                    .semantics { stateDescription = "${(fraction * 100).toInt()} percent" },
                color = MaterialTheme.colorScheme.primary,
                trackColor = ink.copy(alpha = 0.14f),
            )
        }
    }
}

@Composable
private fun LibraryBookCard(
    book: LibraryBook,
    download: BookDownloadState?,
    progress: ContinueItem?,
    finished: Boolean,
    strings: BooksHomeStrings,
    isDark: Boolean,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val isDownloading = download != null && (download.status == DownloadStatus.DOWNLOADING || download.status == DownloadStatus.CONNECTING)
    val isOffline = book.local ||
        book.variantId?.value?.startsWith("shared-dir:") == true ||
        download?.status == DownloadStatus.COMPLETED

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(IosDesign.groupRowBackground(isDark))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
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
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = book.title,
                color = ink,
                fontFamily = SnProFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                book.authors.joinToString(", ").takeIf { it.isNotBlank() },
                book.durationMs?.takeIf { it > 0L }?.let { strings.duration(it / 1000L) },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(meta, color = muted, fontFamily = SnProFamily, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (isDownloading) {
                LinearProgressIndicator(
                    progress = { download.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .semantics { stateDescription = "${(download.progress * 100).toInt()} percent" },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = ink.copy(alpha = 0.14f),
                )
                Text(
                    text = if (download.status == DownloadStatus.CONNECTING) "Connecting…"
                    else "Downloading ${(download.progress * 100).toInt()}%${if (download.streamReady) " · Ready to stream" else ""}",
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                )
            } else {
                val successColor = appSuccess(isDark)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (isOffline) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(successColor.copy(alpha = 0.18f))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = "Offline",
                                color = successColor,
                                fontFamily = SnProFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    if (finished) {
                        val accent = MaterialTheme.colorScheme.primary
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(accent.copy(alpha = 0.18f))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = "Finished",
                                color = accent,
                                fontFamily = SnProFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    if (progress != null) {
                        val pct = progress.totalMs?.takeIf { it > 0L }?.let { " · ${(progress.globalMs * 100 / it).coerceIn(0, 100)}%" }.orEmpty()
                        val left = progress.totalMs?.takeIf { it > 0L }?.let { total ->
                            val adj = speedAdjustedMs((total - progress.globalMs).coerceAtLeast(0L), progress.speed)
                            " · ${formatDurationCompact(adj)} left"
                        }.orEmpty()
                        Text(
                            text = "${strings.chapter(progress.chapterIndex.coerceAtLeast(0) + 1)}$pct$left",
                            color = muted,
                            fontFamily = SnProFamily,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(44.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = "Delete ${book.title}",
                tint = muted,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
                .clickable(onClickLabel = "Play ${book.title}", onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Play ${book.title}",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun RoundBarButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    isDark: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(IosDesign.groupRowBackground(isDark))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), CircleShape)
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
internal fun OrangeButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    Box(
        modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(CircleShape)
            .background(if (enabled) primary else primary.copy(alpha = 0.4f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = onPrimary, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}
