package com.example.myapplication.audiobooks.ui

import androidx.compose.runtime.mutableIntStateOf
import android.os.Bundle
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.audiobooks.data.AudiobookMarker
import com.example.myapplication.audiobooks.data.PositionHistoryEntry
import com.example.myapplication.audiobooks.domain.timeline.BookTimeline
import com.example.myapplication.audiobooks.playback.AudiobookSessionCommands
import com.example.myapplication.ui.shared.components.MotionBottomSheet
import com.example.myapplication.ui.shared.theme.AppAlertDialog
import com.example.myapplication.ui.shared.theme.IosDesign
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.appSwitchColors
import com.example.myapplication.ui.shared.theme.appTextFieldColors
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme
import com.example.myapplication.utils.Haptic
import com.example.myapplication.utils.performHaptic
import com.phnem.vetro.R
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

// ==========================================
// Шторки плеера. Плеер всегда тёмный (под ним обложка), поэтому и шторки тёмные независимо от темы.
// Числа выбираются колесом-линейкой с щелчком хаптика на каждом делении (референс пользователя),
// главы — в том же виде, что оглавление манги (MangaChaptersPage): группа строк одной карточкой.
// ==========================================

internal enum class PlayerSheet { CHAPTERS, SPEED, TIMER, NARRATION, MORE, MARKERS }

/** Unified Dracula/Alucard bottom sheet frame for player controls. */
@Composable
internal fun PlayerSheetFrame(
    visible: MutableTransitionState<Boolean>,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isDark = isAppInDarkTheme()
    MotionBottomSheet(
        visibleState = visible,
        onDismiss = onDismiss,
        isDark = isDark,
        panelModifier = Modifier.fillMaxWidth(),
        containerColor = IosDesign.sheetSurface(isDark),
    ) {
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .padding(top = 28.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            content = content,
        )
    }
}

@Composable
private fun SheetTitle(text: String, trailing: String? = null) {
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            text,
            color = ink,
            fontFamily = SnProFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) Text(trailing, color = muted, fontFamily = SnProFamily, fontSize = 14.sp)
    }
}

@Composable
private fun PrimaryCapsule(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    Box(
        modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(CircleShape)
            .background(primary)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = onPrimary, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}

@Composable
internal fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    val isDark = isAppInDarkTheme()
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val bg = if (selected) primary else IosDesign.groupRowBackground(isDark)
    val borderColor = if (selected) primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    Text(
        text = text,
        color = if (selected) onPrimary else MaterialTheme.colorScheme.onSurface,
        fontFamily = SnProFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .border(BorderStroke(1.dp, borderColor), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

// ---------- Колесо-линейка ----------

/**
 * Горизонтальная линейка из делений: палец листает, деление под центральной риской — выбранное.
 * Каждое пересечение деления — щелчок хаптика. Длинные деления — каждые [majorEvery].
 */
@Composable
internal fun TickRuler(
    count: Int,
    selected: Int,
    majorEvery: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    spacing: Dp = 14.dp,
) {
    val view = LocalView.current
    val state = rememberLazyListState(initialFirstVisibleItemIndex = selected.coerceIn(0, count - 1))
    val fling = rememberSnapFlingBehavior(lazyListState = state, snapPosition = SnapPosition.Center)
    val spacingPx = with(LocalDensity.current) { spacing.toPx() }
    val centered by remember {
        derivedStateOf {
            ((state.firstVisibleItemIndex * spacingPx + state.firstVisibleItemScrollOffset) / spacingPx)
                .roundToInt().coerceIn(0, count - 1)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { centered }.distinctUntilChanged().drop(1).collect {
            performHaptic(view, Haptic.Tick)
            onSelected(it)
        }
    }
    val tickColor = MaterialTheme.colorScheme.onSurfaceVariant
    val needleColor = MaterialTheme.colorScheme.primary
    BoxWithConstraints(modifier.fillMaxWidth().height(64.dp)) {
        val side = maxWidth / 2 - spacing / 2
        LazyRow(
            state = state,
            flingBehavior = fling,
            contentPadding = PaddingValues(horizontal = side),
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent, 0.22f to Color.Black, 0.78f to Color.Black, 1f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) {
            items(count) { i ->
                Box(Modifier.width(spacing).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    val major = i % majorEvery == 0
                    Box(
                        Modifier
                            .width(2.dp)
                            .height(if (major) 28.dp else 16.dp)
                            .clip(CircleShape)
                            .background(tickColor.copy(alpha = if (major) 0.78f else 0.35f)),
                    )
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.Center)
                .width(3.dp)
                .height(40.dp)
                .clip(CircleShape)
                .background(needleColor),
        )
    }
}

// ---------- Таймер сна ----------

@Composable
internal fun ColumnScope.SleepTimerSheetContent(
    state: AudiobookPlayerState,
    strings: PlayerStrings,
    onDismiss: () -> Unit,
) {
    val controller = state.controller ?: return
    var minutes by remember { mutableIntStateOf(DEFAULT_SLEEP_MINUTES) }
    val remaining = state.sleepRemainingMs
    val book = state.book
    val chapterLeftMin = book?.let {
        val pos = chapterPosition(it, state.timeline, state.trackPositionMs.longValue)
        pos.durationMs?.let { d -> ceil(speedAdjustedMs((d - pos.positionMs).coerceAtLeast(0L), it.speed) / 60_000.0).toInt() }
    }
    SheetTitle(strings.sleepTitle, if (remaining >= 0) strings.stopsIn(formatClock(remaining)) else null)
    Spacer(Modifier.height(14.dp))
    // 1-tap instant sleep presets
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), flingBehavior = com.example.myapplication.ui.shared.theme.IosScroll.flingBehavior()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (chapterLeftMin != null && chapterLeftMin in 1..MAX_SLEEP_MINUTES) {
            Pill("End of chapter (~${chapterLeftMin}m)", selected = false) {
                start(controller, chapterLeftMin)
                onDismiss()
            }
        }
        listOf(15, 30, 45, 60).forEach { preset ->
            Pill("${preset}m", selected = false) {
                start(controller, preset)
                onDismiss()
            }
        }
        if (remaining >= 0) {
            val extended = (ceil(remaining / 60_000.0).toInt() + 10).coerceIn(1, MAX_SLEEP_MINUTES)
            Pill("+10m", selected = false) {
                start(controller, extended)
                onDismiss()
            }
            Pill(strings.turnOff, selected = false) {
                controller.sendCustomCommand(AudiobookSessionCommands.cancelSleepTimer, Bundle.EMPTY)
                onDismiss()
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Text(
        strings.duration(minutes),
        color = MaterialTheme.colorScheme.onSurface,
        fontFamily = SnProFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 42.sp,
        modifier = Modifier.align(Alignment.CenterHorizontally),
    )
    Spacer(Modifier.height(8.dp))
    TickRuler(count = MAX_SLEEP_MINUTES, selected = minutes - 1, majorEvery = 5, onSelected = { minutes = it + 1 })
    Spacer(Modifier.height(14.dp))
    SettingRow(
        title = "Shake to extend (+10 min)",
        checked = state.shakeToExtend,
        onChange = { checked ->
            state.shakeToExtend = checked
            controller.sendCustomCommand(
                AudiobookSessionCommands.setShakeToExtend,
                Bundle().apply { putBoolean(AudiobookSessionCommands.SHAKE_TO_EXTEND, checked) },
            )
        },
    )
    Spacer(Modifier.height(14.dp))
    PrimaryCapsule(strings.start) {
        start(controller, minutes)
        onDismiss()
    }
}

private fun start(controller: androidx.media3.session.MediaController, minutes: Int) {
    controller.sendCustomCommand(
        AudiobookSessionCommands.setSleepTimer,
        Bundle().apply { putInt(AudiobookSessionCommands.MINUTES, minutes) },
    )
}

// ---------- Скорость ----------

@Composable
internal fun ColumnScope.SpeedSheetContent(state: AudiobookPlayerState, strings: PlayerStrings) {
    val controller = state.controller ?: return
    val speed = state.book?.speed ?: 1f
    val isDark = isAppInDarkTheme()
    val view = LocalView.current
    val ink = MaterialTheme.colorScheme.onSurface
    val chipBg = IosDesign.groupRowBackground(isDark)
    val outline = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    fun nudgeSpeed(delta: Float) {
        performHaptic(view, Haptic.Tick)
        val raw = (speed + delta).coerceIn(MIN_SPEED, MAX_SPEED)
        val stepped = ((raw / SPEED_STEP).roundToInt() * SPEED_STEP).coerceIn(MIN_SPEED, MAX_SPEED)
        controller.setPlaybackSpeed(stepped)
    }
    SheetTitle(strings.speedTitle)
    Spacer(Modifier.height(16.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
    ) {
        Text(
            text = "−0.1×",
            color = ink,
            fontFamily = SnProFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            modifier = Modifier
                .clip(CircleShape)
                .background(chipBg)
                .border(BorderStroke(1.dp, outline), CircleShape)
                .clickable { nudgeSpeed(-0.1f) }
                .semantics { contentDescription = "Decrease speed by 0.1" }
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
        Text(
            formatSpeed(speed),
            color = MaterialTheme.colorScheme.primary,
            fontFamily = SnProFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 44.sp,
        )
        Text(
            text = "+0.1×",
            color = ink,
            fontFamily = SnProFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            modifier = Modifier
                .clip(CircleShape)
                .background(chipBg)
                .border(BorderStroke(1.dp, outline), CircleShape)
                .clickable { nudgeSpeed(+0.1f) }
                .semantics { contentDescription = "Increase speed by 0.1" }
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
    Spacer(Modifier.height(10.dp))
    TickRuler(
        count = SPEED_STEPS,
        selected = ((speed - MIN_SPEED) / SPEED_STEP).roundToInt(),
        majorEvery = 10,
        onSelected = { controller.setPlaybackSpeed(MIN_SPEED + it * SPEED_STEP) },
    )
    Spacer(Modifier.height(16.dp))
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), flingBehavior = com.example.myapplication.ui.shared.theme.IosScroll.flingBehavior()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f).forEach { preset ->
            Pill(formatSpeed(preset), selected = kotlin.math.abs(speed - preset) < 0.01f) {
                controller.setPlaybackSpeed(preset)
            }
        }
    }
    Spacer(Modifier.height(20.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(IosDesign.groupRowBackground(isDark))
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)), RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkipSilenceLevels(state, strings, controller)
    }
}

@Composable
private fun SkipSilenceLevels(
    state: AudiobookPlayerState,
    strings: PlayerStrings,
    controller: androidx.media3.session.MediaController,
) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth()) {
        Text(strings.skipSilence, color = ink, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text(strings.skipSilenceHint, color = muted, fontFamily = SnProFamily, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            strings.skipSilenceLevels.forEachIndexed { index, label ->
                val selected = state.skipSilenceLevel == index
                val bg = when {
                    selected && index > 0 -> primary
                    selected -> MaterialTheme.colorScheme.surfaceVariant
                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                }
                val fg = when {
                    selected && index > 0 -> onPrimary
                    selected -> ink
                    else -> muted
                }
                val border = if (selected) primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                Text(
                    text = label,
                    color = fg,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(bg)
                        .border(BorderStroke(1.dp, border), CircleShape)
                        .clickable {
                            controller.sendCustomCommand(
                                AudiobookSessionCommands.setSkipSilence,
                                Bundle().apply { putInt(AudiobookSessionCommands.SKIP_SILENCE_LEVEL, index) },
                            )
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

// ---------- Главы (вид оглавления манги) ----------

@androidx.media3.common.util.UnstableApi
@Composable
internal fun ColumnScope.ChaptersSheetContent(
    state: AudiobookPlayerState,
    strings: PlayerStrings,
    onDismiss: () -> Unit,
    markers: List<com.example.myapplication.audiobooks.data.AudiobookMarker> = emptyList(),
) {
    val book = state.book ?: return
    val timeline: BookTimeline = state.timeline ?: run {
        Text(book.chapterTitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = SnProFamily)
        return
    }
    val current = chapterPosition(book, timeline, state.trackPositionMs.longValue)
    var onlyNotListened by remember { mutableStateOf(false) }
    val chapters = timeline.chapters.withIndex().filter { !onlyNotListened || it.index >= current.index }
    val sheetScope = rememberCoroutineScope()
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (current.index - 2).coerceAtLeast(0))

    Text(
        book.title,
        color = MaterialTheme.colorScheme.onSurface,
        fontFamily = SnProFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MetaPill(strings.chapterCount(timeline.chapters.size))
        timeline.totalMs?.let { MetaPill(formatClock(speedAdjustedMs(it, book.speed))) }
        if (book.narrator.isNotBlank()) MetaPill(book.narrator)
    }
    Spacer(Modifier.height(14.dp))
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), flingBehavior = com.example.myapplication.ui.shared.theme.IosScroll.flingBehavior()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Pill(strings.allChapters, selected = !onlyNotListened) { onlyNotListened = false }
        Pill(strings.notListened, selected = onlyNotListened) { onlyNotListened = true }
        if (timeline.chapters.size > 8) {
            Pill("Current (#${current.index + 1})", selected = false) {
                val targetIndex = chapters.indexOfFirst { it.index == current.index }
                if (targetIndex >= 0) {
                    sheetScope.launch { listState.animateScrollToItem((targetIndex - 2).coerceAtLeast(0)) }
                } else {
                    onlyNotListened = false
                    sheetScope.launch { listState.animateScrollToItem((current.index - 2).coerceAtLeast(0)) }
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    LazyColumn(
        flingBehavior = com.example.myapplication.ui.shared.theme.IosScroll.flingBehavior(),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.heightIn(max = 460.dp),
    ) {
        itemsIndexed(chapters, key = { _, c -> c.value.index }) { i, (index, chapter) ->
            val isCurrent = index == current.index
            val listened = index < current.index
            ChapterRow(
                title = chapter.title,
                subtitle = listOfNotNull(
                    chapter.durationMs?.let { formatClock(speedAdjustedMs(it, book.speed)) },
                    when {
                        isCurrent -> strings.nowPlaying
                        listened -> strings.listened
                        else -> null
                    },
                ).joinToString(" • "),
                isCurrent = isCurrent,
                playing = isCurrent && state.book?.isPlaying == true,
                listened = listened,
                // У главы с маркером — та же иконка, что у кнопки маркера в плеере.
                marked = markers.any { m ->
                    m.globalMs >= chapter.startMs && (chapter.durationMs == null || m.globalMs < chapter.startMs + chapter.durationMs!!)
                },
                progress = if (isCurrent) current.durationMs?.let { d -> current.positionMs.toFloat() / d } else null,
                shape = groupRowShape(i, chapters.size),
            ) {
                state.seekToGlobal(chapter.startMs)
                onDismiss()
            }
        }
    }
}

@Composable
private fun MetaPill(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontFamily = SnProFamily,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    )
}

@Composable
private fun ChapterRow(
    title: String,
    subtitle: String,
    isCurrent: Boolean,
    listened: Boolean,
    progress: Float?,
    shape: Shape,
    playing: Boolean = false,
    marked: Boolean = false,
    onClick: () -> Unit,
) {
    val isDark = isAppInDarkTheme()
    val primary = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val rowBg = if (isCurrent) primary.copy(alpha = 0.14f) else IosDesign.groupRowBackground(isDark)
    val rowBorder = if (isCurrent) primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(rowBg)
            .border(BorderStroke(1.dp, rowBorder), shape)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (listened) muted else ink,
                fontFamily = SnProFamily,
                fontWeight = if (listened) FontWeight.Medium else FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!listened) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(primary))
                    Spacer(Modifier.width(6.dp))
                }
                Text(subtitle, color = muted, fontFamily = SnProFamily, fontSize = 11.sp, maxLines = 1)
            }
            if (progress != null) {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(2.dp).clip(CircleShape).background(ink.copy(alpha = 0.14f))) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(2.dp).background(primary))
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        if (marked) {
            PhIcon(R.drawable.ph_bookmark_simple_fill, 16.dp, primary)
            Spacer(Modifier.width(8.dp))
        }
        if (isCurrent) {
            PlayingBars(playing, 18.dp, primary)
        } else {
            PhIcon(
                icon = R.drawable.ph_check,
                size = 18.dp,
                tint = if (listened) muted else muted.copy(alpha = 0.35f),
            )
        }
    }
}

/** Как у оглавления манги: крайние строки скруглены наружу, группа читается одной карточкой. */
private fun groupRowShape(index: Int, size: Int): Shape {
    val top = if (index == 0) 22.dp else 6.dp
    val bottom = if (index == size - 1) 22.dp else 6.dp
    return androidx.compose.foundation.shape.RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
}

// ---------- Озвучки ----------

@Composable
internal fun ColumnScope.NarrationSheetContent(
    model: NarrationChoice,
    strings: PlayerStrings,
    onPick: (NarrationOption) -> Unit,
) {
    val isDark = isAppInDarkTheme()
    val primary = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SheetTitle(strings.narrationTitle)
    Spacer(Modifier.height(14.dp))
    when {
        model.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(color = primary, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(strings.narrationSearching, color = muted, fontFamily = SnProFamily, fontSize = 14.sp)
        }
        model.options.size <= 1 -> Text(strings.narrationNone, color = muted, fontFamily = SnProFamily, fontSize = 14.sp)
    }
    if (model.options.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        LazyColumn(flingBehavior = com.example.myapplication.ui.shared.theme.IosScroll.flingBehavior(), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.heightIn(max = 460.dp)) {
            itemsIndexed(model.options, key = { _, o -> o.key }) { i, option ->
                val shape = groupRowShape(i, model.options.size)
                val rowBg = if (option.current) primary.copy(alpha = 0.14f) else IosDesign.groupRowBackground(isDark)
                val rowBorder = if (option.current) primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(rowBg)
                        .border(BorderStroke(1.dp, rowBorder), shape)
                        .clickable(enabled = !option.current) { onPick(option) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhIcon(R.drawable.ph_microphone, 20.dp, if (option.current) primary else muted)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(option.narrators.ifBlank { "—" }, color = ink, fontFamily = SnProFamily,
                            fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(option.duration, option.source, if (option.current) strings.narrationCurrent else null)
                                .joinToString(" • "),
                            color = muted, fontFamily = SnProFamily, fontSize = 12.sp, maxLines = 1,
                        )
                    }
                    if (option.current) PhIcon(R.drawable.ph_check, 18.dp, primary)
                }
            }
        }
    }
    model.message?.let {
        Spacer(Modifier.height(10.dp))
        Text(it, color = muted, fontFamily = SnProFamily, fontSize = 13.sp)
    }
}

/** Состояние выбора озвучки — готовит его хост плеера. */
internal data class NarrationChoice(
    val loading: Boolean = true,
    val options: List<NarrationOption> = emptyList(),
    val message: String? = null,
)

internal data class NarrationOption(
    val key: String,
    val narrators: String,
    val duration: String?,
    val source: String,
    val current: Boolean,
    val book: com.example.myapplication.audiobooks.domain.source.SourceBook,
)

// ---------- Ещё ----------

@Composable
internal fun ColumnScope.MoreSheetContent(
    state: AudiobookPlayerState,
    strings: PlayerStrings,
    favorite: Boolean,
    onFavorite: () -> Unit,
    markerCount: Int = 0,
    onMarkers: () -> Unit = {},
    onNarration: (() -> Unit)? = null,
    onLockScreen: (() -> Unit)? = null,
    onMarkFinished: (() -> Unit)? = null,
    onRestartBook: (() -> Unit)? = null,
    /** «Субтитры · Текст книги»; null — пункта нет. */
    subtitlesLabel: String? = null,
    onSubtitles: () -> Unit = {},
    /** Идёт поиск другой обложки или загрузка своей: кнопки неактивны, чтобы не запускать второй раз. */
    coverBusy: Boolean = false,
    onReloadCover: () -> Unit = {},
    onImportCover: () -> Unit = {},
) {
    val controller = state.controller ?: return
    SheetTitle(strings.moreTitle)
    Spacer(Modifier.height(14.dp))
    if (onLockScreen != null) {
        ActionRow("Pocket touch lock", R.drawable.ph_device_mobile, enabled = true, onClick = onLockScreen)
        Spacer(Modifier.height(3.dp))
    }
    if (onMarkFinished != null) {
        ActionRow("Mark as finished", R.drawable.ph_check, enabled = true, onClick = onMarkFinished)
        Spacer(Modifier.height(3.dp))
    }
    if (onRestartBook != null) {
        ActionRow("Restart from beginning", R.drawable.ph_arrow_counter_clockwise, enabled = true, onClick = onRestartBook)
        Spacer(Modifier.height(3.dp))
    }
    if (onNarration != null) {
        NavRow(strings.narrationTitle, R.drawable.ph_microphone, onNarration)
        Spacer(Modifier.height(3.dp))
    }
    if (subtitlesLabel != null) {
        NavRow(subtitlesLabel, R.drawable.ph_subtitles, onSubtitles)
        Spacer(Modifier.height(3.dp))
    }
    // Пункт есть, только когда у книги есть хотя бы один маркер.
    if (markerCount > 0) {
        NavRow(strings.backToMarker(markerCount), R.drawable.ph_bookmark_simple_fill, onMarkers)
        Spacer(Modifier.height(3.dp))
    }
    ActionRow(strings.reloadCover, R.drawable.ph_arrow_clockwise, enabled = !coverBusy, onClick = onReloadCover)
    Spacer(Modifier.height(3.dp))
    ActionRow(strings.importCover, R.drawable.ph_folder_plus, enabled = !coverBusy, onClick = onImportCover)
    Spacer(Modifier.height(3.dp))
    SettingRow(strings.favorite, checked = favorite, onChange = { onFavorite() })
    Spacer(Modifier.height(3.dp))
    SettingRow(
        title = "Voice Boost",
        checked = state.voiceBoost,
        onChange = { checked ->
            state.voiceBoost = checked
            controller.sendCustomCommand(
                com.example.myapplication.audiobooks.playback.AudiobookSessionCommands.setVoiceBoost,
                android.os.Bundle().apply {
                    putBoolean(com.example.myapplication.audiobooks.playback.AudiobookSessionCommands.VOICE_BOOST, checked)
                },
            )
        },
    )
    Spacer(Modifier.height(3.dp))
    SmartRewindRow(strings)
    Spacer(Modifier.height(3.dp))
    val isDark = isAppInDarkTheme()
    val silenceShape = RoundedCornerShape(18.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(silenceShape)
            .background(IosDesign.groupRowBackground(isDark))
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)), silenceShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        SkipSilenceLevels(state, strings, controller)
    }
}

@Composable
private fun ActionRow(title: String, icon: Int, enabled: Boolean, onClick: () -> Unit) {
    val isDark = isAppInDarkTheme()
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(IosDesign.groupRowBackground(isDark))
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (enabled) ink else muted
        PhIcon(icon, 18.dp, tint)
        Spacer(Modifier.width(12.dp))
        Text(title, color = tint, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
            modifier = Modifier.weight(1f))
    }
}

@Composable
private fun NavRow(title: String, icon: Int, onClick: () -> Unit) {
    val isDark = isAppInDarkTheme()
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(IosDesign.groupRowBackground(isDark))
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PhIcon(icon, 18.dp, ink)
        Spacer(Modifier.width(12.dp))
        Text(title, color = ink, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
            modifier = Modifier.weight(1f))
        PhIcon(R.drawable.ph_caret_right, 16.dp, muted)
    }
}

// ---------- Bookmarks & Position History ----------

@Composable
internal fun ColumnScope.MarkersSheetContent(
    state: AudiobookPlayerState,
    strings: PlayerStrings,
    markers: List<AudiobookMarker>,
    history: List<PositionHistoryEntry> = emptyList(),
    onDelete: (AudiobookMarker) -> Unit,
    onEditNote: (AudiobookMarker, String?) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
) {
    val isDark = isAppInDarkTheme()
    val primary = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var showHistory by remember { mutableStateOf(false) }
    var editingMarker by remember { mutableStateOf<AudiobookMarker?>(null) }
    var noteDraft by remember { mutableStateOf("") }

    editingMarker?.let { target ->
        AppAlertDialog(
            onDismissRequest = { editingMarker = null },
            title = { Text("Bookmark note (${formatClock(target.globalMs)})") },
            text = {
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    placeholder = { Text("Add a note for this timestamp…") },
                    singleLine = false,
                    maxLines = 3,
                    colors = appTextFieldColors(isDark),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onEditNote(target, noteDraft)
                        editingMarker = null
                    },
                ) { Text("Save", color = primary) }
            },
            dismissButton = {
                TextButton(onClick = { editingMarker = null }) { Text("Cancel") }
            },
        )
    }

    SheetTitle(
        text = if (showHistory) "Position History" else strings.markersTitle,
        trailing = (if (showHistory) history.size else markers.size).toString(),
    )
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Bookmarks (${markers.size})", selected = !showHistory) { showHistory = false }
        Pill("History (${history.size})", selected = showHistory) { showHistory = true }
    }
    Spacer(Modifier.height(14.dp))
    val timeline = state.timeline
    if (showHistory) {
        if (history.isEmpty()) {
            Text(
                text = "No position history yet. Pauses, seek jumps, and sleep timer stops appear here.",
                color = muted,
                fontFamily = SnProFamily,
                fontSize = 14.sp,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            return
        }
        val nowWall = remember(history.size) { System.currentTimeMillis() }
        LazyColumn(
            flingBehavior = com.example.myapplication.ui.shared.theme.IosScroll.flingBehavior(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.heightIn(max = 460.dp),
        ) {
            itemsIndexed(history) { i, entry ->
                val shape = groupRowShape(i, history.size)
                val ago = formatRelativeAgo(nowWall - entry.timestampMs)
                val subtitle = listOfNotNull(
                    entry.chapterTitle.takeIf { it.isNotBlank() },
                    "${entry.reason} · $ago",
                ).joinToString(" • ")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(IosDesign.groupRowBackground(isDark))
                        .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)), shape)
                        .clickable {
                            state.seekToGlobal(entry.globalMs, reason = "From history")
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhIcon(R.drawable.ph_clock, 16.dp, primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = formatClock(entry.globalMs),
                            color = ink,
                            fontFamily = SnProFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        )
                        Text(
                            text = subtitle,
                            color = muted,
                            fontFamily = SnProFamily,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        return
    }

    if (markers.isEmpty()) {
        Text(
            text = "No bookmarks saved for this book yet.",
            color = muted,
            fontFamily = SnProFamily,
            fontSize = 14.sp,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        return
    }
    LazyColumn(
        flingBehavior = com.example.myapplication.ui.shared.theme.IosScroll.flingBehavior(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.heightIn(max = 460.dp),
    ) {
        itemsIndexed(markers, key = { _, m -> m.id }) { i, marker ->
            val chapter = timeline?.chapterAt(marker.globalMs)
            val shape = groupRowShape(i, markers.size)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(IosDesign.groupRowBackground(isDark))
                    .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)), shape)
                    .clickable {
                        state.seekToGlobal(marker.globalMs, reason = "To bookmark")
                        onDismiss()
                    }
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PhIcon(R.drawable.ph_bookmark_simple_fill, 16.dp, primary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        formatClock(marker.globalMs),
                        color = ink,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                    chapter?.let {
                        Text(
                            it.title,
                            color = muted,
                            fontFamily = SnProFamily,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    marker.note?.takeIf { it.isNotBlank() }?.let { noteText ->
                        Text(
                            text = noteText,
                            color = primary,
                            fontFamily = SnProFamily,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable {
                            noteDraft = marker.note.orEmpty()
                            editingMarker = marker
                        }
                        .semantics { contentDescription = "Edit bookmark note" },
                    contentAlignment = Alignment.Center,
                ) {
                    PhIcon(R.drawable.ph_tag, 16.dp, if (marker.note.isNullOrBlank()) muted else primary)
                }
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable { onDelete(marker) }
                        .semantics { contentDescription = "Delete bookmark" },
                    contentAlignment = Alignment.Center,
                ) {
                    PhIcon(R.drawable.ph_x, 16.dp, muted)
                }
            }
        }
    }
}

private fun formatRelativeAgo(deltaMs: Long): String {
    val sec = (deltaMs.coerceAtLeast(0L)) / 1000L
    val min = sec / 60L
    val hr = min / 60L
    val day = hr / 24L
    return when {
        sec < 60L -> "Just now"
        min < 60L -> "${min}m ago"
        hr < 24L -> "${hr}h ago"
        else -> "${day}d ago"
    }
}

@Composable
private fun SettingRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val isDark = isAppInDarkTheme()
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(IosDesign.groupRowBackground(isDark))
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)), shape)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = MaterialTheme.colorScheme.onSurface, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
            modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, colors = appSwitchColors())
    }
}

@Composable
private fun SmartRewindRow(strings: PlayerStrings) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val isDark = isAppInDarkTheme()
    val prefs = remember(context) {
        context.getSharedPreferences("audiobook_player_options", android.content.Context.MODE_PRIVATE)
    }
    var enabled by remember { mutableStateOf(prefs.getBoolean("smart_rewind", true)) }
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(IosDesign.groupRowBackground(isDark))
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)), shape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                strings.smartRewind, color = MaterialTheme.colorScheme.onSurface, fontFamily = SnProFamily, fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp, modifier = Modifier.weight(1f),
            )
            Switch(
                checked = enabled,
                onCheckedChange = {
                    enabled = it
                    prefs.edit().putBoolean("smart_rewind", it).apply()
                },
                colors = appSwitchColors(),
            )
        }
        Text(strings.smartRewindHint, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = SnProFamily, fontSize = 12.sp)
    }
}

private const val DEFAULT_SLEEP_MINUTES = 25
private const val MAX_SLEEP_MINUTES = 240
private const val MIN_SPEED = 0.5f
private const val MAX_SPEED = 3.0f
private const val SPEED_STEP = 0.05f
private const val SPEED_STEPS = 51 // 0,5× … 3,0×
