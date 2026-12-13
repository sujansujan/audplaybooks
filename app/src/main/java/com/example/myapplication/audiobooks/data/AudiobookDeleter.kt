package com.example.myapplication.audiobooks.data

import androidx.media3.common.util.UnstableApi
import com.example.myapplication.audiobooks.data.local.AudiobookStorageFolder
import com.example.myapplication.audiobooks.data.local.SharedFolderSource
import com.example.myapplication.audiobooks.domain.model.WorkId
import com.example.myapplication.audiobooks.integration.NocturneBridgePrefs
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.ui.AudiobookPlayerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Deletes an audiobook completely: stops active playback if playing this book, removes downloaded
 * or shared-folder audio files from disk (when requested), and removes all DB rows.
 */
@UnstableApi
class AudiobookDeleter(
    private val repository: AudiobookRepository,
    private val downloadManager: AudiobookDownloadManager,
    private val sharedFolderSource: SharedFolderSource,
    private val storageFolder: AudiobookStorageFolder,
    private val playerState: AudiobookPlayerState,
    private val bridgePrefs: NocturneBridgePrefs? = null,
) {
    suspend fun deleteBook(workId: WorkId, deleteLocalFiles: Boolean = true) {
        if (playerState.book?.workId == workId) {
            withContext(Dispatchers.Main.immediate) {
                playerState.controller?.run {
                    pause()
                    stop()
                    clearMediaItems()
                }
            }
        }
        val variants = repository.variantIdsOfWork(workId)
        for (vid in variants) {
            if (vid.value.startsWith("magnet:")) {
                val hash = vid.value.removePrefix("magnet:").trim().lowercase()
                if (hash.isNotEmpty()) {
                    bridgePrefs?.markProcessed(hash)
                    bridgePrefs?.removePending(hash)
                }
            }
        }
        if (deleteLocalFiles) {
            for (vid in variants) {
                when {
                    vid.value.startsWith("${SharedFolderSource.SOURCE_ID}:") -> sharedFolderSource.deleteFolder(vid)
                    !vid.value.startsWith("$LOCAL_SOURCE_ID:") -> downloadManager.deleteDownloadBlocking(vid)
                }
            }
        }
        repository.deleteWork(workId)
        storageFolder.refreshState()
    }
}
