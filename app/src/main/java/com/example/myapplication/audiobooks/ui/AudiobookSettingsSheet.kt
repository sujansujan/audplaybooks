package com.example.myapplication.audiobooks.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import com.example.myapplication.audiobooks.data.local.AudiobookStorageFolder
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.data.local.AppTheme
import com.example.myapplication.data.local.AppThemePrefs
import com.example.myapplication.network.AppLanguage
import com.example.myapplication.ui.shared.components.MotionBottomSheet
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.theme.IosDesign
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import org.koin.core.qualifier.named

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
    val folderPath by storageFolder.folderPath.collectAsStateWithLifecycle()
    val isShared by storageFolder.isSharedAccessible.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isDark = isAppInDarkTheme()

    var totalBytes by remember { mutableLongStateOf(downloadManager.totalStorageBytes()) }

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
            MiniNotif.show(context, "Folder updated: ${resolved.absolutePath}")
        } else {
            MiniNotif.show(context, "Grant All-Files access first to write to a custom folder")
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
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "AudPlayBooks Settings",
                fontFamily = SnProFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                color = MaterialTheme.colorScheme.onBackground,
            )

            // Theme
            SectionCard(isDark) {
                Text(
                    "Theme",
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                )
            }

            // Shared Download Folder
            SectionCard(isDark) {
                Text("Shared Download Folder", fontFamily = SnProFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    text = if (isShared) "Shared storage enabled — downloads play immediately while saving here and remain usable by other apps."
                    else "Grant All-Files access so audiobooks download sequentially into a shared folder usable by other apps.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = SnProFamily,
                    fontSize = 12.sp,
                )
                Text(
                    text = folderPath,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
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
                            Text("Grant Storage Access", fontSize = 12.sp)
                        }
                    }
                    OutlinedButton(onClick = { runCatching { folderPicker.launch(null) } }, shape = CircleShape) {
                        Text("Choose Folder", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            storageFolder.resetToDefault()
                            MiniNotif.show(context, "Reset to default folder")
                        },
                        shape = CircleShape,
                    ) {
                        Text("Reset", fontSize = 12.sp)
                    }
                }
            }

            // Downloads & Storage
            SectionCard(isDark) {
                Text("Downloads & Storage", fontFamily = SnProFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    "Listening starts a single sequential download straight into your selected folder (no duplicate stream cache).\nWi-Fi: downloads full book.\nCellular: keeps a 100 MB rolling lookahead, refilling below 25 MB.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = SnProFamily,
                    fontSize = 12.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Downloaded audiobooks: ${formatMb(totalBytes)}",
                        modifier = Modifier.weight(1f),
                        fontSize = 14.sp,
                    )
                    OutlinedButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { downloadManager.clearAll() }
                            totalBytes = downloadManager.totalStorageBytes()
                            MiniNotif.show(context, "All downloads cleared")
                        }
                    }) {
                        Text("Clear All")
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(isDark: Boolean, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(IosDesign.groupRowBackground(isDark))
            .padding(14.dp),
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
            .clip(CircleShape)
            .background(if (selected) primary else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = if (selected) onPrimary else MaterialTheme.colorScheme.onSurface,
            fontFamily = SnProFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
        )
    }
}

private fun formatMb(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))
