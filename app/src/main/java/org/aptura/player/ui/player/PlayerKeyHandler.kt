package org.aptura.player.ui.player

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/**
 * Encapsulates player keyboard and D-pad action callbacks (audit A11Y-02).
 */
data class PlayerKeyActions(
    val onPlayPause: () -> Unit,
    val onPlay: () -> Unit = onPlayPause,
    val onPause: () -> Unit = onPlayPause,
    val onSeekRelative: (Long) -> Unit,
    val onSeekToFraction: (Float) -> Unit = {},
    val onSeekToStart: () -> Unit = {},
    val onStepVolume: (Int) -> Unit,
    val onToggleMute: () -> Unit,
    val onToggleResizeMode: () -> Unit,
    val onToggleSubtitles: () -> Unit = {},
    val onSkipNext: () -> Unit = {},
    val onSkipPrevious: () -> Unit = {},
    val onNextChapter: () -> Unit = {},
    val onPreviousChapter: () -> Unit = {},
    val onDismissActiveSheet: () -> Boolean,
    val onBack: () -> Unit,
    val onTriggerLockHint: () -> Unit = {}
)

/**
 * Whether this key is for moving between the player's buttons instead of for the video (launch audit IMP-07). Tab goes
 * to the buttons, and from then on the arrows move between them; otherwise the arrows seek and change the volume.
 */
fun movesBetweenControls(
    event: KeyEvent,
    isControlFocused: Boolean,
    isLocked: Boolean,
    isAnySheetVisible: Boolean
): Boolean {
    if (event.type != KeyEventType.KeyDown || isLocked || isAnySheetVisible) return false
    return when (event.key) {
        Key.Tab -> true
        Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown -> isControlFocused
        else -> false
    }
}

/**
 * Handles hardware keyboard, D-pad, and Chromebook key events for the player (audit A11Y-02).
 *
 * Supported Mappings:
 * - Space, Enter, NumPadEnter, DpadCenter, K, MediaPlayPause: Play / Pause
 * - Left arrow, DpadLeft, MediaRewind, J: Seek backward by [seekStepMs]
 * - Right arrow, DpadRight, MediaFastForward, L: Seek forward by [seekStepMs]
 * - Tab: to the buttons on screen; the arrows then move between them ([movesBetweenControls])
 * - Up arrow, DpadUp: Volume up
 * - Down arrow, DpadDown: Volume down
 * - M, VolumeMute: Mute / unmute
 * - F: Toggle aspect ratio / resize mode
 * - C: Toggle subtitles on / off
 * - N, MediaNext: Skip next
 * - P, MediaPrevious: Skip previous
 * - 0..9, NumPad0..NumPad9: Seek to 0%..90% of duration
 * - Home: Seek to start (0 ms)
 * - Escape, Back: Dismiss active sheet or navigate back
 *
 * When [isLocked] is true, key events trigger the lock hint instead.
 * When an active sheet is showing ([isAnySheetVisible] is true), alphanumeric keys are ignored
 * to prevent fighting with text input fields (e.g. search, timing, bookmark notes).
 *
 * @return True if the key event was consumed, false otherwise.
 */
fun handlePlayerKeyEvent(
    event: KeyEvent,
    isLocked: Boolean,
    isAnySheetVisible: Boolean,
    seekStepMs: Long = 10_000L,
    actions: PlayerKeyActions
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false

    // Lock mode: show lock hint and swallow interactive media keys, while allowing hardware volume and focus traversal keys through
    if (isLocked) {
        val isPassthrough = event.key == Key.Back ||
            event.key == Key.Escape ||
            event.key == Key.VolumeUp ||
            event.key == Key.VolumeDown ||
            event.key == Key.VolumeMute ||
            event.key == Key.Tab ||
            event.key == Key.DirectionUp ||
            event.key == Key.DirectionDown ||
            event.key == Key.DirectionLeft ||
            event.key == Key.DirectionRight ||
            event.key == Key.DirectionCenter ||
            event.key == Key.Enter ||
            event.key == Key.NumPadEnter
        if (!isPassthrough) {
            actions.onTriggerLockHint()
            return true
        }
        return false
    }

    // Escape / Back key: dismiss active sheet first, or navigate back
    if (event.key == Key.Escape || event.key == Key.Back) {
        if (actions.onDismissActiveSheet()) {
            return true
        }
        actions.onBack()
        return true
    }

    // When an active sheet is open, do not steal alphanumeric typing
    if (isAnySheetVisible) {
        return false
    }

    val stepMs = seekStepMs.coerceAtLeast(5000L)

    return when (event.key) {
        Key.Spacebar, Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.MediaPlayPause, Key.K -> {
            actions.onPlayPause()
            true
        }
        Key.MediaPlay -> {
            actions.onPlay()
            true
        }
        Key.MediaPause, Key.MediaStop -> {
            actions.onPause()
            true
        }
        Key.DirectionLeft, Key.MediaRewind, Key.J -> {
            actions.onSeekRelative(-stepMs)
            true
        }
        Key.DirectionRight, Key.MediaFastForward, Key.L -> {
            actions.onSeekRelative(stepMs)
            true
        }
        Key.DirectionUp -> {
            actions.onStepVolume(1)
            true
        }
        Key.DirectionDown -> {
            actions.onStepVolume(-1)
            true
        }
        Key.M, Key.VolumeMute -> {
            actions.onToggleMute()
            true
        }
        Key.F -> {
            actions.onToggleResizeMode()
            true
        }
        Key.C -> {
            actions.onToggleSubtitles()
            true
        }
        Key.N, Key.MediaNext -> {
            actions.onSkipNext()
            true
        }
        Key.P, Key.MediaPrevious -> {
            actions.onSkipPrevious()
            true
        }
        Key.PageDown -> {
            actions.onNextChapter()
            true
        }
        Key.PageUp -> {
            actions.onPreviousChapter()
            true
        }
        Key.MoveHome -> {
            actions.onSeekToStart()
            true
        }
        Key.Zero, Key.NumPad0 -> { actions.onSeekToFraction(0.0f); true }
        Key.One, Key.NumPad1 -> { actions.onSeekToFraction(0.1f); true }
        Key.Two, Key.NumPad2 -> { actions.onSeekToFraction(0.2f); true }
        Key.Three, Key.NumPad3 -> { actions.onSeekToFraction(0.3f); true }
        Key.Four, Key.NumPad4 -> { actions.onSeekToFraction(0.4f); true }
        Key.Five, Key.NumPad5 -> { actions.onSeekToFraction(0.5f); true }
        Key.Six, Key.NumPad6 -> { actions.onSeekToFraction(0.6f); true }
        Key.Seven, Key.NumPad7 -> { actions.onSeekToFraction(0.7f); true }
        Key.Eight, Key.NumPad8 -> { actions.onSeekToFraction(0.8f); true }
        Key.Nine, Key.NumPad9 -> { actions.onSeekToFraction(0.9f); true }
        else -> false
    }
}
