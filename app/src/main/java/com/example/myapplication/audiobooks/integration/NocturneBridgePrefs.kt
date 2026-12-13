package com.example.myapplication.audiobooks.integration

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.example.myapplication.data.local.JsonMapFileStore
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer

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
    val forceCellular: Boolean = false,
    val abbMirror: String = "",
    val attempts: Int = 0,
    val lastError: String? = null,
)

/**
 * Preferences, persistent download queue, processed/dismissed hash tracking, Audible ASIN mapping,
 * and ABB mirror configuration for reliable two-way integration with NocturneTXT (`com.plaintext.audible`).
 */
class NocturneBridgePrefs(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val pendingStore = JsonMapFileStore(
        File(context.filesDir, "audiobooks/nocturne_pending.json"),
        PendingNocturneMagnet.serializer(),
        "NocturnePending",
    )
    private val processedStore = JsonMapFileStore(
        File(context.filesDir, "audiobooks/nocturne_processed.json"),
        Long.serializer(),
        "NocturneProcessed",
    )
    private val asinStore = JsonMapFileStore(
        File(context.filesDir, "audiobooks/nocturne_asins.json"),
        String.serializer(),
        "NocturneAsins",
    )

    private val _autoDownloadEnabled = MutableStateFlow(prefs.getBoolean(KEY_AUTO_DOWNLOAD, true))
    val autoDownloadEnabled: StateFlow<Boolean> = _autoDownloadEnabled.asStateFlow()

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, true))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    private val _syncFinishedToNocturne = MutableStateFlow(prefs.getBoolean(KEY_SYNC_FINISHED, true))
    val syncFinishedToNocturne: StateFlow<Boolean> = _syncFinishedToNocturne.asStateFlow()

    private val _autoDeleteOnFinish = MutableStateFlow(prefs.getBoolean(KEY_AUTO_DELETE_FINISHED, false))
    val autoDeleteOnFinish: StateFlow<Boolean> = _autoDeleteOnFinish.asStateFlow()

    private val _customAbbMirror = MutableStateFlow(prefs.getString(KEY_CUSTOM_ABB_MIRROR, "").orEmpty())
    val customAbbMirror: StateFlow<String> = _customAbbMirror.asStateFlow()

    private val _syncedAbbMirror = MutableStateFlow(prefs.getString(KEY_SYNCED_ABB_MIRROR, "").orEmpty())
    val syncedAbbMirror: StateFlow<String> = _syncedAbbMirror.asStateFlow()

    private val _lastEvent = MutableStateFlow(prefs.getString(KEY_LAST_EVENT, null))
    val lastEvent: StateFlow<String?> = _lastEvent.asStateFlow()

    private val _pendingCount = MutableStateFlow(0)
    val pendingCount: StateFlow<Int> = _pendingCount.asStateFlow()

    fun isAutoDownloadEnabled(): Boolean = _autoDownloadEnabled.value

    fun isWifiOnly(): Boolean = _wifiOnly.value

    fun isSyncFinishedEnabled(): Boolean = _syncFinishedToNocturne.value

    fun isAutoDeleteOnFinish(): Boolean = _autoDeleteOnFinish.value

    fun setAutoDownloadEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD, enabled).apply()
        _autoDownloadEnabled.value = enabled
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, wifiOnly).apply()
        _wifiOnly.value = wifiOnly
    }

    fun setSyncFinishedToNocturne(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SYNC_FINISHED, enabled).apply()
        _syncFinishedToNocturne.value = enabled
    }

    fun setAutoDeleteOnFinish(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_DELETE_FINISHED, enabled).apply()
        _autoDeleteOnFinish.value = enabled
    }

    fun setCustomAbbMirror(raw: String): String {
        val normalized = normalizeMirrorUrl(raw)
        prefs.edit().putString(KEY_CUSTOM_ABB_MIRROR, normalized).apply()
        _customAbbMirror.value = normalized
        return normalized
    }

    fun recordSyncedAbbMirror(raw: String) {
        val normalized = normalizeMirrorUrl(raw)
        if (normalized.isEmpty()) return
        prefs.edit().putString(KEY_SYNCED_ABB_MIRROR, normalized).apply()
        _syncedAbbMirror.value = normalized
    }

    fun activeAbbMirrors(): List<String> =
        activeAbbMirrors(_customAbbMirror.value, _syncedAbbMirror.value)

    fun recordEvent(message: String) {
        prefs.edit().putString(KEY_LAST_EVENT, message).apply()
        _lastEvent.value = message
    }

    suspend fun enqueuePending(item: PendingNocturneMagnet) {
        val cleanHash = item.hash.trim().lowercase()
        if (cleanHash.isEmpty()) return
        pendingStore.ensureLoaded()
        pendingStore.update { current ->
            val existing = current[cleanHash]
            val merged = mergePendingItem(existing, item.copy(hash = cleanHash))
            current + (cleanHash to merged)
        }
        _pendingCount.value = pendingStore.value.size
    }

    suspend fun removePending(hash: String) {
        val cleanHash = hash.trim().lowercase()
        pendingStore.ensureLoaded()
        pendingStore.update { it - cleanHash }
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

    suspend fun recordAttemptFailed(hash: String, error: String): Int {
        val cleanHash = hash.trim().lowercase()
        pendingStore.ensureLoaded()
        var newAttempts = 1
        pendingStore.update { current ->
            val existing = current[cleanHash] ?: return@update current
            newAttempts = existing.attempts + 1
            current + (cleanHash to existing.copy(attempts = newAttempts, lastError = error))
        }
        return newAttempts
    }

    suspend fun markProcessed(hash: String) {
        val cleanHash = hash.trim().lowercase()
        if (cleanHash.isEmpty()) return
        processedStore.ensureLoaded()
        processedStore.update { it + (cleanHash to System.currentTimeMillis()) }
    }

    suspend fun unmarkProcessed(hash: String) {
        val cleanHash = hash.trim().lowercase()
        if (cleanHash.isEmpty()) return
        processedStore.ensureLoaded()
        processedStore.update { it - cleanHash }
    }

    suspend fun isProcessed(hash: String): Boolean {
        val cleanHash = hash.trim().lowercase()
        if (cleanHash.isEmpty()) return false
        processedStore.ensureLoaded()
        return processedStore[cleanHash] != null
    }

    fun sendMagnetAckToNocturne(asin: String, hash: String) {
        if (!isNocturneInstalled(context)) return
        val cleanAsin = asin.trim()
        val cleanHash = hash.trim().lowercase()
        if (cleanAsin.isEmpty() && cleanHash.isEmpty()) return
        val intent = Intent(ACTION_NOCTURNE_MAGNET_ACK).apply {
            setPackage(NOCTURNE_PACKAGE)
            component = ComponentName(NOCTURNE_PACKAGE, NOCTURNE_EXTERNAL_RECEIVER)
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(EXTRA_ASIN, cleanAsin)
            putExtra(EXTRA_HASH, cleanHash)
        }
        runCatching { context.sendBroadcast(intent) }
    }

    suspend fun recordAsin(workId: String, variantId: String, asin: String) {
        val clean = asin.trim()
        if (clean.isEmpty()) return
        asinStore.ensureLoaded()
        asinStore.update { map ->
            buildMap {
                putAll(map)
                if (workId.isNotBlank()) put("w:$workId", clean)
                if (variantId.isNotBlank()) put("v:$variantId", clean)
            }
        }
    }

    suspend fun asinFor(workId: String, variantId: String?): String? {
        asinStore.ensureLoaded()
        return variantId?.let { asinStore["v:$it"] } ?: asinStore["w:$workId"]
    }

    suspend fun notifyNocturneBookFinished(
        workId: String,
        variantId: String?,
        title: String,
        authors: List<String>,
    ) {
        if (!isSyncFinishedEnabled() || !isNocturneInstalled(context)) return
        val asin = asinFor(workId, variantId).orEmpty()
        if (asin.isBlank() && title.isBlank()) return
        val intent = Intent(ACTION_NOCTURNE_EXTERNAL_MARK_READ).apply {
            setPackage(NOCTURNE_PACKAGE)
            component = ComponentName(NOCTURNE_PACKAGE, NOCTURNE_EXTERNAL_RECEIVER)
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(EXTRA_ASIN, asin)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_AUTHORS, authors.joinToString(", "))
        }
        runCatching {
            context.sendBroadcast(intent)
            recordEvent("Synced finished to NocturneTXT: ${title.ifBlank { asin }}")
        }
    }

    companion object {
        const val NOCTURNE_PACKAGE = "com.plaintext.audible"
        const val NOCTURNE_EXTERNAL_RECEIVER = "com.plaintext.audible.worker.ExternalMarkReadReceiver"
        const val ACTION_NOCTURNE_EXTERNAL_MARK_READ = "com.plaintext.audible.ACTION_EXTERNAL_MARK_READ"
        const val ACTION_NOCTURNE_MAGNET_ACK = "com.plaintext.audible.ACTION_MAGNET_ACK"
        private const val EXTRA_ASIN = "asin"
        private const val EXTRA_HASH = "hash"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_AUTHORS = "authors"
        private const val PREFS_NAME = "nocturne_bridge"
        private const val KEY_AUTO_DOWNLOAD = "auto_download_enabled"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_SYNC_FINISHED = "sync_finished_to_nocturne"
        private const val KEY_AUTO_DELETE_FINISHED = "auto_delete_on_finish"
        private const val KEY_CUSTOM_ABB_MIRROR = "custom_abb_mirror"
        private const val KEY_SYNCED_ABB_MIRROR = "synced_abb_mirror"
        private const val KEY_LAST_EVENT = "last_event"

        val DEFAULT_ABB_MIRRORS = listOf(
            "https://audiobookbay.lu",
            "https://audiobookbay.is",
            "https://audiobookbay.li",
        )

        internal fun mergePendingItem(
            existing: PendingNocturneMagnet?,
            incoming: PendingNocturneMagnet,
        ): PendingNocturneMagnet {
            if (existing == null) return incoming
            return existing.copy(
                magnetUri = if (incoming.magnetUri.length >= existing.magnetUri.length) incoming.magnetUri else existing.magnetUri,
                title = incoming.title.ifBlank { existing.title },
                authors = incoming.authors.ifBlank { existing.authors },
                narrators = incoming.narrators.ifBlank { existing.narrators },
                coverUrl = incoming.coverUrl.ifBlank { existing.coverUrl },
                asin = incoming.asin.ifBlank { existing.asin },
                abbMirror = incoming.abbMirror.ifBlank { existing.abbMirror },
                forceCellular = existing.forceCellular || incoming.forceCellular,
                attempts = if (incoming.forceCellular) 0 else existing.attempts,
            )
        }

        fun normalizeMirrorUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            val withScheme = when {
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("http://", ignoreCase = true) -> trimmed
                "://" in trimmed -> return ""
                else -> "https://$trimmed"
            }
            val host = withScheme.substringAfter("://").substringBefore('/')
            return if ('.' in host && !host.contains(' ')) withScheme else ""
        }

        fun activeAbbMirrors(customMirror: String, syncedMirror: String = ""): List<String> =
            (listOf(normalizeMirrorUrl(customMirror), normalizeMirrorUrl(syncedMirror)) + DEFAULT_ABB_MIRRORS)
                .filter { it.isNotBlank() }
                .distinct()

        fun isNocturneInstalled(context: Context): Boolean =
            runCatching {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(NOCTURNE_PACKAGE, PackageManager.GET_ACTIVITIES)
            }.isSuccess
    }
}
