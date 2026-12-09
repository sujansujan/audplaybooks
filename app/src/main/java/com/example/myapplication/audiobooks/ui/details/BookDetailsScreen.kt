package com.example.myapplication.audiobooks.ui.details

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import com.example.myapplication.audiobooks.data.AudiobookMarker
import com.example.myapplication.audiobooks.data.LOCAL_SOURCE_ID
import com.example.myapplication.audiobooks.data.local.SharedFolderSource
import com.example.myapplication.audiobooks.domain.enrichment.BookWorkInfo
import com.example.myapplication.audiobooks.domain.source.SourceBook
import com.example.myapplication.audiobooks.domain.source.SourceBookDetails
import com.example.myapplication.audiobooks.playback.BookDownloadState
import com.example.myapplication.audiobooks.playback.DownloadStatus
import com.example.myapplication.audiobooks.playback.DownloadUiFormat
import com.example.myapplication.audiobooks.ui.AudiobookPlayerState
import com.example.myapplication.audiobooks.ui.PlayingBars
import com.example.myapplication.audiobooks.ui.formatClock
import com.example.myapplication.network.AppLanguage
import com.example.myapplication.ui.details.ActionButton
import com.example.myapplication.ui.details.DetailFact
import com.example.myapplication.ui.details.DetailFactGrid
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.theme.AppAlertDialog
import com.example.myapplication.ui.shared.theme.AppDropdownMenu
import com.example.myapplication.ui.shared.theme.IosDesign
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.appSecondary
import com.example.myapplication.ui.shared.theme.appSuccess
import com.example.myapplication.ui.shared.theme.appTertiary
import com.example.myapplication.ui.shared.theme.appTextFieldColors
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme
import com.phnem.vetro.R
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

@UnstableApi
@Composable
fun BookDetailsScreen(
    source: String,
    key: String,
    title: String,
    cover: String?,
    language: AppLanguage,
    onBack: () -> Unit,
    onOpenBook: (SourceBook) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BookDetailsViewModel = koinViewModel(key = "book_$source/$key") { parametersOf(source, key, title) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val favorite by viewModel.favorite.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val playerState: AudiobookPlayerState = koinInject()
    val playing = playerState.book?.let { it.isPlaying && it.narrationId != null && it.narrationId == state.opened?.narrationId } == true
    val strings = remember(language) { bookDetailsStrings(language) }
    val menu = remember(language) { bookMenuStrings(language) }
    val isDark = isAppInDarkTheme()
    val background = remember(isDark) { IosDesign.screenGradient(isDark) }
    val onBg = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    var selectedTab by remember(source, key) { mutableStateOf(DetailsTab.DETAILS) }
    var menuExpanded by remember { mutableStateOf(false) }
    var confirmDeleteBook by remember { mutableStateOf(false) }

    val book = state.details?.book
    val shownTitle = book?.title ?: title
    val shownCover = state.cover ?: book?.coverUrl ?: cover ?: state.work?.coverUrl
    val context = LocalContext.current

    if (confirmDeleteBook) {
        val isSafOnly = state.source == LOCAL_SOURCE_ID
        AppAlertDialog(
            onDismissRequest = { confirmDeleteBook = false },
            title = { Text("Delete audiobook?") },
            text = {
                Text(
                    if (!isSafOnly) {
                        "Remove \"$shownTitle\" from your library and delete its audio files from storage?"
                    } else {
                        "Remove \"$shownTitle\" from your AudPlayBooks library?"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteBook = false
                        viewModel.deleteBook(deleteFiles = !isSafOnly) {
                            MiniNotif.show(context, "Deleted \"$shownTitle\"")
                            onBack()
                        }
                    },
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteBook = false }) { Text("Cancel") }
            },
        )
    }
    val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { picked ->
        if (picked != null) viewModel.importCover(picked)
    }
    LaunchedEffect(state.notice?.seq) {
        state.notice?.let { notice ->
            MiniNotif.show(context, noticeText(notice, menu), long = true)
            viewModel.consumeNotice()
        }
    }

    Box(modifier.fillMaxSize().background(background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Crisp top bar (no blur/backdrop lag)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = strings.back, tint = onBg)
                }
                Spacer(Modifier.weight(1f))
                if (state.opened != null) {
                    IconButton(onClick = { confirmDeleteBook = true }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete audiobook", tint = onBg)
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = menu.more, tint = onBg)
                        }
                        val listened = state.progress?.finished == true
                        AppDropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text(if (listened) menu.markNotListened else menu.markListened) },
                                onClick = { menuExpanded = false; viewModel.toggleListened() },
                            )
                            DropdownMenuItem(
                                text = { Text(menu.changeCover) },
                                onClick = { menuExpanded = false; viewModel.openCovers() },
                            )
                            DropdownMenuItem(
                                text = { Text(menu.editPeople) },
                                onClick = { menuExpanded = false; viewModel.openPeople() },
                            )
                            if (state.source != LOCAL_SOURCE_ID && state.source != SharedFolderSource.SOURCE_ID) {
                                DropdownMenuItem(
                                    text = { Text(menu.wrongSource) },
                                    onClick = { menuExpanded = false; viewModel.rejectSource() },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Delete audiobook", color = MaterialTheme.colorScheme.error) },
                                onClick = { menuExpanded = false; confirmDeleteBook = true },
                            )
                        }
                    }
                }
            }

            // Fast tab switcher for Details / Chapters / Bookmarks
            val durations = state.details?.chapterDurationsSec.orEmpty()
            val tabs = remember(durations.size, bookmarks.size, strings) {
                buildList {
                    add(DetailsTab.DETAILS to strings.details)
                    if (durations.isNotEmpty()) {
                        add(DetailsTab.CHAPTERS to "${strings.chapters} (${durations.size})")
                    }
                    add(DetailsTab.BOOKMARKS to "Bookmarks (${bookmarks.size})")
                }
            }
            val effectiveTab = if (tabs.any { it.first == selectedTab }) selectedTab else DetailsTab.DETAILS
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tabs.forEach { (tab, label) ->
                    val active = effectiveTab == tab
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(CircleShape)
                            .background(if (active) MaterialTheme.colorScheme.primary else IosDesign.groupRowBackground(isDark))
                            .border(
                                1.dp,
                                if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                                CircleShape,
                            )
                            .selectable(selected = active, role = Role.Tab, onClick = { selectedTab = tab })
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (active) MaterialTheme.colorScheme.onPrimary else onBg,
                            fontFamily = SnProFamily,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = 14.sp,
                        )
                    }
                }
            }

            when (effectiveTab) {
                DetailsTab.DETAILS -> InfoPage(
                    title = shownTitle,
                    cover = shownCover,
                    state = state,
                    favorite = favorite,
                    downloadState = downloadState,
                    strings = strings,
                    isDark = isDark,
                    onBg = onBg,
                    muted = muted,
                    onListen = { viewModel.listen() },
                    onStartDownload = viewModel::startDownload,
                    onPauseDownload = viewModel::pauseDownload,
                    onResumeDownload = viewModel::resumeDownload,
                    onDeleteDownload = viewModel::deleteDownload,
                    onPinFullBook = viewModel::pinFullBook,
                    onChapters = { selectedTab = DetailsTab.CHAPTERS },
                    onFavorite = viewModel::toggleFavorite,
                    onNarration = viewModel::selectNarration,
                    onOpenBook = onOpenBook,
                    onRetry = viewModel::retry,
                )
                DetailsTab.CHAPTERS -> ChaptersPage(
                    state = state,
                    strings = strings,
                    isDark = isDark,
                    playing = playing,
                    onChapter = { viewModel.listen(fromChapter = it) },
                )
                DetailsTab.BOOKMARKS -> BookmarksPage(
                    bookmarks = bookmarks,
                    chapterTitles = state.chapterTitles,
                    isDark = isDark,
                    onJump = { marker -> viewModel.listen(startGlobalMs = marker.globalMs) },
                    onUpdateNote = viewModel::updateBookmarkNote,
                    onDelete = viewModel::deleteBookmark,
                )
            }
        }

        Box(Modifier.zIndex(10f)) {
            BookPeopleSheet(
                visible = state.sheet == BookSheet.People,
                authors = book?.authors.orEmpty(),
                narrators = book?.narrators.orEmpty(),
                strings = menu,
                isDark = isDark,
                onSave = viewModel::savePeople,
                onDismiss = viewModel::closeSheet,
            )
            BookCoverSheet(
                visible = state.sheet == BookSheet.Cover,
                picker = state.coverPicker,
                strings = menu,
                isDark = isDark,
                onSearch = viewModel::searchCovers,
                onPick = viewModel::pickCover,
                onGallery = { galleryPicker.launch("image/*") },
                onDismiss = viewModel::closeSheet,
            )
        }
    }
}

private fun noticeText(notice: BookNotice, s: BookMenuStrings): String = when (notice.kind) {
    BookNoticeKind.PeopleSaved -> s.peopleSaved
    BookNoticeKind.ListenedMarked -> s.listenedMarked
    BookNoticeKind.ListenedCleared -> s.listenedCleared
    BookNoticeKind.CoverChanged -> s.coverChanged
    BookNoticeKind.CoverImported -> s.coverImported
    BookNoticeKind.CoverImportedLocal -> s.coverImportedLocal
    BookNoticeKind.CoverFailed -> s.coverFailed
    BookNoticeKind.NoOtherSource -> s.noOtherSource
    BookNoticeKind.SwitchedSource -> s.switchedSource(notice.arg)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InfoPage(
    title: String,
    cover: String?,
    state: BookDetailsState,
    favorite: Boolean,
    downloadState: BookDownloadState,
    strings: BookDetailsStrings,
    isDark: Boolean,
    onBg: Color,
    muted: Color,
    onListen: () -> Unit,
    onStartDownload: () -> Unit,
    onPauseDownload: () -> Unit,
    onResumeDownload: () -> Unit,
    onDeleteDownload: () -> Unit,
    onPinFullBook: () -> Unit,
    onChapters: () -> Unit,
    onFavorite: () -> Unit,
    onNarration: (SourceBook) -> Unit,
    onOpenBook: (SourceBook) -> Unit,
    onRetry: () -> Unit,
) {
    val details = state.details
    val scroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        // Crisp horizontal header (renders instantaneously)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            BookCoverImage(cover, title, Modifier.size(104.dp, 148.dp), isDark = isDark)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = title,
                    color = onBg,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 21.sp,
                    lineHeight = 26.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                details?.book?.authors?.takeIf { it.isNotEmpty() }?.let { authors ->
                    Text(authors.joinToString(", "), color = muted, fontFamily = SnProFamily, fontSize = 14.sp)
                }
                val sourceLabel = if (state.source == LOCAL_SOURCE_ID) strings.localSource else state.sourceName
                if (sourceLabel.isNotBlank()) {
                    val isAbb = state.source == "audiobookbay"
                    val cyan = appTertiary(isDark)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isAbb) cyan.copy(alpha = 0.16f) else IosDesign.groupRowBackground(isDark))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = sourceLabel,
                            color = if (isAbb) cyan else muted,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FavoriteCircle(favorite, isDark, strings.favorite, onFavorite)
            val resume = state.progress?.takeIf { !it.finished && it.globalMs > 0 } != null
            ActionButton(
                label = if (resume) strings.resume else strings.listen,
                icon = ImageVector.vectorResource(R.drawable.ph_play_fill),
                bg = MaterialTheme.colorScheme.primary,
                fg = MaterialTheme.colorScheme.onPrimary,
                onClick = onListen,
                modifier = Modifier.weight(1f),
            )
            if (details?.chapterDurationsSec?.isNotEmpty() == true) {
                ActionButton(
                    label = strings.chapters,
                    icon = ImageVector.vectorResource(R.drawable.ph_list_dashes),
                    bg = MaterialTheme.colorScheme.surfaceVariant,
                    fg = MaterialTheme.colorScheme.onSurface,
                    onClick = onChapters,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        when {
            state.launching -> StatusLine(strings.loading, spinner = true)
            state.launchFailed -> StatusLine(strings.launchFailed)
        }

        if (details != null && state.source != LOCAL_SOURCE_ID && state.source != SharedFolderSource.SOURCE_ID) {
            Spacer(Modifier.height(14.dp))
            SequentialDownloadCard(
                dl = downloadState,
                isDark = isDark,
                onBg = onBg,
                muted = muted,
                onStart = onStartDownload,
                onPause = onPauseDownload,
                onResume = onResumeDownload,
                onDelete = onDeleteDownload,
                onPinFullBook = onPinFullBook,
            )
        }

        val total = details?.chapterDurationsSec?.takeIf { d -> d.isNotEmpty() && d.all { it != null } }?.sumOf { it!! }?.times(1000)
        val progress = state.progress
        if (progress != null && total != null && total > 0 && progress.globalMs > 0) {
            Spacer(Modifier.height(14.dp))
            LinearProgressIndicator(
                progress = { (progress.globalMs.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                color = MaterialTheme.colorScheme.primary,
                trackColor = onBg.copy(alpha = 0.12f),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                strings.left(strings.formatDuration((total - progress.globalMs).coerceAtLeast(0) / 1000)),
                color = muted, fontFamily = SnProFamily, fontSize = 13.sp,
            )
        }

        Spacer(Modifier.height(18.dp))
        when {
            details != null -> {
                val sourceLabel = if (state.source == LOCAL_SOURCE_ID) strings.localSource else state.sourceName
                val facts = buildFacts(details, state.work, state.narrations.size, sourceLabel, strings)
                if (facts.isNotEmpty()) {
                    SectionHeader(strings.information, onBg)
                    Spacer(Modifier.height(10.dp))
                    DetailFactGrid(facts, isDark)
                    Spacer(Modifier.height(18.dp))
                }

                if (state.narrations.size > 1) {
                    SectionHeader(strings.narrations, onBg)
                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.narrations.forEach { n ->
                            NarrationChip(
                                text = listOfNotNull(
                                    n.narrators.joinToString(", ").ifBlank { null },
                                    n.durationSec?.let { strings.formatDuration(it) },
                                ).joinToString(" · "),
                                selected = n.ref.key == state.key && n.ref.source.value == state.source,
                                isDark = isDark,
                            ) { onNarration(n) }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }

                (details.description?.takeIf { it.isNotBlank() } ?: state.work?.description)?.let { text ->
                    var expanded by remember(state.key) { mutableStateOf(false) }
                    SectionHeader(strings.description, onBg)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text,
                        color = muted,
                        fontFamily = SnProFamily,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        maxLines = if (expanded) Int.MAX_VALUE else 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (expanded) strings.showLess else strings.showMore,
                        color = onBg,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), CircleShape)
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { expanded = !expanded }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.height(18.dp))
                }

                if (state.authorBooks.isNotEmpty()) {
                    SectionHeader(strings.moreByAuthor, onBg)
                    Spacer(Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(state.authorBooks, key = { it.ref.key }) { b ->
                            Column(Modifier.width(104.dp).clickable { onOpenBook(b) }) {
                                BookCoverImage(b.coverUrl, b.title, Modifier.size(104.dp, 152.dp), isDark = isDark)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    b.title, color = onBg, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }
            state.loading -> StatusLine(strings.loading, spinner = true)
            state.restricted -> StatusLine(strings.restricted)
            else -> {
                StatusLine(strings.loadFailed)
                Spacer(Modifier.height(10.dp))
                Text(
                    strings.retry, color = MaterialTheme.colorScheme.primary, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onRetry),
                )
            }
        }
        Spacer(Modifier.height(110.dp))
    }
}

@Composable
private fun SectionHeader(title: String, color: Color) {
    Text(
        title,
        color = color,
        fontFamily = SnProFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun buildFacts(
    details: SourceBookDetails,
    work: BookWorkInfo?,
    narrations: Int,
    sourceName: String,
    s: BookDetailsStrings,
): List<DetailFact> {
    val b = details.book
    val icons = mapOf(
        "rating" to ImageVector.vectorResource(R.drawable.ph_star),
        "duration" to ImageVector.vectorResource(R.drawable.ph_clock),
        "chapters" to ImageVector.vectorResource(R.drawable.ph_list_numbers),
        "year" to ImageVector.vectorResource(R.drawable.ph_calendar_blank),
        "genre" to ImageVector.vectorResource(R.drawable.ph_tag),
        "narrator" to ImageVector.vectorResource(R.drawable.ph_microphone),
        "author" to ImageVector.vectorResource(R.drawable.ph_user),
        "series" to ImageVector.vectorResource(R.drawable.ph_books),
        "narrations" to ImageVector.vectorResource(R.drawable.ph_waveform),
        "source" to ImageVector.vectorResource(R.drawable.ph_headphones),
    )
    val total = details.chapterDurationsSec.takeIf { d -> d.isNotEmpty() && d.all { it != null } }?.sumOf { it!! } ?: b.durationSec
    return listOfNotNull(
        details.rating?.let { DetailFact("rating", icons.getValue("rating"), s.rating, "%.1f / 5".format(it)) },
        total?.let { DetailFact("duration", icons.getValue("duration"), s.duration, s.formatDuration(it)) },
        details.chapterDurationsSec.size.takeIf { it > 0 }?.let { DetailFact("chapters", icons.getValue("chapters"), s.chapterCount, s.chaptersN(it)) },
        b.year?.let { DetailFact("year", icons.getValue("year"), s.year, it.toString()) },
        (b.genres.firstOrNull() ?: work?.genres?.firstOrNull())?.let { DetailFact("genre", icons.getValue("genre"), s.genre, it) },
        b.narrators.takeIf { it.isNotEmpty() }?.let { DetailFact("narrator", icons.getValue("narrator"), s.narrator, it.joinToString(", ")) },
        b.authors.takeIf { it.isNotEmpty() }?.let { DetailFact("author", icons.getValue("author"), s.author, it.joinToString(", ")) },
        (details.series ?: work?.seriesLine)?.let { DetailFact("series", icons.getValue("series"), s.series, it) },
        narrations.takeIf { it > 1 }?.let { DetailFact("narrations", icons.getValue("narrations"), s.narrationCount, s.narrationsN(it)) },
        sourceName.takeIf { it.isNotBlank() }?.let { DetailFact("source", icons.getValue("source"), s.source, it) },
    )
}

@Composable
private fun ChaptersPage(
    state: BookDetailsState,
    strings: BookDetailsStrings,
    isDark: Boolean,
    playing: Boolean,
    onChapter: (Int) -> Unit,
) {
    val details = state.details
    val onBg = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val durations = details?.chapterDurationsSec.orEmpty()
    val current = state.progress?.let { p ->
        var acc = 0L
        durations.indexOfFirst { d -> acc += (d ?: 0L) * 1000; p.globalMs < acc }.takeIf { it >= 0 }
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(durations) { i, sec ->
            val isCurrent = i == current
            val listened = current != null && i < current
            val shape = rowShape(i, durations.size)
            val rowBg = if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else IosDesign.groupRowBackground(isDark)
            val rowBorder = if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(rowBg)
                    .border(BorderStroke(1.dp, rowBorder), shape)
                    .clickable { onChapter(i) }
                    .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        state.chapterTitles.getOrNull(i)?.takeIf { it.isNotBlank() } ?: strings.chapterN(i + 1),
                        color = if (listened) muted else onBg,
                        fontFamily = SnProFamily,
                        fontWeight = if (listened) FontWeight.Medium else FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!listened) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            listOfNotNull(sec?.let { strings.formatDuration(it) }, if (isCurrent) strings.nowListening else null).joinToString(" • "),
                            color = muted, fontFamily = SnProFamily, fontSize = 11.sp,
                        )
                    }
                }
                if (isCurrent) {
                    PlayingBars(playing, 18.dp, MaterialTheme.colorScheme.primary)
                } else {
                    Icon(
                        painter = painterResource(if (listened) R.drawable.ph_check else R.drawable.ph_play_fill),
                        contentDescription = null,
                        tint = if (listened) muted else muted.copy(alpha = 0.5f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

private fun rowShape(index: Int, size: Int): Shape {
    val top = if (index == 0) 18.dp else 6.dp
    val bottom = if (index == size - 1) 18.dp else 6.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
}

@Composable
private fun BookCoverImage(url: String?, title: String, modifier: Modifier, isDark: Boolean) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = SnProFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(10.dp),
            )
        }
    }
}

@Composable
private fun FavoriteCircle(favorite: Boolean, isDark: Boolean, description: String, onClick: () -> Unit) {
    val pink = appSecondary(isDark)
    val bg = if (favorite) pink else MaterialTheme.colorScheme.surfaceVariant
    val border = if (favorite) pink else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    Box(
        Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(bg)
            .border(BorderStroke(1.dp, border), CircleShape)
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(if (favorite) R.drawable.ph_heart_fill else R.drawable.ph_heart),
            contentDescription = description,
            tint = if (favorite) MaterialTheme.colorScheme.onSecondary else pink,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun NarrationChip(text: String, selected: Boolean, isDark: Boolean, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val bg = if (selected) primary else IosDesign.groupRowBackground(isDark)
    val border = if (selected) primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    Row(
        Modifier
            .clip(CircleShape)
            .background(bg)
            .border(BorderStroke(1.dp, border), CircleShape)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ph_microphone), null,
            tint = if (selected) onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text, color = if (selected) onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = SnProFamily,
            fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1,
        )
    }
}

@Composable
private fun StatusLine(text: String, spinner: Boolean = false) {
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (spinner) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = SnProFamily, fontSize = 14.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SequentialDownloadCard(
    dl: BookDownloadState,
    isDark: Boolean,
    onBg: Color,
    muted: Color,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
    onPinFullBook: () -> Unit,
) {
    val bg = IosDesign.groupRowBackground(isDark)
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val success = appSuccess(isDark)
    val outlineBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    val outlinedColors = ButtonDefaults.outlinedButtonColors(contentColor = onBg)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (dl.status) {
            DownloadStatus.IDLE, DownloadStatus.FAILED -> {
                Text(
                    text = "Sequential Download & Stream",
                    color = onBg,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = dl.error?.let { "Last attempt failed: $it" }
                        ?: "Tapping Listen automatically downloads & streams sequentially to your shared folder (full book on Wi-Fi, 100 MB rolling buffer on cellular). Tap below to pin the full book offline.",
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                Button(
                    onClick = onStart,
                    colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = onPrimary),
                    shape = CircleShape,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(
                        text = if (dl.status == DownloadStatus.FAILED) "Retry Download" else "Download Full Book",
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            DownloadStatus.CONNECTING -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(color = primary, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Connecting & preparing stream…",
                        color = onBg,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = onDelete, shape = CircleShape, border = outlineBorder, colors = outlinedColors, modifier = Modifier.defaultMinSize(minHeight = 44.dp)) {
                        Text("Cancel", fontFamily = SnProFamily, fontSize = 13.sp)
                    }
                }
            }
            DownloadStatus.DOWNLOADING -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Downloading ${(dl.progress * 100).toInt()}%",
                        color = onBg,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (dl.streamReady) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(success.copy(alpha = 0.18f))
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "Ready to stream",
                                color = success,
                                fontFamily = SnProFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
                LinearProgressIndicator(
                    progress = { dl.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .semantics { stateDescription = "${(dl.progress * 100).toInt()} percent" },
                    color = primary,
                    trackColor = onBg.copy(alpha = 0.14f),
                )
                val eta = DownloadUiFormat.formatEta(dl.totalBytes - dl.downloadedBytes, dl.speedBytesPerSec)
                val sizeLine = buildString {
                    append(formatDlMb(dl.downloadedBytes))
                    if (dl.totalBytes > 0L) append(" / ").append(formatDlMb(dl.totalBytes))
                    if (dl.speedBytesPerSec > 0L) append(" · ").append(formatDlSpeed(dl.speedBytesPerSec))
                    if (eta != null) append(" · $eta")
                    if (dl.peers > 0) append(" · ${dl.peers} peers")
                }
                Text(sizeLine, color = muted, fontFamily = SnProFamily, fontSize = 13.sp)
                dl.localPath?.let { path ->
                    Text(path, color = muted, fontFamily = SnProFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailsStorageBadge(dl = dl, isDark = isDark)
                    if (dl.isCellularWindowLimited) {
                        Button(
                            onClick = onPinFullBook,
                            colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = onPrimary),
                            shape = CircleShape,
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                        ) {
                            Text("Pin Full Book", fontFamily = SnProFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    OutlinedButton(onClick = onPause, shape = CircleShape, border = outlineBorder, colors = outlinedColors, modifier = Modifier.defaultMinSize(minHeight = 44.dp)) {
                        Text("Pause", fontFamily = SnProFamily, fontSize = 13.sp)
                    }
                    OutlinedButton(onClick = onDelete, shape = CircleShape, border = outlineBorder, colors = outlinedColors, modifier = Modifier.defaultMinSize(minHeight = 44.dp)) {
                        Text("Delete", fontFamily = SnProFamily, fontSize = 13.sp)
                    }
                }
            }
            DownloadStatus.PAUSED -> {
                Text(
                    text = "Paused · ${(dl.progress * 100).toInt()}% (${formatDlMb(dl.downloadedBytes)})",
                    color = onBg,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
                LinearProgressIndicator(
                    progress = { dl.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .semantics { stateDescription = "Paused at ${(dl.progress * 100).toInt()} percent" },
                    color = primary.copy(alpha = 0.65f),
                    trackColor = onBg.copy(alpha = 0.14f),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailsStorageBadge(dl = dl, isDark = isDark)
                    if (dl.isCellularWindowLimited) {
                        OutlinedButton(onClick = onPinFullBook, shape = CircleShape, border = outlineBorder, colors = outlinedColors, modifier = Modifier.defaultMinSize(minHeight = 44.dp)) {
                            Text("Pin Full Book", fontFamily = SnProFamily, fontSize = 13.sp)
                        }
                    }
                    Button(
                        onClick = onResume,
                        colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = onPrimary),
                        shape = CircleShape,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Resume", fontFamily = SnProFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(onClick = onDelete, shape = CircleShape, border = outlineBorder, colors = outlinedColors, modifier = Modifier.defaultMinSize(minHeight = 44.dp)) {
                        Text("Delete", fontFamily = SnProFamily, fontSize = 13.sp)
                    }
                }
            }
            DownloadStatus.COMPLETED -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (dl.totalBytes > 0L) "Offline · Full book · ${formatDlMb(dl.totalBytes)}" else "Offline · Full book",
                            color = success,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        dl.localPath?.let { path ->
                            Text(path, color = muted, fontFamily = SnProFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    OutlinedButton(onClick = onDelete, shape = CircleShape, border = outlineBorder, colors = outlinedColors, modifier = Modifier.defaultMinSize(minHeight = 44.dp)) {
                        Text("Delete", fontFamily = SnProFamily, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

private enum class DetailsTab { DETAILS, CHAPTERS, BOOKMARKS }

@Composable
private fun DetailsStorageBadge(dl: BookDownloadState, isDark: Boolean) {
    val label = if (dl.isCellularWindowLimited) "100 MB cellular buffer" else "Full book"
    val color = if (dl.isCellularWindowLimited) appTertiary(isDark) else appSuccess(isDark)
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = color,
            fontFamily = SnProFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun BookmarksPage(
    bookmarks: List<AudiobookMarker>,
    chapterTitles: List<String>,
    isDark: Boolean,
    onJump: (AudiobookMarker) -> Unit,
    onUpdateNote: (markerId: String, note: String?) -> Unit,
    onDelete: (AudiobookMarker) -> Unit,
) {
    val onBg = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    var editingMarker by remember { mutableStateOf<AudiobookMarker?>(null) }
    var noteDraft by remember { mutableStateOf("") }

    editingMarker?.let { marker ->
        AppAlertDialog(
            onDismissRequest = { editingMarker = null },
            title = { Text("Bookmark Note (${formatClock(marker.globalMs)})") },
            text = {
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    placeholder = { Text("Add a note for this timestamp…") },
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    colors = appTextFieldColors(isDark),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateNote(marker.id, noteDraft)
                        editingMarker = null
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingMarker = null }) { Text("Cancel") }
            },
        )
    }

    if (bookmarks.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Bookmark,
                contentDescription = null,
                tint = muted,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = "No bookmarks yet",
                color = onBg,
                fontFamily = SnProFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
            )
            Text(
                text = "Tap the Bookmark button in the player to save timestamps and notes while listening.",
                color = muted,
                fontFamily = SnProFamily,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(bookmarks, key = { it.id }) { marker ->
            val chapterLabel = chapterTitles.getOrNull(marker.chapterIndex)?.takeIf { it.isNotBlank() }
                ?: "Chapter ${marker.chapterIndex + 1}"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(IosDesign.groupRowBackground(isDark))
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .clickable(onClickLabel = "Jump to ${formatClock(marker.globalMs)}") { onJump(marker) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(primary.copy(alpha = 0.16f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = formatClock(marker.globalMs),
                        color = primary,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = chapterLabel,
                        color = onBg,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    marker.note?.takeIf { it.isNotBlank() }?.let { note ->
                        Text(
                            text = note,
                            color = muted,
                            fontFamily = SnProFamily,
                            fontSize = 13.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = {
                        noteDraft = marker.note.orEmpty()
                        editingMarker = marker
                    },
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Edit bookmark note", tint = onBg)
                }
                IconButton(onClick = { onDelete(marker) }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete bookmark", tint = muted)
                }
            }
        }
    }
}

private fun formatDlMb(bytes: Long): String = DownloadUiFormat.formatSizeMb(bytes)

private fun formatDlSpeed(bytesPerSec: Long): String = DownloadUiFormat.formatSpeed(bytesPerSec)
