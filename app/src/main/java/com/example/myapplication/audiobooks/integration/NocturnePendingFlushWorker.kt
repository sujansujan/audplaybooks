package com.example.myapplication.audiobooks.integration

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Legacy-compatible WorkManager entrypoint that delegates safely to [NocturneDownloadWorker]
 * without invoking `startForegroundService()` from a background worker.
 */
@UnstableApi
class NocturnePendingFlushWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val bridgePrefs: NocturneBridgePrefs by inject()

    override suspend fun doWork(): Result {
        val pending = bridgePrefs.allPending()
        if (pending.isNotEmpty()) {
            NocturneDownloadWorker.enqueueNow(
                context = applicationContext,
                forceCellular = !bridgePrefs.isWifiOnly() || pending.any { it.forceCellular },
            )
        }
        return Result.success()
    }

    companion object {
        fun scheduleOnWifi(context: Context) {
            NocturneDownloadWorker.enqueueOnWifi(context)
        }
    }
}
