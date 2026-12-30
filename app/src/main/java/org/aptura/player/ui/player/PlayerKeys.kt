package org.aptura.player.ui.player

import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.key.key

/** What each key does. Reads the state when the key is pressed, so a key never acts on an old one. */
@Composable
internal fun rememberPlayerKeyActions(
    uiState: PlayerUiState,
    levels: PlayerLevels,
    onEvent: (PlayerEvent) -> Unit
): PlayerKeyActions {
    val state by rememberUpdatedState(uiState)
    val send by rememberUpdatedState(onEvent)
    return remember(levels) {
        fun seekTo(positionMs: Long) {
            send(PlayerEvent.ScrubStart(positionMs))
            send(PlayerEvent.ScrubEnd)
        }
        PlayerKeyActions(
            onPlayPause = { send(PlayerEvent.PlayPause) },
            onPlay = { if (!state.isPlaying) send(PlayerEvent.PlayPause) },
            onPause = { if (state.isPlaying) send(PlayerEvent.PlayPause) },
            onSeekRelative = { send(PlayerEvent.SeekBy(it)) },
            onSeekToFraction = { fraction ->
                val durationMs = state.durationMs
                if (durationMs > 0) seekTo((durationMs * fraction).toLong().coerceIn(0L, durationMs))
            },
            onSeekToStart = { seekTo(0L) },
            onStepVolume = levels::stepVolume,
            onToggleMute = levels::toggleMute,
            onToggleResizeMode = { send(PlayerEvent.NextResizeMode) },
            onToggleSubtitles = {
                if (state.subtitleTracks.isNotEmpty()) {
                    send(PlayerEvent.SelectSubtitleTrack(if (state.selectedSubtitleTrackIndex != null) null else 0))
                }
            },
            onSkipNext = { send(PlayerEvent.SkipNext) },
            onSkipPrevious = { send(PlayerEvent.SkipPrevious) },
            onNextChapter = { send(PlayerEvent.NextChapter) },
            onPreviousChapter = { send(PlayerEvent.PreviousChapter) },
            onDismissActiveSheet = {
                val wasOpen = state.isAnySheetVisible
                if (wasOpen) send(PlayerEvent.ShowSheet(null))
                wasOpen
            },
            onBack = { send(PlayerEvent.Back) },
            onTriggerLockHint = { send(PlayerEvent.ShowLockHint) }
        )
    }
}
