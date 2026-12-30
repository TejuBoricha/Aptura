package org.aptura.player.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import org.aptura.player.core.platform.DeviceCapabilities
import org.aptura.player.domain.model.PlaybackStatsInfo

// Where the stats panel and the transport buttons go when both do not fit side by side.
/** Where the transport buttons sit from the left edge while the stats panel is open on a short window. */
private val STATS_DOCK_CLUSTER_MARGIN = 24.dp

/** The seek bar and the bottom row of buttons (two 48 dp rows and their padding), which the stats panel must stay above. */
private val STATS_BOTTOM_CLEARANCE = 120.dp

private val STATS_MIN_DOCKED_WIDTH = 240.dp
private val STATS_END_MARGIN = 16.dp

/** The breathing room kept between the stats panel and the transport buttons. */
private val STATS_CLUSTER_GAP = 12.dp

/**
 * The player (SCR-010): the video, the gestures on it, and everything drawn over it.
 *
 * It shows [uiState] and reports what the viewer does through [onEvent]; it changes nothing about playback itself.
 * The position and the statistics change several times a second, so they come through providers that only the parts
 * that draw them read.
 */
@Composable
fun PlayerScreen(
    uiState: PlayerUiState,
    player: Player?,
    onEvent: (PlayerEvent) -> Unit,
    modifier: Modifier = Modifier,
    isPipMode: Boolean = false,
    // False on devices without the PiP system feature: the control is hidden instead of failing silently.
    pipSupported: Boolean = true,
    // False on large screens (tablets/foldables sw >= 600dp) where orientation locking is ignored or disruptive (UX-08).
    orientationSupported: Boolean = DeviceCapabilities.supportsOrientationLock(
        LocalConfiguration.current.smallestScreenWidthDp
    ),
    positionProvider: () -> PlayerPositionState = {
        PlayerPositionState(uiState.currentPositionMs, uiState.bufferedPositionMs)
    },
    statsProvider: () -> PlaybackStatsInfo = { uiState.playbackStats }
) {
    val haptic = LocalHapticFeedback.current
    var isFastForwarding by remember { mutableStateOf(false) }
    ScreenReaderControlsPolicy { keepVisible, autoHideMs -> onEvent(PlayerEvent.SetControlsPolicy(keepVisible, autoHideMs)) }

    // Block system Back gesture/button while Lock Mode is active (F-15, FR-CTRL-006)
    BackHandler(enabled = uiState.isLocked) {
        onEvent(PlayerEvent.ShowLockHint)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    val pickSubtitle = rememberSubtitlePicker(uiState, onEvent)
    val captureFrame = rememberFrameCapture(uiState, positionProvider)
    val scrubPreview = rememberScrubPreview(uiState)
    PlayerWindowEffects(uiState, isPipMode)
    val orientation = rememberPlayerOrientation(player, uiState.matchVideoOrientation, orientationSupported)
    val levels = rememberPlayerLevels(player, onEvent)
    val keyActions = rememberPlayerKeyActions(uiState, levels, onEvent)

    LaunchedEffect(isPipMode) {
        if (isPipMode) keyActions.onDismissActiveSheet()
    }

    val playerFocusRequester = remember { FocusRequester() }
    var isControlFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        playerFocusRequester.requestFocus()
    }
    // Also when the controls hide: a button that goes away would take the focus with it, and no key would work.
    LaunchedEffect(uiState.isAnySheetVisible, uiState.isControlsVisible) {
        if (!uiState.isAnySheetVisible && (!uiState.isControlsVisible || !isControlFocused)) {
            playerFocusRequester.requestFocus()
        }
    }

    DisposableEffect(player) {
        onDispose {
            player?.volume = 1f
            player?.clearVideoSurface()
        }
    }

    // The player is laid out left to right whatever the system layout direction is (audit I18N-02). A video's position
    // runs left to right in every language, and the gestures are named for the side of the glass they sit on: in
    // Arabic or Hebrew the transport row, the times and the gesture halves all mirrored, so Rewind sat on the right
    // and a double tap on the left half fast-forwarded. The wrapper opens on the next line and closes with this
    // function, so the stage below keeps its indentation. Text still reads right to left by its own content.
    val readingDirection = LocalLayoutDirection.current
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            // The player is always dark; keep the letterbox black even on the first frame, before the dark theme
            // override has been applied to the rest of the chrome.
            .background(Color.Black)
            .onFocusChanged { isControlFocused = it.hasFocus && !it.isFocused }
            .focusRequester(playerFocusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (event.key == Key.VolumeUp ||
                    event.key == Key.VolumeDown ||
                    event.key == Key.VolumeMute
                ) {
                    player?.volume = 1f
                }
                if (movesBetweenControls(event, isControlFocused, uiState.isLocked, uiState.isAnySheetVisible)) {
                    onEvent(PlayerEvent.ShowControls) // keeps the buttons on screen; Compose moves the focus itself
                    return@onKeyEvent false
                }
                handlePlayerKeyEvent(
                    event = event,
                    isLocked = uiState.isLocked,
                    isAnySheetVisible = uiState.isAnySheetVisible,
                    seekStepMs = uiState.seekStepMs,
                    actions = keyActions
                )
            }
    ) {
        val screenWidth = maxWidth
        val transport = TransportSizing(screenWidth)
        // The stats panel hangs from the top right and the transport buttons are centred, so in a landscape window that
        // is too narrow for both side by side (every phone held sideways, and small tablets) the panel covered the
        // forward and next buttons and swallowed their taps. While the panel is open there the buttons move to the
        // left. In a tall window the panel is kept above the buttons instead.
        val isLandscape = screenWidth > maxHeight
        val statsDocked = uiState.isStatsOverlayVisible && !isPipMode && isLandscape &&
            screenWidth / 2 + transport.clusterWidth / 2 + STATS_CLUSTER_GAP > screenWidth - STATS_OVERLAY_MAX_WIDTH - STATS_END_MARGIN
        PlayerVideoSurface(
            player = player,
            resizeMode = uiState.resizeMode,
            pictureAdjustment = uiState.pictureAdjustment,
            isAudioOnly = uiState.isAudioOnly,
            subtitleTextColorHex = uiState.subtitleTextColorHex,
            subtitleBackgroundEnabled = uiState.subtitleBackgroundEnabled,
            subtitleBackgroundOpacityPercent = uiState.subtitleBackgroundOpacityPercent,
            subtitleBottomOffsetPercent = uiState.subtitleBottomOffsetPercent,
            subtitleFontSizeSp = uiState.subtitleFontSizeSp,
            subtitleUseSystemStyle = uiState.subtitleUseSystemStyle,
            isControlsVisible = uiState.isControlsVisible && !isPipMode
        )

        PlayerGestureLayer(uiState, levels, onFastForwardChanged = { isFastForwarding = it }, onEvent = onEvent)
        PlayerNotices(uiState, isPipMode, isFastForwarding, orientation.message, onEvent)
        PlayerAudioOnlyPanel(uiState, isPipMode, onEvent)
        PlayerHuds(uiState, isPipMode, onEvent)

        AnimatedVisibility(
            visible = uiState.isControlsVisible && !uiState.isLocked && !isPipMode && !uiState.isAnySheetVisible,
            enter = fadeIn(animationSpec = tween(150)),
            exit = fadeOut(animationSpec = tween(250)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                PlayerTopBar(
                    uiState = uiState,
                    screenWidth = screenWidth,
                    orientation = orientation,
                    orientationSupported = orientationSupported,
                    pipSupported = pipSupported,
                    onEvent = onEvent,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
                PlayerTransport(
                    uiState = uiState,
                    sizing = transport,
                    onEvent = onEvent,
                    modifier = Modifier
                        .align(if (statsDocked) Alignment.CenterStart else Alignment.Center)
                        .then(
                            if (statsDocked) {
                                Modifier
                                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start))
                                    .padding(start = STATS_DOCK_CLUSTER_MARGIN)
                            } else {
                                Modifier
                            }
                        )
                )
                PlayerBottomBar(
                    uiState = uiState,
                    screenWidth = screenWidth,
                    positionProvider = positionProvider,
                    previewBitmap = scrubPreview,
                    onEvent = onEvent,
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }

        // Playback statistics (SCR-010e, FR-DIAG-001)
        if (uiState.isStatsOverlayVisible && !isPipMode && !uiState.isLocked) {
            // Never taller than the room it has (it scrolls inside): above the seek bar in a wide window, above the
            // buttons in a tall one. When the buttons have moved aside it is never wider than the room to their right;
            // a window too narrow even for that keeps a readable width rather than a sliver.
            val dockedMaxWidth = (screenWidth - STATS_DOCK_CLUSTER_MARGIN - transport.clusterWidth - STATS_CLUSTER_GAP - STATS_END_MARGIN)
                .coerceAtLeast(STATS_MIN_DOCKED_WIDTH)
            val bottomClearance = if (isLandscape) STATS_BOTTOM_CLEARANCE else maxHeight / 2 + transport.play / 2 + STATS_CLUSTER_GAP
            PlayerStatsOverlayHost(
                statsProvider = statsProvider,
                onCloseClick = { onEvent(PlayerEvent.ToggleStats) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))
                    .padding(top = 64.dp, end = STATS_END_MARGIN, bottom = bottomClearance)
                    .then(if (statsDocked) Modifier.widthIn(max = dockedMaxWidth) else Modifier)
            )
        }

        // What a person reads rather than aims at goes back to the direction of their language.
        CompositionLocalProvider(LocalLayoutDirection provides readingDirection) {
            if (uiState.errorMessage != null && !isPipMode) {
                PlayerErrorOverlay(uiState = uiState, onEvent = onEvent)
            }

            PlayerModalSheetsHost(
                uiState = uiState,
                isPipMode = isPipMode,
                brightnessLevel = levels.brightness,
                onBrightnessLevelChange = levels::changeBrightnessTo,
                positionProvider = positionProvider,
                statsProvider = statsProvider,
                onPickSubtitle = pickSubtitle,
                onCaptureFrame = captureFrame,
                onEvent = onEvent
            )
        }
    }
    }
}

@Composable
private fun PlayerStatsOverlayHost(
    statsProvider: () -> PlaybackStatsInfo,
    onCloseClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    StatsOverlay(
        stats = statsProvider(),
        onCloseClick = onCloseClick,
        modifier = modifier
    )
}
