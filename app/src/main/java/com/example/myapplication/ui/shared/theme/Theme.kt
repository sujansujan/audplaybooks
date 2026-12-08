package com.example.myapplication.ui.shared.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.phnem.vetro.R

// Более «строгий»/формальный шрифт (референс — системный SF/Inter-подобный сан-сериф).
// Системный upright sans-serif вместо SN Pro: у SN Pro Normal/Medium маппились на *italic*
// (snpro_mediumitalic), из-за чего почти весь текст читался с наклоном/неформально, а upright
// regular в проекте не бундлился. Единый источник правды — меняется во всём приложении.
// Чтобы вернуть SN Pro — восстановить FontFamily(Font(...)) ниже.
val SnProFamily = FontFamily.SansSerif

/** Display-шрифт для splash wordmark «Vetro». */
val AsgrikeFamily = FontFamily(Font(R.font.asgrike, FontWeight.Normal))

/** Тёмная ли тема [OneUiTheme]; null — вне темы приложения. */
private val LocalAppDarkTheme = staticCompositionLocalOf<Boolean?> { null }

/**
 * Тёмная ли тема приложения (не системы: в настройках её можно выбрать отдельно). Вне
 * [OneUiTheme] — по фону текущей MaterialTheme, как раньше.
 */
@Composable
@ReadOnlyComposable
fun isAppInDarkTheme(): Boolean =
    LocalAppDarkTheme.current ?: (MaterialTheme.colorScheme.background.toArgb() == DarkBackground.toArgb())

@Composable
fun OneUiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) {
        darkColorScheme(
            primary = DraculaPurple,
            onPrimary = DraculaBackgroundDeep,
            primaryContainer = DraculaCurrentLine,
            onPrimaryContainer = DraculaForeground,
            secondary = DraculaPink,
            onSecondary = DraculaBackgroundDeep,
            secondaryContainer = DraculaPurple.copy(alpha = 0.18f),
            onSecondaryContainer = DraculaPurple,
            tertiary = DraculaCyan,
            onTertiary = DraculaBackgroundDeep,
            background = DraculaBackground,
            onBackground = DraculaForeground,
            surface = DraculaSurface,
            onSurface = DraculaForeground,
            surfaceVariant = DraculaCurrentLine,
            onSurfaceVariant = DraculaTextSecondary,
            surfaceContainerLowest = DraculaBackgroundDeep,
            surfaceContainerLow = DraculaBackground,
            surfaceContainer = DraculaSurface,
            surfaceContainerHigh = DraculaCurrentLine,
            surfaceContainerHighest = DraculaCurrentLine,
            outline = DraculaOutlineBright,
            outlineVariant = DraculaCurrentLine,
            error = DraculaRed,
            onError = DraculaBackgroundDeep,
        )
    } else {
        lightColorScheme(
            primary = AlucardPurple,
            onPrimary = AlucardBackground,
            primaryContainer = AlucardSelection,
            onPrimaryContainer = AlucardForeground,
            secondary = AlucardPink,
            onSecondary = AlucardBackground,
            secondaryContainer = AlucardPurple.copy(alpha = 0.14f),
            onSecondaryContainer = AlucardPurple,
            tertiary = AlucardCyan,
            onTertiary = AlucardBackground,
            background = AlucardBackground,
            onBackground = AlucardForeground,
            surface = AlucardSurface,
            onSurface = AlucardForeground,
            surfaceVariant = AlucardSurfaceVariant,
            onSurfaceVariant = AlucardComment,
            surfaceContainerLowest = AlucardSurface,
            surfaceContainerLow = AlucardBackground,
            surfaceContainer = AlucardBackgroundDeep,
            surfaceContainerHigh = AlucardSurfaceVariant,
            surfaceContainerHighest = AlucardSelection,
            outline = AlucardBorder,
            outlineVariant = AlucardBorder.copy(alpha = 0.7f),
            error = AlucardRed,
            onError = AlucardBackground,
        )
    }

    val rippleConfiguration = if (darkTheme) {
        RippleConfiguration(color = DraculaPurple.copy(alpha = 0.16f))
    } else {
        RippleConfiguration(color = AlucardPurple.copy(alpha = 0.12f))
    }

    MaterialTheme(
        colorScheme = colors,
        typography = Typography(
            displayLarge = MaterialTheme.typography.displayLarge.copy(fontFamily = SnProFamily),
            displayMedium = MaterialTheme.typography.displayMedium.copy(fontFamily = SnProFamily),
            displaySmall = MaterialTheme.typography.displaySmall.copy(fontFamily = SnProFamily),
            headlineLarge = MaterialTheme.typography.headlineLarge.copy(fontFamily = SnProFamily),
            headlineMedium = MaterialTheme.typography.headlineMedium.copy(fontFamily = SnProFamily),
            headlineSmall = MaterialTheme.typography.headlineSmall.copy(fontFamily = SnProFamily),
            titleLarge = MaterialTheme.typography.titleLarge.copy(fontFamily = SnProFamily),
            titleMedium = MaterialTheme.typography.titleMedium.copy(fontFamily = SnProFamily),
            titleSmall = MaterialTheme.typography.titleSmall.copy(fontFamily = SnProFamily),
            bodyLarge = MaterialTheme.typography.bodyLarge.copy(fontFamily = SnProFamily, fontSize = 16.sp, lineHeight = 23.sp),
            bodyMedium = MaterialTheme.typography.bodyMedium.copy(fontFamily = SnProFamily, fontSize = 14.sp, lineHeight = 20.sp),
            bodySmall = MaterialTheme.typography.bodySmall.copy(fontFamily = SnProFamily, fontSize = 13.sp, lineHeight = 18.sp),
            labelLarge = MaterialTheme.typography.labelLarge.copy(fontFamily = SnProFamily),
            labelMedium = MaterialTheme.typography.labelMedium.copy(fontFamily = SnProFamily),
            labelSmall = MaterialTheme.typography.labelSmall.copy(fontFamily = SnProFamily)
        )
    ) {
        CompositionLocalProvider(
            LocalRippleConfiguration provides rippleConfiguration,
            LocalAppDarkTheme provides darkTheme,
            LocalContentColor provides colors.onBackground,
        ) {
            content()
        }
    }
}
