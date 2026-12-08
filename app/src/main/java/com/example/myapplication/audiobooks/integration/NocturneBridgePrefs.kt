package com.example.myapplication.audiobooks.integration

import android.content.Context
import android.content.pm.PackageManager
import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

@Serializable
data class PendingNocturneMagnet(
    val hash: String,
    val magnetUri: String,
    val title: String = "",
    val authors: String = "",
    val narrators: String = "",
    val coverUrl: String = "",
    val asin: String = "",
    val queuedAtMs: Long = 0L,
)

/**
 * Preferences and persistent Wi-Fi queue for incoming magnet releases from NocturneTXT.
 */
class NocturneBridgePrefs(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val pendingStore = JsonMapFileStore(
        File(context.filesDir, "audiobooks/nocturne_pending.json"),
        PendingNocturneMagnet.serializer(),
        "NocturnePending",
    )

    private val _autoDownloadEnabled = MutableStateFlow(prefs.getBoolean(KEY_AUTO_DOWNLOAD, true))
    val autoDownloadEnabled: StateFlow<Boolean> = _autoDownloadEnabled.asStateFlow()

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, true))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    private val _lastEvent = MutableStateFlow(prefs.getString(KEY_LAST_EVENT, null))
    val lastEvent: StateFlow<String?> = _lastEvent.asStateFlow()

    private val _pendingCount = MutableStateFlow(0)
    val pendingCount: StateFlow<Int> = _pendingCount.asStateFlow()

    fun isAutoDownloadEnabled(): Boolean = _autoDownloadEnabled.value

    fun isWifiOnly(): Boolean = _wifiOnly.value

    fun setAutoDownloadEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD, enabled).apply()
        _autoDownloadEnabled.value = enabled
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, wifiOnly).apply()
        _wifiOnly.value = wifiOnly
    }

    fun recordEvent(message: String) {
        prefs.edit().putString(KEY_LAST_EVENT, message).apply()
        _lastEvent.value = message
    }

    suspend fun enqueuePending(item: PendingNocturneMagnet) {
        pendingStore.ensureLoaded()
        pendingStore.update { it + (item.hash.lowercase() to item.copy(hash = item.hash.lowercase())) }
        _pendingCount.value = pendingStore.value.size
    }

    suspend fun removePending(hash: String) {
        pendingStore.ensureLoaded()
        pendingStore.update { it - hash.lowercase() }
        _pendingCount.value = pendingStore.value.size
    }

    suspend fun allPending(): List<PendingNocturneMagnet> {
        pendingStore.ensureLoaded()
        val list = pendingStore.value.values.sortedBy { it.queuedAtMs }
        _pendingCount.value = list.size
        return list
    }

    suspend fun refreshPendingCount() {
        pendingStore.ensureLoaded()
        _pendingCount.value = pendingStore.value.size
    }

    companion object {
        const val NOCTURNE_PACKAGE = "com.plaintext.audible"
        private const val PREFS_NAME = "nocturne_bridge"
        private const val KEY_AUTO_DOWNLOAD = "auto_download_enabled"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_LAST_EVENT = "last_event"

        fun isNocturneInstalled(context: Context): Boolean =
            runCatching {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(NOCTURNE_PACKAGE, PackageManager.GET_ACTIVITIES)
            }.isSuccess
    }
}
