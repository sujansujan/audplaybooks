package com.example.myapplication.audiobooks.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.data.AudiobookBackupManager
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.data.BackupFileInfo
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import com.example.myapplication.audiobooks.data.local.AudiobookStorageFolder
import com.example.myapplication.audiobooks.data.local.SharedFolderSource
import com.example.myapplication.audiobooks.integration.NocturneBridgePrefs
import com.example.myapplication.audiobooks.integration.NocturneContentProviderSync
import com.example.myapplication.audiobooks.integration.NocturneDownloadWorker
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.AudiobookSessionCommands
import com.example.myapplication.data.local.AppTheme
import com.example.myapplication.data.local.AppThemePrefs
import com.example.myapplication.network.AppLanguage
import com.example.myapplication.ui.shared.components.MotionBottomSheet
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.theme.IosDesign
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.appSuccess
import com.example.myapplication.ui.shared.theme.appSwitchColors
import com.example.myapplication.ui.shared.theme.appTertiary
import com.example.myapplication.ui.shared.theme.appTextFieldColors
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import org.koin.core.qualifier.named

@OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
fun AudiobookSettingsSheet(
    visible: MutableTransitionState<Boolean>,
    language: AppLanguage,
    theme: AppTheme,
    onDismiss: () -> Unit,
) {
    val settings: DataStore<Preferences> = koinInject(named("settings"))
    val downloadManager: AudiobookDownloadManager = koinInject()
    val storageFolder: AudiobookStorageFolder = koinInject()
    val sharedFolderSource: SharedFolderSource = koinInject()
    val repository: AudiobookRepository = koinInject()
    val backupManager: AudiobookBackupManager = koinInject()
    val nocturnePrefs: NocturneBridgePrefs = koinInject()
    val playerState: AudiobookPlayerState = koinInject()
    val folderPath by storageFolder.folderPath.collectAsStateWithLifecycle()
    val isShared by storageFolder.isSharedAccessible.collectAsStateWithLifecycle()
    val autoDownload by nocturnePrefs.autoDownloadEnabled.collectAsStateWithLifecycle()
    val wifiOnly by nocturnePrefs.wifiOnly.collectAsStateWithLifecycle()
    val syncFinished by nocturnePrefs.syncFinishedToNocturne.collectAsStateWithLifecycle()
    val autoDelete by nocturnePrefs.autoDeleteOnFinish.collectAsStateWithLifecycle()
    val customMirror by nocturnePrefs.customAbbMirror.collectAsStateWithLifecycle()
    val syncedMirror by nocturnePrefs.syncedAbbMirror.collectAsStateWithLifecycle()
    val pendingCount by nocturnePrefs.pendingCount.collectAsStateWithLifecycle()
    val lastEvent by nocturnePrefs.lastEvent.collectAsStateWithLifecycle()
    var mirrorDraft by remember(customMirror) { mutableStateOf(customMirror) }
    var scanningFolder by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isDark = isAppInDarkTheme()
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val outlineBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    val outlinedColors = ButtonDefaults.outlinedButtonColors(contentColor = ink)

    var totalBytes by remember { mutableLongStateOf(0L) }
    var nocturneInstalled by remember { mutableStateOf(NocturneBridgePrefs.isNocturneInstalled(context)) }
    var syncingNocturne by remember { mutableStateOf(false) }
    var backupInfo by remember { mutableStateOf<BackupFileInfo?>(null) }
    var backupBusy by remember { mutableStateOf(false) }
    val playerPrefs = remember(context) {
        context.getSharedPreferences("audiobook_player_options", android.content.Context.MODE_PRIVATE)
    }
    var skipBackSec by remember {
        mutableIntStateOf(playerPrefs.getInt(AudiobookSessionCommands.SKIP_BACK_SEC, 15).coerceIn(5, 60))
    }
    var skipForwardSec by remember {
        mutableIntStateOf(playerPrefs.getInt(AudiobookSessionCommands.SKIP_FORWARD_SEC, 30).coerceIn(5, 60))
    }

    LaunchedEffect(Unit) {
        nocturnePrefs.refreshPendingCount()
        val (bytes, bInfo) = withContext(Dispatchers.IO) {
            downloadManager.totalStorageBytes() to backupManager.existingBackupInfo()
        }
        totalBytes = bytes
        backupInfo = bInfo
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                storageFolder.refreshState()
                nocturneInstalled = NocturneBridgePrefs.isNocturneInstalled(context)
                scope.launch { nocturnePrefs.refreshPendingCount() }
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
            backupInfo = backupManager.existingBackupInfo()
            MiniNotif.show(context, "Folder updated: ${resolved.absolutePath}")
        } else {
            MiniNotif.show(context, "Grant All-Files access first to write to a custom folder")
        }
    }

    val backupFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        scope.launch {
            val result = backupManager.restoreFromUri(uri)
            backupBusy = false
            result.onSuccess { summary ->
                MiniNotif.show(
                    context,
                    "Restored ${summary.worksRestored} books · ${summary.progressRestored} positions · ${summary.bookmarksRestored} bookmarks",
                    long = true,
                )
            }.onFailure { err ->
                MiniNotif.show(context, "Restore failed: ${err.message ?: "invalid backup"}")
            }
        }
    }

    MotionBottomSheet(
        visibleState = visible,
        onDismiss = onDismiss,
        isDark = isDark,
        panelModifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "AudPlayBooks Settings",
                fontFamily = SnProFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 23.sp,
                color = ink,
                modifier = Modifier.semantics { heading() },
            )

            // Theme
            SectionCard(isDark) {
                Text(
                    text = "Theme",
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = ink,
                    modifier = Modifier.semantics { heading() },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChoiceChip("System", theme == AppTheme.SYSTEM) {
                        scope.launch { settings.edit { it[AppThemePrefs.KEY] = AppTheme.SYSTEM.name } }
                    }
                    ChoiceChip("Alucard (Light)", theme == AppTheme.LIGHT) {
                        scope.launch { settings.edit { it[AppThemePrefs.KEY] = AppTheme.LIGHT.name } }
                    }
                    ChoiceChip("Dracula (Dark)", theme == AppTheme.DARK) {
                        scope.launch { settings.edit { it[AppThemePrefs.KEY] = AppTheme.DARK.name } }
                    }
                }
                Text(
                    text = "English audiobooks · AudioBookBay #1 priority with fallback",
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }

            // Playback Skip Intervals
            SectionCard(isDark) {
                Text(
                    text = "Playback Skip Intervals",
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = ink,
                    modifier = Modifier.semantics { heading() },
                )
                fun updateSkipIntervals(newBack: Int, newForward: Int) {
                    skipBackSec = newBack
                    skipForwardSec = newForward
                    playerPrefs.edit()
                        .putInt(AudiobookSessionCommands.SKIP_BACK_SEC, newBack)
                        .putInt(AudiobookSessionCommands.SKIP_FORWARD_SEC, newForward)
                        .apply()
                    playerState.updateSkipIntervals(newBack, newForward)
                    playerState.controller?.sendCustomCommand(
                        AudiobookSessionCommands.setSkipIntervals,
                        android.os.Bundle().apply {
                            putInt(AudiobookSessionCommands.SKIP_BACK_SEC, newBack)
                            putInt(AudiobookSessionCommands.SKIP_FORWARD_SEC, newForward)
                        },
                    )
                }
                Text(
                    text = "Rewind step (long-press in player jumps −60s)",
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 12.sp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(5, 10, 15, 30, 45, 60).forEach { sec ->
                        ChoiceChip("${sec}s", skipBackSec == sec) {
                            updateSkipIntervals(sec, skipForwardSec)
                        }
                    }
                }
                Text(
                    text = "Forward step (long-press in player jumps +60s)",
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 12.sp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(10, 15, 30, 45, 60).forEach { sec ->
                        ChoiceChip("${sec}s", skipForwardSec == sec) {
                            updateSkipIntervals(skipBackSec, sec)
                        }
                    }
                }
            }

            // NocturneTXT Integration
            SectionCard(isDark) {
                val badgeColor = if (nocturneInstalled) appSuccess(isDark) else appTertiary(isDark)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "NocturneTXT Integration",
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = ink,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(badgeColor.copy(alpha = 0.18f))
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (nocturneInstalled) "Connected" else "Waiting for app",
                            color = badgeColor,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                        )
                    }
                }
                Text(
                    text = "When NocturneTXT finds an AudioBookBay magnet link for a tracked release, AudPlayBooks can automatically download it sequentially so it's ready to play offline.",
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                SettingToggleRow(
                    title = "Auto-download magnets from NocturneTXT",
                    checked = autoDownload,
                    onCheckedChange = { nocturnePrefs.setAutoDownloadEnabled(it) },
                )
                SettingToggleRow(
                    title = "Wi-Fi only for auto-downloads",
                    checked = wifiOnly,
                    enabled = autoDownload,
                    onCheckedChange = {
                        nocturnePrefs.setWifiOnly(it)
                        com.example.myapplication.audiobooks.integration.NocturnePeriodicSyncWorker.ensureScheduled(context)
                    },
                )
                SettingToggleRow(
                    title = "Sync finished books back to NocturneTXT",
                    checked = syncFinished,
                    onCheckedChange = { nocturnePrefs.setSyncFinishedToNocturne(it) },
                )
                if (pendingCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "$pendingCount queued for Wi-Fi",
                            color = primary,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                NocturneDownloadWorker.enqueueNow(context, forceCellular = true)
                                MiniNotif.show(context, "Starting queued NocturneTXT downloads…")
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = onPrimary),
                            shape = CircleShape,
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                        ) {
                            Text("Download Now", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                if (nocturneInstalled) {
                    OutlinedButton(
                        enabled = !syncingNocturne,
                        onClick = {
                            syncingNocturne = true
                            scope.launch {
                                val added = NocturneContentProviderSync.pullAndSchedule(
                                    context = context,
                                    bridgePrefs = nocturnePrefs,
                                    downloadManager = downloadManager,
                                    repository = repository,
                                    forceCellular = !wifiOnly,
                                )
                                syncingNocturne = false
                                MiniNotif.show(
                                    context,
                                    if (added > 0) "Synced $added release(s) from NocturneTXT"
                                    else "No new NocturneTXT releases pending",
                                )
                            }
                        },
                        shape = CircleShape,
                        border = outlineBorder,
                        colors = outlinedColors,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text(
                            text = if (syncingNocturne) "Syncing…" else "Sync from NocturneTXT",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                lastEvent?.let { event ->
                    Text(
                        text = "Last event: $event",
                        color = muted,
                        fontFamily = SnProFamily,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }

            // AudioBookBay Mirror
            SectionCard(isDark) {
                Text(
                    text = "AudioBookBay Mirror",
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "Active order: ${nocturnePrefs.activeAbbMirrors().joinToString(" → ")}" +
                        (syncedMirror.takeIf { it.isNotBlank() }?.let { "\nSynced from NocturneTXT: $it" } ?: ""),
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                OutlinedTextField(
                    value = mirrorDraft,
                    onValueChange = { mirrorDraft = it },
                    singleLine = true,
                    placeholder = { Text("https://audiobookbay.lu", fontSize = 14.sp) },
                    shape = RoundedCornerShape(14.dp),
                    colors = appTextFieldColors(isDark),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            val saved = nocturnePrefs.setCustomAbbMirror(mirrorDraft)
                            mirrorDraft = saved
                            MiniNotif.show(context, if (saved.isBlank()) "Mirror cleared (Auto)" else "Saved ABB mirror: $saved")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = onPrimary),
                        shape = CircleShape,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Save Mirror", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            nocturnePrefs.setCustomAbbMirror("")
                            mirrorDraft = ""
                            MiniNotif.show(context, "ABB mirror reset to Auto (.lu → .is → .li)")
                        },
                        shape = CircleShape,
                        border = outlineBorder,
                        colors = outlinedColors,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Reset to Auto", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Shared Download Folder
            SectionCard(isDark) {
                Text(
                    text = "Shared Download Folder",
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = if (isShared) {
                        "Shared storage enabled — downloads play immediately while saving here and remain usable by other apps."
                    } else {
                        "Grant All-Files access so audiobooks download sequentially into a shared folder usable by other apps."
                    },
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                Text(
                    text = folderPath,
                    color = ink,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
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
                            colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = onPrimary),
                            shape = CircleShape,
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                        ) {
                            Text("Grant Storage Access", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    OutlinedButton(
                        onClick = { runCatching { folderPicker.launch(null) } },
                        shape = CircleShape,
                        border = outlineBorder,
                        colors = outlinedColors,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Choose Folder", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    OutlinedButton(
                        onClick = {
                            storageFolder.resetToDefault()
                            MiniNotif.show(context, "Reset to default folder")
                        },
                        shape = CircleShape,
                        border = outlineBorder,
                        colors = outlinedColors,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Reset", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    OutlinedButton(
                        enabled = !scanningFolder,
                        onClick = {
                            scanningFolder = true
                            scope.launch {
                                val prunedDisk = runCatching { downloadManager.pruneDeletedFromDisk() }.getOrDefault(0)
                                val result = runCatching {
                                    sharedFolderSource.scanAndImport(repository, downloadManager.trackedLocalPaths())
                                }.getOrNull()
                                val imported = result?.imported ?: 0
                                val removed = (result?.removed ?: 0) + prunedDisk
                                scanningFolder = false
                                totalBytes = downloadManager.totalStorageBytes()
                                val msg = when {
                                    imported > 0 && removed > 0 -> "Imported $imported, removed $removed deleted"
                                    imported > 0 -> "Imported $imported new audiobook(s)"
                                    removed > 0 -> "Removed $removed deleted audiobook(s)"
                                    else -> "Folder is up to date"
                                }
                                MiniNotif.show(context, msg)
                            }
                        },
                        shape = CircleShape,
                        border = outlineBorder,
                        colors = outlinedColors,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text(if (scanningFolder) "Scanning…" else "Scan Now", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Downloads & Storage
            SectionCard(isDark) {
                Text(
                    text = "Downloads & Storage",
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "Listening starts a single sequential download straight into your selected folder (no duplicate stream cache).\nWi-Fi: downloads full book.\nCellular: keeps a 100 MB rolling lookahead, refilling below 25 MB.",
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                SettingToggleRow(
                    title = "Auto-delete files after finishing",
                    checked = autoDelete,
                    onCheckedChange = { nocturnePrefs.setAutoDeleteOnFinish(it) },
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Downloaded audiobooks: ${formatMb(totalBytes)}",
                        color = ink,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { downloadManager.clearAll() }
                                totalBytes = downloadManager.totalStorageBytes()
                                MiniNotif.show(context, "All downloads cleared")
                            }
                        },
                        shape = CircleShape,
                        border = outlineBorder,
                        colors = outlinedColors,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Clear All", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Backup & Restore
            SectionCard(isDark) {
                Text(
                    text = "Backup & Restore",
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "Saves your library, listening positions, bookmarks, magnet links, and audio settings to ${AudiobookBackupManager.BACKUP_FILENAME} in your shared folder.",
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                val info = backupInfo
                if (info != null) {
                    val whenStr = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
                        .format(Date(info.lastModifiedMs))
                    val kb = (info.sizeBytes / 1024L).coerceAtLeast(1L)
                    Text(
                        text = "Last backup: $whenStr ($kb KB)",
                        color = primary,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        enabled = !backupBusy,
                        onClick = {
                            backupBusy = true
                            scope.launch {
                                val res = backupManager.exportToSharedFolder()
                                backupBusy = false
                                backupInfo = backupManager.existingBackupInfo()
                                res.onSuccess { summary ->
                                    MiniNotif.show(
                                        context,
                                        "Backed up ${summary.worksCount} books · ${summary.bookmarksCount} bookmarks",
                                        long = true,
                                    )
                                }.onFailure { err ->
                                    MiniNotif.show(context, "Backup failed: ${err.message ?: "error"}")
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = onPrimary),
                        shape = CircleShape,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Backup Now", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (info != null) {
                        OutlinedButton(
                            enabled = !backupBusy,
                            onClick = {
                                backupBusy = true
                                scope.launch {
                                    val res = backupManager.restoreFromSharedFolder()
                                    backupBusy = false
                                    res.onSuccess { summary ->
                                        MiniNotif.show(
                                            context,
                                            "Restored ${summary.worksRestored} books · ${summary.progressRestored} positions · ${summary.bookmarksRestored} bookmarks",
                                            long = true,
                                        )
                                    }.onFailure { err ->
                                        MiniNotif.show(context, "Restore failed: ${err.message ?: "error"}")
                                    }
                                }
                            },
                            shape = CircleShape,
                            border = outlineBorder,
                            colors = outlinedColors,
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                        ) {
                            Text("Restore", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    OutlinedButton(
                        enabled = !backupBusy,
                        onClick = { backupFilePicker.launch(arrayOf("application/json", "*/*")) },
                        shape = CircleShape,
                        border = outlineBorder,
                        colors = outlinedColors,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Restore File…", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp),
    ) {
        Text(
            text = title,
            color = if (enabled) ink else muted,
            fontFamily = SnProFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = appSwitchColors(),
        )
    }
}

@Composable
private fun SectionCard(isDark: Boolean, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(IosDesign.groupRowBackground(isDark))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(CircleShape)
            .background(if (selected) primary else MaterialTheme.colorScheme.surfaceVariant)
            .border(
                width = 1.dp,
                color = if (selected) primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.7f),
                shape = CircleShape,
            )
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) onPrimary else MaterialTheme.colorScheme.onSurface,
            fontFamily = SnProFamily,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontSize = 13.sp,
        )
    }
}

private fun formatMb(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))
