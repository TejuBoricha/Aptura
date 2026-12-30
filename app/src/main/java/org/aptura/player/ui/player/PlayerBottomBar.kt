package org.aptura.player.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.domain.model.PictureAdjustmentState
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.library.MediaFormatters

/** Room for five captioned buttons at the normal text size; a 360 dp phone is the narrowest common one. */
private val BOTTOM_CAPTIONS_MIN_WIDTH = 360.dp

/** The chapter, the seek bar with its times, and the row of buttons under it. */
@Composable
internal fun PlayerBottomBar(
    uiState: PlayerUiState,
    screenWidth: Dp,
    positionProvider: () -> PlayerPositionState,
    previewBitmap: ImageBitmap?,
    onEvent: (PlayerEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, ApturaColors.SurfaceScrim)
                )
            )
            .windowInsetsPadding(WindowInsets.navigationBars)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .keepTouches()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ChapterRow(uiState, onEvent)

            // Scrubber timeline row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayerElapsedTimeText(
                    positionProvider = positionProvider,
                    isScrubbing = uiState.isScrubbing,
                    scrubPositionMs = uiState.scrubPositionMs
                )

                Spacer(modifier = Modifier.width(12.dp))

                PlayerSeekBar(
                    positionProvider = positionProvider,
                    durationMs = uiState.durationMs,
                    isScrubbing = uiState.isScrubbing,
                    scrubPositionMs = uiState.scrubPositionMs,
                    seekStepMs = uiState.seekStepMs,
                    bookmarks = uiState.bookmarks,
                    abRepeat = uiState.abRepeat,
                    chapters = uiState.chapters,
                    onScrubStart = { onEvent(PlayerEvent.ScrubStart(it)) },
                    onScrubMove = { onEvent(PlayerEvent.ScrubMove(it)) },
                    onScrubEnd = { onEvent(PlayerEvent.ScrubEnd) },
                    onSeekRelative = { onEvent(PlayerEvent.SeekBy(it)) },
                    previewBitmap = previewBitmap,
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(12.dp))

                Text(
                    text = MediaFormatters.formatDuration(uiState.durationMs),
                    style = ApturaTypography.labelSmall.copy(
                        fontFeatureSettings = "tnum"
                    ),
                    maxLines = 1,
                    softWrap = false,
                    color = ApturaColors.TextMediumEmphasis
                )
            }

            PlayerActionsRow(uiState, screenWidth, onEvent)
        }
    }
}

@Composable
private fun ChapterRow(uiState: PlayerUiState, onEvent: (PlayerEvent) -> Unit) {
    // Chapter indicator and navigation row (FEAT-10, FR-CTRL-011)
    if (uiState.chapters.isNotEmpty()) {
        val activeChapter = uiState.currentChapter
        Row(
            modifier = Modifier
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // The clickable Surface has a 48 dp touch area around the smaller chip. A long title
            // gives way to the two buttons.
            Surface(
                onClick = { onEvent(PlayerEvent.ShowSheet(PlayerSheet.Chapters)) },
                shape = RoundedCornerShape(12.dp),
                color = ApturaColors.SurfaceElevated2.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, ApturaColors.BorderSubtle),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .testTag("CurrentChapterChip")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.List,
                        contentDescription = null,
                        tint = ApturaColors.AccentPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = activeChapter?.title ?: stringResource(R.string.player_chapters),
                        style = ApturaTypography.labelSmall,
                        color = ApturaColors.TextHighEmphasis,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Filled.ChevronRight,
                        contentDescription = stringResource(R.string.player_open_chapters),
                        tint = ApturaColors.TextMediumEmphasis,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onEvent(PlayerEvent.PreviousChapter) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("PreviousChapterButton")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipPrevious,
                        contentDescription = stringResource(R.string.player_previous_chapter),
                        tint = ApturaColors.TextMediumEmphasis,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(
                    onClick = { onEvent(PlayerEvent.NextChapter) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("NextChapterButton")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = stringResource(R.string.player_next_chapter),
                        tint = ApturaColors.TextMediumEmphasis,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerActionsRow(uiState: PlayerUiState, screenWidth: Dp, onEvent: (PlayerEvent) -> Unit) {
    // Bottom Actions Row (Lock, Subs, Audio, Play mode, Tools)
    val showCaptions = playerCaptionsFit(screenWidth, LocalDensity.current.fontScale, BOTTOM_CAPTIONS_MIN_WIDTH)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CaptionedIconButton(
            icon = Icons.Filled.LockOpen,
            description = stringResource(R.string.player_lock_controls),
            caption = stringResource(R.string.player_lock),
            showCaption = showCaptions,
            tint = ApturaColors.TextMediumEmphasis,
            onClick = { onEvent(PlayerEvent.ToggleLock) }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(if (showCaptions) 2.dp else 8.dp)) {
            CaptionedIconButton(
                icon = Icons.Filled.Subtitles,
                description = stringResource(R.string.common_subtitles),
                caption = stringResource(R.string.common_subtitles),
                showCaption = showCaptions,
                tint = if (uiState.selectedSubtitleTrackIndex != null) ApturaColors.AccentPrimary else ApturaColors.TextMediumEmphasis,
                onClick = { onEvent(PlayerEvent.ShowSheet(PlayerSheet.Subtitle)) }
            )

            CaptionedIconButton(
                icon = Icons.Filled.Audiotrack,
                description = stringResource(R.string.player_audio_track),
                caption = stringResource(R.string.common_audio),
                showCaption = showCaptions,
                tint = ApturaColors.TextMediumEmphasis,
                onClick = { onEvent(PlayerEvent.ShowSheet(PlayerSheet.Audio)) }
            )

            CaptionedIconButton(
                icon = when (uiState.playMode) {
                    PlayMode.REPEAT_ONE -> Icons.Filled.RepeatOne
                    PlayMode.REPEAT_ALL -> Icons.Filled.Repeat
                    PlayMode.SHUFFLE -> Icons.Filled.Shuffle
                    PlayMode.NORMAL -> Icons.AutoMirrored.Filled.ArrowForward // not the Play triangle beside it
                },
                description = stringResource(R.string.player_play_mode, when (uiState.playMode) {
                    PlayMode.NORMAL -> stringResource(R.string.player_play_in_order)
                    PlayMode.REPEAT_ONE -> stringResource(R.string.player_repeat_this_video)
                    PlayMode.REPEAT_ALL -> stringResource(R.string.player_repeat_all_2)
                    PlayMode.SHUFFLE -> stringResource(R.string.player_mode_shuffle)
                }),
                caption = playModeCaption(uiState.playMode),
                showCaption = showCaptions,
                tint = if (uiState.playMode != PlayMode.NORMAL) ApturaColors.AccentPrimary else ApturaColors.TextLowEmphasis,
                onClick = { onEvent(PlayerEvent.NextPlayMode) }
            )

            val isToolsActive = uiState.subtitleDelayMs != 0L ||
                uiState.audioDelayMs != 0L ||
                uiState.sleepTimerEndsAtElapsedRealtime != null ||
                uiState.sleepTimerExpired ||
                uiState.sleepAtEndOfVideo ||
                uiState.abRepeat.pointA != null ||
                uiState.pictureAdjustment != PictureAdjustmentState() ||
                uiState.isAudioOnly ||
                uiState.isStatsOverlayVisible
            CaptionedIconButton(
                icon = Icons.Filled.Tune,
                description = stringResource(R.string.player_playback_tools),
                caption = stringResource(R.string.common_tools),
                showCaption = showCaptions,
                tint = if (isToolsActive) ApturaColors.AccentPrimary else ApturaColors.TextMediumEmphasis,
                onClick = { onEvent(PlayerEvent.ShowSheet(PlayerSheet.Advanced)) }
            )
        }
    }
}
