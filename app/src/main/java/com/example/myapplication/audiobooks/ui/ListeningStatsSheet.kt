package com.example.myapplication.audiobooks.ui

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.myapplication.audiobooks.data.DailyListeningBucket
import com.example.myapplication.audiobooks.data.ListeningHistoryEntry
import com.example.myapplication.audiobooks.data.ListeningStatsSummary
import com.example.myapplication.ui.shared.components.MotionBottomSheet
import com.example.myapplication.ui.shared.theme.IosDesign
import com.example.myapplication.ui.shared.theme.SnProFamily
import com.example.myapplication.ui.shared.theme.appSuccess
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme

/**
 * Dracula/Alucard bottom sheet summarizing Today / Week / All-Time listening hours, daily streak,
 * 7-day listening activity chart, and recent/finished audiobook history.
 */
@Composable
fun ListeningStatsSheet(
    visible: MutableTransitionState<Boolean>,
    stats: ListeningStatsSummary?,
    onOpenBook: (ListeningHistoryEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    val isDark = isAppInDarkTheme()
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val border = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    val cardBg = IosDesign.groupRowBackground(isDark)
    val success = appSuccess(isDark)

    MotionBottomSheet(
        visibleState = visible,
        onDismiss = onDismiss,
        isDark = isDark,
        panelModifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Listening Stats & History",
                color = ink,
                fontFamily = SnProFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 23.sp,
                modifier = Modifier.semantics { heading() },
            )

            val summary = stats ?: ListeningStatsSummary(
                todayMs = 0L,
                weekMs = 0L,
                allTimeMs = 0L,
                currentStreakDays = 0,
                longestStreakDays = 0,
                finishedBooksCount = 0,
                inProgressBooksCount = 0,
                dailyBuckets = emptyList(),
                recentHistory = emptyList(),
            )

            // KPI row 1: Today, This Week, All-Time
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatKpiCard(
                    label = "Today",
                    value = formatDurationCompact(summary.todayMs),
                    bg = cardBg,
                    border = border,
                    accent = primary,
                    muted = muted,
                    modifier = Modifier.weight(1f),
                )
                StatKpiCard(
                    label = "This Week",
                    value = formatDurationCompact(summary.weekMs),
                    bg = cardBg,
                    border = border,
                    accent = ink,
                    muted = muted,
                    modifier = Modifier.weight(1f),
                )
                StatKpiCard(
                    label = "All-Time",
                    value = formatDurationCompact(summary.allTimeMs),
                    bg = cardBg,
                    border = border,
                    accent = ink,
                    muted = muted,
                    modifier = Modifier.weight(1f),
                )
            }

            // KPI row 2: Streak + Finished
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val streakText = if (summary.currentStreakDays == 1) "1 day" else "${summary.currentStreakDays} days"
                StatKpiCard(
                    label = "Current Streak",
                    value = streakText,
                    bg = cardBg,
                    border = border,
                    accent = if (summary.currentStreakDays > 0) success else muted,
                    muted = muted,
                    modifier = Modifier.weight(1f),
                )
                StatKpiCard(
                    label = "Best Streak",
                    value = if (summary.longestStreakDays == 1) "1 day" else "${summary.longestStreakDays} days",
                    bg = cardBg,
                    border = border,
                    accent = ink,
                    muted = muted,
                    modifier = Modifier.weight(1f),
                )
                StatKpiCard(
                    label = "Finished",
                    value = "${summary.finishedBooksCount}",
                    bg = cardBg,
                    border = border,
                    accent = primary,
                    muted = muted,
                    modifier = Modifier.weight(1f),
                )
            }

            // Last 7 days bar chart
            if (summary.dailyBuckets.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(1.dp, border, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Last 7 Days",
                        color = ink,
                        fontFamily = SnProFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        modifier = Modifier.semantics { heading() },
                    )
                    val maxBucketMs = summary.dailyBuckets.maxOf { it.listenedMs }.coerceAtLeast(1L)
                    Row(
                        modifier = Modifier.fillMaxWidth().height(110.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        summary.dailyBuckets.forEachIndexed { idx, bucket ->
                            val isToday = idx == summary.dailyBuckets.lastIndex
                            DayBarColumn(
                                bucket = bucket,
                                maxMs = maxBucketMs,
                                barColor = if (isToday) primary else primary.copy(alpha = 0.55f),
                                trackColor = ink.copy(alpha = 0.08f),
                                muted = muted,
                                ink = ink,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // Listening History
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "History",
                    color = ink,
                    fontFamily = SnProFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    modifier = Modifier.semantics { heading() },
                )
                if (summary.recentHistory.isEmpty()) {
                    Text(
                        text = "Start listening to an audiobook to track your sessions and history here.",
                        color = muted,
                        fontFamily = SnProFamily,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                } else {
                    summary.recentHistory.take(12).forEach { entry ->
                        HistoryRow(
                            entry = entry,
                            cardBg = cardBg,
                            border = border,
                            ink = ink,
                            muted = muted,
                            primary = primary,
                            success = success,
                            onClick = { onOpenBook(entry) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatKpiCard(
    label: String,
    value: String,
    bg: androidx.compose.ui.graphics.Color,
    border: androidx.compose.ui.graphics.Color,
    accent: androidx.compose.ui.graphics.Color,
    muted: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            color = muted,
            fontFamily = SnProFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            color = accent,
            fontFamily = SnProFamily,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DayBarColumn(
    bucket: DailyListeningBucket,
    maxMs: Long,
    barColor: androidx.compose.ui.graphics.Color,
    trackColor: androidx.compose.ui.graphics.Color,
    muted: androidx.compose.ui.graphics.Color,
    ink: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val ratio = (bucket.listenedMs.toFloat() / maxMs.toFloat()).coerceIn(0f, 1f)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        if (bucket.listenedMs >= 60_000L) {
            Text(
                text = formatDurationCompact(bucket.listenedMs),
                color = muted,
                fontFamily = SnProFamily,
                fontSize = 10.sp,
                maxLines = 1,
            )
            Spacer(Modifier.height(3.dp))
        }
        Box(
            modifier = Modifier
                .width(18.dp)
                .height(64.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(trackColor),
            contentAlignment = Alignment.BottomCenter,
        ) {
            if (bucket.listenedMs > 0L) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((64.dp * ratio).coerceAtLeast(6.dp))
                        .clip(RoundedCornerShape(6.dp))
                        .background(barColor),
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = bucket.shortLabel,
            color = ink,
            fontFamily = SnProFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun HistoryRow(
    entry: ListeningHistoryEntry,
    cardBg: androidx.compose.ui.graphics.Color,
    border: androidx.compose.ui.graphics.Color,
    ink: androidx.compose.ui.graphics.Color,
    muted: androidx.compose.ui.graphics.Color,
    primary: androidx.compose.ui.graphics.Color,
    success: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    val fraction = entry.totalMs?.takeIf { it > 0L }?.let { (entry.globalMs.toFloat() / it).coerceIn(0f, 1f) }
    val statusText = when {
        entry.finished -> "Finished"
        entry.totalMs != null && entry.totalMs > 0L -> {
            val pct = (entry.globalMs * 100 / entry.totalMs).coerceIn(0, 100)
            val adjLeft = formatDurationCompact(
                speedAdjustedMs((entry.totalMs - entry.globalMs).coerceAtLeast(0L), entry.speed),
            )
            "$pct% · $adjLeft left"
        }
        else -> "In progress"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AsyncImage(
            model = entry.coverUrl,
            contentDescription = "${entry.title} cover",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = entry.title,
                color = ink,
                fontFamily = SnProFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(entry.authors.joinToString(", ").takeIf { it.isNotBlank() }, statusText).joinToString(" · "),
                color = if (entry.finished) success else muted,
                fontFamily = SnProFamily,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (fraction != null && !entry.finished) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = primary,
                    trackColor = ink.copy(alpha = 0.14f),
                )
            }
        }
    }
}
