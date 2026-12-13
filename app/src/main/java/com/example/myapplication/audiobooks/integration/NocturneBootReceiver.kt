package com.example.myapplication.audiobooks.integration

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.media3.common.util.UnstableApi

/**
 * Re-registers NocturneTXT periodic pull sync and flushes any queued Wi-Fi downloads after device reboot
 * or app upgrade.
 */
@UnstableApi
class NocturneBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            NocturnePeriodicSyncWorker.ensureScheduled(context)
            NocturneDownloadWorker.enqueueOnWifi(context)
        }
    }
}
