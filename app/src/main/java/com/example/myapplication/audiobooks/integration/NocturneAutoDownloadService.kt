package com.example.myapplication.audiobooks.integration

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.MainActivity
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.DownloadStatus
import com.example.myapplication.audiobooks.playback.NetworkState
import com.example.myapplication.audiobooks.torrent.MagnetTorrentSource
import com.phnem.vetro.R
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Foreground service that receives magnet links from NocturneTXT (or `magnet:` View intents),
 * resolves torrent metadata in background, saves the book with Audible metadata into the local
 * library, and sequentially downloads the audiobook into the user's shared folder so it is
 * ready for offline playback.
 */
@UnstableApi
class NocturneAutoDownloadService : Service() {

    private val magnetSource: MagnetTorrentSource by inject()
    private val repository: AudiobookRepository by inject()
    private val downloadManager: AudiobookDownloadManager by inject()
    private val bridgePrefs: NocturneBridgePrefs by inject()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeHashes = ConcurrentHashMap<String, Job>()
    private val notificationIds = ConcurrentHashMap<String, Int>()
    private val nextNotifId = AtomicInteger(NOTIF_ID_READY_BASE)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val initialTitle = intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: "Audiobook"
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NOTIF_ID_PROGRESS,
            buildProgressNotification("Preparing NocturneTXT download", initialTitle, 0, indeterminate = true),
            fgType,
        )

        if (intent?.action == ACTION_FLUSH_PENDING) {
            val forceCellular = intent.getBooleanExtra(EXTRA_FORCE_CELLULAR, false)
            scope.launch {
                val pending = bridgePrefs.allPending()
                if (pending.isEmpty()) {
                    stopIfIdle()
                    return@launch
                }
                for (item in pending) {
                    handleMagnetRequest(
                        magnetUri = item.magnetUri,
                        title = item.title,
                        authorsRaw = item.authors,
                        narratorsRaw = item.narrators,
                        coverUrl = item.coverUrl,
                        asin = item.asin,
                        forceCellular = forceCellular,
                    )
                }
                stopIfIdle()
            }
            return START_NOT_STICKY
        }

        val magnetUri = intent?.getStringExtra(EXTRA_MAGNET_URI)?.takeIf { it.isNotBlank() }
            ?: intent?.dataString?.takeIf { it.isNotBlank() }
        if (magnetUri == null) {
            stopIfIdle()
            return START_NOT_STICKY
        }

        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
        val authorsRaw = intent?.getStringExtra(EXTRA_AUTHORS).orEmpty()
        val narratorsRaw = intent?.getStringExtra(EXTRA_NARRATORS).orEmpty()
        val coverUrl = intent?.getStringExtra(EXTRA_COVER_URL).orEmpty()
        val asin = intent?.getStringExtra(EXTRA_ASIN).orEmpty()
        val abbMirror = intent?.getStringExtra(EXTRA_ABB_MIRROR).orEmpty()
        val forceCellular = intent?.getBooleanExtra(EXTRA_FORCE_CELLULAR, false) == true

        if (abbMirror.isNotBlank()) {
            bridgePrefs.recordSyncedAbbMirror(abbMirror)
        }

        scope.launch {
            handleMagnetRequest(magnetUri, title, authorsRaw, narratorsRaw, coverUrl, asin, forceCellular)
            stopIfIdle()
        }
        return START_NOT_STICKY
    }

    private suspend fun handleMagnetRequest(
        magnetUri: String,
        title: String,
        authorsRaw: String,
        narratorsRaw: String,
        coverUrl: String,
        asin: String,
        forceCellular: Boolean,
    ) {
        val hash = MagnetTorrentSource.extractInfoHash(magnetUri) ?: run {
            bridgePrefs.recordEvent("Ignored invalid magnet from NocturneTXT")
            return
        }
        val label = title.ifBlank { "Audiobook $hash" }

        if (!forceCellular && !bridgePrefs.isAutoDownloadEnabled()) {
            bridgePrefs.recordEvent("Ignored (auto-download disabled): $label")
            return
        }

        if (!forceCellular && bridgePrefs.isWifiOnly() && !NetworkState.isUnmeteredWifi(this)) {
            bridgePrefs.enqueuePending(
                PendingNocturneMagnet(
                    hash = hash,
                    magnetUri = magnetUri,
                    title = label,
                    authors = authorsRaw,
                    narrators = narratorsRaw,
                    coverUrl = coverUrl,
                    asin = asin,
                    queuedAtMs = System.currentTimeMillis(),
                ),
            )
            bridgePrefs.recordEvent("Queued for Wi-Fi: $label")
            NocturnePendingFlushWorker.scheduleOnWifi(this)
            postNotification(
                id = notifIdFor(hash),
                title = "Queued for Wi-Fi: $label",
                text = "Will auto-download once connected to Wi-Fi",
                source = "magnet",
                key = hash,
                bookTitle = label,
                coverUrl = coverUrl,
            )
            return
        }

        val existingStatus = downloadManager.downloads.value["magnet:$hash"]?.status
        if (existingStatus == DownloadStatus.COMPLETED) {
            bridgePrefs.removePending(hash)
            bridgePrefs.recordEvent("Already offline: $label")
            return
        }
        if (activeHashes.containsKey(hash)) {
            return
        }

        val job = scope.launch {
            try {
                bridgePrefs.removePending(hash)
                bridgePrefs.recordEvent("Resolving metadata: $label")
                updateForegroundNotification("Resolving torrent metadata", label, 0, indeterminate = true)

                val authorsList = authorsRaw.split(',').map { it.trim() }.filter { it.isNotBlank() }
                val narratorsList = narratorsRaw.split(',').map { it.trim() }.filter { it.isNotBlank() }
                val details = magnetSource.importMagnetOrHash(
                    rawInput = magnetUri,
                    titleOverride = title.takeIf { it.isNotBlank() },
                    authorsOverride = authorsList,
                    narratorsOverride = narratorsList,
                    coverUrlOverride = coverUrl.takeIf { it.isNotBlank() },
                )
                if (details == null) {
                    bridgePrefs.recordEvent("Timed out resolving metadata: $label")
                    postNotification(
                        id = notifIdFor(hash),
                        title = "Metadata unavailable: $label",
                        text = "Open AudPlayBooks Downloads to retry when peers are available",
                        source = "magnet",
                        key = hash,
                        bookTitle = label,
                        coverUrl = coverUrl,
                    )
                    return@launch
                }

                val opened = repository.saveOpened(magnetSource, details)
                repository.setInLibrary(opened.workId, true)
                if (asin.isNotBlank()) {
                    bridgePrefs.recordAsin(opened.workId.value, opened.variantId.value, asin)
                }
                downloadManager.startDownload(opened.variantId, opened.workId, pinFullBook = true)
                bridgePrefs.recordEvent("Downloading: ${details.book.title}")

                val vid = opened.variantId.value
                var lastNotifMs = 0L
                val finalState = downloadManager.downloads.first { map ->
                    val s = map[vid]
                    if (s != null && s.status == DownloadStatus.DOWNLOADING) {
                        val now = System.currentTimeMillis()
                        if (now - lastNotifMs >= 1_200L) {
                            lastNotifMs = now
                            updateForegroundNotification(
                                "Downloading ${(s.progress * 100).toInt()}%",
                                details.book.title,
                                (s.progress * 100).toInt().coerceIn(0, 100),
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

                if (finalState?.status == DownloadStatus.COMPLETED) {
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
                } else if (finalState?.status == DownloadStatus.FAILED) {
                    bridgePrefs.recordEvent("Download failed: ${details.book.title}")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Auto-download failed for $hash", e)
                bridgePrefs.recordEvent("Error (${e.message ?: "failed"}): $label")
            } finally {
                activeHashes.remove(hash)
            }
        }
        activeHashes[hash] = job
        job.join()
    }

    private fun stopIfIdle() {
        if (activeHashes.isEmpty()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notifIdFor(hash: String): Int =
        notificationIds.getOrPut(hash.lowercase()) { nextNotifId.incrementAndGet() }

    private fun updateForegroundNotification(title: String, body: String, pct: Int, indeterminate: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_PROGRESS, buildProgressNotification(title, body, pct, indeterminate))
    }

    private fun buildProgressNotification(title: String, body: String, pct: Int, indeterminate: Boolean) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(body)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, pct, indeterminate)
            .setContentIntent(mainActivityIntent(null, null, null, null))
            .build()

    private fun postNotification(
        id: Int,
        title: String,
        text: String,
        source: String,
        key: String,
        bookTitle: String,
        coverUrl: String,
    ) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(mainActivityIntent(source, key, bookTitle, coverUrl.takeIf { it.isNotBlank() }))
            .build()
        nm.notify(id, notif)
    }

    private fun mainActivityIntent(source: String?, key: String?, title: String?, cover: String?): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (source != null && key != null) {
                putExtra(MainActivity.EXTRA_OPEN_SOURCE, source)
                putExtra(MainActivity.EXTRA_OPEN_KEY, key)
                putExtra(MainActivity.EXTRA_OPEN_TITLE, title.orEmpty())
                if (cover != null) putExtra(MainActivity.EXTRA_OPEN_COVER, cover)
            }
        }
        return PendingIntent.getActivity(
            this,
            (source.orEmpty() + key.orEmpty()).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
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

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "NocturneAutoDownload"
        private const val CHANNEL_ID = "audplaybooks_auto_downloads"
        private const val NOTIF_ID_PROGRESS = 4401
        private const val NOTIF_ID_READY_BASE = 4500

        const val ACTION_AUTO_DOWNLOAD_MAGNET = "com.sujansujan.audplaybooks.ACTION_AUTO_DOWNLOAD_MAGNET"
        const val ACTION_FLUSH_PENDING = "com.sujansujan.audplaybooks.ACTION_FLUSH_NOCTURNE_PENDING"
        const val EXTRA_MAGNET_URI = "magnet_uri"
        const val EXTRA_TITLE = "title"
        const val EXTRA_AUTHORS = "authors"
        const val EXTRA_NARRATORS = "narrators"
        const val EXTRA_COVER_URL = "cover_url"
        const val EXTRA_ASIN = "asin"
        const val EXTRA_ABB_MIRROR = "abb_mirror"
        const val EXTRA_FORCE_CELLULAR = "force_cellular"

        fun startMagnetDownload(
            context: Context,
            magnetUri: String,
            title: String = "",
            authors: String = "",
            narrators: String = "",
            coverUrl: String = "",
            asin: String = "",
            forceCellular: Boolean = false,
        ) {
            val hash = MagnetTorrentSource.extractInfoHash(magnetUri) ?: return
            val appCtx = context.applicationContext
            val label = title.ifBlank { "Audiobook $hash" }
            CoroutineScope(Dispatchers.IO).launch {
                val prefs = NocturneBridgePrefs(appCtx)
                if (forceCellular) {
                    prefs.unmarkProcessed(hash)
                }
                prefs.enqueuePending(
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
                    ),
                )
                prefs.recordEvent("Queued download: $label")
                NocturneDownloadWorker.enqueueNow(appCtx, forceCellular = forceCellular || !prefs.isWifiOnly())
            }
        }

        fun flushPending(context: Context, forceCellular: Boolean = false) {
            val appCtx = context.applicationContext
            val wifiOnly = !forceCellular && NocturneBridgePrefs(appCtx).isWifiOnly()
            NocturneDownloadWorker.enqueueNow(appCtx, forceCellular = !wifiOnly)
        }
    }
}
