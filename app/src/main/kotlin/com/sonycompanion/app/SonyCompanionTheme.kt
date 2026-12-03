package com.sonycompanion.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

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
    val TextPrimary = Color(0xFFF2F2F2)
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

private val SonyTypography = Typography(
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp),
)

@Composable
fun SonyCompanionTheme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = SonyProDarkColors,
        shapes = SonyFlatShapes,
        typography = SonyTypography,
        content = content,
    )
}

@Composable
fun AlphaDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier = modifier, thickness = 1.dp, color = SonyAlphaPalette.SubtleDivider)
}

@Composable
fun AlphaSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.sp,
        color = SonyAlphaPalette.TextMuted,
    )
}

@Composable
fun AlphaButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val bg = when {
        !enabled -> SonyAlphaPalette.PanelElevated
        primary -> SonyAlphaPalette.AlphaOrange
        else -> SonyAlphaPalette.PanelElevated
    }
    val borderColor = when {
        !enabled -> SonyAlphaPalette.SubtleDivider
        primary -> SonyAlphaPalette.AlphaOrange
        else -> SonyAlphaPalette.HairlineBorder
    }
    val fg = when {
        !enabled -> SonyAlphaPalette.TextMuted
        primary -> Color.White
        else -> SonyAlphaPalette.TextPrimary
    }
    Box(
        modifier = modifier
            .heightIn(min = 38.dp)
            .background(bg)
            .border(1.dp, borderColor)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = fg,
                )
            }
            Text(
                text = text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun AlphaIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = SonyAlphaPalette.TextPrimary,
    bordered: Boolean = false,
    enabled: Boolean = true,
) {
    val effectiveTint = if (enabled) tint else SonyAlphaPalette.TextMuted.copy(alpha = 0.45f)
    Box(
        modifier = modifier
            .size(38.dp)
            .then(
                if (bordered) {
                    Modifier
                        .background(SonyAlphaPalette.PanelElevated)
                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(19.dp),
            tint = effectiveTint,
        )
    }
}

@Composable
fun AlphaTextLink(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val color = when {
        !enabled -> SonyAlphaPalette.TextMuted.copy(alpha = 0.5f)
        accent -> SonyAlphaPalette.AlphaOrange
        else -> SonyAlphaPalette.TextMuted
    }
    Box(
        modifier = modifier
            .heightIn(min = 34.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = color,
                )
            }
            Text(
                text = text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = color,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun AlphaTabUnderline(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) SonyAlphaPalette.TextPrimary else SonyAlphaPalette.TextMuted,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .width(18.dp)
                .height(2.dp)
                .background(if (selected) SonyAlphaPalette.AlphaOrange else Color.Transparent),
        )
    }
}

@Composable
fun AlphaSegmentedToggle(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .background(SonyAlphaPalette.PanelDark),
    ) {
        options.forEachIndexed { idx, label ->
            val active = idx == selectedIndex
            Box(
                modifier = Modifier
                    .background(if (active) SonyAlphaPalette.AlphaOrange else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) Color.White else SonyAlphaPalette.TextMuted,
                )
            }
        }
    }
}

/**
 * Rectangular Sony camera menu toggle (`OFF | ON`).
 */
@Composable
fun SonyToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor by animateColorAsState(
        targetValue = if (checked) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder,
        animationSpec = tween(150),
        label = "toggleBorder",
    )
    val offBg by animateColorAsState(
        targetValue = if (!checked) SonyAlphaPalette.PanelHighest else Color.Transparent,
        animationSpec = tween(150),
        label = "toggleOffBg",
    )
    val onBg by animateColorAsState(
        targetValue = if (checked) SonyAlphaPalette.AlphaOrange else Color.Transparent,
        animationSpec = tween(150),
        label = "toggleOnBg",
    )
    Surface(
        modifier = modifier.clickable { onCheckedChange(!checked) },
        color = SonyAlphaPalette.ObsidianBg,
        border = BorderStroke(width = 1.dp, color = borderColor),
    ) {
        Row(modifier = Modifier.padding(2.dp)) {
            Box(
                modifier = Modifier
                    .background(offBg)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "OFF",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (!checked) FontWeight.Bold else FontWeight.Normal,
                    color = if (!checked) SonyAlphaPalette.TextPrimary else SonyAlphaPalette.TextMuted,
                )
            }
            Box(
                modifier = Modifier
                    .background(onBg)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "ON",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal,
                    color = if (checked) Color.White else SonyAlphaPalette.TextMuted,
                )
            }
        }
    }
}

/**
 * Precision slim track slider with vertical marker thumb (zero Material round thumb).
 */
@Composable
fun AlphaSlider(
    label: String,
    value: Int,
    range: IntRange,
    modifier: Modifier = Modifier,
    stepSize: Int = 1,
    valueFormatter: ((Int) -> String)? = null,
    onValueChange: (Int) -> Unit,
) {
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentValue by rememberUpdatedState(value)
    val haptic = LocalHapticFeedback.current
    val span = (range.last - range.first).coerceAtLeast(1)
    val fraction = ((value - range.first).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    val displayText = valueFormatter?.invoke(value)
        ?: if (range.first < 0 && value > 0) "+$value" else value.toString()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = label, fontSize = 13.sp, color = SonyAlphaPalette.TextPrimary)
            Text(
                text = displayText,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = if (value != 0 && range.first <= 0) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                // 44dp tall touch target so fingers don't have to be precise
                .height(44.dp)
                .pointerInput(range, stepSize) {
                    fun updateFromX(x: Float) {
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val frac = (x / width).coerceIn(0f, 1f)
                        val raw = range.first + (frac * span)
                        val stepped = ((raw / stepSize).roundToInt() * stepSize)
                            .coerceIn(range.first, range.last)
                        if (stepped != currentValue) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnChange(stepped)
                        }
                    }
                    // Tap: jump to position
                    detectTapGestures { offset -> updateFromX(offset.x) }
                }
                .pointerInput(range, stepSize) {
                    fun updateFromX(x: Float) {
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val frac = (x / width).coerceIn(0f, 1f)
                        val raw = range.first + (frac * span)
                        val stepped = ((raw / stepSize).roundToInt() * stepSize)
                            .coerceIn(range.first, range.last)
                        if (stepped != currentValue) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnChange(stepped)
                        }
                    }
                    // Only consume HORIZONTAL drags — vertical drags pass to the scroll parent
                    detectHorizontalDragGestures(
                        onDragStart = {},
                        onDragEnd = {},
                        onDragCancel = {},
                    ) { change, _ ->
                        change.consume()
                        updateFromX(change.position.x)
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            val density = LocalDensity.current
            val widthPx = with(density) { maxWidth.toPx() }
            val thumbWidthPx = with(density) { 4.dp.toPx() }
            val thumbOffsetX = ((widthPx - thumbWidthPx) * fraction).roundToInt()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(SonyAlphaPalette.PanelHighest),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(2.dp)
                    .background(SonyAlphaPalette.AlphaOrange),
            )
            Box(
                modifier = Modifier
                    .offset { IntOffset(thumbOffsetX, 0) }
                    .width(4.dp)
                    .height(16.dp)
                    .background(SonyAlphaPalette.TextPrimary),
            )
        }
    }
}

@Composable
fun AlphaInputField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    isPassword: Boolean = false,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = SonyAlphaPalette.TextMuted,
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            cursorBrush = SolidColor(SonyAlphaPalette.AlphaOrange),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = TextStyle(
                color = SonyAlphaPalette.TextPrimary,
                fontSize = 14.sp,
            ),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelElevated)
                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = label,
                            fontSize = 14.sp,
                            color = SonyAlphaPalette.TextMuted.copy(alpha = 0.5f),
                        )
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
fun AlphaProgressBar(
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    if (progress != null) {
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = modifier
                .fillMaxWidth()
                .height(2.dp),
            color = SonyAlphaPalette.AlphaOrange,
            trackColor = SonyAlphaPalette.PanelHighest,
        )
    } else {
        LinearProgressIndicator(
            modifier = modifier
                .fillMaxWidth()
                .height(2.dp),
            color = SonyAlphaPalette.AlphaOrange,
            trackColor = SonyAlphaPalette.PanelHighest,
        )
    }
}

@Composable
fun AlphaModal(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissOnClickOutside: Boolean = true,
    headerExtra: (@Composable () -> Unit)? = null,
    footer: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val maxDialogHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnClickOutside,
        ),
    ) {
        Surface(
            modifier = modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = maxDialogHeight),
            color = SonyAlphaPalette.PanelDark,
            border = BorderStroke(1.dp, SonyAlphaPalette.HairlineBorder),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ── Header (fixed) ──────────────────────────────────────────
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = title.uppercase(),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.8.sp,
                            color = SonyAlphaPalette.AlphaOrange,
                        )
                        AlphaIconButton(
                            icon = Icons.Default.Close,
                            contentDescription = "Close",
                            onClick = onDismiss,
                            tint = SonyAlphaPalette.TextMuted,
                        )
                    }
                    headerExtra?.invoke()
                }
                AlphaDivider()
                // ── Scrollable content (takes remaining space) ──────────────
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    content = content,
                )
                // ── Footer (always pinned at bottom) ────────────────────────
                AlphaDivider()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    footer()
                }
            }
        }
    }
}
