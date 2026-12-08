package com.example.myapplication.audiobooks.playback

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.torrent.TorrentEngine
import java.io.File
import okhttp3.OkHttpClient

/** A speech-only player owned by AudiobookPlaybackService. */
@UnstableApi
object AudiobookPlayerFactory {
    fun create(
        context: Context,
        manifestResolver: ManifestResolver,
        torrents: TorrentEngine,
        okHttpClient: OkHttpClient,
        silence: LeveledSilenceChain,
        feedWatchdog: AudioFeedWatchdog,
        localTrackFile: (VariantId, Int) -> File? = { _, _ -> null },
        activeHttpTrack: (VariantId, Int) -> ProgressiveTrackHandle? = { _, _ -> null },
    ): ExoPlayer {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                MIN_BUFFER_MS,
                MAX_BUFFER_MS,
                BUFFER_FOR_PLAYBACK_MS,
                BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        return ExoPlayer.Builder(context, SilenceAwareRenderers(context, silence, feedWatchdog))
            .setLoadControl(loadControl)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(context)
                    .setDataSourceFactory(
                        VetroAudioDataSource.factory(
                            context = context,
                            resolver = manifestResolver,
                            torrents = torrents,
                            okHttpClient = okHttpClient,
                            localTrackFile = localTrackFile,
                            activeHttpTrack = activeHttpTrack,
                        ),
                    ),
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(15_000L)
            .setSeekForwardIncrementMs(30_000L)
            .build()
            .apply { skipSilenceEnabled = false }
    }

    private const val MIN_BUFFER_MS = 120_000
    private const val MAX_BUFFER_MS = 300_000
    private const val BUFFER_FOR_PLAYBACK_MS = 1_500
    private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 3_000
}

@UnstableApi
private class SilenceAwareRenderers(
    context: Context,
    private val silence: LeveledSilenceChain,
    private val feedWatchdog: AudioFeedWatchdog,
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink =
        MonitoredAudioSink(
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessorChain(silence)
                .setAudioTrackBufferSizeProvider(
                    DefaultAudioTrackBufferSizeProvider.Builder()
                        .setTargetPcmBufferDurationUs(PCM_BUFFER_US)
                        .build(),
                )
                .build(),
            feedWatchdog,
        )

    private companion object {
        const val PCM_BUFFER_US = 2_000_000
    }
}
