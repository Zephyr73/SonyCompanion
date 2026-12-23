package com.sonycompanion.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.collections.immutable.ImmutableList
import kotlin.math.roundToInt

@Composable
fun AlphaDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier = modifier, thickness = 1.dp, color = SonyAlphaPalette.SubtleDivider)
}

@Composable
fun AlphaSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        fontFamily = InterFontFamily,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.1.sp,
        color = SonyAlphaPalette.TextMuted,
        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
    )
}

@Composable
fun AlphaStatusIndicator(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(accentColor),
        )
        Text(
            text = text,
            fontFamily = InterFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (accentColor == SonyAlphaPalette.TextMuted) SonyAlphaPalette.TextMuted else accentColor,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        )
    }
}

@Composable
fun AlphaStatusBadge(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .background(SonyAlphaPalette.PanelDark)
            .border(1.dp, accentColor.copy(alpha = 0.45f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .background(accentColor),
        )
        Text(
            text = text.uppercase(),
            fontFamily = InterFontFamily,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            color = accentColor,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        )
    }
}

@Composable
fun AlphaButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val bg = when {
        !enabled -> SonyAlphaPalette.PanelElevated
        destructive -> SonyAlphaPalette.AlertRedSoft
        primary -> SonyAlphaPalette.AlphaOrange
        else -> SonyAlphaPalette.PanelElevated
    }
    val borderColor = when {
        !enabled -> SonyAlphaPalette.SubtleDivider
        destructive -> SonyAlphaPalette.AlertRed.copy(alpha = 0.7f)
        primary -> SonyAlphaPalette.AlphaOrange
        else -> SonyAlphaPalette.HairlineBorder
    }
    val fg = when {
        !enabled -> SonyAlphaPalette.TextMuted
        destructive -> SonyAlphaPalette.AlertRed
        primary -> Color.White
        else -> SonyAlphaPalette.TextPrimary
    }
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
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
                fontFamily = InterFontFamily,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = fg,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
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
    horizontalPadding: Dp = 8.dp,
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
            .padding(horizontal = horizontalPadding, vertical = 6.dp),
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
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = color,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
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
            .width(IntrinsicSize.Max)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            fontFamily = InterFontFamily,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) SonyAlphaPalette.TextPrimary else SonyAlphaPalette.TextMuted,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        )
        Spacer(modifier = Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(if (selected) SonyAlphaPalette.AlphaOrange else Color.Transparent),
        )
    }
}

@Composable
fun AlphaSegmentedToggle(
    options: ImmutableList<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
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
                    .padding(
                        horizontal = if (compact) 9.dp else 11.dp,
                        vertical = if (compact) 5.dp else 6.dp,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontFamily = InterFontFamily,
                    fontSize = if (compact) 10.sp else 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    letterSpacing = 0.4.sp,
                    color = if (active) Color.White else SonyAlphaPalette.TextMuted,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                )
            }
        }
    }
}

/**
 * Precision Sony Alpha hardware detent switch (`44.dp × 24.dp`) with sharp rectangular thumb.
 */
@Composable
fun SonyToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackColor by animateColorAsState(
        targetValue = if (checked) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.PanelDark,
        animationSpec = tween(150),
        label = "switchTrack",
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder,
        animationSpec = tween(150),
        label = "switchBorder",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = tween(150),
        label = "switchThumb",
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) Color.White else SonyAlphaPalette.TextMuted,
        animationSpec = tween(150),
        label = "switchThumbColor",
    )

    Box(
        modifier = modifier
            .size(width = 44.dp, height = 24.dp)
            .background(trackColor)
            .border(1.dp, borderColor)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                .size(width = 18.dp, height = 18.dp)
                .background(thumbColor),
        )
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
    showStepButtons: Boolean = false,
    enabled: Boolean = true,
    valueFormatter: ((Int) -> String)? = null,
    onValueChange: (Int) -> Unit,
) {
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentValue by rememberUpdatedState(value)
    val currentEnabled by rememberUpdatedState(enabled)
    val haptic = LocalHapticFeedback.current
    val span = (range.last - range.first).coerceAtLeast(1)
    val fraction = ((value - range.first).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    val displayText = valueFormatter?.invoke(value)
        ?: if (range.first < 0 && value > 0) "+$value" else value.toString()

    fun updateFromX(x: Float, widthPx: Int) {
        if (!currentEnabled) return
        val width = widthPx.toFloat().coerceAtLeast(1f)
        val frac = (x / width).coerceIn(0f, 1f)
        val raw = range.first + (frac * span)
        val stepCount = ((raw - range.first) / stepSize).roundToInt()
        val stepped = (range.first + stepCount * stepSize).coerceIn(range.first, range.last)
        if (stepped != currentValue) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            currentOnChange(stepped)
        }
    }

    val isBipolar = range.first < 0 && range.last > 0
    val zeroFraction = if (isBipolar) {
        (0 - range.first).toFloat() / span.toFloat()
    } else {
        0f
    }
    val isHighlighted = if (isBipolar) value != 0 else value != range.first

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.4f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = label, fontSize = 13.sp, fontFamily = InterFontFamily, color = SonyAlphaPalette.TextPrimary)
            Text(
                text = displayText,
                style = SonyTelemetryStyle,
                fontSize = 12.sp,
                color = if (isHighlighted && isBipolar) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextSecondary,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (showStepButtons) 8.dp else 0.dp),
        ) {
            if (showStepButtons) {
                AlphaIconButton(
                    icon = Icons.Default.Remove,
                    contentDescription = "Decrease $label",
                    bordered = true,
                    enabled = enabled && value > range.first,
                    onClick = {
                        val next = (currentValue - stepSize).coerceIn(range.first, range.last)
                        if (next != currentValue) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnChange(next)
                        }
                    },
                    modifier = Modifier.size(32.dp),
                )
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .pointerInput(range, stepSize, enabled) {
                        if (!enabled) return@pointerInput
                        detectTapGestures { offset -> updateFromX(offset.x, size.width) }
                    }
                    .pointerInput(range, stepSize, enabled) {
                        if (!enabled) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = {},
                            onDragEnd = {},
                            onDragCancel = {},
                        ) { change, _ ->
                            change.consume()
                            updateFromX(change.position.x, size.width)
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
                if (isBipolar) {
                    val startFrac = minOf(zeroFraction, fraction)
                    val endFrac = maxOf(zeroFraction, fraction)
                    val startPx = (widthPx * startFrac).roundToInt()
                    val fillWidthPx = (widthPx * (endFrac - startFrac)).roundToInt().coerceAtLeast(0)
                    val zeroPx = (widthPx * zeroFraction).roundToInt()
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(zeroPx, 0) }
                            .width(1.dp)
                            .height(8.dp)
                            .background(SonyAlphaPalette.HairlineBorder),
                    )
                    if (fillWidthPx > 0) {
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(startPx, 0) }
                                .width(with(density) { fillWidthPx.toDp() })
                                .height(2.dp)
                                .background(SonyAlphaPalette.AlphaOrange),
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(2.dp)
                            .background(SonyAlphaPalette.AlphaOrange),
                    )
                }
                Box(
                    modifier = Modifier
                        .offset { IntOffset(thumbOffsetX, 0) }
                        .width(4.dp)
                        .height(16.dp)
                        .background(SonyAlphaPalette.TextPrimary),
                )
            }

            if (showStepButtons) {
                AlphaIconButton(
                    icon = Icons.Default.Add,
                    contentDescription = "Increase $label",
                    bordered = true,
                    enabled = enabled && value < range.last,
                    onClick = {
                        val next = (currentValue + stepSize).coerceIn(range.first, range.last)
                        if (next != currentValue) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnChange(next)
                        }
                    },
                    modifier = Modifier.size(32.dp),
                )
            }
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
    placeholder: String = "",
) {
    var isFocused by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Medium,
            color = SonyAlphaPalette.TextMuted,
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            cursorBrush = SolidColor(SonyAlphaPalette.AlphaOrange),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = TextStyle(
                fontFamily = InterFontFamily,
                color = SonyAlphaPalette.TextPrimary,
                fontSize = 14.sp,
            ),
            modifier = Modifier.onFocusChanged { isFocused = it.isFocused },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelElevated)
                        .border(
                            1.dp,
                            if (isFocused) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder,
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(
                            text = placeholder,
                            fontFamily = InterFontFamily,
                            fontSize = 14.sp,
                            color = SonyAlphaPalette.TextMuted.copy(alpha = 0.55f),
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
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    val density = LocalDensity.current
    val isCompactHeight = windowHeightPx > 0 && with(density) { windowHeightPx.toDp() < 520.dp }
    val maxDialogHeight = if (windowHeightPx > 0) {
        with(density) { (windowHeightPx * if (isCompactHeight) 0.94f else 0.88f).toDp() }
    } else {
        Dp.Unspecified
    }
    val chromeVerticalPad = if (isCompactHeight) 6.dp else 12.dp
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnClickOutside,
        ),
    ) {
        Surface(
            modifier = modifier
                .imePadding()
                .fillMaxWidth(if (isCompactHeight) 0.86f else 0.94f)
                .heightIn(max = maxDialogHeight),
            color = SonyAlphaPalette.PanelDark,
            border = BorderStroke(1.dp, SonyAlphaPalette.HairlineBorder),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = chromeVerticalPad),
                    verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 6.dp else 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = title,
                            fontSize = 15.sp,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.1).sp,
                            color = SonyAlphaPalette.TextPrimary,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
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
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    content = content,
                )
                AlphaDivider()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = if (isCompactHeight) 6.dp else 10.dp),
                ) {
                    footer()
                }
            }
        }
    }
}
