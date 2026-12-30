package org.aptura.player.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.theme.ApturaColors

/**
 * The sizes of the centre transport buttons for a window this wide (R-B09, R-A10): smaller on a narrow split window so
 * the gesture seek zones are not swallowed, but never below the 48 dp touch-target minimum.
 */
internal class TransportSizing(width: Dp) {
    private val narrow = width < 340.dp
    private val compact = width < 480.dp
    val spacing = if (narrow) 6.dp else if (compact) 10.dp else 16.dp
    val play = if (narrow) 52.dp else if (compact) 62.dp else 72.dp
    val playIcon = if (narrow) 28.dp else if (compact) 34.dp else 40.dp
    val seek = if (narrow) 48.dp else if (compact) 48.dp else 52.dp
    val seekIcon = if (narrow) 22.dp else if (compact) 26.dp else 30.dp
    val skip = 48.dp
    val skipIcon = if (narrow) 20.dp else if (compact) 24.dp else 28.dp

    /** The whole row: previous, rewind, play, forward, next, and the gaps between them. */
    val clusterWidth = play + seek * 2 + skip * 2 + spacing * 4
}

/** Previous, back, play or pause, forward, next. */
@Composable
internal fun PlayerTransport(
    uiState: PlayerUiState,
    sizing: TransportSizing,
    onEvent: (PlayerEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(sizing.spacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onEvent(PlayerEvent.SkipPrevious)
            },
            enabled = uiState.hasPrevious,
            modifier = Modifier
                .size(sizing.skip)
                .background(ApturaColors.SurfaceScrim, CircleShape)
        ) {
            Icon(
                imageVector = Icons.Filled.SkipPrevious,
                contentDescription = stringResource(R.string.player_previous_video),
                tint = if (uiState.hasPrevious) ApturaColors.TextHighEmphasis else ApturaColors.TextLowEmphasis.copy(alpha = 0.38f),
                modifier = Modifier.size(sizing.skipIcon)
            )
        }

        IconButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onEvent(PlayerEvent.SeekBy(-uiState.seekStepMs))
            },
            modifier = Modifier
                .size(sizing.seek)
                .background(ApturaColors.SurfaceScrim, CircleShape)
        ) {
            SeekStepIcon(
                forward = false,
                seconds = (uiState.seekStepMs / 1000L).toInt(),
                iconSize = sizing.seekIcon
            )
        }

        IconButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onEvent(PlayerEvent.PlayPause)
            },
            modifier = Modifier
                .size(sizing.play)
                .background(ApturaColors.AccentPrimary, CircleShape)
        ) {
            Icon(
                imageVector = when {
                    uiState.isEnded -> Icons.Filled.Replay
                    uiState.isPlaying -> Icons.Filled.Pause
                    else -> Icons.Filled.PlayArrow
                },
                contentDescription = when {
                    uiState.isEnded -> stringResource(R.string.player_replay)
                    uiState.isPlaying -> stringResource(R.string.common_pause)
                    else -> stringResource(R.string.common_play)
                },
                tint = ApturaColors.TextOnAccent,
                modifier = Modifier.size(sizing.playIcon)
            )
        }

        IconButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onEvent(PlayerEvent.SeekBy(uiState.seekStepMs))
            },
            modifier = Modifier
                .size(sizing.seek)
                .background(ApturaColors.SurfaceScrim, CircleShape)
        ) {
            SeekStepIcon(
                forward = true,
                seconds = (uiState.seekStepMs / 1000L).toInt(),
                iconSize = sizing.seekIcon
            )
        }

        IconButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onEvent(PlayerEvent.SkipNext)
            },
            enabled = uiState.hasNext,
            modifier = Modifier
                .size(sizing.skip)
                .background(ApturaColors.SurfaceScrim, CircleShape)
        ) {
            Icon(
                imageVector = Icons.Filled.SkipNext,
                contentDescription = stringResource(R.string.player_next_video_2),
                tint = if (uiState.hasNext) ApturaColors.TextHighEmphasis else ApturaColors.TextLowEmphasis.copy(alpha = 0.38f),
                modifier = Modifier.size(sizing.skipIcon)
            )
        }
    }
}
