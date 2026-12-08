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
import com.example.myapplication.audiobooks.playback.AudiobookStreamCache
import com.example.myapplication.audiobooks.torrent.TorrentEngine
import com.example.myapplication.data.local.AppTheme
import com.example.myapplication.data.local.AppThemePrefs
import com.example.myapplication.network.AppLanguage
import com.example.myapplication.ui.shared.components.MotionBottomSheet
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.theme.BrandOrange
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
    val streamCache: AudiobookStreamCache = koinInject()
    val torrentEngine: TorrentEngine = koinInject()
    val storageFolder: AudiobookStorageFolder = koinInject()
    val folderPath by storageFolder.folderPath.collectAsStateWithLifecycle()
    val isShared by storageFolder.isSharedAccessible.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isDark = isAppInDarkTheme()

    var cacheBytes by remember { mutableLongStateOf(streamCache.sizeBytes()) }
    var torrentBytes by remember { mutableLongStateOf(torrentEngine.storageBytes()) }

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
                    ChoiceChip("Light", theme == AppTheme.LIGHT) {
                        scope.launch { settings.edit { it[AppThemePrefs.KEY] = AppTheme.LIGHT.name } }
                    }
                    ChoiceChip("Dark", theme == AppTheme.DARK) {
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

            // Shared Download & Cache Folder
            SectionCard(isDark) {
                Text("Download & Cache Folder", fontFamily = SnProFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    text = if (isShared) "Shared storage enabled — other audiobook apps can read downloaded files here."
                    else "Grant All-Files access so audiobooks download into a shared folder usable by other apps.",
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
                            colors = ButtonDefaults.buttonColors(containerColor = BrandOrange),
                            shape = CircleShape,
                        ) {
                            Text("Grant Storage Access", color = Color.White, fontSize = 12.sp)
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

            // Storage & Cache
            SectionCard(isDark) {
                Text("Storage & Cache", fontFamily = SnProFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    "Wi-Fi: sequentially caches the full book in background.\nCellular: keeps a 100 MB rolling buffer ahead, refilling when < 25 MB remains.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = SnProFamily,
                    fontSize = 12.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Stream cache: ${formatMb(cacheBytes)}",
                        modifier = Modifier.weight(1f),
                        fontSize = 14.sp,
                    )
                    OutlinedButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { streamCache.clear() }
                            cacheBytes = streamCache.sizeBytes()
                            MiniNotif.show(context, "Stream cache cleared")
                        }
                    }) {
                        Text("Clear")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Torrent storage: ${formatMb(torrentBytes)}",
                        modifier = Modifier.weight(1f),
                        fontSize = 14.sp,
                    )
                    OutlinedButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { torrentEngine.clearAll() }
                            torrentBytes = torrentEngine.storageBytes()
                            MiniNotif.show(context, "Torrents cleared")
                        }
                    }) {
                        Text("Clear")
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(isDark: Boolean, content: @Composable () -> Unit) {
    val bg = if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) BrandOrange else Color.Gray.copy(alpha = 0.2f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onBackground,
            fontFamily = SnProFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
        )
    }
}

private fun formatMb(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))
