package com.example.myapplication.audiobooks.playback

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioOffloadSupportProvider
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
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(15_000L)
            .setSeekForwardIncrementMs(30_000L)
            .build()
            .apply { skipSilenceEnabled = false }
    }

    private const val MIN_BUFFER_MS = 60_000
    private const val MAX_BUFFER_MS = 180_000
    private const val BUFFER_FOR_PLAYBACK_MS = 250
    private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 750
}

@UnstableApi
private class SilenceAwareRenderers(
    private val appContext: Context,
    private val silence: LeveledSilenceChain,
    private val feedWatchdog: AudioFeedWatchdog,
) : DefaultRenderersFactory(appContext) {
    init {
        setEnableAudioTrackPlaybackParams(true)
    }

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
                .setAudioOffloadSupportProvider(DefaultAudioOffloadSupportProvider(appContext))
                .setAudioTrackBufferSizeProvider(
                    DefaultAudioTrackBufferSizeProvider.Builder()
                        .setMinPcmBufferDurationUs(MIN_PCM_BUFFER_US)
                        .setMaxPcmBufferDurationUs(MAX_PCM_BUFFER_US)
                        .setTargetPcmBufferDurationUs(PCM_BUFFER_US)
                        .setOffloadBufferDurationUs(OFFLOAD_BUFFER_US)
                        .build(),
                )
                .build(),
            feedWatchdog,
        )

    private companion object {
        const val MIN_PCM_BUFFER_US = 500_000
        const val MAX_PCM_BUFFER_US = 1_500_000
        const val PCM_BUFFER_US = 1_000_000
        const val OFFLOAD_BUFFER_US = 50_000_000
    }
}
