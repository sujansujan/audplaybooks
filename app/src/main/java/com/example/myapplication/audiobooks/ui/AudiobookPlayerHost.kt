package com.example.myapplication.audiobooks.ui

import com.example.myapplication.audiobooks.playback.AudiobookDownloadManager
import com.example.myapplication.audiobooks.playback.DownloadStatus
import com.example.myapplication.audiobooks.playback.VoiceEqPreset
import com.example.myapplication.utils.runSuspendCatching
import com.example.myapplication.ui.shared.mininotif.MiniNotif
import com.example.myapplication.ui.shared.mininotif.MiniNotifKind
import com.example.myapplication.ui.shared.mininotif.MiniNotifCardStrings
import com.example.myapplication.di.AUDIOBOOK_SOURCES
import org.koin.core.qualifier.named
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.example.myapplication.audiobooks.data.BookCoverManager
import com.example.myapplication.audiobooks.data.remote.web.SiteText
import com.example.myapplication.audiobooks.domain.source.WorkMatch
import com.example.myapplication.audiobooks.domain.source.AudiobookSearch
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import android.content.ComponentName
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.myapplication.audiobooks.AudiobookFeatureGate
import com.example.myapplication.audiobooks.data.AudiobookRepository
import com.example.myapplication.audiobooks.domain.model.TrackUriCodec
import com.example.myapplication.audiobooks.domain.source.AudiobookSource
import com.example.myapplication.audiobooks.domain.source.ManifestResolver
import com.example.myapplication.audiobooks.domain.source.SourceResult
import com.example.myapplication.audiobooks.domain.timeline.BookTimeline
import com.example.myapplication.audiobooks.playback.AudiobookLauncher
import com.example.myapplication.audiobooks.playback.AudiobookPlaybackService
import com.example.myapplication.audiobooks.playback.AudiobookSessionCommands
import com.example.myapplication.audiobooks.playback.SilenceLevel
import com.example.myapplication.audiobooks.data.AudiobookRepository.Companion.normalize
import com.example.myapplication.network.AppLanguage
import com.example.myapplication.ui.shared.theme.AlucardBackground
import com.example.myapplication.ui.shared.theme.AlucardBackgroundDeep
import com.example.myapplication.ui.shared.theme.AlucardBorder
import com.example.myapplication.ui.shared.theme.AlucardComment
import com.example.myapplication.ui.shared.theme.AlucardForeground
import com.example.myapplication.ui.shared.theme.AlucardPink
import com.example.myapplication.ui.shared.theme.AlucardPurple
import com.example.myapplication.ui.shared.theme.AlucardSurface
import com.example.myapplication.ui.shared.theme.AlucardSurfaceVariant
import com.example.myapplication.ui.shared.theme.DraculaBackgroundDeep
import com.example.myapplication.ui.shared.theme.DraculaCurrentLine
import com.example.myapplication.ui.shared.theme.DraculaForeground
import com.example.myapplication.ui.shared.theme.DraculaOutlineBright
import com.example.myapplication.ui.shared.theme.DraculaPink
import com.example.myapplication.ui.shared.theme.DraculaPurple
import com.example.myapplication.ui.shared.theme.DraculaSurface
import com.example.myapplication.ui.shared.theme.DraculaTextSecondary
import com.example.myapplication.ui.shared.theme.MotionTokens
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.appSuccess
import com.example.myapplication.ui.shared.theme.appTertiary
import com.example.myapplication.utils.Haptic
import com.example.myapplication.utils.performHaptic
import com.phnem.vetro.BuildConfig
import com.phnem.vetro.R
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.getKoin
import org.koin.compose.koinInject

// ==========================================
// Плеер аудиокниг — ОДНО окно, которое живёт между двумя формами: квадратной карточкой мини-плеера
// и полным экраном (spec/10, D-04, UNIVERSAL_MOTION_SPEC закон 1). Прямоугольник окна и его радиус
// интерполируются одной пружиной `expansion`; обложка внутри масштабируется «на заполнение», без
// искажений. Контент у двух форм свой и живёт отдельно от оболочки (§5): мини-контролы гаснут в
// начале раскрытия, полные проявляются, когда окно уже почти развернулось. Системный жест «назад»
// и свайп вниз ведут то же значение пальцем, отпускание решает `willDismiss` по пути и скорости.
// ==========================================

@Composable
@UnstableApi
fun AudiobookPlayerHost(language: AppLanguage = AppLanguage.EN, modifier: Modifier = Modifier) {
    val gate: AudiobookFeatureGate = koinInject()
    if (!gate.enabled && !BuildConfig.DEBUG) return

    val context = LocalContext.current.applicationContext
    val resolver: ManifestResolver = koinInject()
    val downloadManager: AudiobookDownloadManager = koinInject()
    val state: AudiobookPlayerState = koinInject()
    val repository: AudiobookRepository = koinInject()
    val launcher: AudiobookLauncher = koinInject()
    val koin = getKoin()
    val sources = remember { koin.get<List<AudiobookSource>>(named(AUDIOBOOK_SOURCES)) }
    val search: AudiobookSearch = koinInject()
    val strings = remember(language) { playerStrings(language) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    // Куда окно едет, а не где оно сейчас: жест назад и перетаскивание проводят value через
    // середину, и флаг «полный» не должен от этого выключать сам жест (иначе короткий бросок
    // отменялся и окно возвращалось в полный размер).
    // Saveable: сворачивание складного, смена темы или шрифта пересоздают экран, а раскрытый
    // плеер не должен от этого падать в мини.
    var expanded by rememberSaveable { mutableStateOf(false) }
    val expansion = remember { Animatable(if (expanded) 1f else 0f) }
    // Развёрнутый плеер — не время для ненавязчивых предложений поверх него.
    com.example.myapplication.ui.shared.BusyUiEffect(expanded)

    // Живое подключение к сессии: пишет общее состояние, частота опроса — по тому, что видно.
    LaunchedEffect(context) {
        val token = SessionToken(context, ComponentName(context, AudiobookPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        var connected: MediaController? = null
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                connected?.let { c ->
                    state.book = c.snapshot()
                    state.trackPositionMs.longValue = c.currentPosition.coerceAtLeast(0L)
                }
            }
        }
        try {
            val controller = withContext(Dispatchers.IO) { future.get(15, TimeUnit.SECONDS) }
            connected = controller
            state.controller = controller
            controller.addListener(listener)
            while (isActive) {
                val snapshot = controller.snapshot()
                if (state.book != snapshot) state.book = snapshot
                state.trackPositionMs.longValue = controller.currentPosition.coerceAtLeast(0L)
                state.sleepRemainingMs = controller.sessionExtras.getLong(AudiobookSessionCommands.REMAINING_MS, -1L)
                state.skipSilenceLevel = controller.sessionExtras.getInt(AudiobookSessionCommands.SKIP_SILENCE_LEVEL, 0)
                state.voiceBoost = controller.sessionExtras.getBoolean(AudiobookSessionCommands.VOICE_BOOST, false)
                state.eqPreset = controller.sessionExtras.getInt(AudiobookSessionCommands.EQ_PRESET, 0)
                state.shakeToExtend = controller.sessionExtras.getBoolean(AudiobookSessionCommands.SHAKE_TO_EXTEND, true)
                val noticeSeq = controller.sessionExtras.getInt(AudiobookSessionCommands.SOURCE_NOTICE_SEQ, 0)
                if (noticeSeq != state.sourceNotice.first) {
                    state.sourceNotice = noticeSeq to controller.sessionExtras.getString(AudiobookSessionCommands.SOURCE_NOTICE).orEmpty()
                }
                delay(if (snapshot?.isPlaying == true) 250L else 1_000L)
            }
        } finally {
            connected?.removeListener(listener)
            state.controller = null
            MediaController.releaseFuture(future)
        }
    }

    val book = state.book
    val variant = book?.uri?.let(TrackUriCodec::decode)?.variant
    val activeDownloadStatus by remember(variant) {
        kotlinx.coroutines.flow.flow {
            if (variant == null) emit(null)
            else downloadManager.downloads.collect { map -> emit(map[variant.value]?.status) }
        }
    }.collectAsState(initial = null)
    LaunchedEffect(variant, activeDownloadStatus) {
        state.timeline = variant?.let { v ->
            runSuspendCatching { resolver.manifest(v).let { BookTimeline(it.tracks, it.chapters) } }.getOrNull()
        }
    }
    // Переход по цепочке сайтов виден пользователю: плеер не молча сменил источник или замолчал.
    var shownNotice by remember { mutableIntStateOf(state.sourceNotice.first) }
    LaunchedEffect(state.sourceNotice) {
        val (seq, name) = state.sourceNotice
        if (seq != shownNotice) {
            shownNotice = seq
            if (seq > 0) {
                val cards = MiniNotifCardStrings(strings.russian)
                MiniNotif.showMorph(
                    context = context,
                    text = if (name.isEmpty()) strings.noSourcesLeft else strings.switchedSource(name),
                    compactText = cards.sourceSearching,
                    compactKind = MiniNotifKind.Info,
                    card = if (name.isEmpty()) cards.noSources else cards.sourceSwitched(name),
                    kind = MiniNotifKind.Warning,
                    long = true,
                )
            }
        }
    }
    // Просьба раскрыть плеер («Слушать», глава со страницы книги) может прийти раньше, чем сессия
    // отдаст книгу: ждём готовности и раскрываем. Эффект не зависит от «съеденности» просьбы —
    // раньше отметка «съедено» перезапускала эффект и обрывала раскрытие на первом кадре.
    var consumedExpand by remember { mutableIntStateOf(state.expandRequests) }
    LaunchedEffect(Unit) {
        snapshotFlow { Triple(state.expandRequests, state.book != null, state.controller != null) }
            .collect { (request, hasBook, hasController) ->
                if (request != consumedExpand && hasBook && hasController) {
                    consumedExpand = request
                    expanded = true
                    launch { expansion.animateTo(1f, MotionTokens.largeSurfaceEnter()) }
                }
            }
    }
    val favorite by remember(book?.workId) {
        book?.workId?.let(repository::isFavorite) ?: flowOf(false)
    }.collectAsState(initial = false)
    val markerStore: com.example.myapplication.audiobooks.data.AudiobookMarkerStore = koinInject()
    val markers by remember(book?.narrationId) {
        book?.narrationId?.value?.let(markerStore::markers) ?: flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    // Обложка живёт в БД: её смена («Ещё → обновить / импортировать») видна и в плеере, и на полках
    // сразу, а не только после перезапуска книги — метаданные текущего трека остаются прежними.
    val covers: BookCoverManager = koinInject()
    val storedCover by remember(book?.workId) {
        book?.workId?.let(repository::coverUrl) ?: flowOf(null)
    }.collectAsState(initial = null)
    var coverBusy by remember { mutableStateOf(false) }
    fun announceCover(result: BookCoverManager.Result) {
        val message = when (result) {
            is BookCoverManager.Result.Changed ->
                if (result.coverUrl.startsWith("collection-attachment://")) strings.coverImported else strings.coverChanged
            is BookCoverManager.Result.ChangedOnDevice -> strings.coverImportedLocal
            BookCoverManager.Result.NothingNew -> strings.coverNoOthers
            BookCoverManager.Result.Failed -> strings.coverFailed
        }
        MiniNotif.show(context, message, long = true)
    }
    val importCoverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { picked ->
        val workId = book?.workId
        if (picked != null && workId != null) {
            coverBusy = true
            scope.launch {
                val result = covers.import(workId, picked)
                coverBusy = false
                announceCover(result)
            }
        }
    }
    val controller = state.controller
    if (book == null || controller == null) return
    val shownBook = storedCover?.let { book.copy(artworkUri = it) } ?: book

    val isFull = expanded
    val sheetVisible = remember { MutableTransitionState(false) }
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }
    var narration by remember { mutableStateOf(NarrationChoice()) }
    // Повторное открытие «Озвучки» отменяет прежний поиск, а не гонится с ним за результат.
    var narrationJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun openSheet(which: PlayerSheet) {
        sheet = which
        sheetVisible.targetState = true
    }
    fun closeSheet() {
        sheetVisible.targetState = false
    }
    LaunchedEffect(sheetVisible.isIdle, sheetVisible.currentState) {
        if (sheetVisible.isIdle && !sheetVisible.currentState) sheet = null
    }
    fun collapse() {
        expanded = false
        scope.launch { expansion.animateTo(0f, MotionTokens.largeSurfaceExit()) }
    }
    fun expand() {
        expanded = true
        scope.launch { expansion.animateTo(1f, MotionTokens.largeSurfaceEnter()) }
    }
    fun toggleFavorite() {
        val work = book.workId ?: return
        performHaptic(view, if (favorite) Haptic.Light else Haptic.Success)
        scope.launch { repository.setFavorite(work, !favorite) }
    }

    // Системный жест «назад» ведёт окно пальцем. Как у системного «назад»: отпустили где угодно —
    // окно доезжает в мини с того места, где его оставил палец; вернули палец к краю (система
    // отменила) — обратно в полный. Длина жеста не решает, решает отпускание.
    PredictiveBackHandler(enabled = isFull && sheet == null) { events ->
        try {
            events.collect { e -> expansion.snapTo(1f - BackFollow * e.progress) }
            collapse()
        } catch (e: CancellationException) {
            expand()
            throw e
        }
    }
    BackHandler(enabled = sheet != null) { closeSheet() }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val sideMarginDp = 12.dp
        val miniWidthDp = (maxWidth - sideMarginDp * 2).coerceAtLeast(160.dp)
        val miniW = with(density) { miniWidthDp.toPx() }
        val miniH = with(density) { MiniHeight.toPx() }
        val marginPx = with(density) { sideMarginDp.toPx() }
        val dockClearance = MiniPlayerClearance.bottom
        val dockPx = WindowInsets.navigationBars.getBottom(density).toFloat() +
            with(density) { (if (dockClearance > 0.dp) dockClearance + 8.dp else 12.dp).toPx() }
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val bottom = (heightPx - miniH - dockPx).coerceAtLeast(marginPx)
        val miniOffset = remember(widthPx, heightPx) { Animatable(Offset(marginPx, bottom), Offset.VectorConverter) }
        val miniRadiusPx = with(density) { 16.dp.toPx() }
        fun closeMini() {
            performHaptic(view, Haptic.Light)
            state.controller?.run { pause(); stop(); clearMediaItems() }
        }
        fun dismissMini() {
            scope.launch {
                miniOffset.animateTo(Offset(marginPx, heightPx), MotionTokens.springSurface())
                closeMini()
                kotlinx.coroutines.delay(300)
                miniOffset.snapTo(Offset(marginPx, bottom))
            }
        }
        LaunchedEffect(bottom, marginPx) {
            if (kotlin.math.abs(miniOffset.value.y - bottom) > 1f || kotlin.math.abs(miniOffset.value.x - marginPx) > 1f) {
                miniOffset.animateTo(
                    Offset(marginPx, bottom),
                    MotionTokens.springSurface(),
                )
            }
        }
        fun windowRect(p: Float): Rect {
            val m = miniOffset.value
            return Rect(lerp(m.x, 0f, p), lerp(m.y, 0f, p), lerp(m.x + miniW, widthPx, p), lerp(m.y + miniH, heightPx, p))
        }

        val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
        val canvasBg = if (isDark) DraculaBackgroundDeep else AlucardBackgroundDeep
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = expansion.value.coerceIn(0f, 1f)
                    clip = true
                    shape = WindowShape(windowRect(p), lerp(miniRadiusPx, 0f, p))
                    shadowElevation = lerp(18.dp.toPx(), 0f, p)
                },
        ) {
            // Poweramp atmospheric backdrop: deep theme canvas + soft cover aura + smooth vignette.
            Box(Modifier.fillMaxSize()) {
                val reveal = fullBackdropReveal(expansion.value)
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val r = windowRect(expansion.value.coerceIn(0f, 1f))
                            drawRect(canvasBg, topLeft = r.topLeft, size = r.size, alpha = reveal)
                        },
                )
                BookArt(
                    uri = shownBook.artworkUri,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val r = windowRect(expansion.value.coerceIn(0f, 1f))
                            val s = maxOf(r.width / size.width, r.height / size.height)
                            alpha = reveal * (if (isDark) 0.24f else 0.10f)
                            transformOrigin = TransformOrigin.Center
                            scaleX = s
                            scaleY = s
                            translationX = r.center.x - size.width / 2f
                            translationY = r.center.y - size.height / 2f
                        },
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val r = windowRect(expansion.value.coerceIn(0f, 1f))
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0f to canvasBg.copy(alpha = 0.45f),
                                    0.35f to canvasBg.copy(alpha = 0.72f),
                                    0.65f to canvasBg.copy(alpha = 0.88f),
                                    1f to canvasBg.copy(alpha = 0.97f),
                                    startY = r.top,
                                    endY = r.bottom,
                                ),
                                topLeft = r.topLeft,
                                size = r.size,
                                alpha = reveal,
                            )
                        },
                )
            }

            val miniVisible by remember { derivedStateOf { expansion.value < 0.4f } }
            if (miniVisible) {
                MiniPlayerContent(
                    book = shownBook,
                    state = state,
                    strings = strings,
                    onClose = ::closeMini,
                    onExpand = { expand() },
                    onDragY = { dy ->
                        scope.launch {
                            miniOffset.snapTo(
                                Offset(
                                    marginPx,
                                    (miniOffset.value.y + dy).coerceIn(bottom - 32f, bottom + miniH * 1.25f),
                                ),
                            )
                        }
                    },
                    onDragEnd = { velocityY ->
                        val pulledDown = miniOffset.value.y - bottom
                        when {
                            pulledDown < -28f || velocityY < -1400f -> {
                                scope.launch { miniOffset.snapTo(Offset(marginPx, bottom)) }
                                expand()
                            }
                            pulledDown > miniH * 0.42f || velocityY > 1600f -> dismissMini()
                            else -> scope.launch {
                                miniOffset.animateTo(Offset(marginPx, bottom), MotionTokens.springSurface())
                            }
                        }
                    },
                    modifier = Modifier
                        .offset { windowRect(expansion.value.coerceIn(0f, 1f)).topLeft.let { IntOffset(it.x.toInt(), it.y.toInt()) } }
                        .size(miniWidthDp, MiniHeight)
                        .graphicsLayer {
                            val sinking = ((miniOffset.value.y - bottom) / (miniH * 1.25f)).coerceIn(0f, 1f)
                            alpha = (1f - expansion.value / 0.3f).coerceIn(0f, 1f) * (1f - 0.55f * sinking)
                        },
                )
            }

            val fullVisible by remember { derivedStateOf { expansion.value > 0.05f } }
            if (fullVisible) {
                FullPlayerContent(
                    book = shownBook,
                    state = state,
                    strings = strings,
                    favorite = favorite,
                    interactive = isFull,
                    isDark = isDark,
                    onCollapse = { collapse() },
                    onFavorite = ::toggleFavorite,
                    markers = markers,
                    onAddMarker = {
                        val id = book.narrationId?.value
                        val at = state.globalMs()
                        if (id != null && at != null) {
                            performHaptic(view, Haptic.Success)
                            val chapter = state.timeline?.chapterAt(at)
                            scope.launch {
                                markerStore.add(id, at, chapter?.index ?: 0, at - (chapter?.startMs ?: 0L))
                            }
                        }
                    },
                    onSheet = { which ->
                        if (which == PlayerSheet.NARRATION) {
                            narration = NarrationChoice()
                            narrationJob?.cancel()
                            narrationJob = scope.launch { narration = findNarrations(book, sources, search) }
                        }
                        openSheet(which)
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = ((expansion.value - 0.6f) / 0.4f).coerceIn(0f, 1f) }
                        .draggable(
                            orientation = Orientation.Vertical,
                            enabled = isFull && sheet == null,
                            state = rememberDraggableState { dy ->
                                scope.launch { expansion.snapTo((expansion.value - dy / heightPx).coerceIn(0f, 1f)) }
                            },
                            onDragStopped = { velocity ->
                                // Бросок вниз сворачивает с любого места, бросок вверх — раскрывает;
                                // медленное отпускание решает пройденная доля экрана.
                                val v = velocity / density.density
                                val close = when {
                                    v > MotionTokens.DismissVelocityThresholdDpPerSec -> true
                                    v < -MotionTokens.DismissVelocityThresholdDpPerSec -> false
                                    else -> expansion.value < 0.75f
                                }
                                if (close) collapse() else expand()
                            },
                        ),
                )
            }
        }

        if (sheet != null) {
            Box(Modifier.fillMaxSize().zIndex(2f)) {
                PlayerSheetFrame(visible = sheetVisible, onDismiss = ::closeSheet) {
                    when (sheet) {
                        PlayerSheet.CHAPTERS -> ChaptersSheetContent(state, strings, ::closeSheet, markers)
                        PlayerSheet.SPEED -> SpeedSheetContent(state, strings)
                        PlayerSheet.TIMER -> SleepTimerSheetContent(state, strings, ::closeSheet)
                        PlayerSheet.NARRATION -> NarrationSheetContent(narration, strings) { option ->
                            val fraction = state.globalMs()?.let { g -> state.timeline?.progress(g) }
                            narration = narration.copy(loading = true, message = null)
                            scope.launch {
                                val result = launcher.play(option.book, startFraction = fraction)
                                if (result == AudiobookLauncher.Result.Started) {
                                    closeSheet()
                                } else {
                                    narration = narration.copy(loading = false, message = strings.narrationUnavailable)
                                }
                            }
                        }
                        PlayerSheet.MORE -> MoreSheetContent(
                            state, strings, favorite, ::toggleFavorite,
                            markerCount = markers.size,
                            onMarkers = { openSheet(PlayerSheet.MARKERS) },
                            onNarration = {
                                narration = NarrationChoice()
                                narrationJob?.cancel()
                                narrationJob = scope.launch { narration = findNarrations(book, sources, search) }
                                openSheet(PlayerSheet.NARRATION)
                            },
                            coverBusy = coverBusy,
                            onReloadCover = {
                                val workId = book.workId
                                if (workId != null) {
                                    coverBusy = true
                                    MiniNotif.show(context, strings.coverSearching)
                                    scope.launch {
                                        val result = covers.reload(workId)
                                        coverBusy = false
                                        announceCover(result)
                                    }
                                }
                            },
                            onImportCover = { importCoverPicker.launch("image/*") },
                        )
                        PlayerSheet.MARKERS -> MarkersSheetContent(
                            state = state,
                            strings = strings,
                            markers = markers,
                            onDelete = { marker -> scope.launch { markerStore.remove(marker) } },
                            onDismiss = ::closeSheet,
                        )
                        null -> Unit
                    }
                }
            }
        }
    }
}

/** Окно плеера: скруглённый прямоугольник в координатах полноэкранного слоя. */
private class WindowShape(private val rect: Rect, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(rect, CornerRadius(radius)))
}

/**
 * Другие озвучки той же книги на всех сайтах: то же название и совпадающая фамилия автора. Один чтец
 * на нескольких сайтах — один пункт (с лучшего источника); остальные копии — запасные при запуске.
 */
private suspend fun findNarrations(
    book: PlayingBook,
    sources: List<AudiobookSource>,
    search: AudiobookSearch,
): NarrationChoice {
    val currentKey = TrackUriCodec.decode(book.uri)?.variant?.value
    val currentVoice = WorkMatch.words(listOf(book.narrator)).sorted().joinToString(" ")
    val options = search.sameWork(book.title, SiteText.names(book.author))
        .sortedBy { search.rank(it.ref.source) }
        .mapNotNull { hit ->
            val source = sources.firstOrNull { it.id == hit.ref.source } ?: return@mapNotNull null
            val key = source.variantOf(hit.ref).value
            NarrationOption(
                key = key,
                narrators = hit.narrators.joinToString(", "),
                duration = hit.durationSec?.let { formatClock(it * 1000) },
                source = source.displayName,
                current = key == currentKey,
                book = hit,
            )
        }
        .filter { it.current || it.narrators.isNotBlank() }
        .distinctBy { o -> if (o.current) currentVoice else WorkMatch.words(listOf(o.narrators)).sorted().joinToString(" ") }
        .sortedByDescending { it.current }
    return NarrationChoice(loading = false, options = options)
}

// ---------- Мини-плеер ----------

/**
 * Docked Dracula/Alucard mini-player bar with book art, title, chapter subtitle, seek progress bar,
 * rewind 15s, and play/pause controls. Tap or swipe up expands; swipe down or long-press closes.
 */
@Composable
private fun MiniPlayerContent(
    book: PlayingBook,
    state: AudiobookPlayerState,
    strings: PlayerStrings,
    onClose: () -> Unit,
    onExpand: () -> Unit,
    onDragY: (Float) -> Unit,
    onDragEnd: (velocityY: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val surface = if (dark) DraculaSurface else AlucardSurface
    val ink = if (dark) DraculaForeground else AlucardForeground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val pos = chapterPosition(book, state.timeline, state.trackPositionMs.longValue)
    val chapterSubtitle = pos.chapter?.title?.takeIf { it.isNotBlank() }
        ?: book.author.ifBlank { "Chapter ${pos.index + 1}" }
    val progress = pos.durationMs?.takeIf { it > 0L }?.let { (pos.positionMs.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
    val label = listOf(book.title, chapterSubtitle).filter { it.isNotBlank() }.joinToString(" — ")

    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(surface)
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)), RoundedCornerShape(16.dp))
            .pointerInput(book.mediaId) {
                val tracker = VelocityTracker()
                var travelled = 0f
                detectVerticalDragGestures(
                    onDragStart = { tracker.resetTracking(); travelled = 0f },
                    onDragEnd = { onDragEnd(tracker.calculateVelocity().y) },
                    onDragCancel = { onDragEnd(0f) },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        travelled += dragAmount
                        tracker.addPosition(change.uptimeMillis, Offset(0f, travelled))
                        onDragY(dragAmount)
                    },
                )
            }
            .pointerInput(book.mediaId) { detectTapGestures(onTap = { onExpand() }, onLongPress = { onClose() }) }
            .semantics {
                contentDescription = label
                customActions = listOf(
                    CustomAccessibilityAction(strings.closePlayer) { onClose(); true },
                )
            },
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BookArt(book.artworkUri, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = book.title,
                    color = ink,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    text = chapterSubtitle,
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { state.seekBack() }
                    .semantics { contentDescription = strings.back15 },
                contentAlignment = Alignment.Center,
            ) {
                PhIcon(R.drawable.ph_arrow_counter_clockwise, 20.dp, ink)
            }
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(primary)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { state.playPause() }
                    .semantics { contentDescription = if (book.isPlaying) strings.pause else strings.play },
                contentAlignment = Alignment.Center,
            ) {
                PhIcon(if (book.isPlaying) R.drawable.ph_pause_fill else R.drawable.ph_play_fill, 20.dp, onPrimary)
            }
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(2.5.dp),
            color = primary,
            trackColor = ink.copy(alpha = 0.12f),
        )
    }
}

// ---------- Frictionless Full Player ----------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FullPlayerContent(
    book: PlayingBook,
    state: AudiobookPlayerState,
    strings: PlayerStrings,
    favorite: Boolean,
    interactive: Boolean,
    isDark: Boolean,
    onCollapse: () -> Unit,
    onFavorite: () -> Unit,
    onSheet: (PlayerSheet) -> Unit,
    markers: List<com.example.myapplication.audiobooks.data.AudiobookMarker> = emptyList(),
    onAddMarker: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val pos = chapterPosition(book, state.timeline, state.trackPositionMs.longValue)
    val nowGlobal = state.globalMs()
    val markedHere = nowGlobal != null && markers.any {
        kotlin.math.abs(it.globalMs - nowGlobal) < com.example.myapplication.audiobooks.data.AudiobookMarkerStore.MERGE_WINDOW_MS
    }
    val markerFractions = run {
        val chapter = pos.chapter
        val duration = pos.durationMs?.takeIf { it > 0 }
        if (chapter == null || duration == null) emptyList()
        else markers.mapNotNull { m ->
            val f = (m.globalMs - chapter.startMs).toFloat() / duration
            f.takeIf { it in 0f..1f }
        }
    }
    val undoFrom = state.undoSeekFromMs
    LaunchedEffect(undoFrom) {
        if (undoFrom != null) {
            kotlinx.coroutines.delay(UNDO_SEEK_VISIBLE_MS)
            state.dismissUndoSeek()
        }
    }

    val ink = if (isDark) DraculaForeground else AlucardForeground
    val muted = if (isDark) DraculaTextSecondary else AlucardComment
    val surface = if (isDark) DraculaSurface else AlucardSurface
    val chipBg = if (isDark) DraculaCurrentLine else AlucardSurfaceVariant
    val outline = if (isDark) DraculaOutlineBright else AlucardBorder
    val accent = if (isDark) DraculaPurple else AlucardPurple
    val onAccent = if (isDark) DraculaBackgroundDeep else AlucardSurface
    val favColor = if (isDark) DraculaPink else AlucardPink
    val boostColor = appSuccess(isDark)
    val silenceColor = appTertiary(isDark)

    val prefs = remember(context) {
        context.getSharedPreferences("audiobook_player_options", android.content.Context.MODE_PRIVATE)
    }
    var smartRewind by remember { mutableStateOf(prefs.getBoolean("smart_rewind", true)) }

    fun quickBookmark() {
        onAddMarker()
        MiniNotif.show(context, "Bookmark saved")
    }

    fun skipChapter(delta: Int) {
        performHaptic(view, Haptic.Light)
        val chapters = state.timeline?.chapters.orEmpty()
        if (chapters.isNotEmpty()) {
            val targetIdx = if (delta < 0 && pos.positionMs > 4_000L) {
                pos.index
            } else {
                (pos.index + delta).coerceIn(0, chapters.lastIndex)
            }
            if (targetIdx != pos.index || delta < 0) {
                state.seekToGlobal(chapters[targetIdx].startMs)
                return
            }
        }
        if (delta < 0) state.controller?.seekToPreviousMediaItem()
        else state.controller?.seekToNextMediaItem()
    }

    var seeking by remember(book.mediaId, pos.index) { mutableFloatStateOf(-1f) }
    var fineScrub by remember(book.mediaId, pos.index) { mutableStateOf(false) }
    val fraction = if (seeking >= 0f) seeking else pos.durationMs?.takeIf { it > 0 }?.let { pos.positionMs.toFloat() / it } ?: 0f

    Column(
        modifier
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 1. Minimal Calm Top Bar
        val overallTotal = state.timeline?.totalMs?.takeIf { it > 0L }
        val progressPillText = if (overallTotal != null && nowGlobal != null) {
            val pct = ((nowGlobal.toFloat() / overallTotal) * 100).toInt().coerceIn(0, 100)
            val adjLeft = speedAdjustedMs((overallTotal - nowGlobal).coerceAtLeast(0L), book.speed)
            "$pct% · ${formatDurationCompact(adjLeft)} left"
        } else {
            val pct = pos.durationMs?.takeIf { it > 0L }?.let { ((pos.positionMs.toFloat() / it) * 100).toInt().coerceIn(0, 100) } ?: 0
            "Book $pct%"
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PlayerCircleAction(
                bg = chipBg,
                border = outline,
                description = strings.collapse,
                size = 44.dp,
                enabled = interactive,
                onClick = onCollapse,
            ) {
                PhIcon(R.drawable.ph_caret_down, 20.dp, ink)
            }
            Box(
                Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .clip(CircleShape)
                        .background(chipBg.copy(alpha = 0.8f))
                        .border(1.dp, outline.copy(alpha = 0.45f), CircleShape)
                        .clickable(enabled = interactive) { onSheet(PlayerSheet.CHAPTERS) }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = progressPillText,
                        color = ink,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            PlayerCircleAction(
                bg = if (markedHere) accent.copy(alpha = 0.22f) else chipBg,
                border = if (markedHere) accent else outline,
                description = strings.addMarker,
                size = 44.dp,
                enabled = interactive,
                onClick = ::quickBookmark,
            ) {
                PhIcon(
                    if (markedHere) R.drawable.ph_bookmark_simple_fill else R.drawable.ph_bookmark_simple,
                    20.dp,
                    if (markedHere) accent else ink,
                )
            }
            PlayerCircleAction(
                bg = chipBg,
                border = outline,
                description = strings.moreTitle,
                size = 44.dp,
                enabled = interactive,
                onClick = { onSheet(PlayerSheet.MORE) },
            ) {
                PhIcon(R.drawable.ph_dots_three_vertical, 20.dp, ink)
            }
        }

        // 2. Clean Hero Framed Artwork (swipe chapter, double-tap sides +-15/30s, long-press More)
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            val artSide = minOf(maxWidth - 20.dp, maxHeight).coerceAtMost(264.dp).coerceAtLeast(140.dp)
            var dragX by remember { mutableFloatStateOf(0f) }
            Box(
                modifier = Modifier
                    .size(artSide)
                    .shadow(18.dp, RoundedCornerShape(24.dp))
                    .clip(RoundedCornerShape(24.dp))
                    .background(surface)
                    .border(1.dp, outline.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
                    .pointerInput(book.mediaId, pos.index, interactive) {
                        if (!interactive) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = { dragX = 0f },
                            onHorizontalDrag = { change, amount ->
                                change.consume()
                                dragX += amount
                            },
                            onDragEnd = {
                                if (dragX < -90f) skipChapter(+1)
                                else if (dragX > 90f) skipChapter(-1)
                                dragX = 0f
                            },
                            onDragCancel = { dragX = 0f },
                        )
                    }
                    .pointerInput(interactive) {
                        if (!interactive) return@pointerInput
                        detectTapGestures(
                            onDoubleTap = { offset ->
                                performHaptic(view, Haptic.Light)
                                if (offset.x < size.width / 2f) state.seekBack() else state.seekForward()
                            },
                            onLongPress = { onSheet(PlayerSheet.MORE) },
                        )
                    },
            ) {
                BookArt(book.artworkUri, Modifier.fillMaxSize())
            }
        }

        // 3. Title, People & Dedicated Interactive Chapter Navigation Bar
        val chapterTitle = pos.chapter?.title?.takeIf { it.isNotBlank() } ?: "Chapter ${pos.index + 1}"
        val chapterCount = pos.count.coerceAtLeast(1)
        val canPrevChapter = interactive && (pos.index > 0 || pos.positionMs > 4_000L)
        val canNextChapter = interactive && pos.index < chapterCount - 1
        val peopleLine = listOf(book.author, book.narrator)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" · ")
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = book.title,
                color = ink,
                fontFamily = SnProFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                lineHeight = 24.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            if (peopleLine.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = peopleLine,
                    color = muted,
                    fontFamily = SnProFamily,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlayerCircleAction(
                    bg = chipBg,
                    border = outline,
                    description = "Previous chapter",
                    size = 40.dp,
                    enabled = canPrevChapter,
                    alpha = if (canPrevChapter) 1f else 0.42f,
                    onClick = { skipChapter(-1) },
                ) {
                    PhIcon(R.drawable.ph_rewind_fill, 16.dp, ink)
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(CircleShape)
                        .background(chipBg.copy(alpha = 0.85f))
                        .border(1.dp, outline.copy(alpha = 0.5f), CircleShape)
                        .clickable(enabled = interactive) { onSheet(PlayerSheet.CHAPTERS) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = "${pos.index + 1}/$chapterCount · $chapterTitle",
                        color = accent,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    PhIcon(R.drawable.ph_caret_down, 13.dp, accent)
                }
                PlayerCircleAction(
                    bg = chipBg,
                    border = outline,
                    description = "Next chapter",
                    size = 40.dp,
                    enabled = canNextChapter,
                    alpha = if (canNextChapter) 1f else 0.42f,
                    onClick = { skipChapter(+1) },
                ) {
                    PhIcon(R.drawable.ph_fast_forward_fill, 16.dp, ink)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // 4. Precision Audiobook Scrubber with Floating Seek Preview Pill & Fine Scrubbing
        val chapterDurMs = pos.durationMs
        val shownMs = if (seeking >= 0f) chapterDurMs?.let { (it * seeking).toLong() } ?: pos.positionMs else pos.positionMs
        Box(
            modifier = Modifier.fillMaxWidth().height(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (seeking >= 0f && chapterDurMs != null && chapterDurMs > 0L) {
                val deltaMs = shownMs - pos.positionMs
                val sign = if (deltaMs >= 0) "+" else "-"
                val deltaStr = "$sign${formatClock(kotlin.math.abs(deltaMs))}"
                val prefix = if (fineScrub) "Fine · " else ""
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(accent)
                        .padding(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "$prefix${formatClock(shownMs)} ($deltaStr)",
                        color = onAccent,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
        }
        AudiobookSeekBar(
            fraction = fraction,
            markers = markerFractions,
            enabled = interactive,
            dragging = seeking >= 0f,
            activeColor = accent,
            inactiveColor = muted.copy(alpha = 0.25f),
            markerColor = favColor,
            onSeek = { target, isFine ->
                seeking = target
                fineScrub = isFine
            },
            onSeekFinished = {
                val chapter = pos.chapter
                val duration = pos.durationMs
                if (chapter != null && duration != null && seeking >= 0f) {
                    state.seekToGlobal(chapter.startMs + (duration * seeking).toLong())
                }
                seeking = -1f
                fineScrub = false
            },
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(formatClock(shownMs), color = muted, fontFamily = SnProFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            if (undoFrom != null && interactive) {
                Text(
                    text = "↺ ${strings.undoSeek}",
                    color = onAccent,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(accent)
                        .clickable { state.undoSeek() }
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
            } else {
                val singleBookHint = if (chapterCount <= 1 && overallTotal != null && nowGlobal != null) {
                    val bPct = ((nowGlobal.toFloat() / overallTotal) * 100f).toInt().coerceIn(0, 100)
                    "Book $bPct% · ${formatClock(overallTotal)}"
                } else null
                val centerHint = when {
                    fineScrub -> "Fine scrub"
                    singleBookHint != null -> singleBookHint
                    kotlin.math.abs(book.speed - 1f) > 0.01f -> "at ${formatSpeed(book.speed)}"
                    else -> "${(fraction * 100).toInt()}%"
                }
                Text(centerHint, color = muted, fontFamily = SnProFamily, fontSize = 11.sp)
            }
            Spacer(Modifier.weight(1f))
            val remainStr = pos.durationMs?.let { dur ->
                val adjRemain = speedAdjustedMs((dur - shownMs).coerceAtLeast(0L), book.speed)
                "-${formatClock(adjRemain)}"
            }.orEmpty()
            Text(remainStr, color = muted, fontFamily = SnProFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp)
        }

        if (overallTotal != null && nowGlobal != null && chapterCount > 1) {
            val bookFraction = (nowGlobal.toFloat() / overallTotal).coerceIn(0f, 1f)
            val bookPct = (bookFraction * 100f).toInt().coerceIn(0, 100)
            val bookRemainAdj = speedAdjustedMs((overallTotal - nowGlobal).coerceAtLeast(0L), book.speed)
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = interactive) { onSheet(PlayerSheet.CHAPTERS) }
                    .padding(vertical = 2.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(muted.copy(alpha = 0.2f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(bookFraction)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.85f)),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Book · ${formatClock(nowGlobal)}",
                        color = muted,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "$bookPct% of ${formatClock(overallTotal)}",
                        color = ink.copy(alpha = 0.82f),
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "-${formatClock(bookRemainAdj)}",
                        color = muted,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 5. Oversized One-Thumb 3-Button Transport Deck
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerSkipButton(
                bg = chipBg,
                border = outline,
                ink = ink,
                icon = R.drawable.ph_arrow_counter_clockwise,
                seconds = "15",
                description = strings.back15,
                enabled = interactive,
                onClick = {
                    performHaptic(view, Haptic.Light)
                    state.seekBack()
                },
            )
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .shadow(12.dp, CircleShape)
                    .clip(CircleShape)
                    .background(accent)
                    .clickable(enabled = interactive) {
                        performHaptic(view, Haptic.Light)
                        state.playPause()
                    }
                    .semantics { contentDescription = if (book.isPlaying) strings.pause else strings.play },
                contentAlignment = Alignment.Center,
            ) {
                PhIcon(if (book.isPlaying) R.drawable.ph_pause_fill else R.drawable.ph_play_fill, 34.dp, onAccent)
            }
            PlayerSkipButton(
                bg = chipBg,
                border = outline,
                ink = ink,
                icon = R.drawable.ph_arrow_clockwise,
                seconds = "30",
                description = strings.forward30,
                enabled = interactive,
                onClick = {
                    performHaptic(view, Haptic.Light)
                    state.seekForward()
                },
            )
        }

        Spacer(Modifier.height(14.dp))

        // 6. Clean 2-Tier Direct Utility Dock (1-tap + long-press shortcuts, zero submenus)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val speedActive = kotlin.math.abs(book.speed - 1f) > 0.01f
                UtilityTile(
                    icon = R.drawable.ph_fast_forward_fill,
                    value = formatSpeed(book.speed),
                    description = "Speed: ${formatSpeed(book.speed)}",
                    active = speedActive,
                    activeColor = accent,
                    ink = ink,
                    muted = muted,
                    idleBg = chipBg,
                    outline = outline,
                    enabled = interactive,
                    modifier = Modifier.weight(1f),
                    onClick = { onSheet(PlayerSheet.SPEED) },
                    onLongClick = {
                        performHaptic(view, Haptic.Light)
                        val steps = floatArrayOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
                        val idx = steps.indexOfFirst { kotlin.math.abs(it - book.speed) < 0.04f }
                        val next = steps[(idx + 1) % steps.size]
                        state.controller?.setPlaybackSpeed(next)
                    },
                )
                val timerActive = state.sleepRemainingMs >= 0
                UtilityTile(
                    icon = R.drawable.ph_timer,
                    value = if (timerActive) formatClock(state.sleepRemainingMs) else "Timer",
                    description = if (timerActive) "Timer: ${formatClock(state.sleepRemainingMs)}" else "Timer: Off",
                    active = timerActive,
                    activeColor = accent,
                    ink = ink,
                    muted = muted,
                    idleBg = chipBg,
                    outline = outline,
                    enabled = interactive,
                    modifier = Modifier.weight(1f),
                    onClick = { onSheet(PlayerSheet.TIMER) },
                    onLongClick = {
                        performHaptic(view, Haptic.Light)
                        if (timerActive) {
                            state.controller?.sendCustomCommand(
                                AudiobookSessionCommands.cancelSleepTimer,
                                android.os.Bundle.EMPTY,
                            )
                            MiniNotif.show(context, "Sleep timer off")
                        } else {
                            state.controller?.sendCustomCommand(
                                AudiobookSessionCommands.setSleepTimer,
                                android.os.Bundle().apply { putInt(AudiobookSessionCommands.MINUTES, 15) },
                            )
                            MiniNotif.show(context, "Sleep timer: 15m")
                        }
                    },
                )
                UtilityTile(
                    icon = R.drawable.ph_list_numbers,
                    value = if (chapterCount > 1) "${pos.index + 1}/$chapterCount" else "Chapters",
                    description = "Chapters: $chapterCount",
                    active = false,
                    activeColor = accent,
                    ink = ink,
                    muted = muted,
                    idleBg = chipBg,
                    outline = outline,
                    enabled = interactive,
                    modifier = Modifier.weight(1f),
                    onClick = { onSheet(PlayerSheet.CHAPTERS) },
                )
                UtilityTile(
                    icon = R.drawable.ph_bookmark_simple_fill,
                    value = if (markers.isEmpty()) "Marks" else "${markers.size}",
                    description = "Marks: ${markers.size}",
                    active = markers.isNotEmpty(),
                    activeColor = accent,
                    ink = ink,
                    muted = muted,
                    idleBg = chipBg,
                    outline = outline,
                    enabled = interactive,
                    modifier = Modifier.weight(1f),
                    onClick = { onSheet(PlayerSheet.MARKERS) },
                    onLongClick = ::quickBookmark,
                )
            }
            val silenceLevel = SilenceLevel.fromOrdinal(state.skipSilenceLevel)
            val silenceLabel = when (silenceLevel) {
                SilenceLevel.OFF -> "Silence"
                SilenceLevel.LIGHT -> "Light"
                SilenceLevel.NORMAL -> "Normal"
                SilenceLevel.AGGRESSIVE -> "Strong"
            }
            val currentEq = VoiceEqPreset.fromOrdinal(state.eqPreset)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AudioTogglePill(
                    icon = R.drawable.ph_speaker_high,
                    label = "Boost",
                    description = if (state.voiceBoost) "Boost: ON" else "Boost: OFF",
                    active = state.voiceBoost,
                    activeColor = boostColor,
                    muted = muted,
                    idleBg = chipBg,
                    outline = outline,
                    enabled = interactive,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val next = !state.voiceBoost
                        state.voiceBoost = next
                        performHaptic(view, Haptic.Light)
                        state.controller?.sendCustomCommand(
                            AudiobookSessionCommands.setVoiceBoost,
                            android.os.Bundle().apply { putBoolean(AudiobookSessionCommands.VOICE_BOOST, next) },
                        )
                    },
                )
                AudioTogglePill(
                    icon = R.drawable.ph_waveform,
                    label = silenceLabel,
                    description = "Silence: $silenceLabel",
                    active = silenceLevel != SilenceLevel.OFF,
                    activeColor = silenceColor,
                    muted = muted,
                    idleBg = chipBg,
                    outline = outline,
                    enabled = interactive,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val nextOrdinal = (state.skipSilenceLevel + 1) % SilenceLevel.entries.size
                        state.skipSilenceLevel = nextOrdinal
                        performHaptic(view, Haptic.Light)
                        state.controller?.sendCustomCommand(
                            AudiobookSessionCommands.setSkipSilence,
                            android.os.Bundle().apply { putInt(AudiobookSessionCommands.SKIP_SILENCE_LEVEL, nextOrdinal) },
                        )
                    },
                )
                AudioTogglePill(
                    icon = R.drawable.ph_sparkle_fill,
                    label = if (currentEq == VoiceEqPreset.OFF) "EQ" else currentEq.shortLabel,
                    description = "Equalizer ${currentEq.label}",
                    active = currentEq != VoiceEqPreset.OFF,
                    activeColor = accent,
                    muted = muted,
                    idleBg = chipBg,
                    outline = outline,
                    enabled = interactive,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val nextOrdinal = (state.eqPreset + 1) % VoiceEqPreset.entries.size
                        state.eqPreset = nextOrdinal
                        performHaptic(view, Haptic.Light)
                        state.controller?.sendCustomCommand(
                            AudiobookSessionCommands.setEqPreset,
                            android.os.Bundle().apply { putInt(AudiobookSessionCommands.EQ_PRESET, nextOrdinal) },
                        )
                    },
                )
                AudioTogglePill(
                    icon = R.drawable.ph_arrow_counter_clockwise,
                    label = "Auto-Rew",
                    description = if (smartRewind) "Auto-Rew: ON" else "Auto-Rew: OFF",
                    active = smartRewind,
                    activeColor = accent,
                    muted = muted,
                    idleBg = chipBg,
                    outline = outline,
                    enabled = interactive,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        smartRewind = !smartRewind
                        performHaptic(view, Haptic.Light)
                        prefs.edit().putBoolean("smart_rewind", smartRewind).apply()
                    },
                )
            }
        }
    }
}

@Composable
private fun PlayerCircleAction(
    bg: Color,
    border: Color,
    description: String,
    size: Dp,
    enabled: Boolean,
    alpha: Float = 1f,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer { this.alpha = alpha }
            .clip(CircleShape)
            .background(bg.copy(alpha = 0.88f))
            .border(1.dp, border.copy(alpha = 0.55f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun PlayerSkipButton(
    bg: Color,
    border: Color,
    ink: Color,
    icon: Int,
    seconds: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    PlayerCircleAction(
        bg = bg,
        border = border,
        description = description,
        size = 62.dp,
        enabled = enabled,
        onClick = onClick,
    ) {
        Box(contentAlignment = Alignment.Center) {
            PhIcon(icon, 32.dp, ink)
            Text(seconds, color = ink, fontFamily = SnProFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UtilityTile(
    icon: Int,
    value: String,
    description: String,
    active: Boolean,
    activeColor: Color,
    ink: Color,
    muted: Color,
    idleBg: Color,
    outline: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val bg = if (active) activeColor.copy(alpha = 0.16f) else idleBg.copy(alpha = 0.72f)
    val border = if (active) activeColor.copy(alpha = 0.65f) else outline.copy(alpha = 0.35f)
    val fg = if (active) activeColor else ink
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 6.dp, vertical = 7.dp)
            .semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        PhIcon(icon, 16.dp, if (active) activeColor else muted)
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            color = fg,
            fontFamily = SnProFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AudioTogglePill(
    icon: Int,
    label: String,
    description: String,
    active: Boolean,
    activeColor: Color,
    muted: Color,
    idleBg: Color,
    outline: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg = if (active) activeColor.copy(alpha = 0.16f) else idleBg.copy(alpha = 0.55f)
    val border = if (active) activeColor.copy(alpha = 0.65f) else outline.copy(alpha = 0.32f)
    val fg = if (active) activeColor else muted
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 36.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PhIcon(icon, 13.dp, fg)
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = fg,
            fontFamily = SnProFamily,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Precision sleek audiobook scrubber with vertical fine-scrub support and bookmark markers. */
@Composable
private fun AudiobookSeekBar(
    fraction: Float,
    enabled: Boolean,
    dragging: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    markerColor: Color,
    onSeek: (fraction: Float, isFine: Boolean) -> Unit,
    onSeekFinished: () -> Unit,
    markers: List<Float> = emptyList(),
) {
    val fineThresholdPx = with(LocalDensity.current) { 48.dp.toPx() }
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                var currentFraction = clamped
                detectDragGestures(
                    onDragStart = { start ->
                        currentFraction = (start.x / size.width).coerceIn(0f, 1f)
                        val isFine = kotlin.math.abs(start.y - size.height / 2f) >= fineThresholdPx
                        onSeek(currentFraction, isFine)
                    },
                    onDragEnd = onSeekFinished,
                    onDragCancel = onSeekFinished,
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val isFine = kotlin.math.abs(change.position.y - size.height / 2f) >= fineThresholdPx
                        val scale = if (isFine) 0.25f else 1f
                        currentFraction = (currentFraction + (dragAmount.x / size.width) * scale).coerceIn(0f, 1f)
                        onSeek(currentFraction, isFine)
                    },
                )
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    onSeek((offset.x / size.width).coerceIn(0f, 1f), false)
                    onSeekFinished()
                }
            }
            .drawBehind {
                val trackH = 6.dp.toPx()
                val centerY = size.height / 2f
                val corner = CornerRadius(trackH / 2f)
                val activeW = (size.width * clamped).coerceIn(0f, size.width)

                drawRoundRect(
                    color = inactiveColor,
                    topLeft = Offset(0f, centerY - trackH / 2f),
                    size = Size(size.width, trackH),
                    cornerRadius = corner,
                )
                if (activeW > 0f) {
                    drawRoundRect(
                        color = activeColor,
                        topLeft = Offset(0f, centerY - trackH / 2f),
                        size = Size(activeW, trackH),
                        cornerRadius = corner,
                    )
                }

                val markerR = 3.dp.toPx()
                markers.forEach { m ->
                    val mx = (size.width * m.coerceIn(0f, 1f)).coerceIn(markerR, size.width - markerR)
                    drawCircle(markerColor, radius = markerR, center = Offset(mx, centerY))
                }

                val thumbR = (if (dragging) 10.dp else 7.dp).toPx()
                val thumbX = activeW.coerceIn(thumbR, size.width - thumbR)
                if (dragging) {
                    drawCircle(color = activeColor.copy(alpha = 0.28f), radius = thumbR + 6.dp.toPx(), center = Offset(thumbX, centerY))
                }
                drawCircle(color = activeColor, radius = thumbR, center = Offset(thumbX, centerY))
            },
    )
}

private fun fullBackdropReveal(expansion: Float): Float = (expansion / 0.3f).coerceIn(0f, 1f)

private val MiniHeight = 68.dp

/** Сколько живёт кнопка «Вернуться» после дальнего прыжка. */
private const val UNDO_SEEK_VISIBLE_MS = 7_000L

/** Строка капсулы мини-плеера: без шрифтовых полей, высота строки задаётся на месте. */
private val CapsuleLine = TextStyle(
    fontFamily = SnProFamily,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
)

/** Доля «пути назад», которую окно проходит под пальцем; остаток доезжает само после отпускания. */
private const val BackFollow = 0.85f

/**
 * Сколько снизу занято доком, над которым стоит капсула мини-плеера. Дока нет (страница без него, он
 * спрятан) — запись снимают, и капсула садится к краю. Владельцев несколько (рабочая область, Details),
 * берём наибольшее: пока один экран уезжает, а другой въезжает, оба могут быть в композиции.
 */
object MiniPlayerClearance {
    private val owners = mutableStateMapOf<Any, Dp>()

    val bottom: Dp get() = owners.values.maxOrNull() ?: 0.dp

    fun set(owner: Any, value: Dp) {
        if (value <= 0.dp) clear(owner) else if (owners[owner] != value) owners[owner] = value
    }

    fun clear(owner: Any) {
        if (owner in owners) owners.remove(owner)
    }
}
