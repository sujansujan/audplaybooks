package com.example.myapplication.audiobooks.integration

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.media3.common.util.UnstableApi

/**
 * Receives explicit magnet-release broadcasts from NocturneTXT (`com.plaintext.audible`) and
 * starts [NocturneAutoDownloadService] to sequentially download and save the audiobook for offline listening.
 */
@UnstableApi
class NocturneBridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != NocturneAutoDownloadService.ACTION_AUTO_DOWNLOAD_MAGNET) return
        val magnetUri = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_MAGNET_URI)
            ?: intent.dataString
            ?: return
        if (!magnetUri.startsWith("magnet:", ignoreCase = true) &&
            !magnetUri.trim().matches(Regex("""^[0-9a-fA-F]{40}$"""))
        ) {
            return
        }
        NocturneAutoDownloadService.startMagnetDownload(
            context = context,
            magnetUri = magnetUri,
            title = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_TITLE).orEmpty(),
            authors = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_AUTHORS).orEmpty(),
            narrators = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_NARRATORS).orEmpty(),
            coverUrl = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_COVER_URL).orEmpty(),
            asin = intent.getStringExtra(NocturneAutoDownloadService.EXTRA_ASIN).orEmpty(),
            forceCellular = intent.getBooleanExtra(NocturneAutoDownloadService.EXTRA_FORCE_CELLULAR, false),
        )
    }
}
