package com.example.myapplication.ui.details

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.myapplication.ui.shared.LocalModernUi
import com.example.myapplication.ui.shared.glassControl
import com.example.myapplication.ui.shared.theme.BrandOrangeBright
import com.example.myapplication.ui.shared.theme.MotionTokens
import com.example.myapplication.utils.Haptic
import com.example.myapplication.utils.performHaptic
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy

private val PanelShape = RoundedCornerShape(22.dp)

internal data class DetailsMenuItem(
    val icon: ImageVector,
    val label: String,
    val accent: Boolean = false,
    val haptic: Haptic? = null,
    val onClick: () -> Unit,
)

@Composable
internal fun BoxScope.DetailsOverflowMenu(
    backdrop: Backdrop,
    isDark: Boolean,
    ru: Boolean,
    items: List<DetailsMenuItem>,
) {
    val view = LocalView.current
    var expanded by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = if (expanded) MotionTokens.menuPop() else MotionTokens.sheetDismissForced(),
        label = "detailsOverflow",
    )
    val modern = LocalModernUi.current
    val textColor = if (modern) MaterialTheme.colorScheme.onSurface else Color.White

    BackHandler(enabled = expanded) { expanded = false }

    if (expanded) {
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(3f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { expanded = false },
        )
    }

    DetailsGlassBackButton(
        backdrop = backdrop,
        isDark = isDark,
        onClick = {
            performHaptic(view, Haptic.Light)
            expanded = !expanded
        },
        icon = Icons.Rounded.MoreHoriz,
        contentDescription = if (ru) "Ещё" else "More",
        modifier = Modifier
            .align(Alignment.TopEnd)
            .statusBarsPadding()
            .padding(top = 12.dp, end = 16.dp)
            .zIndex(4f),
    )

    if (progress > 0.001f) {
        val tint = if (isDark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.18f)
        val border = Color.White.copy(alpha = if (isDark) 0.22f else 0.28f)
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 12.dp + 48.dp + 8.dp, end = 16.dp)
                .zIndex(4f)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(1f, 0f)
                    val s = 0.82f + 0.18f * progress
                    scaleX = s
                    scaleY = s
                    alpha = progress.coerceIn(0f, 1f)
                }
                .widthIn(min = 232.dp)
                .clip(PanelShape)
                .glassControl(backdrop, PanelShape) {
                    drawBackdrop(
                        backdrop = backdrop,
                        shape = { PanelShape },
                        effects = {
                            vibrancy()
                            blur(24f.dp.toPx())
                            lens(8f.dp.toPx(), 24f.dp.toPx())
                        },
                        onDrawSurface = { drawRect(tint) },
                    ).border(0.5.dp, border, PanelShape)
                }
                .padding(vertical = 6.dp),
        ) {
            items.forEach { item ->
                MenuRow(
                    icon = item.icon,
                    label = item.label,
                    tint = if (item.accent) BrandOrangeBright else textColor,
                    onClick = {
                        expanded = false
                        item.haptic?.let { performHaptic(view, it) }
                        item.onClick()
                    },
                )
            }
        }
    }
}

@Composable
private fun MenuRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = tint, style = MaterialTheme.typography.bodyLarge)
    }
}
