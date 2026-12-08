package com.example.myapplication.audiobooks.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * Shared LRU disk cache (2 GB) for HTTP/HTTPS audiobook streams, keyed by stable `vetro-audio://` URIs.
 */
@UnstableApi
class AudiobookStreamCache(context: Context) {
    private val cacheDir = File(context.cacheDir, CACHE_DIR_NAME)

    val cache: SimpleCache by lazy {
        cacheDir.mkdirs()
        SimpleCache(
            cacheDir,
            LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
            StandaloneDatabaseProvider(context.applicationContext),
        )
    }

    fun sizeBytes(): Long = cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun clear() {
        runCatching {
            cache.keys.toList().forEach { key ->
                cache.removeResource(key)
            }
        }
    }

    private companion object {
        const val CACHE_DIR_NAME = "audiobook_stream_cache"
        const val MAX_CACHE_BYTES = 2L * 1024 * 1024 * 1024
    }
}
