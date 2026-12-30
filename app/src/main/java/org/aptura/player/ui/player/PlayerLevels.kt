package org.aptura.player.ui.player

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import androidx.compose.foundation.layout.only
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.media3.common.Player
import kotlin.math.roundToInt

/**
 * The brightness of this window and the volume of the phone, changed by a swipe, a key or a screen-reader action.
 * All three end here, so the slider in the tools sheet and the level on screen always agree.
 */
@Stable
internal class PlayerLevels(
    private val window: WindowBrightness,
    private val audioManager: AudioManager?,
    private val haptic: HapticFeedback,
    private val player: () -> Player?,
    private val onEvent: (PlayerEvent) -> Unit
) {
    /** The level as state, so the slider follows the swipe and the screen-reader actions too. */
    var brightness by mutableFloatStateOf(window.current())
        private set

    private val maxVolume = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 100
    private var volumeBeforeMute = maxVolume / 2

    private var brightnessUnderFinger = window.current()
    private var reportedBrightness = -1
    private var volumeUnderFinger = 0.5f
    private var appliedStreamVolume = -1
    private var reportedVolume = -1

    fun changeBrightnessTo(level: Float) {
        window.setTo(level)?.let { brightness = it }
    }

    /**
     * One step of the "Increase brightness" and "Decrease brightness" actions (audit A11Y-06): the swipe was the only
     * way to change brightness, which leaves out anyone who cannot make that gesture or who uses a screen reader.
     */
    fun stepBrightness(delta: Float): Boolean {
        val next = window.adjustBy(delta) ?: return false
        brightness = next
        onEvent(PlayerEvent.BrightnessChanged((next * 100).roundToInt()))
        return true
    }

    fun startBrightnessSwipe() {
        brightnessUnderFinger = window.current()
        reportedBrightness = (brightnessUnderFinger * 100f).roundToInt()
    }

    fun swipeBrightness(dragAmount: Float, heightPx: Float) {
        brightnessUnderFinger = (brightnessUnderFinger - dragAmount / sweepOf(heightPx)).coerceIn(0f, 1f)
        val level = window.setTo(brightnessUnderFinger) ?: return
        brightness = level
        val percent = (level * 100f).roundToInt().coerceIn(0, 100)
        if (percent != reportedBrightness) {
            tickBetween(reportedBrightness, percent)
            reportedBrightness = percent
            onEvent(PlayerEvent.BrightnessChanged(percent))
        }
    }

    fun startVolumeSwipe() {
        volumeUnderFinger = readEffectiveVolumeFraction(audioManager, maxVolume, player()?.volume ?: 1f)
        appliedStreamVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
        reportedVolume = (volumeUnderFinger * 100f).roundToInt()
    }

    fun swipeVolume(dragAmount: Float, heightPx: Float) {
        if (audioManager == null || maxVolume <= 0) return
        volumeUnderFinger = (volumeUnderFinger - dragAmount / sweepOf(heightPx)).coerceIn(0f, 1f)
        val target = computeHybridVolumeTarget(volumeUnderFinger, maxVolume)
        if (target.streamVolume != appliedStreamVolume) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target.streamVolume, 0)
            appliedStreamVolume = target.streamVolume
        }
        player()?.volume = target.playerVolume
        if (target.displayPercent != reportedVolume) {
            tickBetween(reportedVolume, target.displayPercent)
            reportedVolume = target.displayPercent
            onEvent(PlayerEvent.VolumeChanged(target.displayPercent))
        }
    }

    fun stepVolume(delta: Int) {
        if (audioManager == null || maxVolume <= 0) return
        player()?.volume = 1f
        val volume = (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) + delta).coerceIn(0, maxVolume)
        setStreamVolume(volume)
    }

    fun toggleMute() {
        if (audioManager == null || maxVolume <= 0) return
        player()?.volume = 1f
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (current > 0) {
            volumeBeforeMute = current
            setStreamVolume(0)
        } else {
            setStreamVolume(volumeBeforeMute.coerceIn(1, maxVolume))
        }
    }

    private fun setStreamVolume(volume: Int) {
        audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onEvent(PlayerEvent.VolumeChanged(volume * 100 / maxVolume))
    }

    /** A tick for every tenth of the range, and at both ends. */
    private fun tickBetween(previous: Int, next: Int) {
        if (previous >= 0 && (next / 10 != previous / 10 || next == 100 || next == 0)) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    private fun sweepOf(heightPx: Float) = (heightPx * WindowBrightness.GESTURE_SWEEP_HEIGHT_FRACTION).coerceAtLeast(120f)
}

/** Starts from the phone's real brightness, and gives it back when the player is left. */
@Composable
internal fun rememberPlayerLevels(player: Player?, onEvent: (PlayerEvent) -> Unit): PlayerLevels {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val activity = context as? Activity
    val currentPlayer by rememberUpdatedState(player)
    val currentOnEvent by rememberUpdatedState(onEvent)
    val windowBrightness = remember(activity) {
        WindowBrightness(activity?.window) { WindowBrightness.systemBrightnessFraction(context) }
    }
    DisposableEffect(windowBrightness) {
        onDispose { windowBrightness.restore() }
    }
    return remember(windowBrightness, haptic) {
        PlayerLevels(
            window = windowBrightness,
            audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager,
            haptic = haptic,
            player = { currentPlayer },
            onEvent = { currentOnEvent(it) }
        )
    }
}
