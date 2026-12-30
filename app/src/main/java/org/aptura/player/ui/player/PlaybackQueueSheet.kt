@file:androidx.annotation.OptIn(
    androidx.media3.common.util.UnstableApi::class
)
@file:kotlin.OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class
)

package org.aptura.player.ui.player

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.border
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aptura.player.R
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.bottomSheetScrollInterceptor
import org.aptura.player.ui.library.MediaFormatters

/**
 * Interactive Playback Queue Bottom Sheet (SCR-010f, FR-CTRL-001, FR-CTRL-017).
 * Features live queue inspection, active item highlight, tap-to-jump,
 * reorder handles, swipe-to-remove, and play mode switcher.
 */
@Composable
fun PlaybackQueueSheet(
    queueItems: List<DomainMediaItem>,
    currentIndex: Int,
    playMode: PlayMode,
    onDismiss: () -> Unit,
    onJumpToItem: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onTogglePlayMode: () -> Unit,
    onUndoClearQueue: () -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ApturaColors.SurfaceElevated2,
        scrimColor = ApturaColors.SurfaceScrim,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        PlaybackQueueContent(
            queueItems = queueItems,
            currentIndex = currentIndex,
            playMode = playMode,
            onJumpToItem = onJumpToItem,
            onMoveItem = onMoveItem,
            onRemoveItem = onRemoveItem,
            onClearQueue = onClearQueue,
            onTogglePlayMode = onTogglePlayMode,
            onUndoClearQueue = onUndoClearQueue
        )
    }
}

/**
 * Pure composable content for PlaybackQueueSheet.
 */
@Composable
fun PlaybackQueueContent(
    queueItems: List<DomainMediaItem>,
    currentIndex: Int,
    playMode: PlayMode,
    onJumpToItem: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onTogglePlayMode: () -> Unit,
    onUndoClearQueue: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    var clearedCount by rememberSaveable { mutableIntStateOf(0) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
            // Header Row: Queue Title + Count + PlayMode Chip + Clear Button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(ApturaColors.AccentSubtle),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = stringResource(R.string.common_queue),
                            tint = ApturaColors.AccentPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.common_queue),
                        color = ApturaColors.TextHighEmphasis,
                        style = ApturaTypography.titleLarge.copy(fontSize = 18.sp),
                        modifier = Modifier.semantics { heading() }
                    )
                    Surface(
                        color = ApturaColors.SurfaceElevated3,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ApturaColors.BorderSubtle)
                    ) {
                        Text(
                            text = "${queueItems.size}",
                            color = ApturaColors.AccentPrimary,
                            style = ApturaTypography.labelSmall.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum"
                            ),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // PlayMode Chip (SCR-010f)
                    val modeIcon: ImageVector = when (playMode) {
                        PlayMode.NORMAL -> Icons.AutoMirrored.Filled.ArrowForward
                        PlayMode.REPEAT_ALL -> Icons.Default.Repeat
                        PlayMode.REPEAT_ONE -> Icons.Default.RepeatOne
                        PlayMode.SHUFFLE -> Icons.Default.Shuffle
                    }
                    val modeLabel = when (playMode) {
                        PlayMode.NORMAL -> stringResource(R.string.common_play_all)
                        PlayMode.REPEAT_ALL -> stringResource(R.string.player_repeat_all)
                        PlayMode.REPEAT_ONE -> stringResource(R.string.player_repeat_one)
                        PlayMode.SHUFFLE -> stringResource(R.string.common_shuffle)
                    }

                    FilterChip(
                        selected = playMode != PlayMode.NORMAL,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onTogglePlayMode()
                        },
                        label = {
                            Text(
                                text = modeLabel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = modeIcon,
                                contentDescription = modeLabel,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = ApturaColors.SurfaceElevated3,
                            labelColor = ApturaColors.TextMediumEmphasis,
                            iconColor = ApturaColors.TextMediumEmphasis,
                            selectedContainerColor = ApturaColors.AccentSubtle,
                            selectedLabelColor = ApturaColors.AccentPrimary,
                            selectedLeadingIconColor = ApturaColors.AccentPrimary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = playMode != PlayMode.NORMAL,
                            borderColor = ApturaColors.BorderSubtle,
                            selectedBorderColor = ApturaColors.AccentPrimary
                        )
                    )

                    if (queueItems.size > 1) {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                clearedCount = (queueItems.size - 1).coerceAtLeast(1)
                                onClearQueue()
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = stringResource(R.string.player_clear_queue),
                                tint = ApturaColors.TextMediumEmphasis,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                color = ApturaColors.BorderSubtle,
                thickness = 1.dp,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            AnimatedVisibility(visible = clearedCount > 0) {
                Surface(
                    color = ApturaColors.SurfaceElevated3,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ApturaColors.BorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = pluralStringResource(R.plurals.player_cleared_from_queue, clearedCount, clearedCount),
                            color = ApturaColors.TextHighEmphasis,
                            style = ApturaTypography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                clearedCount = 0
                                onUndoClearQueue()
                            }
                        ) {
                            Text(
                                text = stringResource(R.string.common_undo),
                                color = ApturaColors.AccentPrimary,
                                style = ApturaTypography.labelLarge
                            )
                        }
                    }
                }
            }

            // Queue Items List
            if (queueItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.player_queue_is_empty),
                        color = ApturaColors.TextMediumEmphasis,
                        fontSize = 14.sp
                    )
                }
            } else {
                val listState = rememberLazyListState()
                LaunchedEffect(currentIndex) {
                    if (currentIndex in queueItems.indices) {
                        listState.animateScrollToItem(currentIndex)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 380.dp)
                        .bottomSheetScrollInterceptor(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val hasUniqueUris = queueItems.map { it.uri }.distinct().size == queueItems.size
                    itemsIndexed(
                        items = queueItems,
                        key = { index, item -> if (hasUniqueUris) item.uri else "${item.uri}_$index" },
                        contentType = { _, _ -> "queue_item" }
                    ) { index, item ->
                        val isPlaying = (index == currentIndex)
                        QueueItemRow(
                            index = index,
                            item = item,
                            isPlaying = isPlaying,
                            canMoveUp = index > 0 && playMode != PlayMode.SHUFFLE,
                            canMoveDown = index < queueItems.size - 1 && playMode != PlayMode.SHUFFLE,
                            canRemove = queueItems.size > 1,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onJumpToItem(index)
                            },
                            onMoveUp = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onMoveItem(index, index - 1)
                            },
                            onMoveDown = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onMoveItem(index, index + 1)
                            },
                            onRemove = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onRemoveItem(index)
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

@Composable
private fun QueueItemRow(
    index: Int,
    item: DomainMediaItem,
    isPlaying: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    canRemove: Boolean,
    onClick: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    val backgroundColor by animateColorAsState(
        targetValue = if (isPlaying) ApturaColors.SurfaceElevated3 else ApturaColors.SurfaceElevated1,
        label = "queue_row_bg"
    )
    val borderColor = if (isPlaying) ApturaColors.AccentPrimary else ApturaColors.BorderSubtle
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isCompact = screenWidthDp < 400

    Surface(
        color = backgroundColor,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isCompact) 4.dp else 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isCompact) 2.dp else 6.dp)
        ) {
            // Main clickable item target (plays/jumps to item)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.player_play, item.title),
                        onClick = onClick
                    )
                    .padding(horizontal = if (isCompact) 2.dp else 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 10.dp)
            ) {
                // Index or Playing Icon Indicator
                if (isPlaying) {
                    Box(
                        modifier = Modifier
                            .size(if (isCompact) 24.dp else 28.dp)
                            .clip(CircleShape)
                            .background(ApturaColors.AccentSubtle),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Equalizer,
                            contentDescription = stringResource(R.string.player_now_playing),
                            tint = ApturaColors.AccentPrimary,
                            modifier = Modifier.size(if (isCompact) 14.dp else 16.dp)
                        )
                    }
                } else {
                    Text(
                        text = "${index + 1}",
                        color = ApturaColors.TextLowEmphasis,
                        style = ApturaTypography.bodySmall.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum"
                        ),
                        modifier = Modifier.width(if (isCompact) 20.dp else 28.dp)
                    )
                }

                // The video's own frame: a column of identical file glyphs gave no way to recognise an episode at a glance.
                Box(
                    modifier = Modifier
                        .width(if (isCompact) 54.dp else 72.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(ApturaColors.SurfaceElevated3)
                        .border(
                            1.dp,
                            if (isPlaying) ApturaColors.AccentPrimary else ApturaColors.BorderSubtle,
                            RoundedCornerShape(8.dp)
                        )
                ) {
                    org.aptura.player.ui.library.VideoThumbnail(
                        uri = item.uri,
                        dateModifiedSec = item.dateModifiedSec,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Video Title & Duration
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = MediaFormatters.cleanTitle(item.title),
                            color = if (isPlaying) ApturaColors.AccentPrimary else ApturaColors.TextHighEmphasis,
                            fontSize = 14.sp,
                            fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isPlaying) {
                            Surface(
                                color = ApturaColors.AccentPrimary,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.player_now),
                                    color = ApturaColors.TextOnAccent,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    if (item.durationMs > 0L) {
                        Text(
                            text = MediaFormatters.formatDuration(item.durationMs),
                            color = ApturaColors.TextMediumEmphasis,
                            style = ApturaTypography.bodySmall.copy(
                                fontSize = 12.sp,
                                fontFeatureSettings = "tnum"
                            )
                        )
                    }
                }
            }

            // Reorder & Remove Actions
            val cleanTitle = MediaFormatters.cleanTitle(item.title)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                if (canMoveUp) {
                    IconButton(
                        onClick = onMoveUp,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.player_move_up, cleanTitle),
                            tint = ApturaColors.TextMediumEmphasis,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                if (canMoveDown) {
                    IconButton(
                        onClick = onMoveDown,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.player_move_down, cleanTitle),
                            tint = ApturaColors.TextMediumEmphasis,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                if (canRemove) {
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.player_remove_from_queue, cleanTitle),
                            tint = ApturaColors.TextMediumEmphasis,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
