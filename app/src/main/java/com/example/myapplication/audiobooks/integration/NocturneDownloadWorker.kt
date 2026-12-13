package com.example.myapplication.audiobooks.integration

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.MainActivity
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.DownloadStatus
import com.example.myapplication.audiobooks.playback.NetworkState
import com.example.myapplication.audiobooks.torrent.MagnetTorrentSource
import com.phnem.vetro.R
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Durable WorkManager worker that pulls pending NocturneTXT releases, resolves torrent metadata,
 * starts sequential downloads in the shared folder, and retries with exponential backoff across
 * background constraints, network drops, or 10-minute WorkManager execution limits.
 */
@UnstableApi
class NocturneDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val magnetSource: MagnetTorrentSource by inject()
    private val repository: AudiobookRepository by inject()
    private val downloadManager: AudiobookDownloadManager by inject()
    private val bridgePrefs: NocturneBridgePrefs by inject()

    override suspend fun getForegroundInfo(): ForegroundInfo {
        ensureChannel()
        return createForegroundInfo("Downloading from NocturneTXT", "Syncing audiobook queue", 0, indeterminate = true)
    }

    override suspend fun doWork(): Result {
        ensureChannel()
        NocturneContentProviderSync.pullFromNocturne(
            context = applicationContext,
            bridgePrefs = bridgePrefs,
            downloadManager = downloadManager,
            repository = repository,
        )

        val pending = bridgePrefs.allPending()
        if (pending.isEmpty()) return Result.success()

        updateProgressNotification(
            title = "Preparing NocturneTXT download",
            body = pending.first().title.ifBlank { "Audiobook" },
            pct = 0,
            indeterminate = true,
        )

        var needsRetry = false
        var needsWifiSchedule = false

        try {
            for (item in pending) {
                val hash = item.hash.lowercase()
                val label = item.title.ifBlank { "Audiobook $hash" }

                if (!item.forceCellular && !bridgePrefs.isAutoDownloadEnabled()) {
                    bridgePrefs.recordEvent("Auto-download paused: $label")
                    continue
                }

                if (!item.forceCellular && bridgePrefs.isWifiOnly() && !NetworkState.isUnmeteredWifi(applicationContext)) {
                    bridgePrefs.recordEvent("Queued for Wi-Fi: $label")
                    needsWifiSchedule = true
                    postNotification(
                        id = notifIdFor(hash),
                        title = "Queued for Wi-Fi: $label",
                        text = "Will auto-download once connected to Wi-Fi",
                        source = "magnet",
                        key = hash,
                        bookTitle = label,
                        coverUrl = item.coverUrl,
                    )
                    continue
                }

                val existingStatus = downloadManager.downloads.value["magnet:$hash"]?.status
                if (existingStatus == DownloadStatus.COMPLETED) {
                    bridgePrefs.removePending(hash)
                    bridgePrefs.markProcessed(hash)
                    bridgePrefs.sendMagnetAckToNocturne(item.asin, hash)
                    bridgePrefs.recordEvent("Ready to play: $label")
                    continue
                }

                bridgePrefs.recordEvent("Resolving metadata: $label")
                updateProgressNotification("Resolving torrent metadata", label, 0, indeterminate = true)

                val authorsList = item.authors.split(',').map { it.trim() }.filter { it.isNotBlank() }
                val narratorsList = item.narrators.split(',').map { it.trim() }.filter { it.isNotBlank() }
                val details = runCatching {
                    magnetSource.importMagnetOrHash(
                        rawInput = item.magnetUri,
                        titleOverride = item.title.takeIf { it.isNotBlank() },
                        authorsOverride = authorsList,
                        narratorsOverride = narratorsList,
                        coverUrlOverride = item.coverUrl.takeIf { it.isNotBlank() },
                    )
                }.getOrNull()

                if (details == null) {
                    val attempts = bridgePrefs.recordAttemptFailed(hash, "Metadata timed out")
                    if (attempts >= MAX_METADATA_ATTEMPTS) {
                        bridgePrefs.removePending(hash)
                        bridgePrefs.recordEvent("Gave up after $attempts attempts: $label")
                        postNotification(
                            id = notifIdFor(hash),
                            title = "Metadata unavailable: $label",
                            text = "No peers found after $attempts tries — tap Sync or Download Now to retry",
                            source = "magnet",
                            key = hash,
                            bookTitle = label,
                            coverUrl = item.coverUrl,
                        )
                    } else {
                        bridgePrefs.recordEvent("Retrying metadata (#$attempts): $label")
                        needsRetry = true
                    }
                    continue
                }

                val opened = repository.saveOpened(magnetSource, details)
                repository.setInLibrary(opened.workId, true)
                if (item.asin.isNotBlank()) {
                    bridgePrefs.recordAsin(opened.workId.value, opened.variantId.value, item.asin)
                }
                downloadManager.startDownload(opened.variantId, opened.workId, pinFullBook = true)
                bridgePrefs.recordEvent("Downloading: ${details.book.title}")

                val vid = opened.variantId.value
                var lastNotifMs = 0L
                val finalState = withTimeoutOrNull(SLICE_TIMEOUT_MS) {
                    downloadManager.downloads.first { map ->
                        val s = map[vid]
                        if (s != null && s.status == DownloadStatus.DOWNLOADING) {
                            val now = System.currentTimeMillis()
                            if (now - lastNotifMs >= 1_500L) {
                                lastNotifMs = now
                                updateProgressNotification(
                                    title = "Downloading ${(s.progress * 100).toInt()}%",
                                    body = details.book.title,
                                    pct = (s.progress * 100).toInt().coerceIn(0, 100),
                                    indeterminate = false,
                                )
                            }
                        }
                        s != null && (
                            s.status == DownloadStatus.COMPLETED ||
                                s.status == DownloadStatus.FAILED ||
                                s.status == DownloadStatus.PAUSED
                            )
                    }[vid]
                }

                when (finalState?.status) {
                    DownloadStatus.COMPLETED -> {
                        bridgePrefs.removePending(hash)
                        bridgePrefs.markProcessed(hash)
                        bridgePrefs.sendMagnetAckToNocturne(item.asin, hash)
                        bridgePrefs.recordEvent("Ready to play: ${details.book.title}")
                        postNotification(
                            id = notifIdFor(hash),
                            title = "Ready to Play: ${details.book.title}",
                            text = "Downloaded offline in your shared folder",
                            source = "magnet",
                            key = hash,
                            bookTitle = details.book.title,
                            coverUrl = details.book.coverUrl.orEmpty(),
                        )
                    }
                    DownloadStatus.PAUSED -> {
                        bridgePrefs.removePending(hash)
                    }
                    DownloadStatus.FAILED -> {
                        val attempts = bridgePrefs.recordAttemptFailed(hash, "Download failed")
                        if (attempts >= MAX_METADATA_ATTEMPTS) {
                            bridgePrefs.removePending(hash)
                            bridgePrefs.recordEvent("Download failed: ${details.book.title}")
                        } else {
                            bridgePrefs.recordEvent("Retrying download (#$attempts): ${details.book.title}")
                            needsRetry = true
                        }
                    }
                    else -> {
                        Log.d(TAG, "Slice timeout for ${details.book.title}; scheduling continuation")
                        needsRetry = true
                    }
                }
            }
        } finally {
            cancelProgressNotification()
        }

        if (needsWifiSchedule) {
            enqueueOnWifi(applicationContext)
        }
        return if (needsRetry) Result.retry() else Result.success()
    }

    private fun updateProgressNotification(title: String, body: String, pct: Int, indeterminate: Boolean) {
        runCatching {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title)
                .setContentText(body)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setProgress(100, pct, indeterminate)
                .setContentIntent(mainActivityIntent(null, null, null, null))
                .build()
            nm.notify(NOTIF_ID_PROGRESS, notif)
        }
    }

    private fun cancelProgressNotification() {
        runCatching {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID_PROGRESS)
        }
    }

    private fun createForegroundInfo(title: String, body: String, pct: Int, indeterminate: Boolean): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(body)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, pct, indeterminate)
            .setContentIntent(mainActivityIntent(null, null, null, null))
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIF_ID_PROGRESS, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIF_ID_PROGRESS, notification)
        }
    }

    private fun notifIdFor(hash: String): Int =
        NOTIF_ID_READY_BASE + (hash.lowercase().hashCode() and 0x0FFF)

    private fun postNotification(
        id: Int,
        title: String,
        text: String,
        source: String,
        key: String,
        bookTitle: String,
        coverUrl: String,
    ) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(mainActivityIntent(source, key, bookTitle, coverUrl.takeIf { it.isNotBlank() }))
            .build()
        nm.notify(id, notif)
    }

    private fun mainActivityIntent(source: String?, key: String?, title: String?, cover: String?): PendingIntent {
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (source != null && key != null) {
                putExtra(MainActivity.EXTRA_OPEN_SOURCE, source)
                putExtra(MainActivity.EXTRA_OPEN_KEY, key)
                putExtra(MainActivity.EXTRA_OPEN_TITLE, title.orEmpty())
                if (cover != null) putExtra(MainActivity.EXTRA_OPEN_COVER, cover)
            }
        }
        return PendingIntent.getActivity(
            applicationContext,
            (source.orEmpty() + key.orEmpty()).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Auto-Downloads (NocturneTXT)",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Background sequential downloads triggered by NocturneTXT or magnet links"
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "NocturneDownloadWorker"
        private const val CHANNEL_ID = "audplaybooks_auto_downloads"
        private const val NOTIF_ID_PROGRESS = 4401
        private const val NOTIF_ID_READY_BASE = 4500
        private const val WORK_QUEUE_NAME = "nocturne_download_queue"
        private const val WORK_WIFI_NAME = "nocturne_wifi_flush"
        private const val MAX_METADATA_ATTEMPTS = 12
        private const val SLICE_TIMEOUT_MS = 7 * 60_000L

        fun enqueueNow(context: Context, forceCellular: Boolean) {
            val netType = if (forceCellular) NetworkType.CONNECTED else NetworkType.UNMETERED
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(netType)
                .build()
            val request = OneTimeWorkRequestBuilder<NocturneDownloadWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 60, TimeUnit.SECONDS)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_QUEUE_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request,
            )
        }

        fun enqueueOnWifi(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .build()
            val request = OneTimeWorkRequestBuilder<NocturneDownloadWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 60, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_WIFI_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
