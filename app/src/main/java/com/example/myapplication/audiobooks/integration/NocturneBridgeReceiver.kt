package com.example.myapplication.audiobooks.integration

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.torrent.MagnetTorrentSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * Receives explicit magnet-release broadcasts from NocturneTXT (`com.plaintext.audible`).
 *
 * Persists the magnet synchronously via `goAsync()`, immediately ACKs delivery back to
 * NocturneTXT, and schedules [NocturneDownloadWorker] without calling `startForegroundService()`
 * from a background BroadcastReceiver (which is restricted on Android 12+ / targetSdk 36).
 */
@UnstableApi
class NocturneBridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != NocturneAutoDownloadService.ACTION_AUTO_DOWNLOAD_MAGNET) return
        val magnetUri = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_MAGNET_URI)
            ?: intent.dataString
            ?: return
        val hash = MagnetTorrentSource.extractInfoHash(magnetUri) ?: return

        val appCtx = context.applicationContext
        val title = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_TITLE).orEmpty()
        val authors = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_AUTHORS).orEmpty()
        val narrators = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_NARRATORS).orEmpty()
        val coverUrl = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_COVER_URL).orEmpty()
        val asin = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_ASIN).orEmpty()
        val abbMirror = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_ABB_MIRROR).orEmpty()
        val forceCellular = intent.getBooleanExtra(NocturneAutoDownloadService.EXTRA_FORCE_CELLULAR, false)
        val label = title.ifBlank { "Audiobook $hash" }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val bridgePrefs = runCatching { GlobalContext.getOrNull()?.get<NocturneBridgePrefs>() }.getOrNull()
                    ?: NocturneBridgePrefs(appCtx)
                if (abbMirror.isNotBlank()) {
                    bridgePrefs.recordSyncedAbbMirror(abbMirror)
                }
                if (forceCellular) {
                    bridgePrefs.unmarkProcessed(hash)
                }
                if (!forceCellular && !bridgePrefs.isAutoDownloadEnabled()) {
                    bridgePrefs.recordEvent("Ignored (auto-download disabled): $label")
                    bridgePrefs.sendMagnetAckToNocturne(asin, hash)
                    return@launch
                }
                bridgePrefs.enqueuePending(
                    PendingNocturneMagnet(
                        hash = hash,
                        magnetUri = magnetUri,
                        title = label,
                        authors = authors,
                        narrators = narrators,
                        coverUrl = coverUrl,
                        asin = asin,
                        queuedAtMs = System.currentTimeMillis(),
                        forceCellular = forceCellular,
                        abbMirror = abbMirror,
                    ),
                )
                bridgePrefs.recordEvent("Received from NocturneTXT: $label")
                bridgePrefs.sendMagnetAckToNocturne(asin, hash)
                NocturneDownloadWorker.enqueueNow(
                    context = appCtx,
                    forceCellular = forceCellular || !bridgePrefs.isWifiOnly(),
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}
