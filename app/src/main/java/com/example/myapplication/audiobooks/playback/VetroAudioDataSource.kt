package com.example.myapplication.audiobooks.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.example.myapplication.audiobooks.domain.model.TrackUriCodec
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.torrent.SchemeRoutingDataSource
import com.example.myapplication.audiobooks.torrent.TorrentDataSource
import com.example.myapplication.audiobooks.torrent.TorrentEngine
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient

/**
 * Replaces a stable `vetro-audio://` track URI with the best backing source:
 * 1) a completed local file in the user's selected folder,
 * 2) an actively downloading sequential HTTP file via [ProgressiveFileDataSource] (single download), or
 * 3) a freshly resolved `vetro-torrent://` / `http(s)://` URI (for torrents or far-forward seeks).
 */
@UnstableApi
object VetroAudioDataSource {
    private const val PROGRESSIVE_SEEK_WINDOW_BYTES = 2L * 1024 * 1024

    internal data class ResolvedTrackSpec(
        val key: String,
        val url: String,
        val headers: Map<String, String>,
    )

    internal fun resolveSpec(
        uriString: String,
        existingHeaders: Map<String, String>,
        resolver: ManifestResolver,
        localTrackFile: (VariantId, Int) -> File? = { _, _ -> null },
        activeHttpTrack: (VariantId, Int) -> ProgressiveTrackHandle? = { _, _ -> null },
        requestedPosition: Long = 0L,
    ): ResolvedTrackSpec {
        val ref = TrackUriCodec.decode(uriString)
            ?: throw IOException("Invalid audiobook track URI")
        localTrackFile(ref.variant, ref.trackIndex)?.takeIf { it.isFile && it.length() > 0L }?.let { local ->
            return ResolvedTrackSpec(
                key = uriString,
                url = Uri.fromFile(local).toString(),
                headers = emptyMap(),
            )
        }
        activeHttpTrack(ref.variant, ref.trackIndex)?.takeIf { handle ->
            !handle.failed.get() &&
                !handle.cancelled.get() &&
                requestedPosition <= handle.writtenBytes.get() + PROGRESSIVE_SEEK_WINDOW_BYTES
        }?.let {
            return ResolvedTrackSpec(
                key = uriString,
                url = ProgressiveFileDataSource.trackUri(ref.variant, ref.trackIndex),
                headers = emptyMap(),
            )
        }
        val track = try {
            runBlocking { resolver.resolve(ref.variant, ref.trackIndex) }
        } catch (cause: Exception) {
            throw IOException("Audiobook track cannot be resolved", cause)
        }
        return ResolvedTrackSpec(
            key = uriString,
            url = track.url,
            headers = existingHeaders + track.headers,
        )
    }

    fun factory(context: Context, resolver: ManifestResolver, torrents: TorrentEngine): DataSource.Factory =
        factory(SchemeRoutingDataSource.Factory(DefaultDataSource.Factory(context), TorrentDataSource.Factory(torrents)), resolver)

    fun factory(
        context: Context,
        resolver: ManifestResolver,
        torrents: TorrentEngine,
        okHttpClient: OkHttpClient,
        localTrackFile: (VariantId, Int) -> File? = { _, _ -> null },
        activeHttpTrack: (VariantId, Int) -> ProgressiveTrackHandle? = { _, _ -> null },
    ): DataSource.Factory {
        val okHttpFactory = OkHttpDataSource.Factory(okHttpClient as Call.Factory)
        val localFactory = DefaultDataSource.Factory(context, okHttpFactory)
        return factory(
            SchemeRoutingDataSource.Factory(
                local = localFactory,
                cachedHttp = okHttpFactory,
                torrent = TorrentDataSource.Factory(torrents),
                progressive = ProgressiveFileDataSource.Factory(activeHttpTrack),
            ),
            resolver,
            localTrackFile,
            activeHttpTrack,
        )
    }

    fun factory(
        upstream: DataSource.Factory,
        resolver: ManifestResolver,
        localTrackFile: (VariantId, Int) -> File? = { _, _ -> null },
        activeHttpTrack: (VariantId, Int) -> ProgressiveTrackHandle? = { _, _ -> null },
    ): DataSource.Factory =
        ResolvingDataSource.Factory(upstream) { spec: DataSpec ->
            if (spec.uri.scheme != "vetro-audio") return@Factory spec
            val resolved = resolveSpec(
                uriString = spec.uri.toString(),
                existingHeaders = spec.httpRequestHeaders,
                resolver = resolver,
                localTrackFile = localTrackFile,
                activeHttpTrack = activeHttpTrack,
                requestedPosition = spec.position,
            )
            spec.buildUpon()
                .setKey(resolved.key)
                .setUri(resolved.url)
                .setHttpRequestHeaders(resolved.headers)
                .build()
        }
}
