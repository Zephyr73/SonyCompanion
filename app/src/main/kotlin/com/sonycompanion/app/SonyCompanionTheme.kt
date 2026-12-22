package com.sonycompanion.app

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Pure Sony Alpha camera palette: OLED black + neutral graphite grays + Alpha Orange (#EB5A1E).
 */
object SonyAlphaPalette {
    val ObsidianBg = Color(0xFF000000)
    val PanelDark = Color(0xFF0E0E0E)
    val PanelElevated = Color(0xFF191919)
    val PanelHighest = Color(0xFF262626)
    val HairlineBorder = Color(0xFF2B2B2B)
    val SubtleDivider = Color(0xFF1D1D1D)
    val AlphaOrange = Color(0xFFEB5A1E)
    val AlphaOrangeSoft = Color(0xFF331407)
    val ReadyGreen = Color(0xFF34C759)
    val BusyAmber = Color(0xFFF59E0B)
    val AlertRed = Color(0xFFEF4444)
    val AlertRedSoft = Color(0xFF2B0C0C)
    val TextPrimary = Color(0xFFF2F2F2)
    val TextSecondary = Color(0xFFB8B8B8)
    val TextMuted = Color(0xFF8C8C8C)
}

private val SonyProDarkColors = darkColorScheme(
    primary = SonyAlphaPalette.AlphaOrange,
    onPrimary = Color.White,
    primaryContainer = SonyAlphaPalette.AlphaOrangeSoft,
    onPrimaryContainer = Color(0xFFFFC1AA),
    secondary = Color(0xFFB0B0B0),
    onSecondary = Color(0xFF101010),
    secondaryContainer = SonyAlphaPalette.PanelElevated,
    onSecondaryContainer = SonyAlphaPalette.TextPrimary,
    background = SonyAlphaPalette.ObsidianBg,
    onBackground = SonyAlphaPalette.TextPrimary,
    surface = SonyAlphaPalette.ObsidianBg,
    onSurface = SonyAlphaPalette.TextPrimary,
    surfaceVariant = SonyAlphaPalette.PanelElevated,
    onSurfaceVariant = SonyAlphaPalette.TextMuted,
    outline = SonyAlphaPalette.HairlineBorder,
    outlineVariant = SonyAlphaPalette.SubtleDivider,
    error = SonyAlphaPalette.AlertRed,
)

private val SonyFlatShapes = Shapes(
    extraSmall = RoundedCornerShape(0.dp),
    small = RoundedCornerShape(0.dp),
    medium = RoundedCornerShape(0.dp),
    large = RoundedCornerShape(0.dp),
    extraLarge = RoundedCornerShape(0.dp),
)

@OptIn(ExperimentalTextApi::class)
val InterFontFamily = FontFamily(
    Font(
        resId = R.font.inter_regular,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400)),
    ),
    Font(
        resId = R.font.inter_regular,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500)),
    ),
    Font(
        resId = R.font.inter_regular,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600)),
    ),
    Font(
        resId = R.font.inter_regular,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700)),
    ),
)

val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

val SonyTelemetryStyle = TextStyle(
    fontFamily = JetBrainsMonoFamily,
    fontFeatureSettings = "tnum",
)

private val SonyTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    ),
    titleMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    ),
    titleSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.1.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    ),
    bodyMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = InterFontFamily,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    ),
    labelMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    ),
    labelSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.3.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    ),
)

@Composable
fun SonyCompanionTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = SonyProDarkColors,
        shapes = SonyFlatShapes,
        typography = SonyTypography,
        content = content,
    )
}
