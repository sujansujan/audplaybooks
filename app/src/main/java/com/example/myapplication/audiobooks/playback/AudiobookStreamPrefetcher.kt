package com.example.myapplication.audiobooks.playback

import android.content.Context
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.example.myapplication.audiobooks.domain.model.TrackUriCodec
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient

/**
 * Sequential background stream prefetcher for HTTP/HTTPS audiobooks (`vetro-audio://` URIs).
 *
 * - On unmetered Wi-Fi: sequentially prefetches the entire remaining book into [AudiobookStreamCache].
 * - On cellular / metered connections: maintains a 100 MB lookahead buffer ahead of the active
 *   playback position and refills up to 100 MB whenever fewer than 25 MB remain buffered ahead.
 */
@UnstableApi
internal class AudiobookStreamPrefetcher(
    private val context: Context,
    private val manifestResolver: ManifestResolver,
    private val okHttpClient: OkHttpClient,
    private val streamCache: AudiobookStreamCache,
    private val isWifi: () -> Boolean = { NetworkState.isUnmeteredWifi(context) },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var activeKey: String? = null

    fun update(
        variant: VariantId?,
        currentTrackIndex: Int,
        trackCount: Int,
        currentPositionMs: Long,
        currentDurationMs: Long,
    ) {
        if (variant == null || trackCount <= 0 || currentTrackIndex !in 0 until trackCount) {
            stop()
            return
        }
        val wifi = isWifi()
        val key = "${variant.value}|$currentTrackIndex|$trackCount|$wifi"
        if (job?.isActive == true && activeKey == key) {
            // Same track and network mode; still let a Cellular buffer refill if < 25 MB remains.
            if (wifi) return
            val approxOffset = approxTrackOffset(variant, currentTrackIndex, currentPositionMs, currentDurationMs)
            val ahead = cachedAheadBytes(variant, currentTrackIndex, trackCount, approxOffset)
            if (ahead >= CELLULAR_REFILL_THRESHOLD_BYTES) return
        }
        activeKey = key
        job?.cancel()
        job = scope.launch {
            runPrefetch(
                variant = variant,
                currentTrackIndex = currentTrackIndex,
                trackCount = trackCount,
                currentPositionMs = currentPositionMs,
                currentDurationMs = currentDurationMs,
                startedOnWifi = wifi,
            )
        }
    }

    fun stop() {
        activeKey = null
        job?.cancel()
        job = null
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private suspend fun runPrefetch(
        variant: VariantId,
        currentTrackIndex: Int,
        trackCount: Int,
        currentPositionMs: Long,
        currentDurationMs: Long,
        startedOnWifi: Boolean,
    ) {
        try {
            if (!NetworkState.isOnline(context)) return
            val approxOffset = approxTrackOffset(variant, currentTrackIndex, currentPositionMs, currentDurationMs)
            var trackIndex = currentTrackIndex
            var trackOffset = approxOffset
            var remainingBudget = if (startedOnWifi) {
                Long.MAX_VALUE
            } else {
                val ahead = cachedAheadBytes(variant, currentTrackIndex, trackCount, approxOffset)
                if (ahead >= CELLULAR_REFILL_THRESHOLD_BYTES) return
                CELLULAR_WINDOW_BYTES - ahead
            }

            val okHttpFactory = OkHttpDataSource.Factory(okHttpClient as Call.Factory)
            val cacheDataSource = CacheDataSource.Factory()
                .setCache(streamCache.cache)
                .setUpstreamDataSourceFactory(okHttpFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource()

            while (currentCoroutineContext().isActive && trackIndex < trackCount && remainingBudget > 0L) {
                if (isWifi() != startedOnWifi) break
                val trackUri = TrackUriCodec.encode(variant, trackIndex)
                val resolved = manifestResolver.resolve(variant, trackIndex)
                if (!resolved.url.startsWith("http://") && !resolved.url.startsWith("https://")) {
                    // Torrent / local tracks are handled directly by TorrentCacheWindow / local storage.
                    return
                }

                val knownLen = ContentMetadata.getContentLength(streamCache.cache.getContentMetadata(trackUri))
                if (knownLen > 0L && trackOffset >= knownLen) {
                    trackIndex++
                    trackOffset = 0L
                    continue
                }

                val cachedHere = if (knownLen > 0L) {
                    streamCache.cache.getCachedBytes(trackUri, trackOffset, knownLen - trackOffset)
                } else {
                    0L
                }
                if (knownLen > 0L && cachedHere >= knownLen - trackOffset) {
                    trackIndex++
                    trackOffset = 0L
                    continue
                }
                trackOffset += cachedHere

                val sliceTarget = if (startedOnWifi) {
                    WIFI_SLICE_BYTES
                } else {
                    minOf(CELLULAR_SLICE_BYTES, remainingBudget)
                }
                val requestLen = if (knownLen > 0L) {
                    minOf(sliceTarget, knownLen - trackOffset)
                } else {
                    sliceTarget
                }
                if (requestLen <= 0L) {
                    trackIndex++
                    trackOffset = 0L
                    continue
                }

                val dataSpec = DataSpec.Builder()
                    .setUri(resolved.url)
                    .setKey(trackUri)
                    .setHttpRequestHeaders(resolved.headers)
                    .setPosition(trackOffset)
                    .setLength(requestLen)
                    .build()

                var bytesWritten = 0L
                CacheWriter(cacheDataSource, dataSpec, ByteArray(BUFFER_BYTES)) { _, bytesCached, _ ->
                    bytesWritten = bytesCached
                }.cache()

                val updatedLen = ContentMetadata.getContentLength(streamCache.cache.getContentMetadata(trackUri))
                val advanced = maxOf(bytesWritten, requestLen)
                trackOffset += advanced
                if (!startedOnWifi) remainingBudget -= advanced

                if (updatedLen > 0L && trackOffset >= updatedLen) {
                    trackIndex++
                    trackOffset = 0L
                } else if (knownLen == C.LENGTH_UNSET.toLong() && bytesWritten < requestLen) {
                    // Reached end of stream before full slice.
                    trackIndex++
                    trackOffset = 0L
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Prefetch paused for ${variant.value}: ${e.message}")
        }
    }

    private fun approxTrackOffset(
        variant: VariantId,
        trackIndex: Int,
        positionMs: Long,
        durationMs: Long,
    ): Long {
        if (positionMs <= 0L || durationMs <= 0L) return 0L
        val trackUri = TrackUriCodec.encode(variant, trackIndex)
        val contentLen = ContentMetadata.getContentLength(streamCache.cache.getContentMetadata(trackUri))
        if (contentLen <= 0L) return 0L
        val ratio = (positionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
        return (contentLen * ratio).toLong()
    }

    private fun cachedAheadBytes(
        variant: VariantId,
        startTrackIndex: Int,
        trackCount: Int,
        startOffset: Long,
    ): Long {
        var totalCached = 0L
        var offset = startOffset.coerceAtLeast(0L)
        for (idx in startTrackIndex until trackCount) {
            val key = TrackUriCodec.encode(variant, idx)
            val contentLen = ContentMetadata.getContentLength(streamCache.cache.getContentMetadata(key))
            if (contentLen <= 0L) break
            val remainingInTrack = (contentLen - offset).coerceAtLeast(0L)
            if (remainingInTrack == 0L) {
                offset = 0L
                continue
            }
            val cached = streamCache.cache.getCachedBytes(key, offset, remainingInTrack)
            totalCached += cached
            if (cached < remainingInTrack || totalCached >= CELLULAR_WINDOW_BYTES) break
            offset = 0L
        }
        return totalCached
    }

    private companion object {
        const val TAG = "StreamPrefetcher"
        const val BUFFER_BYTES = 128 * 1024
        const val WIFI_SLICE_BYTES = 16L * 1024 * 1024
        const val CELLULAR_SLICE_BYTES = 8L * 1024 * 1024
        const val CELLULAR_WINDOW_BYTES = 100L * 1024 * 1024
        const val CELLULAR_REFILL_THRESHOLD_BYTES = 25L * 1024 * 1024
    }
}
