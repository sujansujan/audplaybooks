package com.example.myapplication.audiobooks.integration

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Automatically flushes queued NocturneTXT magnets as soon as an unmetered Wi-Fi network
 * becomes available—even if AudPlayBooks is not currently open.
 */
@UnstableApi
class NocturnePendingFlushWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val bridgePrefs: NocturneBridgePrefs by inject()

    override suspend fun doWork(): Result {
        val pending = bridgePrefs.allPending()
        if (pending.isEmpty()) return Result.success()
        NocturneAutoDownloadService.flushPending(applicationContext, forceCellular = false)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "nocturne_wifi_flush"

        fun scheduleOnWifi(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .build()
            val request = OneTimeWorkRequestBuilder<NocturnePendingFlushWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
