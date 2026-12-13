package com.example.myapplication.audiobooks.integration

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.DownloadStatus
import com.example.myapplication.audiobooks.torrent.MagnetTorrentSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pull-based synchronization against NocturneTXT's exported `MagnetOutboxProvider`.
 * Guarantees zero lost releases even if Android / OEM battery savers drop broadcast pushes.
 */
@UnstableApi
object NocturneContentProviderSync {
    private const val TAG = "NocturneProviderSync"
    val CONTENT_URI: Uri = Uri.parse("content://com.plaintext.audible.magnets/pending")

    suspend fun pullFromNocturne(
        context: Context,
        bridgePrefs: NocturneBridgePrefs,
        downloadManager: AudiobookDownloadManager,
        repository: AudiobookRepository,
    ): Int = withContext(Dispatchers.IO) {
        if (!NocturneBridgePrefs.isNocturneInstalled(context)) return@withContext 0
        if (!bridgePrefs.isAutoDownloadEnabled()) return@withContext 0

        val existingPendingHashes = bridgePrefs.allPending().map { it.hash.lowercase() }.toSet()
        var added = 0

        runCatching {
            context.contentResolver.query(CONTENT_URI, null, null, null, null)?.use { cursor ->
                val asinIdx = cursor.getColumnIndex("asin")
                val titleIdx = cursor.getColumnIndex("title")
                val authorsIdx = cursor.getColumnIndex("authors")
                val narratorsIdx = cursor.getColumnIndex("narrators")
                val coverIdx = cursor.getColumnIndex("cover_url")
                val magnetIdx = cursor.getColumnIndex("magnet_uri")
                val mirrorIdx = cursor.getColumnIndex("abb_mirror")

                while (cursor.moveToNext()) {
                    val magnetUri = if (magnetIdx >= 0) cursor.getString(magnetIdx).orEmpty() else ""
                    val hash = MagnetTorrentSource.extractInfoHash(magnetUri) ?: continue
                    val asin = if (asinIdx >= 0) cursor.getString(asinIdx).orEmpty() else ""
                    val title = if (titleIdx >= 0) cursor.getString(titleIdx).orEmpty() else ""
                    val authors = if (authorsIdx >= 0) cursor.getString(authorsIdx).orEmpty() else ""
                    val narrators = if (narratorsIdx >= 0) cursor.getString(narratorsIdx).orEmpty() else ""
                    val coverUrl = if (coverIdx >= 0) cursor.getString(coverIdx).orEmpty() else ""
                    val mirror = if (mirrorIdx >= 0) cursor.getString(mirrorIdx).orEmpty() else ""

                    if (mirror.isNotBlank()) {
                        bridgePrefs.recordSyncedAbbMirror(mirror)
                    }

                    val variantId = VariantId("magnet:$hash")
                    val alreadyCompleted = downloadManager.downloads.value[variantId.value]?.status == DownloadStatus.COMPLETED
                    val alreadyInLibrary = repository.localBook(variantId) != null
                    if (alreadyCompleted || alreadyInLibrary || bridgePrefs.isProcessed(hash)) {
                        if (!bridgePrefs.isProcessed(hash)) {
                            bridgePrefs.markProcessed(hash)
                        }
                        bridgePrefs.sendMagnetAckToNocturne(asin, hash)
                        continue
                    }

                    if (hash !in existingPendingHashes) {
                        bridgePrefs.enqueuePending(
                            PendingNocturneMagnet(
                                hash = hash,
                                magnetUri = magnetUri,
                                title = title.ifBlank { "Audiobook $hash" },
                                authors = authors,
                                narrators = narrators,
                                coverUrl = coverUrl,
                                asin = asin,
                                queuedAtMs = System.currentTimeMillis(),
                                forceCellular = false,
                                abbMirror = mirror,
                            ),
                        )
                        added++
                    }
                    bridgePrefs.sendMagnetAckToNocturne(asin, hash)
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed querying NocturneTXT MagnetOutboxProvider", err)
        }

        if (added > 0) {
            bridgePrefs.recordEvent("Synced $added new release(s) from NocturneTXT")
        }
        added
    }

    suspend fun pullAndSchedule(
        context: Context,
        bridgePrefs: NocturneBridgePrefs,
        downloadManager: AudiobookDownloadManager,
        repository: AudiobookRepository,
        forceCellular: Boolean = false,
    ): Int {
        val added = pullFromNocturne(context, bridgePrefs, downloadManager, repository)
        val pending = bridgePrefs.allPending()
        if (added > 0 || pending.isNotEmpty()) {
            val anyForce = forceCellular || !bridgePrefs.isWifiOnly() || pending.any { it.forceCellular }
            NocturneDownloadWorker.enqueueNow(context.applicationContext, forceCellular = anyForce)
        }
        return added
    }
}
