package com.example.myapplication.ui.shared.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

// ============================================================
// Official Dracula (Dark) & Alucard (Light) Colorways for AudPlayBooks.
// ============================================================

// --- Dracula (Dark) ---
val DraculaBackground = Color(0xFF282A36)
val DraculaBackgroundDeep = Color(0xFF21222C)
val DraculaSurface = Color(0xFF313444)
val DraculaCurrentLine = Color(0xFF44475A)
val DraculaOutlineBright = Color(0xFF565B75)
val DraculaForeground = Color(0xFFF8F8F2)
val DraculaComment = Color(0xFF6272A4)
val DraculaTextSecondary = Color(0xFFC6D0EA)
val DraculaPurple = Color(0xFFBD93F9)
val DraculaPink = Color(0xFFFF79C6)
val DraculaCyan = Color(0xFF8BE9FD)
val DraculaGreen = Color(0xFF50FA7B)
val DraculaOrange = Color(0xFFFFB86C)
val DraculaRed = Color(0xFFFF5555)
val DraculaYellow = Color(0xFFF1FA8C)

// --- Alucard (Dracula's Official Light Theme) ---
val AlucardBackground = Color(0xFFFFFBEB)
val AlucardBackgroundDeep = Color(0xFFF5F0DC)
val AlucardSurface = Color(0xFFFFFFFF)
val AlucardSurfaceVariant = Color(0xFFEDE7D5)
val AlucardSelection = Color(0xFFCFCFDE)
val AlucardBorder = Color(0xFFC8C0A6)
val AlucardForeground = Color(0xFF1F1F1F)
val AlucardComment = Color(0xFF4E4936)
val AlucardPurple = Color(0xFF644AC9)
val AlucardPink = Color(0xFFA3144D)
val AlucardCyan = Color(0xFF036A96)
val AlucardGreen = Color(0xFF14710A)
val AlucardOrange = Color(0xFFA34D14)
val AlucardRed = Color(0xFFCB3A2A)
val AlucardYellow = Color(0xFF846E15)

fun appPrimary(isDark: Boolean): Color = if (isDark) DraculaPurple else AlucardPurple
fun appOnPrimary(isDark: Boolean): Color = if (isDark) DraculaBackgroundDeep else AlucardBackground
fun appSecondary(isDark: Boolean): Color = if (isDark) DraculaPink else AlucardPink
fun appTertiary(isDark: Boolean): Color = if (isDark) DraculaCyan else AlucardCyan
fun appSuccess(isDark: Boolean): Color = if (isDark) DraculaGreen else AlucardGreen
fun appWarning(isDark: Boolean): Color = if (isDark) DraculaOrange else AlucardOrange
fun appError(isDark: Boolean): Color = if (isDark) DraculaRed else AlucardRed
fun appGold(isDark: Boolean): Color = if (isDark) DraculaYellow else AlucardYellow

// --- Legacy semantic token aliases mapped cleanly to Dracula / Alucard ---
val BrandOrange = DraculaPurple
val BrandOrangeBright = DraculaPink
val BrandDeepRed = DraculaRed
val BrandGreen = DraculaGreen
val BrandSand = DraculaCyan

val BrandGray = AlucardComment
val BrandLightGray = DraculaTextSecondary
val BrandDarkGray = DraculaCurrentLine

val StatusSuccess = DraculaGreen
val BrandTan = DraculaCyan

val SettingsAccentLangDarkBlue = DraculaPurple
val SettingsAccentThemeDarkGreen = DraculaCyan
val SettingsAccentCloudLightBlue = DraculaCyan
val SettingsAccentContentOrange = DraculaPurple
val SettingsAccentContactLightGreen = DraculaTextSecondary
val SettingsAccentDonationCoffee = DraculaPink

val AccentMauveDark = DraculaPurple
val AccentOnMauveDark = DraculaBackgroundDeep
val AccentMauveLight = AlucardSelection
val AccentOnMauveLight = AlucardForeground

val RateColor1 = AlucardComment
val RateColor2 = DraculaRed
val RateColor3 = DraculaOrange
val RateColor4 = DraculaCyan
val RateColor5 = DraculaPurple

val RateColorEmpty = Color(0xFFE0E0E0)
val EpisodesColor = DraculaPink
val TimeColor = DraculaTextSecondary
val RatingColor = DraculaPurple
val RankColor = DraculaCyan

/** Dark surfaces (Dracula) */
val DarkBackground = DraculaBackground
val DarkSurface = DraculaSurface
val DarkSurfaceVariant = DraculaCurrentLine
val DarkTextPrimary = DraculaForeground
val DarkTextSecondary = DraculaTextSecondary
val DarkBorder = DraculaCurrentLine

/** Light surfaces (Alucard) */
val LightBackground = AlucardBackground
val LightSurface = AlucardSurface
val LightSurfaceVariant = AlucardSurfaceVariant
val LightTextPrimary = AlucardForeground
val LightTextSecondary = AlucardComment
val LightBorder = AlucardBorder

data class IconWellColors(
    val background: Color,
    val tint: Color,
)

private fun Color.relativeLuminance(): Float {
    fun linearize(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f
        else StrictMath.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    val r = linearize(red)
    val g = linearize(green)
    val b = linearize(blue)
    return 0.2126f * r + 0.7152f * g + 0.0722f * b
}

fun iconWellColorsLight(accent: Color): IconWellColors {
    val background = lerp(AlucardSurface, accent, 0.16f)
    val lum = accent.relativeLuminance()
    val tint = when {
        lum > 0.62f -> lerp(accent, AlucardForeground, 0.62f)
        lum > 0.38f -> lerp(accent, AlucardForeground, 0.42f)
        else -> lerp(accent, AlucardForeground, 0.22f)
    }
    return IconWellColors(background = background, tint = tint)
}

fun settingsIconWellColors(isDark: Boolean, accent: Color): IconWellColors =
    if (isDark) {
        IconWellColors(background = OverlayThemeTokens.TileIconBgDark, tint = accent)
    } else {
        iconWellColorsLight(accent)
    }

fun getRatingColor(rating: Float): Color = when {
    rating <= 0f -> Color.Gray
    rating <= 2f -> RateColor1
    rating <= 4f -> RateColor2
    rating <= 6f -> RateColor3
    rating <= 8f -> RateColor4
    else -> RateColor5
}
