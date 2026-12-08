package com.example.myapplication.audiobooks.ui

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.example.myapplication.audiobooks.data.remote.audiobookshelfLogin
import com.example.myapplication.audiobooks.data.remote.web.SourceHttp
import com.example.myapplication.audiobooks.playback.AudiobookStreamCache
import com.example.myapplication.audiobooks.torrent.TorrentEngine
import com.example.myapplication.data.local.AppLanguagePrefs
import com.example.myapplication.data.local.AppTheme
import com.example.myapplication.data.local.AppThemePrefs
import com.example.myapplication.media.source.PlaybackSourceConfigStore
import com.example.myapplication.media.source.UserAccountConfig
import com.example.myapplication.media.source.UserAccountKind
import com.example.myapplication.network.AppLanguage
import com.example.myapplication.network.TokenBucketRateLimiter
import com.example.myapplication.ui.shared.components.MotionBottomSheet
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.theme.BrandOrange
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koin.compose.koinInject
import org.koin.core.qualifier.named

@Composable
fun AudiobookSettingsSheet(
    visible: MutableTransitionState<Boolean>,
    language: AppLanguage,
    theme: AppTheme,
    onDismiss: () -> Unit,
) {
    val store: PlaybackSourceConfigStore = koinInject()
    val settings: DataStore<Preferences> = koinInject(named("settings"))
    val okHttp: OkHttpClient = koinInject()
    val streamCache: AudiobookStreamCache = koinInject()
    val torrentEngine: TorrentEngine = koinInject()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isDark = isAppInDarkTheme()
    val ru = language == AppLanguage.RU

    var cacheBytes by remember { mutableLongStateOf(streamCache.sizeBytes()) }
    var torrentBytes by remember { mutableLongStateOf(torrentEngine.storageBytes()) }

    val savedAbs = remember { store.account(UserAccountKind.AUDIOBOOKSHELF) }
    var absUrl by remember { mutableStateOf(savedAbs?.baseUrl.orEmpty()) }
    var absUser by remember { mutableStateOf(savedAbs?.username.orEmpty()) }
    var absPass by remember { mutableStateOf(savedAbs?.password.orEmpty()) }
    var absHttp by remember { mutableStateOf(savedAbs?.allowInsecureHttp ?: false) }

    val savedSub = remember { store.account(UserAccountKind.SUBSONIC) }
    var subUrl by remember { mutableStateOf(savedSub?.baseUrl.orEmpty()) }
    var subUser by remember { mutableStateOf(savedSub?.username.orEmpty()) }
    var subPass by remember { mutableStateOf(savedSub?.password.orEmpty()) }
    var subHttp by remember { mutableStateOf(savedSub?.allowInsecureHttp ?: false) }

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
                text = if (ru) "Настройки AudPlayBooks" else "AudPlayBooks Settings",
                fontFamily = SnProFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                color = MaterialTheme.colorScheme.onBackground,
            )

            // Language & Theme
            SectionCard(isDark) {
                Text(
                    if (ru) "Язык" else "Language",
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip("English", language == AppLanguage.EN) {
                        scope.launch { settings.edit { it[AppLanguagePrefs.KEY] = AppLanguage.EN.name } }
                    }
                    ChoiceChip("Русский", language == AppLanguage.RU) {
                        scope.launch { settings.edit { it[AppLanguagePrefs.KEY] = AppLanguage.RU.name } }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (ru) "Тема" else "Theme",
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip(if (ru) "Система" else "System", theme == AppTheme.SYSTEM) {
                        scope.launch { settings.edit { it[AppThemePrefs.KEY] = AppTheme.SYSTEM.name } }
                    }
                    ChoiceChip(if (ru) "Светлая" else "Light", theme == AppTheme.LIGHT) {
                        scope.launch { settings.edit { it[AppThemePrefs.KEY] = AppTheme.LIGHT.name } }
                    }
                    ChoiceChip(if (ru) "Тёмная" else "Dark", theme == AppTheme.DARK) {
                        scope.launch { settings.edit { it[AppThemePrefs.KEY] = AppTheme.DARK.name } }
                    }
                }
            }

            // Audiobookshelf
            SectionCard(isDark) {
                Text("Audiobookshelf", fontFamily = SnProFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                OutlinedTextField(
                    value = absUrl,
                    onValueChange = { absUrl = it },
                    label = { Text("Server URL (https://...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = absUser,
                    onValueChange = { absUser = it },
                    label = { Text(if (ru) "Логин" else "Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = absPass,
                    onValueChange = { absPass = it },
                    label = { Text(if (ru) "Пароль" else "Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(if (ru) "Разрешить HTTP (локальная сеть)" else "Allow HTTP (LAN)", Modifier.weight(1f), fontSize = 14.sp)
                    Switch(checked = absHttp, onCheckedChange = { absHttp = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val cfg = UserAccountConfig(absUser, absPass, absUrl, absHttp)
                            if (!cfg.isValidFor(UserAccountKind.AUDIOBOOKSHELF)) {
                                MiniNotif.show(context, if (ru) "Заполните URL, логин и пароль" else "Fill URL, username & password")
                                return@Button
                            }
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    audiobookshelfLogin(SourceHttp(okHttp, TokenBucketRateLimiter(3.0, 2.0)), cfg)
                                }
                                if (ok) {
                                    store.saveAccount(UserAccountKind.AUDIOBOOKSHELF, cfg)
                                    MiniNotif.show(context, if (ru) "Audiobookshelf подключён" else "Audiobookshelf connected")
                                } else {
                                    MiniNotif.show(context, if (ru) "Ошибка входа Audiobookshelf" else "Audiobookshelf login failed")
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandOrange),
                    ) {
                        Text(if (ru) "Проверить и сохранить" else "Test & Save")
                    }
                    OutlinedButton(onClick = {
                        store.clearAccount(UserAccountKind.AUDIOBOOKSHELF)
                        absUrl = ""; absUser = ""; absPass = ""
                        MiniNotif.show(context, if (ru) "Отключено" else "Cleared")
                    }) {
                        Text(if (ru) "Сброс" else "Clear")
                    }
                }
            }

            // Subsonic
            SectionCard(isDark) {
                Text("Subsonic / Navidrome", fontFamily = SnProFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                OutlinedTextField(
                    value = subUrl,
                    onValueChange = { subUrl = it },
                    label = { Text("Server URL (https://...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = subUser,
                    onValueChange = { subUser = it },
                    label = { Text(if (ru) "Логин" else "Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = subPass,
                    onValueChange = { subPass = it },
                    label = { Text(if (ru) "Пароль" else "Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(if (ru) "Разрешить HTTP (локальная сеть)" else "Allow HTTP (LAN)", Modifier.weight(1f), fontSize = 14.sp)
                    Switch(checked = subHttp, onCheckedChange = { subHttp = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val cfg = UserAccountConfig(subUser, subPass, subUrl, subHttp)
                            if (!cfg.isValidFor(UserAccountKind.SUBSONIC)) {
                                MiniNotif.show(context, if (ru) "Заполните URL, логин и пароль" else "Fill URL, username & password")
                                return@Button
                            }
                            store.saveAccount(UserAccountKind.SUBSONIC, cfg)
                            MiniNotif.show(context, if (ru) "Subsonic сохранён" else "Subsonic saved")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandOrange),
                    ) {
                        Text(if (ru) "Сохранить" else "Save")
                    }
                    OutlinedButton(onClick = {
                        store.clearAccount(UserAccountKind.SUBSONIC)
                        subUrl = ""; subUser = ""; subPass = ""
                        MiniNotif.show(context, if (ru) "Отключено" else "Cleared")
                    }) {
                        Text(if (ru) "Сброс" else "Clear")
                    }
                }
            }

            // Storage & Cache
            SectionCard(isDark) {
                Text(if (ru) "Кэш и торренты" else "Storage & Cache", fontFamily = SnProFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "${if (ru) "Аудиокэш" else "Stream cache"}: ${formatMb(cacheBytes)}",
                        modifier = Modifier.weight(1f),
                        fontSize = 14.sp,
                    )
                    OutlinedButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { streamCache.clear() }
                            cacheBytes = streamCache.sizeBytes()
                            MiniNotif.show(context, if (ru) "Кэш очищен" else "Stream cache cleared")
                        }
                    }) {
                        Text(if (ru) "Очистить" else "Clear")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "${if (ru) "Торренты" else "Torrent cache"}: ${formatMb(torrentBytes)}",
                        modifier = Modifier.weight(1f),
                        fontSize = 14.sp,
                    )
                    OutlinedButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { torrentEngine.clearAll() }
                            torrentBytes = torrentEngine.storageBytes()
                            MiniNotif.show(context, if (ru) "Торренты удалены" else "Torrents cleared")
                        }
                    }) {
                        Text(if (ru) "Очистить" else "Clear")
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
