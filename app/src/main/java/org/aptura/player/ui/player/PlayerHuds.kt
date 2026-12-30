package org.aptura.player.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.theme.ApturaColors

// The audio-only panel's region: clear of the top bar above and of the centred transport cluster below (half of its
// largest button, 36 dp, plus a gap).
private val AUDIO_PANEL_TOP_CLEARANCE = 72.dp
private val AUDIO_PANEL_CLUSTER_CLEARANCE = 44.dp

/** Below this much height the panel is one row instead of a column; the column itself needs about 230 dp. */
private val AUDIO_PANEL_COLUMN_HEIGHT = 250.dp

/**
 * The panel for listening without a picture. It must sit above the gesture layer: the full-screen gesture detector
 * otherwise swallows the touch and "Show video" can never be pressed.
 */
@Composable
internal fun BoxScope.PlayerAudioOnlyPanel(uiState: PlayerUiState, isPipMode: Boolean, onEvent: (PlayerEvent) -> Unit) {
    if (uiState.isAudioOnly && !isPipMode) {
        // The transport cluster is centred on the screen and the top bar sits above, so the panel has its own region
        // between them (the same whether the controls are showing or not, so it never jumps). Centring both on the
        // screen drew the buttons over the artwork and the title. When the region is short (a phone held sideways, a
        // small screen) the panel switches to one row, and if even that does not fit it scrolls rather than overlap.
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.5f)
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(top = AUDIO_PANEL_TOP_CLEARANCE, bottom = AUDIO_PANEL_CLUSTER_CLEARANCE)
        ) {
            val compact = maxHeight < AUDIO_PANEL_COLUMN_HEIGHT
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                AudioOnlyPanel(
                    title = uiState.videoTitle,
                    onShowVideo = {
                        if (!uiState.isLocked) {
                            onEvent(PlayerEvent.SetAudioOnly(false))
                        } else {
                            onEvent(PlayerEvent.ShowLockHint)
                        }
                    },
                    compact = compact
                )
            }
        }
    }
}

/** What a gesture is doing (volume, brightness, seeking), the lock, and the buffering spinner. */
@Composable
internal fun BoxScope.PlayerHuds(uiState: PlayerUiState, isPipMode: Boolean, onEvent: (PlayerEvent) -> Unit) {
    // Volume Indicator (FR-CTRL-005, FR-CTRL-015, FEAT-06)
    val volumeAlignment = if (uiState.swapSwipeGestures) Alignment.CenterStart else Alignment.CenterEnd
    val volumePadding = if (uiState.swapSwipeGestures) Modifier.padding(start = 32.dp) else Modifier.padding(end = 32.dp)
    AnimatedVisibility(
        visible = uiState.volumePercent != null && !isPipMode,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = Modifier
            .align(volumeAlignment)
            .then(volumePadding)
    ) {
        uiState.volumePercent?.let { vol ->
            VerticalLevelGaugeHud(
                valuePercent = vol,
                icon = Icons.AutoMirrored.Filled.VolumeUp,
                label = stringResource(R.string.common_volume)
            )
        }
    }

    // Brightness Indicator (FR-CTRL-005, FR-CTRL-015, FEAT-06)
    val brightnessAlignment = if (uiState.swapSwipeGestures) Alignment.CenterEnd else Alignment.CenterStart
    val brightnessPadding = if (uiState.swapSwipeGestures) Modifier.padding(end = 32.dp) else Modifier.padding(start = 32.dp)
    AnimatedVisibility(
        visible = uiState.brightnessPercent != null && !isPipMode,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = Modifier
            .align(brightnessAlignment)
            .then(brightnessPadding)
    ) {
        uiState.brightnessPercent?.let { bri ->
            VerticalLevelGaugeHud(
                valuePercent = bri,
                icon = Icons.Filled.BrightnessMedium,
                label = stringResource(R.string.common_brightness)
            )
        }
    }

    // Double-Tap Seek Curved Ripple Overlay (FR-CTRL-002)
    AnimatedVisibility(
        visible = uiState.seekDeltaSeconds != null && !isPipMode,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = Modifier
            .align(
                if (uiState.doubleTapSeekSide == SeekTapSide.LEFT || (uiState.seekDeltaSeconds ?: 0) < 0) {
                    Alignment.CenterStart
                } else {
                    Alignment.CenterEnd
                }
            )
            .offset(y = (-72).dp)
            .padding(horizontal = 20.dp)
    ) {
        val delta = uiState.seekDeltaSeconds ?: 0
        val side = uiState.doubleTapSeekSide ?: if (delta < 0) SeekTapSide.LEFT else SeekTapSide.RIGHT
        DoubleTapSeekRippleOverlay(
            seekDeltaSeconds = delta,
            side = side
        )
    }

    // Horizontal Swipe Seek HUD (FR-CTRL-005, FR-CTRL-003)
    AnimatedVisibility(
        visible = uiState.swipeSeekTargetMs != null && !isPipMode,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = Modifier.align(Alignment.Center)
    ) {
        val targetMs = uiState.swipeSeekTargetMs ?: 0L
        val deltaMs = uiState.swipeSeekDeltaMs ?: 0L
        HorizontalSwipeSeekHud(
            targetMs = targetMs,
            durationMs = uiState.durationMs,
            deltaMs = deltaMs
        )
    }

    val effectiveHoldToUnlock = uiState.holdToUnlockEnabled && !uiState.isTouchExplorationActive

    // Lock Mode Touch Guard Hint (FR-CTRL-006)
    AnimatedVisibility(
        visible = uiState.isLockHintVisible && !isPipMode,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = Modifier
            .align(Alignment.Center)
            .padding(24.dp)
    ) {
        LockModeGuardHint(holdToUnlock = effectiveHoldToUnlock)
    }

    // Center Buffering Spinner
    if (uiState.isBuffering && !uiState.isPlaying && !isPipMode) {
        CircularProgressIndicator(
            color = ApturaColors.AccentPrimary,
            strokeWidth = 3.dp,
            modifier = Modifier
                .size(56.dp)
                .align(Alignment.Center)
        )
    }

    // 4. Lock Mode Indicator (When locked)
    if (uiState.isLocked && !isPipMode) {
        LockModeUnlockPill(
            onUnlock = { onEvent(PlayerEvent.ToggleLock) },
            onTapHint = { onEvent(PlayerEvent.ShowLockHint) },
            holdToUnlock = effectiveHoldToUnlock,
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp)
        )
    }
}
