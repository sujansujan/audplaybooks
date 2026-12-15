package com.example.myapplication.audiobooks.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.example.myapplication.audiobooks.data.AudiobookDeleter
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.data.local.AudiobookStorageFolder
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.model.WorkId
import com.example.myapplication.audiobooks.domain.source.SourceBook
import com.example.myapplication.audiobooks.domain.source.SourceBookRef
import com.example.myapplication.audiobooks.domain.source.SourceId
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.AudiobookLauncher
import com.example.myapplication.audiobooks.playback.BookDownloadState
import com.example.myapplication.audiobooks.playback.DownloadStatus
import com.example.myapplication.audiobooks.playback.DownloadUiFormat
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.theme.AppAlertDialog
import com.example.myapplication.ui.shared.theme.IosDesign
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.appError
import com.example.myapplication.ui.shared.theme.appSuccess
import com.example.myapplication.ui.shared.theme.appTertiary
import com.example.myapplication.ui.shared.theme.appWarning
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
fun DownloadsScreen(
    bottomInset: Dp,
    onOpenBook: (source: String, key: String, title: String, cover: String?) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val downloadManager: AudiobookDownloadManager = koinInject()
    val storageFolder: AudiobookStorageFolder = koinInject()
    val launcher: AudiobookLauncher = koinInject()
    val repository: AudiobookRepository = koinInject()
    val deleter: AudiobookDeleter = koinInject()
    val downloadsMap by downloadManager.downloads.collectAsStateWithLifecycle()
    val folderPath by storageFolder.folderPath.collectAsStateWithLifecycle()
    val isShared by storageFolder.isSharedAccessible.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = isAppInDarkTheme()
    val ink = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var pendingDeleteDl by remember { mutableStateOf<BookDownloadState?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                storageFolder.refreshState()
                scope.launch { downloadManager.pruneDeletedFromDisk() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    pendingDeleteDl?.let { target ->
        val label = target.title.ifBlank { target.variantId }
        AppAlertDialog(
            onDismissRequest = { pendingDeleteDl = null },
            title = { Text("Delete audiobook files?") },
            text = { Text("Delete \"$label\" files from storage and remove it from your library?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val vid = VariantId(target.variantId)
                        pendingDeleteDl = null
                        scope.launch {
                            val workId = repository.localBook(vid)?.opened?.workId
                            if (workId != null) {
                                deleter.deleteBook(workId, deleteLocalFiles = true)
                            } else {
                                downloadManager.deleteDownloadBlocking(vid)
                            }
                            MiniNotif.show(context, "Deleted \"$label\"")
                        }
                    },
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDl = null }) { Text("Cancel") }
            },
        )
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val resolved = storageFolder.resolveTreeUriToFile(uri)
        if (resolved != null && storageFolder.setCustomFolder(resolved)) {
            MiniNotif.show(context, "Download folder updated: ${resolved.name}")
        } else {
            MiniNotif.show(context, "Grant All-Files access first to write to a custom folder")
        }
    }

    val allItems = remember(downloadsMap) {
        AudiobookDownloadManager.deduplicateStates(downloadsMap.values) { id -> downloadManager.hashOf(id) }
            .sortedWith(
                compareBy<BookDownloadState> {
                    when (it.status) {
                        DownloadStatus.DOWNLOADING, DownloadStatus.CONNECTING -> 0
                        DownloadStatus.PAUSED -> 1
                        DownloadStatus.FAILED -> 2
                        DownloadStatus.COMPLETED -> 3
                        DownloadStatus.IDLE -> 4
                    }
                }.thenBy { it.title },
            )
    }
    val activeItems = remember(allItems) {
        allItems.filter { it.status != DownloadStatus.COMPLETED && it.status != DownloadStatus.IDLE }
    }
    val completedItems = remember(allItems) {
        allItems.filter { it.status == DownloadStatus.COMPLETED }
    }

    fun playItem(dl: BookDownloadState) {
        val vid = VariantId(dl.variantId)
        scope.launch {
            val local = repository.localBook(vid)
            if (local != null) {
                launcher.playLocal(local.opened, expand = true)
            } else if (dl.source.isNotBlank() && dl.key.isNotBlank()) {
                launcher.play(
                    SourceBook(
                        ref = SourceBookRef(SourceId(dl.source), dl.key),
                        title = dl.title.ifBlank { "Audiobook" },
                        authors = dl.author.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty(),
                        narrators = emptyList(),
                        coverUrl = dl.coverUrl,
                        durationSec = null,
                    ),
                    expand = true,
                )
            }
        }
    }

    fun resumeItem(dl: BookDownloadState) {
        val vid = VariantId(dl.variantId)
        scope.launch {
            val workId = repository.localBook(vid)?.opened?.workId ?: WorkId(dl.variantId)
            downloadManager.resumeDownload(vid, workId)
        }
    }

    fun pinFullBookItem(dl: BookDownloadState) {
        val vid = VariantId(dl.variantId)
        scope.launch {
            val workId = repository.localBook(vid)?.opened?.workId ?: WorkId(dl.variantId)
            downloadManager.pinFullBook(vid, workId)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(IosDesign.screenGradient(isDark)),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomInset + 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(top = 14.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Downloads",
                        color = ink,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 30.sp,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    IconPillButton(
                        icon = Icons.Rounded.Search,
                        contentDescription = "Search",
                        isDark = isDark,
                        onClick = onOpenSearch,
                    )
                    IconPillButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        isDark = isDark,
                        onClick = onOpenSettings,
                    )
                }
            }

            item(key = "folder-card") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(IosDesign.groupRowBackground(isDark))
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val successColor = appSuccess(isDark)
                        val warnColor = appWarning(isDark)
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Shared Download Folder",
                            color = ink,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { heading() },
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    (if (isShared) successColor else warnColor).copy(alpha = 0.16f),
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = if (isShared) "Shared · usable by other apps" else "App-only",
                                color = if (isShared) successColor else warnColor,
                                fontFamily = SnProFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    Text(
                        text = folderPath,
                        color = muted,
                        fontFamily = SnProFamily,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!storageFolder.hasAllFilesAccess() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            Button(
                                onClick = {
                                    val intent = Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:${context.packageName}"),
                                    )
                                    runCatching { context.startActivity(intent) }.onFailure {
                                        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                shape = CircleShape,
                                modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                            ) {
                                Text("Grant Storage Access", fontFamily = SnProFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        OutlinedButton(
                            onClick = { runCatching { folderPicker.launch(null) } },
                            shape = CircleShape,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ink),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                        ) {
                            Text("Choose Folder", fontFamily = SnProFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            if (activeItems.isNotEmpty()) {
                item(key = "active-hdr") {
                    Text(
                        text = "Active (${activeItems.size})",
                        color = ink,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .semantics { heading() },
                    )
                }
                items(activeItems, key = { "act:${it.variantId}" }) { dl ->
                    DownloadItemCard(
                        dl = dl,
                        isDark = isDark,
                        onOpen = {
                            onOpenBook(
                                dl.source.ifBlank { dl.variantId.substringBefore(':') },
                                dl.key.ifBlank { dl.variantId.substringAfter(':') },
                                dl.title.ifBlank { "Audiobook" },
                                dl.coverUrl,
                            )
                        },
                        onPlay = { playItem(dl) },
                        onPause = { downloadManager.pauseDownload(VariantId(dl.variantId)) },
                        onResume = { resumeItem(dl) },
                        onDelete = { pendingDeleteDl = dl },
                        onPinFullBook = { pinFullBookItem(dl) },
                    )
                }
            }

            if (completedItems.isNotEmpty()) {
                item(key = "done-hdr") {
                    Text(
                        text = "Offline Books (${completedItems.size})",
                        color = ink,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .semantics { heading() },
                    )
                }
                items(completedItems, key = { "done:${it.variantId}" }) { dl ->
                    DownloadItemCard(
                        dl = dl,
                        isDark = isDark,
                        onOpen = {
                            onOpenBook(
                                dl.source.ifBlank { dl.variantId.substringBefore(':') },
                                dl.key.ifBlank { dl.variantId.substringAfter(':') },
                                dl.title.ifBlank { "Audiobook" },
                                dl.coverUrl,
                            )
                        },
                        onPlay = { playItem(dl) },
                        onPause = {},
                        onResume = {},
                        onDelete = { pendingDeleteDl = dl },
                        onPinFullBook = {},
                    )
                }
            }

            if (activeItems.isEmpty() && completedItems.isEmpty()) {
                item(key = "empty-downloads") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(IosDesign.groupRowBackground(isDark))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "No active or saved downloads",
                            color = ink,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = "Search AudioBookBay or other English sources, tap Listen or Download to store audiobooks sequentially in your shared folder right away.",
                            color = muted,
                            fontFamily = SnProFamily,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        Button(
                            onClick = onOpenSearch,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            shape = CircleShape,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Search Audiobooks", fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadItemCard(
    dl: BookDownloadState,
    isDark: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
    onPinFullBook: () -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(IosDesign.groupRowBackground(isDark))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
            .clickable(onClick = onOpen)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AsyncImage(
                model = dl.coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(
                    text = dl.title.ifBlank { dl.variantId },
                    color = ink,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (dl.author.isNotBlank()) {
                    Text(
                        text = dl.author,
                        color = muted,
                        fontFamily = SnProFamily,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (dl.streamReady || dl.status == DownloadStatus.COMPLETED) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(onClickLabel = "Play ${dl.title.ifBlank { "audiobook" }}", onClick = onPlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play ${dl.title.ifBlank { "audiobook" }}",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

        val primary = MaterialTheme.colorScheme.primary
        val onPrimary = MaterialTheme.colorScheme.onPrimary
        val successColor = appSuccess(isDark)
        val errorColor = appError(isDark)
        val outlineBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        val outlinedColors = ButtonDefaults.outlinedButtonColors(contentColor = ink)

        when (dl.status) {
            DownloadStatus.CONNECTING -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = primary, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Text("Connecting & preparing stream…", color = muted, fontFamily = SnProFamily, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = onDelete, shape = CircleShape, border = outlineBorder, colors = outlinedColors, modifier = Modifier.defaultMinSize(minHeight = 44.dp)) {
                        Text("Cancel", fontFamily = SnProFamily, fontSize = 13.sp)
                    }
                }
            }
            DownloadStatus.DOWNLOADING -> {
                LinearProgressIndicator(
                    progress = { dl.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .semantics { stateDescription = "${(dl.progress * 100).toInt()} percent" },
                    color = primary,
                    trackColor = ink.copy(alpha = 0.14f),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val eta = DownloadUiFormat.formatEta(dl.totalBytes - dl.downloadedBytes, dl.speedBytesPerSec)
                    val info = buildString {
                        append("${(dl.progress * 100).toInt()}% · ${formatSizeMb(dl.downloadedBytes)}")
                        if (dl.totalBytes > 0L) append(" / ${formatSizeMb(dl.totalBytes)}")
                        if (dl.speedBytesPerSec > 0L) append(" · ${formatSpeed(dl.speedBytesPerSec)}")
                        if (eta != null) append(" · $eta")
                        if (dl.peers > 0) append(" · ${dl.peers} peers")
                    }
                    Text(info, color = muted, fontFamily = SnProFamily, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    if (dl.streamReady) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(successColor.copy(alpha = 0.18f))
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "Ready to stream",
                                color = successColor,
                                fontFamily = SnProFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StorageModeChip(dl = dl, isDark = isDark)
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
                LinearProgressIndicator(
                    progress = { dl.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .semantics { stateDescription = "Paused at ${(dl.progress * 100).toInt()} percent" },
                    color = primary.copy(alpha = 0.65f),
                    trackColor = ink.copy(alpha = 0.14f),
                )
                Text(
                    text = "Paused · ${(dl.progress * 100).toInt()}% (${formatSizeMb(dl.downloadedBytes)})",
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StorageModeChip(dl = dl, isDark = isDark)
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
            DownloadStatus.FAILED -> {
                Text(
                    text = dl.error ?: "Download failed",
                    color = errorColor,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onResume,
                        colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = onPrimary),
                        shape = CircleShape,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Retry", fontFamily = SnProFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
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
                            text = if (dl.totalBytes > 0L) "Offline · Full book · ${formatSizeMb(dl.totalBytes)}" else "Offline · Full book",
                            color = successColor,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                        dl.localPath?.let { path ->
                            Text(
                                text = path,
                                color = muted,
                                fontFamily = SnProFamily,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    OutlinedButton(onClick = onDelete, shape = CircleShape, border = outlineBorder, colors = outlinedColors, modifier = Modifier.defaultMinSize(minHeight = 44.dp)) {
                        Text("Delete", fontFamily = SnProFamily, fontSize = 13.sp)
                    }
                }
            }
            DownloadStatus.IDLE -> Unit
        }
    }
}

@Composable
private fun IconPillButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    isDark: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(IosDesign.groupRowBackground(isDark))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), CircleShape)
            .clickable(onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun StorageModeChip(dl: BookDownloadState, isDark: Boolean) {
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

private fun formatSizeMb(bytes: Long): String = DownloadUiFormat.formatSizeMb(bytes)

private fun formatSpeed(bytesPerSec: Long): String = DownloadUiFormat.formatSpeed(bytesPerSec)
