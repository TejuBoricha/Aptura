package org.aptura.player.ui.player

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import kotlinx.coroutines.delay
import org.aptura.player.R
import org.aptura.player.core.platform.AppText

/** Shows the system bars with the controls, and keeps the screen on while a picture plays. */
@Composable
internal fun PlayerWindowEffects(uiState: PlayerUiState, isPipMode: Boolean) {
    val activity = LocalActivity.current
    LaunchedEffect(activity, uiState.isControlsVisible, isPipMode) {
        val window = activity?.window ?: return@LaunchedEffect
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (uiState.isControlsVisible && !isPipMode) {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(activity) {
        onDispose {
            activity?.window?.let {
                WindowCompat.getInsetsController(it, it.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Keep screen awake while actively playing video (P-16, spec/10:92, PLY-19)
    val keepScreenOn = uiState.isPlaying && !uiState.isAudioOnly
    DisposableEffect(activity, keepScreenOn) {
        val window = activity?.window
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

/** The viewer's choice of orientation for this screen: [onToggle] goes through automatic, landscape and portrait. */
@Stable
internal class PlayerOrientation(val isLocked: Boolean, val message: String?, val onToggle: () -> Unit)

@Composable
internal fun rememberPlayerOrientation(player: Player?, matchVideo: Boolean, supported: Boolean): PlayerOrientation {
    val activity = LocalActivity.current
    val haptic = LocalHapticFeedback.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var mode by rememberSaveable { mutableIntStateOf(0) } // 0: Auto, 1: Landscape, 2: Portrait
    var message by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(message) {
        if (message != null) {
            delay(1800L)
            message = null
        }
    }

    DisposableEffect(activity, supported) {
        onDispose {
            if (supported) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    var observedVideoSize by remember(player) {
        mutableStateOf(player?.videoSize ?: VideoSize.UNKNOWN)
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                observedVideoSize = videoSize
            }
        }
        player?.addListener(listener)
        onDispose {
            player?.removeListener(listener)
        }
    }

    val videoWidth = observedVideoSize.width
    val videoHeight = observedVideoSize.height

    // The one place that asks the system for an orientation: the viewer's lock, or Match video (FEAT-06, FR-CTRL-008).
    // It covers a lock restored with the saved state, because leaving the composition above releases the request: without
    // this, a lock still showed as on, but did nothing, after the screen was recreated or a foldable was opened and closed.
    LaunchedEffect(activity, mode, matchVideo, videoWidth, videoHeight, supported) {
        if (supported) {
            activity?.requestedOrientation =
                playerOrientationRequest(mode, matchVideo, videoWidth, videoHeight)
        }
    }

    return PlayerOrientation(
        isLocked = mode != 0,
        message = message,
        onToggle = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            mode = when (mode) {
                0 -> if (isLandscape) 2 else 1
                1 -> if (isLandscape) 0 else 2
                else -> if (isLandscape) 1 else 0
            }
            // The effect that follows the mode makes the request; this only names it.
            message = when (mode) {
                1 -> AppText.get(R.string.player_landscape_locked)
                2 -> AppText.get(R.string.player_portrait_locked)
                else -> when (playerOrientationRequest(0, matchVideo, videoWidth, videoHeight)) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> AppText.get(R.string.player_auto_landscape)
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT -> AppText.get(R.string.player_auto_portrait)
                    else -> AppText.get(R.string.player_auto_rotate)
                }
            }
        }
    )
}
