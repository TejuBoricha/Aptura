package org.aptura.player.ui.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.cleanDisplayTitle
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

internal const val LIBRARY_FAST_SCROLLER_TRACK_TAG = "library_fast_scroller_track"
internal const val LIBRARY_FAST_SCROLLER_THUMB_TAG = "library_fast_scroller_thumb"
internal const val LIBRARY_FAST_SCROLLER_BUBBLE_TAG = "library_fast_scroller_bubble"

/** Minimum video count before showing the fast-scroll handle so short grids stay clean. */
internal const val FAST_SCROLLER_MIN_ITEMS = 16

/** Auto-hide delay after scrolling or dragging stops. */
internal const val FAST_SCROLLER_HIDE_DELAY_MS = 1_800L

private val ThumbTouchWidth = 48.dp
private val ThumbTouchHeight = 56.dp
private val ThumbVisualSize = 40.dp
private val BubbleShape = RoundedCornerShape(20.dp)

/**
 * Formats the floating fast-scroll indicator label for [item] under the active [sortOrder]:
 * - Date added (newest/oldest): localized medium date (e.g. "Aug 11, 2026" / "11 Aug 2026")
 * - Recently played: localized medium date, or "Unplayed"
 * - Title (A–Z): uppercase leading letter, or "#" for digits/symbols
 * - Longest first: duration ("1:24:10")
 * - Largest first: file size ("2.4 GB")
 */
internal fun fastScrollerSectionLabel(
    item: DomainMediaItem,
    sortOrder: LibrarySortOrder,
    locale: Locale = Locale.getDefault()
): String = when (sortOrder) {
    LibrarySortOrder.DATE_ADDED_DESC,
    LibrarySortOrder.DATE_ADDED_ASC -> {
        if (item.dateAddedSec <= 0L) {
            AppText.get(R.string.library_unknown_date)
        } else {
            DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(item.dateAddedSec * 1_000L))
        }
    }
    LibrarySortOrder.LAST_PLAYED_DESC -> {
        if (item.lastPlayedTimestamp <= 0L) {
            AppText.get(R.string.library_unplayed)
        } else {
            DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(item.lastPlayedTimestamp))
        }
    }
    LibrarySortOrder.TITLE_ASC -> {
        val firstChar = cleanDisplayTitle(item.title).trim().firstOrNull()
        if (firstChar != null && firstChar.isLetter()) {
            firstChar.toString().uppercase(locale)
        } else {
            "#"
        }
    }
    LibrarySortOrder.DURATION_DESC -> MediaFormatters.formatDuration(item.durationMs)
    LibrarySortOrder.SIZE_DESC -> MediaFormatters.formatFileSize(item.sizeBytes, locale)
}

/**
 * Computes the normalized scroll fraction (`0f..1f`) from [gridState] across [videoCount] items
 * preceded by [headerItemCount] full-span header items.
 */
internal fun computeGridScrollFraction(
    gridState: LazyGridState,
    videoCount: Int,
    headerItemCount: Int
): Float {
    if (videoCount <= 1) return 0f
    if (!gridState.canScrollBackward) return 0f
    if (!gridState.canScrollForward) return 1f

    val layoutInfo = gridState.layoutInfo
    val visible = layoutInfo.visibleItemsInfo
    if (visible.isEmpty()) return 0f

    val columns = visible
        .filter { it.index >= headerItemCount && it.column >= 0 }
        .maxOfOrNull { it.column + 1 }
        ?.coerceAtLeast(1)
        ?: 1

    val totalVideoRows = ceil(videoCount / columns.toFloat()).coerceAtLeast(1f)
    val viewportHeightPx = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).coerceAtLeast(1)
    val sampleVideoItem = visible.firstOrNull { it.index >= headerItemCount && it.size.height > 0 }
    val rowPitchPx = (sampleVideoItem?.size?.height ?: (viewportHeightPx / 3)).coerceAtLeast(1)
    val visibleVideoRows = (viewportHeightPx.toFloat() / rowPitchPx.toFloat()).coerceAtLeast(1f)
    val scrollableRows = (totalVideoRows - visibleVideoRows).coerceAtLeast(1f)

    val firstIndex = gridState.firstVisibleItemIndex
    val firstOffsetPx = gridState.firstVisibleItemScrollOffset
    val currentRowFloat = if (firstIndex < headerItemCount) {
        0f
    } else {
        val videoIndex = (firstIndex - headerItemCount).coerceIn(0, videoCount - 1)
        val row = videoIndex / columns
        val subRow = (firstOffsetPx.toFloat() / rowPitchPx.toFloat()).coerceIn(0f, 1f)
        row + subRow
    }

    return (currentRowFloat / scrollableRows).coerceIn(0f, 1f)
}

/**
 * Google-Photos-style draggable fast scroller overlay for the library grid and list.
 * Appears automatically when scrolling a collection of at least [FAST_SCROLLER_MIN_ITEMS] videos,
 * tracks finger drag 1:1 in stationary track coordinates without layout feedback jitter, shows a
 * floating section pill while dragging, and fades out quietly after [FAST_SCROLLER_HIDE_DELAY_MS].
 */
@Composable
internal fun BoxScope.LibraryFastScroller(
    gridState: LazyGridState,
    videos: List<VideoCardUiModel>,
    sortOrder: LibrarySortOrder,
    headerItemCount: Int,
    bottomPadding: Dp
) {
    if (videos.size < FAST_SCROLLER_MIN_ITEMS) return

    val canScroll by remember(gridState) {
        derivedStateOf { gridState.canScrollForward || gridState.canScrollBackward }
    }
    if (!canScroll) return

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val isGridScrolling = gridState.isScrollInProgress
    var isDragging by remember { mutableStateOf(false) }
    var isThumbVisible by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var activeVideoIndex by remember { mutableIntStateOf(0) }
    var trackHeightPx by remember { mutableIntStateOf(0) }

    val thumbTouchHeightPx = with(density) { ThumbTouchHeight.roundToPx() }
    val usableTrackRangePx = (trackHeightPx - thumbTouchHeightPx).coerceAtLeast(1)

    val observedFraction by remember(gridState, videos.size, headerItemCount) {
        derivedStateOf {
            computeGridScrollFraction(
                gridState = gridState,
                videoCount = videos.size,
                headerItemCount = headerItemCount
            )
        }
    }

    // Wake thumb whenever scrolling starts or dragging begins; fade out after inactivity.
    LaunchedEffect(isGridScrolling, isDragging) {
        if (isGridScrolling || isDragging) {
            isThumbVisible = true
        } else if (isThumbVisible) {
            delay(FAST_SCROLLER_HIDE_DELAY_MS)
            isThumbVisible = false
        }
    }

    // Briefly reveal the handle when a large scrollable library first opens so the user knows it's there.
    LaunchedEffect(canScroll, videos.size >= FAST_SCROLLER_MIN_ITEMS) {
        if (canScroll && videos.size >= FAST_SCROLLER_MIN_ITEMS) {
            isThumbVisible = true
            delay(FAST_SCROLLER_HIDE_DELAY_MS)
            if (!gridState.isScrollInProgress && !isDragging) {
                isThumbVisible = false
            }
        }
    }

    val effectiveFraction = if (isDragging) dragFraction else observedFraction
    val thumbOffsetY = (effectiveFraction * usableTrackRangePx).roundToInt().coerceIn(0, usableTrackRangePx)

    val currentVideos by rememberUpdatedState(videos)
    val currentSortOrder by rememberUpdatedState(sortOrder)
    val currentHeaderCount by rememberUpdatedState(headerItemCount)
    val currentTrackRangePx by rememberUpdatedState(usableTrackRangePx)
    val currentThumbOffsetY by rememberUpdatedState(thumbOffsetY)
    val currentThumbVisible by rememberUpdatedState(isThumbVisible)

    // Floating section label pill while actively dragging the handle
    val activeItem = videos.getOrNull(activeVideoIndex.coerceIn(0, videos.lastIndex))?.rawItem
    val sectionLabel = remember(activeItem, sortOrder) {
        activeItem?.let { fastScrollerSectionLabel(it, sortOrder) }.orEmpty()
    }

    Box(
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(top = 8.dp, bottom = bottomPadding + 16.dp)
            .onSizeChanged { trackHeightPx = it.height }
    ) {
        AnimatedVisibility(
            visible = isDragging && sectionLabel.isNotEmpty(),
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(160)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(x = 0, y = thumbOffsetY) }
                .padding(end = ThumbTouchWidth + 8.dp, top = 8.dp)
        ) {
            Surface(
                shape = BubbleShape,
                color = ApturaColors.SurfaceElevated3,
                border = BorderStroke(1.dp, ApturaColors.AccentPrimary.copy(alpha = 0.45f)),
                shadowElevation = 6.dp,
                modifier = Modifier.testTag(LIBRARY_FAST_SCROLLER_BUBBLE_TAG)
            ) {
                Text(
                    text = sectionLabel,
                    style = ApturaTypography.labelLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = ApturaColors.TextHighEmphasis,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }

        // Stationary 48dp end-edge touch strip: only consumes touches that start on the visible thumb hit-box,
        // letting all other touches pass straight through to the video grid while keeping stationary Y coordinates.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .width(ThumbTouchWidth)
                .fillMaxHeight()
                .testTag(LIBRARY_FAST_SCROLLER_TRACK_TAG)
                .pointerInput(gridState) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!currentThumbVisible) return@awaitEachGesture

                        val thumbTop = currentThumbOffsetY.toFloat()
                        val thumbBottom = thumbTop + thumbTouchHeightPx.toFloat()
                        if (down.position.y < thumbTop || down.position.y > thumbBottom) {
                            // Outside the visible thumb: leave unconsumed so cards/menus underneath receive the touch.
                            return@awaitEachGesture
                        }

                        val listSnapshot = currentVideos
                        if (listSnapshot.isEmpty()) return@awaitEachGesture

                        down.consume()
                        val grabOffsetWithinThumb = down.position.y - thumbTop
                        val initialRange = currentTrackRangePx.toFloat().coerceAtLeast(1f)
                        val initialFraction = (thumbTop / initialRange).coerceIn(0f, 1f)
                        dragFraction = initialFraction
                        val initialIndex = (initialFraction * (listSnapshot.size - 1))
                            .roundToInt()
                            .coerceIn(0, listSnapshot.lastIndex)
                        activeVideoIndex = initialIndex
                        var lastLabel = fastScrollerSectionLabel(listSnapshot[initialIndex].rawItem, currentSortOrder)
                        isDragging = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                                if (change == null || !change.pressed) {
                                    change?.consume()
                                    break
                                }
                                change.consume()
                                val range = currentTrackRangePx.toFloat().coerceAtLeast(1f)
                                val newThumbTop = (change.position.y - grabOffsetWithinThumb).coerceIn(0f, range)
                                val newFraction = (newThumbTop / range).coerceIn(0f, 1f)
                                if (newFraction != dragFraction) {
                                    dragFraction = newFraction
                                    val latestVideos = currentVideos
                                    if (latestVideos.isNotEmpty()) {
                                        val targetIdx = (newFraction * (latestVideos.size - 1))
                                            .roundToInt()
                                            .coerceIn(0, latestVideos.lastIndex)
                                        activeVideoIndex = targetIdx
                                        val nextLabel = fastScrollerSectionLabel(
                                            latestVideos[targetIdx].rawItem,
                                            currentSortOrder
                                        )
                                        if (nextLabel != lastLabel) {
                                            lastLabel = nextLabel
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        val scrollTarget = if (newFraction <= 0.005f) {
                                            0
                                        } else {
                                            currentHeaderCount + targetIdx
                                        }
                                        coroutineScope.launch {
                                            gridState.scrollToItem(scrollTarget)
                                        }
                                    }
                                }
                            }
                        } finally {
                            isDragging = false
                        }
                    }
                }
        ) {
            AnimatedVisibility(
                visible = isThumbVisible || isDragging,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(220)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(x = 0, y = thumbOffsetY) }
            ) {
                Box(
                    contentAlignment = Alignment.CenterEnd,
                    modifier = Modifier
                        .size(width = ThumbTouchWidth, height = ThumbTouchHeight)
                        .padding(end = 4.dp)
                        .testTag(LIBRARY_FAST_SCROLLER_THUMB_TAG)
                ) {
                    val containerColor = if (isDragging) ApturaColors.AccentPrimary else ApturaColors.SurfaceElevated2
                    val chevronColor = if (isDragging) ApturaColors.TextOnAccent else ApturaColors.TextHighEmphasis
                    val borderColor = if (isDragging) ApturaColors.AccentPrimary else ApturaColors.BorderSubtle
                    Surface(
                        shape = CircleShape,
                        color = containerColor,
                        border = BorderStroke(1.dp, borderColor),
                        shadowElevation = if (isDragging) 6.dp else 4.dp,
                        modifier = Modifier.size(ThumbVisualSize)
                    ) {
                        FastScrollChevronGlyph(color = chevronColor)
                    }
                }
            }
        }
    }
}

/** Crisp up/down double-triangle glyph matching Google Photos' fast-scroll handle. */
@Composable
private fun FastScrollChevronGlyph(color: Color) {
    Canvas(modifier = Modifier.size(ThumbVisualSize)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val halfW = 4.5.dp.toPx()
        val triH = 4.dp.toPx()
        val gap = 2.5.dp.toPx()

        val upPath = Path().apply {
            moveTo(cx, cy - gap - triH)
            lineTo(cx - halfW, cy - gap)
            lineTo(cx + halfW, cy - gap)
            close()
        }
        val downPath = Path().apply {
            moveTo(cx, cy + gap + triH)
            lineTo(cx - halfW, cy + gap)
            lineTo(cx + halfW, cy + gap)
            close()
        }
        drawPath(upPath, color = color)
        drawPath(downPath, color = color)
    }
}
