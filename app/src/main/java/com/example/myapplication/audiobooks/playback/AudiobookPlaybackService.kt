package com.example.myapplication.audiobooks.playback

import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.utils.runSuspendCatching
import okhttp3.OkHttpClient
import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.MediaItem
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.SessionError
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.data.NarrationChain
import com.example.myapplication.audiobooks.data.PositionHistoryStore
import com.example.myapplication.audiobooks.domain.model.NarrationId
import com.example.myapplication.audiobooks.domain.model.WorkId
import com.example.myapplication.audiobooks.domain.model.TrackUriCodec
import com.example.myapplication.audiobooks.domain.model.VariantId
import com.example.myapplication.audiobooks.domain.timeline.BookTimeline
import com.example.myapplication.MainActivity
import com.phnem.vetro.BuildConfig
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.SettableFuture
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.android.ext.android.inject

/** Same-process Media3 service; the Activity may disappear while audio continues. */
@UnstableApi
class AudiobookPlaybackService : MediaLibraryService() {
    private val manifestResolver: ManifestResolver by inject()
    private val chain: NarrationChain by inject()
    private val repository: AudiobookRepository by inject()
    private val okHttpClient: OkHttpClient by inject()
    private val torrents: com.example.myapplication.audiobooks.torrent.TorrentEngine by inject()
    private val downloadManager: AudiobookDownloadManager by inject()
    private val nocturnePrefs: com.example.myapplication.audiobooks.integration.NocturneBridgePrefs by inject()
    private val positionHistory: PositionHistoryStore by inject()
    /** Каталог для Android Auto: «Продолжить» и «Библиотека», запуск книги по идентификатору. */
    private val browseTree by lazy {
        AudiobookBrowseTree(repository, chain) { false }
    }
    /** Книга, чьё «избранное» сейчас отражает сердце в системной карточке. */
    private var favoriteWork: String? = null
    private var favoriteJob: Job? = null
    private var isFavorite = false
    // Keep IO scope alive across onDestroy so final progress & finish sync complete.
    private val progressTracker by lazy {
        AudiobookProgressTracker(
            repository = get(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            onBookFinished = { workId, variantId, title, author ->
                recoveryScope.launch(Dispatchers.IO) {
                    nocturnePrefs.notifyNocturneBookFinished(
                        workId = workId.value,
                        variantId = variantId.value,
                        title = title,
                        authors = author?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
                    )
                    if (nocturnePrefs.isAutoDeleteOnFinish()) {
                        downloadManager.deleteDownload(variantId)
                    }
                }
            },
        )
    }
    private lateinit var player: ExoPlayer
    private lateinit var sessionPlayer: Player
    private val silence = LeveledSilenceChain()
    private lateinit var session: MediaLibrarySession
    private lateinit var resumptionStore: PlaybackResumptionStore
    private lateinit var sleepTimer: SleepTimerController
    private var sleepRemainingMs = -1L
    private var skipBackSec = DEFAULT_SKIP_BACK_SEC
    private var skipForwardSec = DEFAULT_SKIP_FORWARD_SEC
    private var lastEventSaveMs = 0L
    private val listenScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listenRecorder = ListenSessionRecorder()
    private val recoveryScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var retryingMediaId: String? = null
    /** Звенья цепочки, уже не ответившие для этой озвучки; сбрасывается, когда озвучка сменилась. */
    private val triedVariants = mutableSetOf<VariantId>()
    private var triedNarration: String? = null
    private var failoverJob: Job? = null
    private var sourceNotice = ""
    private var sourceNoticeSeq = 0
    private var chapterVariant: VariantId? = null
    private var chapterTimeline: BookTimeline? = null
    private var chapterLoadJob: Job? = null
    private var voiceBoostEnabled = false
    private var eqPreset = VoiceEqPreset.OFF
    private var shakeToExtendEnabled = true
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var equalizer: Equalizer? = null
    @Volatile private var offloadedPlayback = false
    @Volatile private var sleepingForOffload = false
    private var activeNarrationSpeedKey: String? = null
    private var applyingSavedSpeed = false
    private val handler = Handler(Looper.getMainLooper())
    private val savePosition = object : Runnable {
        override fun run() {
            if (::player.isInitialized && player.isPlaying) {
                saveAll()
                flushListenSession(stopSession = false)
                handler.postDelayed(this, POSITION_SAVE_INTERVAL_MS)
            }
        }
    }
    private val updateChapter = object : Runnable {
        override fun run() {
            refreshChapterMetadata()
            if (::player.isInitialized && player.isPlaying) {
                nextChapterDelayMs()?.let { handler.postDelayed(this, it) }
            }
        }
    }
    private val refreshPrefetch = object : Runnable {
        override fun run() {
            if (!::player.isInitialized || !player.isPlaying) return
            triggerBackgroundCaching()
            if (needsPrefetchTicks()) {
                handler.postDelayed(this, PREFETCH_TICK_MS)
            }
        }
    }
    private val stallDetector = PlaybackStallDetector()
    private val feedWatchdog = AudioFeedWatchdog()
    private var stallTickScheduled = false
    private val stallTick = object : Runnable {
        override fun run() {
            stallTickScheduled = false
            if (!::player.isInitialized || sleepingForOffload) return
            val wantsPlay = player.playWhenReady &&
                player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
            val local = isPlayingLocalFile()
            val stalled = stallDetector.onTick(
                nowMs = SystemClock.elapsedRealtime(),
                mediaId = player.currentMediaItem?.mediaId,
                wantsPlay = wantsPlay,
                buffering = player.playbackState == Player.STATE_BUFFERING,
                ready = player.playbackState == Player.STATE_READY,
                positionMs = player.currentPosition,
            )
            // Skip network reopen for offline files unless genuinely stalled without readiness.
            if (stalled && (!local || player.playbackState != Player.STATE_READY) && NetworkState.isOnline(this@AudiobookPlaybackService)) {
                restartStalledSource()
            } else if (!offloadedPlayback) {
                val silentMs = feedWatchdog.silentForMs(
                    nowMs = SystemClock.elapsedRealtime(),
                    wantsPlay = wantsPlay,
                    ready = player.playbackState == Player.STATE_READY,
                )
                if (silentMs >= 0L) restartDeadOutput(silentMs)
            }
            scheduleStallTick()
        }
    }
    private val playerListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                // Дочитанный файл - не пауза слушателя: откатывать после него нечего.
                if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    markPaused()
                    recordPositionCheckpoint("Paused")
                }
            } else {
                applySmartRewind()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            sleepTimer.onPlaybackChanged()
            handler.removeCallbacks(updateChapter)
            handler.removeCallbacks(refreshPrefetch)
            if (isPlaying) {
                startOrSwitchListenSession()
                handler.post(updateChapter)
                schedulePrefetchRefresh()
            } else {
                flushListenSession(stopSession = true)
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            if (!applyingSavedSpeed) {
                val speed = playbackParameters.speed
                val prefs = getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                prefs.putFloat(KEY_GLOBAL_SPEED, speed)
                activeNarrationSpeedKey?.let { prefs.putFloat("$KEY_SPEED_PREFIX$it", speed) }
                prefs.apply()
            }
            updateAudioOffloadPreferences()
            if (::player.isInitialized && player.isPlaying) {
                handler.removeCallbacks(updateChapter)
                nextChapterDelayMs()?.let { handler.postDelayed(updateChapter, it) }
            }
            publishMediaButtons()
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            attachAudioEffects(audioSessionId)
        }

        override fun onEvents(player: Player, events: Player.Events) {
            val nowElapsed = SystemClock.elapsedRealtime()
            val immediateSave = events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                events.contains(Player.EVENT_POSITION_DISCONTINUITY) ||
                events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
                events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED)
            if (player.currentMediaItem != null && (immediateSave || nowElapsed - lastEventSaveMs >= EVENT_SAVE_THROTTLE_MS)) {
                lastEventSaveMs = nowElapsed
                saveAll(forceResumption = immediateSave)
            }
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
                refreshChapterMetadata()
                handler.removeCallbacks(updateChapter)
                if (player.isPlaying) {
                    nextChapterDelayMs()?.let { handler.postDelayed(updateChapter, it) }
                }
                schedulePrefetchRefresh()
            }
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                if (player.isPlaying) {
                    startOrSwitchListenSession()
                } else {
                    flushListenSession(stopSession = true)
                }
                watchFavorite()
                restoreBookSpeed()
            }
            val currentId = player.currentMediaItem?.mediaId
            if (currentId != null && currentId != retryingMediaId) retryingMediaId = null
            handler.removeCallbacks(savePosition)
            if (player.isPlaying) handler.postDelayed(savePosition, POSITION_SAVE_INTERVAL_MS)
            scheduleStallTick()
        }

        override fun onPlayerError(error: PlaybackException) {
            val responseCode = generateSequence(error as Throwable?) { it.cause }
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()?.responseCode
            val item = player.currentMediaItem ?: return
            val ref = item.localConfiguration?.uri?.toString()?.let(TrackUriCodec::decode) ?: return
            // Подписанная ссылка протухла — сначала один раз перезапрашиваем плейлист у того же сайта.
            if (responseCode !in setOf(401, 403, 410) || retryingMediaId == item.mediaId) {
                failover(error, ref.variant)
                return
            }
            retryingMediaId = item.mediaId
            val index = player.currentMediaItemIndex
            val position = player.currentPosition.coerceAtLeast(0L)
            val shouldPlay = player.playWhenReady
            recoveryScope.launch {
                manifestResolver.invalidate(ref.variant)
                player.seekTo(index, position)
                player.prepare()
                if (shouldPlay) player.play()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        resumptionStore = PlaybackResumptionStore(this)
        player = AudiobookPlayerFactory.create(
            context = this,
            manifestResolver = manifestResolver,
            torrents = torrents,
            okHttpClient = okHttpClient,
            silence = silence,
            feedWatchdog = feedWatchdog,
            localTrackFile = { variant, index -> downloadManager.localTrackFile(variant, index) },
            activeHttpTrack = { variant, index -> downloadManager.activeHttpTrack(variant, index) },
        )
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long,
            ) {
                Log.w(TAG, "audio underrun: buffer=${bufferSizeMs}ms, ${elapsedSinceLastFeedMs}ms since last feed")
            }
        })
        applySilenceLevel(savedSilenceLevel())
        val playerPrefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        voiceBoostEnabled = playerPrefs.getBoolean(AudiobookSessionCommands.VOICE_BOOST, false)
        eqPreset = VoiceEqPreset.fromOrdinal(
            playerPrefs.getInt(AudiobookSessionCommands.EQ_PRESET, 0),
        )
        shakeToExtendEnabled = playerPrefs.getBoolean(AudiobookSessionCommands.SHAKE_TO_EXTEND, true)
        skipBackSec = playerPrefs.getInt(AudiobookSessionCommands.SKIP_BACK_SEC, DEFAULT_SKIP_BACK_SEC).coerceIn(5, 60)
        skipForwardSec = playerPrefs.getInt(AudiobookSessionCommands.SKIP_FORWARD_SEC, DEFAULT_SKIP_FORWARD_SEC).coerceIn(5, 60)
        player.addAudioOffloadListener(object : ExoPlayer.AudioOffloadListener {
            override fun onOffloadedPlayback(offloaded: Boolean) {
                offloadedPlayback = offloaded
                feedWatchdog.offloadActive = offloaded
                if (offloaded) feedWatchdog.onIdle()
            }

            override fun onSleepingForOffloadChanged(sleeping: Boolean) {
                sleepingForOffload = sleeping
                if (sleeping) {
                    handler.removeCallbacks(stallTick)
                    stallTickScheduled = false
                } else if (::player.isInitialized && player.playWhenReady) {
                    scheduleStallTick()
                }
            }
        })
        updateAudioOffloadPreferences()
        attachAudioEffects(player.audioSessionId)
        sleepTimer = SleepTimerController(
            player = player,
            context = this,
            onRemainingChanged = { remaining ->
                sleepRemainingMs = remaining ?: -1L
                publishSessionState()
            },
            onExpired = { recordPositionCheckpoint("Sleep timer") },
        )
        sleepTimer.setShakeEnabled(shakeToExtendEnabled)
        player.addListener(playerListener)
        sessionPlayer = object : ForwardingPlayer(player) {
            override fun getSeekBackIncrement(): Long = skipBackSec * 1_000L

            override fun getSeekForwardIncrement(): Long = skipForwardSec * 1_000L

            override fun seekBack() {
                val deltaMs = skipBackSec * 1_000L
                val cur = currentPosition.coerceAtLeast(0L)
                if (cur < 2_000L && hasPreviousMediaItem()) {
                    seekToPreviousMediaItem()
                } else {
                    seekTo((cur - deltaMs).coerceAtLeast(0L))
                }
            }

            override fun seekForward() {
                val deltaMs = skipForwardSec * 1_000L
                val cur = currentPosition.coerceAtLeast(0L)
                val target = cur + deltaMs
                val dur = duration.takeIf { it > 0L }
                seekTo(if (dur != null) target.coerceAtMost(dur) else target)
            }
        }

        val launchApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Системная карточка медиа: своя иконка уведомления и обложка-заглушка у книг без обложки.
        setMediaNotificationProvider(AudiobookNotificationProvider(this))
        session = MediaLibrarySession.Builder(this, sessionPlayer, SessionCallback(resumptionStore))
            .setSessionActivity(launchApp)
            .setSessionExtras(sessionState())
            .setBitmapLoader(AudiobookArtworkLoader(this))
            .setMediaButtonPreferences(mediaButtons())
            .build()
        handler.post(updateChapter)
        watchFavorite()
    }

    /**
     * Кнопки системной карточки, как у музыкальных плееров: по краям — скорость и избранное, между
     * ними −15 / ▶ / +30. Иконка скорости показывает текущую скорость, сердце — состояние книги.
     */
    private fun mediaButtons(): List<CommandButton> {
        val speed = if (::player.isInitialized) player.playbackParameters.speed else 1f
        return buildList {
            add(
                CommandButton.Builder(speedIcon(speed))
                    .setDisplayName("Speed ${formatSpeed(speed)}")
                    .setSessionCommand(AudiobookSessionCommands.cycleSpeed)
                    .setSlots(CommandButton.SLOT_OVERFLOW)
                    .build(),
            )
            add(
                CommandButton.Builder(CommandButton.ICON_SKIP_BACK_15)
                    .setDisplayName("−$skipBackSec")
                    .setPlayerCommand(Player.COMMAND_SEEK_BACK)
                    .setSlots(CommandButton.SLOT_BACK)
                    .build(),
            )
            add(
                CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_30)
                    .setDisplayName("+$skipForwardSec")
                    .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                    .setSlots(CommandButton.SLOT_FORWARD)
                    .build(),
            )
            // Без workId (очередь из старого снимка) избранное не к чему привязать — кнопки нет.
            if (favoriteWork != null) {
                add(
                    CommandButton.Builder(if (isFavorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                        .setDisplayName(if (isFavorite) "Remove from favorites" else "Add to favorites")
                        .setSessionCommand(AudiobookSessionCommands.toggleFavorite)
                        .setSlots(CommandButton.SLOT_OVERFLOW)
                        .build(),
                )
            }
        }
    }

    private fun publishMediaButtons() {
        if (::session.isInitialized) session.setMediaButtonPreferences(mediaButtons())
    }

    /** Следит за «избранным» текущей книги, чтобы сердце в карточке совпадало с приложением. */
    private fun watchFavorite() {
        val work = player.currentMediaItem?.mediaMetadata?.extras?.getString("workId")
        if (work == favoriteWork && (work == null || favoriteJob?.isActive == true)) return
        favoriteJob?.cancel()
        favoriteWork = work
        isFavorite = false
        publishMediaButtons()
        val id = work?.let { runCatching { WorkId(it) }.getOrNull() } ?: return
        favoriteJob = recoveryScope.launch {
            repository.isFavorite(id).distinctUntilChanged().collect { favorite ->
                isFavorite = favorite
                publishMediaButtons()
            }
        }
    }

    /**
     * Момент паузы пишется в настройки, а не держится в памяти: сервис умирает, пока вы спите, а
     * откатывать после ночи надо так же, как после обеда. Часы стенные - uptime после перезагрузки
     * телефона обнуляется.
     */
    private fun markPaused() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putLong(KEY_PAUSED_AT, System.currentTimeMillis()).apply()
    }

    /** Возобновление: чем дольше пауза, тем дальше откат ([SmartRewind]); выключатель - в меню плеера. */
    private fun applySmartRewind() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val pausedAt = prefs.getLong(KEY_PAUSED_AT, 0L)
        if (pausedAt <= 0L) return
        prefs.edit().remove(KEY_PAUSED_AT).apply()
        if (!prefs.getBoolean(KEY_SMART_REWIND, true)) return
        val pausedMs = System.currentTimeMillis() - pausedAt
        val position = player.currentPosition
        val target = SmartRewind.resumePositionMs(position, pausedMs)
        if (target < position) player.seekTo(target)
    }

    /** Результат корутины - в ListenableFuture, которого ждёт MediaLibrarySession. */
    private fun <T> futureOf(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        recoveryScope.launch {
            try {
                future.set(block())
            } catch (e: kotlinx.coroutines.CancellationException) {
                future.cancel(false)
                throw e
            } catch (e: Exception) {
                future.setException(e)
            }
        }
        return future
    }

    /** Следующая скорость по кругу 1.0 → 1.2 → 1.5 → 1.8 → 2.0 → 1.0 (ровно те, что есть у иконок). */
    private fun cycleSpeed() {
        val current = player.playbackParameters.speed
        val next = SPEED_STEPS.firstOrNull { it > current + 0.01f } ?: SPEED_STEPS.first()
        player.setPlaybackSpeed(next)
    }

    private fun toggleFavorite() {
        val id = favoriteWork?.let { runCatching { WorkId(it) }.getOrNull() } ?: return
        val target = !isFavorite
        recoveryScope.launch { repository.setFavorite(id, target) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        if (BuildConfig.AUDIOBOOKS_ENABLED || BuildConfig.DEBUG) session else null

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady) stopSelf()
    }

    /** Schedules stall monitoring only while playback is wanted and not sleeping for hardware offload. */
    private fun scheduleStallTick() {
        if (stallTickScheduled || !player.playWhenReady || sleepingForOffload) return
        stallTickScheduled = true
        val intervalMs = if (isPlayingLocalFile() || offloadedPlayback) STALL_TICK_LOCAL_MS else STALL_TICK_REMOTE_MS
        handler.postDelayed(stallTick, intervalMs)
    }

    private fun isPlayingLocalFile(): Boolean {
        if (!::player.isInitialized) return false
        val uri = player.currentMediaItem?.localConfiguration?.uri ?: return false
        if (uri.scheme in setOf("file", "content")) return true
        val ref = TrackUriCodec.decode(uri.toString()) ?: return false
        val v = ref.variant.value
        if (v.startsWith("local:") || v.startsWith("shared-dir:")) return true
        return downloadManager.localTrackFile(ref.variant, ref.trackIndex) != null
    }

    private fun needsPrefetchTicks(): Boolean {
        if (!::player.isInitialized || !player.isPlaying) return false
        if (!isPlayingLocalFile()) return true
        return downloadManager.downloads.value.values.any {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.CONNECTING
        }
    }

    private fun nextChapterDelayMs(): Long? {
        if (!::player.isInitialized) return null
        val item = player.currentMediaItem ?: return null
        val ref = item.localConfiguration?.uri?.toString()?.let(TrackUriCodec::decode) ?: return null
        val timeline = chapterTimeline?.takeIf { chapterVariant == ref.variant } ?: return CHAPTER_PENDING_RETRY_MS
        val globalMs = timeline.toGlobal(ref.trackIndex, player.currentPosition.coerceAtLeast(0L))
            ?: return CHAPTER_PENDING_RETRY_MS
        val speed = player.playbackParameters.speed.coerceAtLeast(0.5f)
        val rawDelay = timeline.msUntilNextChapter(globalMs, speed) ?: return null
        val maxInterval = if (silence.level != SilenceLevel.OFF) 30_000L else 120_000L
        return rawDelay.coerceIn(1_000L, maxInterval)
    }

    /**
     * Поток замолчал без ошибки (раздача не отдаёт кусок, сайт держит соединение): то же, что делает
     * пользователь кнопкой «−10 с», — позиция чуть назад и источник открывается заново.
     */
    private fun restartStalledSource() {
        val position = player.currentPosition.coerceAtLeast(0L)
        Log.w(TAG, "playback stalled at ${position}ms (state=${player.playbackState}), reopening source")
        player.seekTo(player.currentMediaItemIndex, (position - STALL_REWIND_MS).coerceAtLeast(0L))
    }

    /**
     * Выход молчит при живом плеере: трек выброшен из микшера. Перемотка сбрасывает декодер и пересоздаёт
     * AudioTrack (то же лечит касание экрана) — а чтобы не потерять то, что «проиграно» в тишину, возвращаемся
     * на время молчания (по скорости книги) и на буфер выхода.
     */
    private fun restartDeadOutput(silentMs: Long) {
        val position = player.currentPosition.coerceAtLeast(0L)
        val rewindMs = (silentMs * player.playbackParameters.speed).toLong() + DEAD_OUTPUT_MARGIN_MS
        Log.w(TAG, "audio output silent for ${silentMs}ms at ${position}ms, recreating it (rewind ${rewindMs}ms)")
        player.seekTo(player.currentMediaItemIndex, (position - rewindMs.coerceAtMost(DEAD_OUTPUT_MAX_REWIND_MS)).coerceAtLeast(0L))
    }

    private fun schedulePrefetchRefresh() {
        handler.removeCallbacks(refreshPrefetch)
        if (needsPrefetchTicks()) {
            handler.post(refreshPrefetch)
        }
    }

    private fun triggerBackgroundCaching() {
        if (!::player.isInitialized) return
        val item = player.currentMediaItem
        val ref = item?.localConfiguration?.uri?.toString()?.let(TrackUriCodec::decode) ?: return
        val vid = ref.variant.value
        val needsTorrentWindows = vid.startsWith("magnet:") ||
            vid.startsWith("audiobookbay:") ||
            vid.startsWith("piratebay:") ||
            downloadManager.downloads.value.values.any {
                it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.CONNECTING
            }
        if (needsTorrentWindows) {
            torrents.refreshActiveWindows()
        }
        downloadManager.onPlaybackProgress(
            variantId = ref.variant,
            trackIndex = player.currentMediaItemIndex.coerceAtLeast(0),
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = player.duration.takeIf { it > 0L } ?: 0L,
        )
    }

    private fun recordPositionCheckpoint(reason: String) {
        if (!::player.isInitialized) return
        val item = player.currentMediaItem ?: return
        val narrationId = item.mediaMetadata.extras?.getString("narrationId") ?: return
        val ref = item.localConfiguration?.uri?.toString()?.let(TrackUriCodec::decode) ?: return
        val trackPos = player.currentPosition.coerceAtLeast(0L)
        val globalMs = chapterTimeline?.takeIf { chapterVariant == ref.variant }?.toGlobal(ref.trackIndex, trackPos)
            ?: trackPos
        val chapterTitle = item.mediaMetadata.title?.toString().orEmpty()
        listenScope.launch {
            positionHistory.record(narrationId, globalMs, chapterTitle, reason)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(stallTick)
        handler.removeCallbacks(savePosition)
        handler.removeCallbacks(updateChapter)
        handler.removeCallbacks(refreshPrefetch)
        chapterLoadJob?.cancel()
        favoriteJob?.cancel()
        sleepTimer.cancel()
        failoverJob?.cancel()
        recoveryScope.cancel()
        saveAll(forceResumption = true)
        flushListenSession(stopSession = true)
        listenScope.cancel()
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        runCatching { equalizer?.release() }
        equalizer = null
        player.removeListener(playerListener)
        session.release()
        player.release()
        super.onDestroy()
    }

    private fun sessionState() = Bundle().apply {
        putLong(AudiobookSessionCommands.REMAINING_MS, sleepRemainingMs)
        putBoolean(AudiobookSessionCommands.SKIP_SILENCE, silence.level != SilenceLevel.OFF)
        putInt(AudiobookSessionCommands.SKIP_SILENCE_LEVEL, silence.level.ordinal)
        putBoolean(AudiobookSessionCommands.VOICE_BOOST, voiceBoostEnabled)
        putInt(AudiobookSessionCommands.EQ_PRESET, eqPreset.ordinal)
        putBoolean(AudiobookSessionCommands.SHAKE_TO_EXTEND, shakeToExtendEnabled)
        putInt(AudiobookSessionCommands.SKIP_BACK_SEC, skipBackSec)
        putInt(AudiobookSessionCommands.SKIP_FORWARD_SEC, skipForwardSec)
        putString(AudiobookSessionCommands.SOURCE_NOTICE, sourceNotice)
        putInt(AudiobookSessionCommands.SOURCE_NOTICE_SEQ, sourceNoticeSeq)
    }

    /** Сохранённый уровень; старый флаг «пропуск тишины включён» читается как «Обычно». */
    private fun savedSilenceLevel(): SilenceLevel {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        return when {
            prefs.contains(AudiobookSessionCommands.SKIP_SILENCE_LEVEL) ->
                SilenceLevel.fromOrdinal(prefs.getInt(AudiobookSessionCommands.SKIP_SILENCE_LEVEL, 0))
            prefs.getBoolean(AudiobookSessionCommands.SKIP_SILENCE, false) -> SilenceLevel.NORMAL
            else -> SilenceLevel.OFF
        }
    }

    /**
     * Сменить уровень: цепочка включает обработчик уровня при `skipSilenceEnabled = true`, а выход
     * перечитывает активные обработчики только на смене флага — поэтому выключить и включить.
     */
    private fun applySilenceLevel(level: SilenceLevel) {
        silence.level = level
        player.skipSilenceEnabled = false
        if (level != SilenceLevel.OFF) player.skipSilenceEnabled = true
        updateAudioOffloadPreferences()
    }

    private fun updateAudioOffloadPreferences() {
        if (!::player.isInitialized) return
        val canOffload = !voiceBoostEnabled && eqPreset == VoiceEqPreset.OFF && silence.level == SilenceLevel.OFF
        val needsSpeedChange = kotlin.math.abs(player.playbackParameters.speed - 1f) > 0.01f
        val mode = if (canOffload) {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
        } else {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        }
        val prefs = TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(mode)
            .setIsSpeedChangeSupportRequired(needsSpeedChange)
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setAudioOffloadPreferences(prefs)
            .build()
    }

    private fun publishSessionState() {
        if (::session.isInitialized) session.setSessionExtras(sessionState())
    }

    private fun attachAudioEffects(audioSessionId: Int) {
        attachLoudnessEnhancer(audioSessionId)
        attachEqualizer(audioSessionId)
    }

    private fun attachLoudnessEnhancer(audioSessionId: Int) {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        if (!voiceBoostEnabled || audioSessionId == androidx.media3.common.C.AUDIO_SESSION_ID_UNSET) return
        loudnessEnhancer = runCatching {
            LoudnessEnhancer(audioSessionId).apply {
                setTargetGain(VOICE_BOOST_GAIN_MB)
                enabled = true
            }
        }.getOrNull()
    }

    private fun attachEqualizer(audioSessionId: Int) {
        runCatching { equalizer?.release() }
        equalizer = null
        if (eqPreset == VoiceEqPreset.OFF || audioSessionId == androidx.media3.common.C.AUDIO_SESSION_ID_UNSET) return
        equalizer = runCatching {
            Equalizer(0, audioSessionId).also { applyEqualizerPreset(it, eqPreset) }
        }.getOrNull()
    }

    private fun applyEqualizerPreset(eq: Equalizer, preset: VoiceEqPreset) {
        val bands = eq.numberOfBands
        val range = eq.bandLevelRange
        val minMb = range.getOrElse(0) { -1500 }
        val maxMb = range.getOrElse(1) { 1500 }
        for (bandIdx in 0 until bands) {
            val band = bandIdx.toShort()
            // Android Equalizer.getCenterFreq returns milliHertz.
            val centerHz = eq.getCenterFreq(band) / 1000
            val gainMb = VoiceEqPreset.bandGainMb(preset, centerHz, minMb, maxMb)
            eq.setBandLevel(band, gainMb)
        }
        eq.enabled = preset != VoiceEqPreset.OFF
    }

    private fun setEqPreset(preset: VoiceEqPreset) {
        eqPreset = preset
        if (preset == VoiceEqPreset.OFF) {
            runCatching { equalizer?.release() }
            equalizer = null
        } else {
            val eq = equalizer
            if (eq == null) {
                attachEqualizer(player.audioSessionId)
            } else {
                runCatching { applyEqualizerPreset(eq, preset) }
            }
        }
        updateAudioOffloadPreferences()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putInt(AudiobookSessionCommands.EQ_PRESET, preset.ordinal).apply()
        publishSessionState()
    }

    private fun setVoiceBoost(enabled: Boolean) {
        voiceBoostEnabled = enabled
        if (enabled) {
            val le = loudnessEnhancer
            if (le == null) {
                attachLoudnessEnhancer(player.audioSessionId)
            } else {
                runCatching { le.enabled = true }
            }
        } else {
            runCatching { loudnessEnhancer?.release() }
            loudnessEnhancer = null
        }
        updateAudioOffloadPreferences()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(AudiobookSessionCommands.VOICE_BOOST, enabled).apply()
        publishSessionState()
    }

    private fun setShakeToExtend(enabled: Boolean) {
        shakeToExtendEnabled = enabled
        sleepTimer.setShakeEnabled(enabled)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(AudiobookSessionCommands.SHAKE_TO_EXTEND, enabled).apply()
        publishSessionState()
    }

    private fun restoreBookSpeed() {
        val narrationId = player.currentMediaItem?.mediaMetadata?.extras?.getString("narrationId") ?: return
        if (narrationId == activeNarrationSpeedKey) return
        activeNarrationSpeedKey = narrationId
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val saved = if (prefs.contains("$KEY_SPEED_PREFIX$narrationId")) {
            prefs.getFloat("$KEY_SPEED_PREFIX$narrationId", 1f)
        } else {
            prefs.getFloat(KEY_GLOBAL_SPEED, 1f)
        }.coerceIn(0.5f, 3.0f)
        if (kotlin.math.abs(player.playbackParameters.speed - saved) > 0.01f) {
            applyingSavedSpeed = true
            try {
                player.setPlaybackSpeed(saved)
            } finally {
                applyingSavedSpeed = false
            }
        }
    }

    private fun startOrSwitchListenSession() {
        val narrationId = player.currentMediaItem?.mediaMetadata?.extras?.getString("narrationId") ?: return
        val totalMs = chapterTimeline?.totalMs ?: player.duration.takeIf { it > 0L } ?: 0L
        listenRecorder.onStart(narrationId, totalMs, System.currentTimeMillis())?.let(::persistRecordedSession)
    }

    private fun flushListenSession(stopSession: Boolean) {
        val now = System.currentTimeMillis()
        val rec = if (stopSession) listenRecorder.onStop(now) else listenRecorder.onPeriodicFlush(now)
        rec?.let(::persistRecordedSession)
    }

    private fun persistRecordedSession(rec: ListenSessionRecorder.RecordedSession) {
        val offline = !NetworkState.isOnline(this)
        listenScope.launch {
            repository.recordListenSession(
                narrationId = rec.narrationId,
                startedAtMs = rec.startedAtMs,
                listenedMs = rec.listenedMs,
                bookMs = rec.bookMs,
                deviceOffline = offline,
            )
        }
    }

    /** Очередь — для системного «продолжить», позиция книги — в БД для «Продолжить» на доме. */
    private fun saveAll(forceResumption: Boolean = false) {
        resumptionStore.save(player, force = forceResumption)
        progressTracker.save(player, chapterTimeline, chapterVariant)
        val item = player.currentMediaItem ?: return
        val uri = item.localConfiguration?.uri ?: return
        if (uri.scheme in setOf("file", "content")) return
        val ref = TrackUriCodec.decode(uri.toString()) ?: return
        val v = ref.variant.value
        if (v.startsWith("local:") || v.startsWith("shared-dir:") || downloadManager.localTrackFile(ref.variant, ref.trackIndex) != null) {
            return
        }
        recoveryScope.launch(Dispatchers.IO) {
            manifestResolver.prefetchIfExpiringSoon(ref.variant)
        }
    }

    /**
     * Звено цепочки не отдаёт звук: переходим к следующему сайту с той же озвучкой и продолжаем с того
     * же места книги. Сеть пропала целиком — сайты ни при чём, цепочку не трогаем.
     */
    private fun failover(error: PlaybackException, failed: VariantId) {
        if (error.errorCode !in FAILOVER_ERRORS || !NetworkState.isOnline(this)) return
        val item = player.currentMediaItem ?: return
        val extras = item.mediaMetadata.extras ?: return
        val narration = extras.getString("narrationId") ?: return
        val work = extras.getString("workId") ?: return
        if (failoverJob?.isActive == true) return
        if (triedNarration != narration) {
            triedNarration = narration
            triedVariants.clear()
        }
        triedVariants += failed
        val trackIndex = TrackUriCodec.decode(item.localConfiguration?.uri?.toString().orEmpty())?.trackIndex ?: 0
        val timeline = chapterTimeline?.takeIf { chapterVariant == failed }
        val globalMs = timeline?.toGlobal(trackIndex, player.currentPosition.coerceAtLeast(0L))
        val fraction = globalMs?.let { timeline.progress(it) }
        val meta = item.mediaMetadata
        val shouldPlay = player.playWhenReady
        failoverJob = recoveryScope.launch {
            chain.fail(failed)
            val failedGroups = triedVariants.mapNotNull { chain.groupOf(it) }.toSet()
            val next = chain.next(NarrationId(narration), triedVariants, failedGroups)
            if (next == null) {
                notifySource("")
                return@launch
            }
            triedVariants += next.link.variant
            val items = PlaybackQueueBuilder.build(
                next.manifest, WorkId(work), NarrationId(narration),
                meta.albumTitle?.toString().orEmpty(), AudiobookMediaText.author(meta),
                meta.albumArtist?.toString().orEmpty(), meta.artworkUri?.toString(),
            )
            val nextTimeline = runCatching { BookTimeline(next.manifest.tracks, next.manifest.chapters) }.getOrNull()
            val total = nextTimeline?.totalMs
            // Та же запись у другого сайта: место по шкале книги; разметка расходится — по доле.
            val start = globalMs?.takeIf { total != null && it < total }
                ?: fraction?.let { f -> total?.let { (it * f).toLong() } }
            val (index, offset) = start?.let { nextTimeline?.toTrack(it) } ?: (trackIndex.coerceAtMost(items.lastIndex) to 0L)
            player.setMediaItems(items, index, offset)
            player.prepare()
            if (shouldPlay) player.play()
            notifySource(chain.sourceName(next.link.source.id))
        }
    }

    /** Плееру в приложении: на какой сайт переключились (пусто — запасных не осталось). */
    private fun notifySource(name: String) {
        sourceNotice = name
        sourceNoticeSeq++
        publishSessionState()
    }

    /** Media3 updates a progressive source in place when only metadata changes and URI stays fixed. */
    private fun refreshChapterMetadata() {
        val item = player.currentMediaItem ?: return
        val ref = item.localConfiguration?.uri?.toString()?.let(TrackUriCodec::decode) ?: return
        if (chapterVariant != ref.variant) {
            chapterLoadJob?.cancel()
            chapterVariant = ref.variant
            chapterTimeline = null
            chapterLoadJob = recoveryScope.launch {
                val timeline = runSuspendCatching {
                    manifestResolver.manifest(ref.variant).let { BookTimeline(it.tracks, it.chapters) }
                }.getOrNull()
                if (chapterVariant == ref.variant) {
                    chapterTimeline = timeline
                    updateCurrentChapter()
                    handler.removeCallbacks(updateChapter)
                    if (::player.isInitialized && player.isPlaying) {
                        nextChapterDelayMs()?.let { handler.postDelayed(updateChapter, it) }
                    }
                }
            }
        } else {
            updateCurrentChapter()
        }
    }

    private fun updateCurrentChapter() {
        val item = player.currentMediaItem ?: return
        val ref = item.localConfiguration?.uri?.toString()?.let(TrackUriCodec::decode) ?: return
        if (ref.variant != chapterVariant) return
        val global = chapterTimeline?.toGlobal(ref.trackIndex, player.currentPosition.coerceAtLeast(0L)) ?: return
        val chapter = chapterTimeline?.chapterAt(global) ?: return
        val previousIndex = item.mediaMetadata.extras?.getInt("chapterIndex", -1) ?: -1
        if (previousIndex == chapter.index && item.mediaMetadata.title?.toString() == chapter.title) return
        val extras = Bundle(item.mediaMetadata.extras ?: Bundle.EMPTY).apply { putInt("chapterIndex", chapter.index) }
        // Строка системной карточки несёт главу — меняется вместе с ней.
        val systemLine = AudiobookMediaText.systemLine(
            chapter.title,
            AudiobookMediaText.author(item.mediaMetadata),
            item.mediaMetadata.albumArtist?.toString().orEmpty(),
        )
        val updated = item.buildUpon().setMediaMetadata(
            item.mediaMetadata.buildUpon().setTitle(chapter.title).setArtist(systemLine).setExtras(extras).build(),
        ).build()
        player.replaceMediaItem(player.currentMediaItemIndex, updated)
    }

    private inner class SessionCallback(
        private val store: PlaybackResumptionStore,
    ) : MediaLibrarySession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val default = super.onConnect(session, controller)
            if (!default.isAccepted) return default
            // Скорость и избранное — кнопки системной карточки: они нужны контроллеру уведомления
            // и системному интерфейсу, а не только приложению.
            val systemCommands = default.availableSessionCommands.buildUpon()
                .add(AudiobookSessionCommands.cycleSpeed)
                .add(AudiobookSessionCommands.toggleFavorite)
            if (controller.packageName != packageName) {
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(systemCommands.build())
                    .build()
            }
            val commands = systemCommands
                .add(AudiobookSessionCommands.setSleepTimer)
                .add(AudiobookSessionCommands.cancelSleepTimer)
                .add(AudiobookSessionCommands.setSkipSilence)
                .add(AudiobookSessionCommands.setVoiceBoost)
                .add(AudiobookSessionCommands.setEqPreset)
                .add(AudiobookSessionCommands.setShakeToExtend)
                .add(AudiobookSessionCommands.setSkipIntervals)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                AudiobookSessionCommands.cycleSpeed.customAction -> {
                    cycleSpeed()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                AudiobookSessionCommands.toggleFavorite.customAction -> {
                    toggleFavorite()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            if (controller.packageName != packageName) {
                return Futures.immediateFuture(
                    SessionResult(SessionError(SessionError.ERROR_PERMISSION_DENIED, "Only the app may send this command")),
                )
            }
            when (customCommand.customAction) {
                AudiobookSessionCommands.setSleepTimer.customAction -> {
                    val minutes = args.getInt(AudiobookSessionCommands.MINUTES)
                    if (minutes !in 1..240) {
                        return Futures.immediateFuture(SessionResult(SessionError(SessionError.ERROR_BAD_VALUE, "Minutes out of range")))
                    }
                    sleepTimer.start(minutes)
                }
                AudiobookSessionCommands.cancelSleepTimer.customAction -> sleepTimer.cancel()
                AudiobookSessionCommands.setSkipSilence.customAction -> {
                    val level = if (args.containsKey(AudiobookSessionCommands.SKIP_SILENCE_LEVEL)) {
                        SilenceLevel.fromOrdinal(args.getInt(AudiobookSessionCommands.SKIP_SILENCE_LEVEL))
                    } else if (args.getBoolean(AudiobookSessionCommands.SKIP_SILENCE)) {
                        SilenceLevel.NORMAL
                    } else {
                        SilenceLevel.OFF
                    }
                    applySilenceLevel(level)
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putInt(AudiobookSessionCommands.SKIP_SILENCE_LEVEL, level.ordinal).apply()
                    publishSessionState()
                }
                AudiobookSessionCommands.setVoiceBoost.customAction -> {
                    setVoiceBoost(args.getBoolean(AudiobookSessionCommands.VOICE_BOOST, false))
                }
                AudiobookSessionCommands.setEqPreset.customAction -> {
                    setEqPreset(VoiceEqPreset.fromOrdinal(args.getInt(AudiobookSessionCommands.EQ_PRESET, 0)))
                }
                AudiobookSessionCommands.setShakeToExtend.customAction -> {
                    setShakeToExtend(args.getBoolean(AudiobookSessionCommands.SHAKE_TO_EXTEND, true))
                }
                AudiobookSessionCommands.setSkipIntervals.customAction -> {
                    skipBackSec = args.getInt(AudiobookSessionCommands.SKIP_BACK_SEC, skipBackSec).coerceIn(5, 60)
                    skipForwardSec = args.getInt(AudiobookSessionCommands.SKIP_FORWARD_SEC, skipForwardSec).coerceIn(5, 60)
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putInt(AudiobookSessionCommands.SKIP_BACK_SEC, skipBackSec)
                        .putInt(AudiobookSessionCommands.SKIP_FORWARD_SEC, skipForwardSec)
                        .apply()
                    publishMediaButtons()
                    publishSessionState()
                }
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(browseTree.root(recent = params?.isRecent == true), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = futureOf {
            val all = browseTree.children(parentId)
            val from = (page * pageSize).coerceAtMost(all.size)
            val slice = if (pageSize > 0) all.subList(from, (from + pageSize).coerceAtMost(all.size)) else all
            LibraryResult.ofItemList(ImmutableList.copyOf(slice), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = futureOf {
            browseTree.item(mediaId)?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = futureOf {
            // Auto и голосовой ассистент присылают только идентификатор книги: очередь из файлов,
            // сохранённое место и источник собираются здесь, а не в машине.
            browseTree.resolve(mediaItems, startIndex, startPositionMs)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val snapshot = store.load()
                ?: return Futures.immediateFailedFuture(IllegalStateException("No local audiobook to resume"))
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(
                    snapshot.items,
                    snapshot.mediaIndex,
                    snapshot.positionMs,
                ),
            )
        }
    }

    private companion object {
        /** Ошибки сайта или файла (ответ, обрыв, битый файл), а не устройства: на них идём по цепочке. */
        val FAILOVER_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
        )

        val SPEED_STEPS = listOf(1f, 1.2f, 1.5f, 1.8f, 2f)

        /** Иконка с цифрой текущей скорости; промежуточные (1.25 из приложения) — общей иконкой. */
        fun speedIcon(speed: Float): Int {
            val steps = mapOf(
                0.5f to CommandButton.ICON_PLAYBACK_SPEED_0_5,
                0.8f to CommandButton.ICON_PLAYBACK_SPEED_0_8,
                1f to CommandButton.ICON_PLAYBACK_SPEED_1_0,
                1.2f to CommandButton.ICON_PLAYBACK_SPEED_1_2,
                1.5f to CommandButton.ICON_PLAYBACK_SPEED_1_5,
                1.8f to CommandButton.ICON_PLAYBACK_SPEED_1_8,
                2f to CommandButton.ICON_PLAYBACK_SPEED_2_0,
            )
            return steps.entries.firstOrNull { kotlin.math.abs(it.key - speed) < 0.01f }?.value
                ?: CommandButton.ICON_PLAYBACK_SPEED
        }

        fun formatSpeed(speed: Float): String =
            String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.') + "×"

        const val TAG = "AudiobookService"
        const val STALL_TICK_REMOTE_MS = 3_000L
        const val STALL_TICK_LOCAL_MS = 10_000L
        const val STALL_REWIND_MS = 3_000L
        /** Запас сверх времени молчания: звук мог умолкнуть раньше, чем выход перестал принимать. */
        const val DEAD_OUTPUT_MARGIN_MS = 2_500L
        const val DEAD_OUTPUT_MAX_REWIND_MS = 30_000L
        const val POSITION_SAVE_INTERVAL_MS = 30_000L
        const val EVENT_SAVE_THROTTLE_MS = 5_000L
        const val CHAPTER_PENDING_RETRY_MS = 2_000L
        const val PREFETCH_TICK_MS = 30_000L
        const val PREFS = "audiobook_player_options"
        const val KEY_PAUSED_AT = "paused_at"
        /** Выключатель умной перемотки; читает и пишет меню плеера напрямую (тот же процесс). */
        const val KEY_SMART_REWIND = "smart_rewind"
        const val KEY_GLOBAL_SPEED = "global_speed"
        const val KEY_SPEED_PREFIX = "speed_"
        const val VOICE_BOOST_GAIN_MB = 450
        const val DEFAULT_SKIP_BACK_SEC = 15
        const val DEFAULT_SKIP_FORWARD_SEC = 30
    }
}
