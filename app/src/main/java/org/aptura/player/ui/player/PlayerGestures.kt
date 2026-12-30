package org.aptura.player.ui.player

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.aptura.player.R
import org.aptura.player.core.platform.AppText

/** One step of the screen-reader brightness actions: a tenth of the range, so ten steps cross it. */
private const val BRIGHTNESS_ACTION_STEP = 0.1f

/** A tap this soon after a long press is the end of that press, not a tap of its own. */
private const val TAP_AFTER_LONG_PRESS_MS = 350L

/**
 * Every gesture on the video: a tap shows the controls, a double tap seeks, holding plays at double speed, swiping
 * sideways seeks, swiping up and down changes brightness and volume, and two fingers play or pause.
 */
@Composable
internal fun PlayerGestureLayer(
    uiState: PlayerUiState,
    levels: PlayerLevels,
    onFastForwardChanged: (Boolean) -> Unit,
    onEvent: (PlayerEvent) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val state by rememberUpdatedState(uiState)
    val send by rememberUpdatedState(onEvent)
    val currentOnFastForwardChanged by rememberUpdatedState(onFastForwardChanged)
    var swipeDistancePx by remember { mutableFloatStateOf(0f) }
    var longPressReleasedAtMs by remember { mutableLongStateOf(0L) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // The video area is raw touch handling, which a screen reader cannot see. Without this, once the controls
            // hid a TalkBack user had nothing to focus and no way to bring them back (audit A11Y-01). One labelled
            // action: double-tap shows or hides the controls, the same as a tap does for everyone else.
            .semantics {
                contentDescription = AppText.get(R.string.common_video)
                onClick(label = if (uiState.isControlsVisible) AppText.get(R.string.player_hide_playback_controls) else AppText.get(R.string.player_show_playback_controls)) {
                    onEvent(PlayerEvent.ToggleControls)
                    true
                }
                // Lock mode turns the brightness swipe off, so it turns these off too.
                if (!uiState.isLocked && uiState.brightnessGestureEnabled) {
                    customActions = listOf(
                        CustomAccessibilityAction(AppText.get(R.string.player_increase_brightness)) { levels.stepBrightness(BRIGHTNESS_ACTION_STEP) },
                        CustomAccessibilityAction(AppText.get(R.string.player_decrease_brightness)) { levels.stepBrightness(-BRIGHTNESS_ACTION_STEP) }
                    )
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var twoFingerDetected = false
                    val startTime = SystemClock.uptimeMillis()
                    var movedPastSlop = false
                    val touchSlop = viewConfiguration.touchSlop
                    val initialPositions = mutableMapOf<PointerId, Offset>()
                    initialPositions[down.id] = down.position

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        if (event.changes.size >= 2) {
                            twoFingerDetected = true
                        }
                        for (change in event.changes) {
                            val initial = initialPositions.getOrPut(change.id) { change.position }
                            if ((change.position - initial).getDistance() > touchSlop * 2) {
                                movedPastSlop = true
                            }
                            if (twoFingerDetected) {
                                change.consume()
                            }
                        }
                        val allUp = event.changes.all { !it.pressed }
                        if (allUp) {
                            val elapsed = SystemClock.uptimeMillis() - startTime
                            if (twoFingerDetected && !movedPastSlop && elapsed < 500L && !state.isLocked) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                send(PlayerEvent.PlayPause)
                            }
                            break
                        }
                    }
                }
            }
            .pointerInput(uiState.isLocked, uiState.swipeToSeekEnabled) {
                if (!uiState.isLocked && uiState.swipeToSeekEnabled) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            if (state.durationMs > 0L) {
                                swipeDistancePx = 0f
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                send(PlayerEvent.SwipeSeekStart)
                            }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            if (state.durationMs > 0L) {
                                change.consume()
                                swipeDistancePx += dragAmount
                                val msPerPixel = (state.durationMs.toFloat() / 1500f).coerceIn(50f, 500f)
                                send(PlayerEvent.SwipeSeekMove((swipeDistancePx * msPerPixel).toLong()))
                            }
                        },
                        onDragEnd = {
                            if (state.durationMs > 0L) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                send(PlayerEvent.SwipeSeekCommit)
                            }
                        },
                        onDragCancel = {
                            if (state.durationMs > 0L) send(PlayerEvent.SwipeSeekCancel)
                        }
                    )
                }
            }
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            for (side in listOf(SeekTapSide.LEFT, SeekTapSide.RIGHT)) {
                GestureHalf(
                    side = side,
                    uiState = uiState,
                    levels = levels,
                    justLongPressed = { SystemClock.uptimeMillis() - longPressReleasedAtMs < TAP_AFTER_LONG_PRESS_MS },
                    onHoldSpeedChanged = { active ->
                        if (!active) longPressReleasedAtMs = SystemClock.uptimeMillis()
                        currentOnFastForwardChanged(active)
                        send(if (active) PlayerEvent.StartHoldSpeed else PlayerEvent.EndHoldSpeed)
                    },
                    onEvent = { send(it) },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
        }
    }
}

/** The left half rewinds and changes the brightness, the right half goes forward and changes the volume; swiping can be swapped. */
@Composable
private fun GestureHalf(
    side: SeekTapSide,
    uiState: PlayerUiState,
    levels: PlayerLevels,
    justLongPressed: () -> Boolean,
    onHoldSpeedChanged: (Boolean) -> Unit,
    onEvent: (PlayerEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val state by rememberUpdatedState(uiState)
    val send by rememberUpdatedState(onEvent)
    val currentJustLongPressed by rememberUpdatedState(justLongPressed)
    val currentOnHoldSpeedChanged by rememberUpdatedState(onHoldSpeedChanged)
    var heightPx by remember { mutableFloatStateOf(1000f) }

    fun seekOneStep() {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        send(PlayerEvent.SeekBy(if (side == SeekTapSide.LEFT) -state.seekStepMs else state.seekStepMs, side))
    }

    fun showLockHint() {
        send(PlayerEvent.ShowLockHint)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    Box(
        modifier = modifier
            .onSizeChanged { heightPx = it.height.toFloat().coerceAtLeast(200f) }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        val isSeekingHere = state.doubleTapToSeekEnabled && state.seekDeltaSeconds != null &&
                            state.doubleTapSeekSide == side
                        when {
                            currentJustLongPressed() -> Unit
                            state.isLocked -> showLockHint()
                            isSeekingHere -> seekOneStep()
                            else -> send(PlayerEvent.ToggleControls)
                        }
                    },
                    onDoubleTap = {
                        when {
                            state.isLocked -> showLockHint()
                            state.doubleTapToSeekEnabled -> seekOneStep()
                            else -> send(PlayerEvent.ToggleControls)
                        }
                    },
                    onPress = {
                        var longPressActive = false
                        val job = coroutineScope.launch {
                            delay(400L)
                            if (!state.isLocked && state.isPlaying && state.holdFor2xSpeedEnabled && state.playbackSpeed < 2.0f) {
                                longPressActive = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentOnHoldSpeedChanged(true)
                            }
                        }
                        try {
                            tryAwaitRelease()
                        } finally {
                            job.cancel()
                            if (longPressActive) currentOnHoldSpeedChanged(false)
                        }
                    }
                )
            }
            .pointerInput(levels, uiState.isLocked, uiState.swapSwipeGestures, uiState.brightnessGestureEnabled, uiState.volumeGestureEnabled) {
                val isBrightness = (side == SeekTapSide.LEFT) != uiState.swapSwipeGestures
                val isEnabled = if (isBrightness) uiState.brightnessGestureEnabled else uiState.volumeGestureEnabled
                if (!uiState.isLocked && isEnabled) {
                    detectVerticalDragsAwayFromEdges(
                        onDragStart = { if (isBrightness) levels.startBrightnessSwipe() else levels.startVolumeSwipe() },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            if (isBrightness) levels.swipeBrightness(dragAmount, heightPx) else levels.swipeVolume(dragAmount, heightPx)
                        }
                    )
                }
            }
    )
}
