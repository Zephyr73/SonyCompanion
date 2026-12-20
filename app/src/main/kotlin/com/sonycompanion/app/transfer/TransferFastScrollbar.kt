package com.sonycompanion.app.transfer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.SectionScrollAnchor
import com.sonycompanion.app.SonyAlphaPalette
import kotlinx.collections.immutable.ImmutableList
import kotlin.math.abs
import kotlin.math.roundToInt

private fun labelForGridIndex(anchors: List<SectionScrollAnchor>, index: Int): String {
    if (anchors.isEmpty()) return ""
    var lo = 0
    var hi = anchors.lastIndex
    var best = 0
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (anchors[mid].startIndex <= index) {
            best = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return anchors[best].monthYearLabel
}

@Composable
internal fun TransferFastScrollbar(
    gridState: LazyGridState,
    totalGridItems: Int,
    scrollAnchors: ImmutableList<SectionScrollAnchor>,
    hasSelectionBar: Boolean,
    isDraggingScrollbar: Boolean,
    dragFraction: Float,
    showScrollbarChrome: Boolean,
    onDragStateChange: (Boolean) -> Unit,
    onDragFractionChange: (Float) -> Unit,
    onShowChrome: () -> Unit,
    onScrubToIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visibleCount by remember(gridState) {
        derivedStateOf { gridState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1) }
    }
    val maxFirstIndex by remember(totalGridItems, gridState) {
        derivedStateOf { (totalGridItems - visibleCount).coerceAtLeast(1) }
    }
    val canScroll by remember(totalGridItems, gridState) {
        derivedStateOf { totalGridItems > visibleCount }
    }
    if (!canScroll) return

    val latestDragging by rememberUpdatedState(isDraggingScrollbar)
    val latestDragFraction by rememberUpdatedState(dragFraction)

    val currentFraction by remember(gridState, totalGridItems) {
        derivedStateOf {
            if (latestDragging) {
                latestDragFraction
            } else {
                (gridState.firstVisibleItemIndex.toFloat() / maxFirstIndex.toFloat()).coerceIn(0f, 1f)
            }
        }
    }
    val activeMonthLabel by remember(gridState, scrollAnchors, totalGridItems) {
        derivedStateOf {
            val idx = if (latestDragging) {
                (latestDragFraction * maxFirstIndex).roundToInt().coerceIn(0, totalGridItems - 1)
            } else {
                gridState.firstVisibleItemIndex.coerceIn(0, totalGridItems - 1)
            }
            labelForGridIndex(scrollAnchors, idx)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .padding(
                top = 6.dp,
                bottom = if (hasSelectionBar) 64.dp else 6.dp,
            ),
    ) {
        val density = LocalDensity.current
        val thumbHeightDp = 44.dp
        val bubbleHeightDp = 32.dp
        val trackHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
        val bubbleHeightPx = with(density) { bubbleHeightDp.toPx() }
        val thumbHitPaddingPx = with(density) { 28.dp.toPx() }
        val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
        val thumbOffsetPx = (currentFraction * usableTrackPx).roundToInt()
        val bubbleOffsetPx = (thumbOffsetPx + (thumbHeightPx - bubbleHeightPx) / 2f)
            .roundToInt()
            .coerceIn(0, (trackHeightPx - bubbleHeightPx).roundToInt().coerceAtLeast(0))

        val latestMaxFirst by rememberUpdatedState(maxFirstIndex)
        val latestTotal by rememberUpdatedState(totalGridItems)
        val latestUsableTrackPx by rememberUpdatedState(usableTrackPx)
        val latestThumbCenterPx by rememberUpdatedState(thumbOffsetPx + thumbHeightPx / 2f)
        val latestChromeVisible by rememberUpdatedState(showScrollbarChrome)

        if ((isDraggingScrollbar || showScrollbarChrome) && activeMonthLabel.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 44.dp)
                    .offset { IntOffset(0, bubbleOffsetPx) }
                    .height(bubbleHeightDp)
                    .background(SonyAlphaPalette.PanelDark)
                    .border(
                        1.dp,
                        if (isDraggingScrollbar) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder,
                    )
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = activeMonthLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = JetBrainsMonoFamily,
                    color = SonyAlphaPalette.TextPrimary,
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .width(44.dp)
                .fillMaxHeight()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val nearThumb = abs(down.position.y - latestThumbCenterPx) <= (thumbHeightPx / 2f + thumbHitPaddingPx)
                        if (!nearThumb && !latestChromeVisible) {
                            return@awaitEachGesture
                        }
                        down.consume()
                        onDragStateChange(true)
                        onShowChrome()

                        fun updateAtY(y: Float) {
                            val f = ((y - thumbHeightPx / 2f) / latestUsableTrackPx).coerceIn(0f, 1f)
                            onDragFractionChange(f)
                            val target = (f * latestMaxFirst).roundToInt().coerceIn(0, (latestTotal - 1).coerceAtLeast(0))
                            onScrubToIndex(target)
                        }

                        updateAtY(down.position.y)
                        var dragging = true
                        while (dragging) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                change?.consume()
                                dragging = false
                            } else {
                                change.consume()
                                updateAtY(change.position.y)
                            }
                        }
                        onDragStateChange(false)
                    }
                },
        ) {
            val handleWidth = if (isDraggingScrollbar || showScrollbarChrome) 30.dp else 5.dp
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, thumbOffsetPx) }
                    .width(handleWidth)
                    .height(thumbHeightDp)
                    .background(
                        when {
                            isDraggingScrollbar -> SonyAlphaPalette.AlphaOrange
                            showScrollbarChrome -> SonyAlphaPalette.PanelElevated
                            else -> SonyAlphaPalette.TextMuted.copy(alpha = 0.45f)
                        },
                    )
                    .then(
                        if (showScrollbarChrome && !isDraggingScrollbar) {
                            Modifier.border(1.dp, SonyAlphaPalette.HairlineBorder)
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (isDraggingScrollbar || showScrollbarChrome) {
                    Icon(
                        imageVector = Icons.Default.UnfoldMore,
                        contentDescription = "Scroll",
                        modifier = Modifier.size(16.dp),
                        tint = if (isDraggingScrollbar) Color.White else SonyAlphaPalette.TextPrimary,
                    )
                }
            }
        }
    }
}
