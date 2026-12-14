package com.example.myapplication.audiobooks.integration

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import java.util.concurrent.TimeUnit
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Periodic 2-hour fallback pull sync from NocturneTXT's exported `MagnetOutboxProvider`.
 * Real-time releases still arrive via instant broadcasts and `MainActivity.onResume()`.
 */
@UnstableApi
class NocturnePeriodicSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val bridgePrefs: NocturneBridgePrefs by inject()
    private val downloadManager: AudiobookDownloadManager by inject()
    private val repository: AudiobookRepository by inject()

    override suspend fun doWork(): Result {
        NocturneContentProviderSync.pullAndSchedule(
            context = applicationContext,
            bridgePrefs = bridgePrefs,
            downloadManager = downloadManager,
            repository = repository,
            forceCellular = false,
        )
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "nocturne_periodic_pull"

        fun ensureScheduled(context: Context) {
            val appCtx = context.applicationContext
            val wm = WorkManager.getInstance(appCtx)
            if (!NocturneBridgePrefs.isNocturneInstalled(appCtx)) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val wifiOnly = NocturneBridgePrefs(appCtx).isWifiOnly()
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<NocturnePeriodicSyncWorker>(
                2,
                TimeUnit.HOURS,
                30,
                TimeUnit.MINUTES,
            )
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }
    }
}
