package com.example.myapplication.audiobooks.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.theme.IosDesign
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.appError
import com.example.myapplication.ui.shared.theme.appSuccess
import com.example.myapplication.ui.shared.theme.appWarning
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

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
    val downloadsMap by downloadManager.downloads.collectAsStateWithLifecycle()
    val folderPath by storageFolder.folderPath.collectAsStateWithLifecycle()
    val isShared by storageFolder.isSharedAccessible.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = isAppInDarkTheme()
    val ink = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                storageFolder.refreshState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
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
        downloadsMap.values.sortedWith(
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
                        modifier = Modifier.weight(1f),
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
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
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
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    (if (isShared) successColor else warnColor).copy(alpha = 0.16f),
                                )
                                .padding(horizontal = 8.dp, vertical = 3.dp),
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
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            ) {
                                Text("Grant Storage Access", fontFamily = SnProFamily, fontSize = 12.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = { runCatching { folderPicker.launch(null) } },
                            shape = CircleShape,
                        ) {
                            Text("Choose Folder", fontFamily = SnProFamily, fontSize = 12.sp)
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
                        fontSize = 16.sp,
                        modifier = Modifier.padding(top = 4.dp),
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
                        onDelete = { downloadManager.deleteDownload(VariantId(dl.variantId)) },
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
                        fontSize = 16.sp,
                        modifier = Modifier.padding(top = 4.dp),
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
                        onDelete = { downloadManager.deleteDownload(VariantId(dl.variantId)) },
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
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "No active or saved downloads",
                            color = ink,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                        )
                        Text(
                            text = "Search AudioBookBay or other English sources, tap Download to store audiobooks sequentially in your shared folder, and start listening right away.",
                            color = muted,
                            fontFamily = SnProFamily,
                            fontSize = 13.sp,
                        )
                        Button(
                            onClick = onOpenSearch,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            shape = CircleShape,
                        ) {
                            Text("Search Audiobooks", fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadItemCard(
    dl: BookDownloadState,
    isDark: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(IosDesign.groupRowBackground(isDark))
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
                    .size(54.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = dl.title.ifBlank { dl.variantId },
                    color = ink,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (dl.author.isNotBlank()) {
                    Text(
                        text = dl.author,
                        color = muted,
                        fontFamily = SnProFamily,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (dl.streamReady || dl.status == DownloadStatus.COMPLETED) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(onClick = onPlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Listen",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        val primary = MaterialTheme.colorScheme.primary
        val onPrimary = MaterialTheme.colorScheme.onPrimary
        val successColor = appSuccess(isDark)
        val errorColor = appError(isDark)

        when (dl.status) {
            DownloadStatus.CONNECTING -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = primary, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Text("Connecting & preparing stream…", color = muted, fontFamily = SnProFamily, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = onDelete, shape = CircleShape) {
                        Text("Cancel", fontFamily = SnProFamily, fontSize = 12.sp)
                    }
                }
            }
            DownloadStatus.DOWNLOADING -> {
                LinearProgressIndicator(
                    progress = { dl.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = primary,
                    trackColor = ink.copy(alpha = 0.12f),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val info = buildString {
                        append("${(dl.progress * 100).toInt()}% · ${formatSizeMb(dl.downloadedBytes)}")
                        if (dl.totalBytes > 0L) append(" / ${formatSizeMb(dl.totalBytes)}")
                        if (dl.speedBytesPerSec > 0L) append(" · ${formatSpeed(dl.speedBytesPerSec)}")
                        if (dl.peers > 0) append(" · ${dl.peers} peers")
                    }
                    Text(info, color = muted, fontFamily = SnProFamily, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    if (dl.streamReady) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(successColor.copy(alpha = 0.16f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = "Ready to stream",
                                color = successColor,
                                fontFamily = SnProFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPause, shape = CircleShape) {
                        Text("Pause", fontFamily = SnProFamily, fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onDelete, shape = CircleShape) {
                        Text("Delete", fontFamily = SnProFamily, fontSize = 12.sp)
                    }
                }
            }
            DownloadStatus.PAUSED -> {
                LinearProgressIndicator(
                    progress = { dl.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = primary.copy(alpha = 0.55f),
                    trackColor = ink.copy(alpha = 0.12f),
                )
                Text(
                    text = "Paused · ${(dl.progress * 100).toInt()}% (${formatSizeMb(dl.downloadedBytes)})",
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 12.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onResume,
                        colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = onPrimary),
                        shape = CircleShape,
                    ) {
                        Text("Resume", fontFamily = SnProFamily, fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onDelete, shape = CircleShape) {
                        Text("Delete", fontFamily = SnProFamily, fontSize = 12.sp)
                    }
                }
            }
            DownloadStatus.FAILED -> {
                Text(
                    text = dl.error ?: "Download failed",
                    color = errorColor,
                    fontFamily = SnProFamily,
                    fontSize = 12.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onResume,
                        colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = onPrimary),
                        shape = CircleShape,
                    ) {
                        Text("Retry", fontFamily = SnProFamily, fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onDelete, shape = CircleShape) {
                        Text("Delete", fontFamily = SnProFamily, fontSize = 12.sp)
                    }
                }
            }
            DownloadStatus.COMPLETED -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (dl.totalBytes > 0L) "Offline · ${formatSizeMb(dl.totalBytes)}" else "Offline · Ready",
                            color = successColor,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                        )
                        dl.localPath?.let { path ->
                            Text(
                                text = path,
                                color = muted,
                                fontFamily = SnProFamily,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    OutlinedButton(onClick = onDelete, shape = CircleShape) {
                        Text("Delete", fontFamily = SnProFamily, fontSize = 12.sp)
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
            .size(40.dp)
            .clip(CircleShape)
            .background(IosDesign.groupRowBackground(isDark))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.size(20.dp),
        )
    }
}

private fun formatSizeMb(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))

private fun formatSpeed(bytesPerSec: Long): String =
    if (bytesPerSec >= 1024 * 1024) "%.1f MB/s".format(bytesPerSec / (1024.0 * 1024.0))
    else "${(bytesPerSec / 1024L).coerceAtLeast(1L)} KB/s"
