@file:androidx.annotation.OptIn(
    androidx.media3.common.util.UnstableApi::class
)
@file:kotlin.OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class
)

package org.aptura.player.ui.player

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.ViewGroup
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.core.net.toUri
import org.aptura.player.core.platform.safeStartActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import org.aptura.player.domain.model.EqualizerPreset
import org.aptura.player.domain.model.DetectedSidecarSubtitle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import android.content.pm.ActivityInfo
import android.util.TypedValue
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.ui.CaptionStyleCompat
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ChevronRight
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.ErrorTaxonomy
import org.aptura.player.core.media.FrameCaptureCoordinator
import org.aptura.player.core.media.LocalSubtitleImportCoordinator
import org.aptura.player.core.media.ScrubPreviewCoordinator
import org.aptura.player.core.media.SubtitleFileValidator
import org.aptura.player.core.media.SubtitleValidationResult
import org.aptura.player.core.playback.PlaybackSpeedOptions
import org.aptura.player.ui.components.ApturaTextButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import org.aptura.player.R
import android.view.TextureView
import android.view.LayoutInflater
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.SpeedRail
import org.aptura.player.ui.components.bottomSheetScrollInterceptor
import org.aptura.player.ui.library.MediaFormatters

/**
 * Jetpack Compose Player Screen & Video Surface HUD (SCR-010).
 * Implements Media3 PlayerView interop, 5s auto-hide HUD, edge-to-edge gestures,
 * and high-contrast tactile media controls conforming to taste-compose.md.
 */
@Composable
fun PlayerScreen(
    uiState: PlayerUiState,
    player: Player?,
    onBackClick: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onSeekRelative: (Long) -> Unit = {},
    onSeekRelativeWithSide: (Long, SeekTapSide?) -> Unit = { delta, _ -> onSeekRelative(delta) },
    onHorizontalSwipeSeekStart: () -> Unit = {},
    onHorizontalSwipeSeek: (Long) -> Unit = {},
    onHorizontalSwipeSeekCommit: () -> Unit = {},
    onHorizontalSwipeSeekCancel: () -> Unit = {},
    onTriggerLockHint: () -> Unit = {},
    onTwoFingerTap: () -> Unit = {},
    onScrubStart: (Long) -> Unit,
    onScrubMove: (Long) -> Unit,
    onScrubEnd: () -> Unit,
    onControlsVisibilityToggle: () -> Unit,
    onLockToggle: () -> Unit,
    onSpeedSelected: (Float) -> Unit,
    onResetSpeedToDefault: () -> Unit = {},
    onStartHoldSpeed: () -> Unit = { onSpeedSelected(2.0f) },
    onEndHoldSpeed: () -> Unit = {},
    onResizeModeToggle: () -> Unit,
    onResizeModeSelected: (AspectRatioMode) -> Unit = { onResizeModeToggle() },
    onResetResizeModeToDefault: () -> Unit = {},
    onSpeedSheetVisible: (Boolean) -> Unit,
    onAudioSheetVisible: (Boolean) -> Unit,
    onSubtitleSheetVisible: (Boolean) -> Unit,
    onAudioTrackSelected: (Int?) -> Unit,
    onSubtitleTrackSelected: (Int?) -> Unit,
    onVolumePercentChanged: (Int) -> Unit,
    onBrightnessPercentChanged: (Int) -> Unit,
    onRetryPlayback: () -> Unit,
    onPlayModeToggle: () -> Unit = {},
    onSkipNext: () -> Unit = {},
    onSkipPrevious: () -> Unit = {},
    onAdvancedSheetVisible: (Boolean) -> Unit = {},
    onSubtitleDelayChanged: (Long) -> Unit = {},
    onAudioDelayChanged: (Long) -> Unit = {},
    onApplyAudioDelayToAll: () -> Unit = {},
    onResetAudioDelayToDefault: () -> Unit = {},
    onStartSleepTimer: (Int) -> Unit = {},
    onCancelSleepTimer: () -> Unit = {},
    onExtendSleepTimer: (Int) -> Unit = {},
    onSleepAtEndOfVideo: () -> Unit = {},
    onDelayStepChanged: (Long) -> Unit = {},
    onEqualizerEnabledChanged: (Boolean) -> Unit = {},
    onEqualizerPresetSelected: (EqualizerPreset) -> Unit = {},
    onEqualizerBandChanged: (bandIndex: Int, levelMilliBels: Int) -> Unit = { _, _ -> },
    onBassBoostChanged: (Int) -> Unit = {},
    onVirtualizerChanged: (Int) -> Unit = {},
    onLoudnessBoostChanged: (Int) -> Unit = {},
    onContrastChanged: (Float) -> Unit = {},
    onSaturationChanged: (Float) -> Unit = {},
    onNightModeToggle: (Boolean) -> Unit = {},
    onNightModeWarmthChanged: (Float) -> Unit = {},
    onRotationChanged: (Int) -> Unit = {},
    onMirrorToggle: (Boolean) -> Unit = {},
    onResetPictureAdjustment: () -> Unit = {},
    onSetAbPointA: () -> Unit = {},
    onSetAbPointB: () -> Unit = {},
    onClearAbRepeat: () -> Unit = {},
    onStepFrame: (Boolean) -> Unit = {},
    onCaptureFrame: (() -> Unit)? = null,
    onCancelAutoAdvance: () -> Unit = {},
    onPlayNextImmediately: () -> Unit = {},
    isPipMode: Boolean = false,
    // False on devices without the PiP system feature: the control is hidden instead of failing silently.
    pipSupported: Boolean = true,
    // False on large screens (tablets/foldables sw >= 600dp) where orientation locking is ignored or disruptive (UX-08).
    orientationSupported: Boolean = org.aptura.player.core.platform.DeviceCapabilities.supportsOrientationLock(
        androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp
    ),
    onEnterPip: () -> Unit = {},
    onExternalSubtitleSelected: (android.net.Uri, String, String) -> Unit = { _, _, _ -> },
    onRemoveExternalSubtitle: (String) -> Unit = {},
    onSubtitleFontSizeChanged: (Int) -> Unit = {},
    onSubtitleTextColorChanged: (String) -> Unit = {},
    onSubtitleBackgroundChanged: (Boolean) -> Unit = {},
    onSubtitleBackgroundOpacityChanged: (Int) -> Unit = {},
    onSubtitleBottomOffsetChanged: (Int) -> Unit = {},
    onSubtitleUseSystemStyleChanged: (Boolean) -> Unit = {},
    onSubtitleEncodingChanged: (String?) -> Unit = {},
    onAddBookmark: () -> Unit = {},
    onDeleteBookmark: (Long) -> Unit = {},
    onUpdateBookmarkNote: (Long, String) -> Unit = { _, _ -> },
    onDecoderStrategyChanged: (Int) -> Unit = {},
    onDismissCompatibilityNotice: () -> Unit = {},
    onSearchWebClick: () -> Unit = {},
    onLaunchWebSearch: (query: String, provider: Int) -> Unit = { _, _ -> },
    onDismissWebSearchDialog: () -> Unit = {},
    onAttachRecentSubtitle: (DetectedSidecarSubtitle) -> Unit = {},
    onDismissRecentSubtitle: () -> Unit = {},
    onDismissAutoPairToast: () -> Unit = {},
    onQueueSheetVisible: (Boolean) -> Unit = {},
    onJumpToQueueItem: (Int) -> Unit = {},
    onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> },
    onRemoveQueueItem: (Int) -> Unit = {},
    onClearQueue: () -> Unit = {},
    onUndoClearQueue: () -> Unit = {},
    onReplayCurrentItem: () -> Unit = {},
    onToggleStatsOverlay: () -> Unit = {},
    onWhyCompatibilityClick: () -> Unit = {},
    onDismissWhyCompatibilitySheet: () -> Unit = {},
    onResetVideoPreferences: () -> Unit = {},
    onAudioOnlyChanged: (Boolean) -> Unit = {},
    onSkipSilenceChanged: (Boolean) -> Unit = {},
    onSeekToPreviousChapter: () -> Unit = {},
    onSeekToNextChapter: () -> Unit = {},
    onChaptersSheetVisible: (Boolean) -> Unit = {},
    onCloseAllSheets: () -> Unit = {},
    onPauseAutoHide: (Boolean) -> Unit = {},
    // The system's accessibility settings as they apply to the controls: (touchExplorationOn, recommendedAutoHideMs).
    onAccessibilityPolicyChanged: (Boolean, Long) -> Unit = { _, _ -> },
    positionProvider: () -> PlayerPositionState = {
        PlayerPositionState(uiState.currentPositionMs, uiState.bufferedPositionMs)
    },
    statsProvider: () -> org.aptura.player.domain.model.PlaybackStatsInfo = { uiState.playbackStats },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    ScreenReaderControlsPolicy(onAccessibilityPolicyChanged)
    val haptic = LocalHapticFeedback.current
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    val configurationOrientation = androidx.compose.ui.platform.LocalConfiguration.current.orientation

    var is2xSpeedActive by remember { mutableStateOf(false) }
    var lastLongPressReleaseUptimeMs by remember { mutableLongStateOf(0L) }
    var currentOrientationMode by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) } // 0: Auto, 1: Landscape, 2: Portrait
    var orientationToastMessage by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var scrubPreviewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(orientationToastMessage) {
        if (orientationToastMessage != null) {
            kotlinx.coroutines.delay(1800L)
            orientationToastMessage = null
        }
    }

    // Block system Back gesture/button while Lock Mode is active (F-15, FR-CTRL-006)
    BackHandler(enabled = uiState.isLocked) {
        onTriggerLockHint()
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    val subtitleImportCoordinator = LocalSubtitleImportCoordinator.current
    val subtitleContract = remember { ActivityResultContracts.OpenDocument() }
    val subtitlePickerLauncher = rememberLauncherForActivityResult(
        contract = subtitleContract
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val overrideCharset = try {
                    uiState.subtitleEncoding?.let { java.nio.charset.Charset.forName(it) }
                } catch (_: Throwable) {
                    null
                }
                subtitleImportCoordinator.importSubtitle(
                    context = context,
                    uri = uri,
                    overrideCharset = overrideCharset,
                    preferredVideoTitle = uiState.videoTitle.takeIf { it.isNotBlank() },
                    onExternalSubtitleSelected = onExternalSubtitleSelected,
                    showToast = { msg, duration -> Toast.makeText(context, msg, duration).show() },
                    performHaptic = { type -> haptic.performHapticFeedback(type) }
                )
            }
        }
    }

    val defaultOnCaptureFrame: () -> Unit = {
        if (uiState.videoUri.isNotBlank()) {
            coroutineScope.launch {
                val pos = positionProvider().currentPositionMs
                val uri = FrameCaptureCoordinator.captureAndSaveFrame(
                    context = context,
                    videoUri = Uri.parse(uiState.videoUri),
                    positionMs = pos,
                    videoTitle = uiState.videoTitle,
                    rotationDegrees = uiState.pictureAdjustment.rotationDegrees,
                    isMirrored = uiState.pictureAdjustment.isMirrored
                )
                if (uri != null) {
                    Toast.makeText(context, "Frame saved to Pictures/Aptura", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Could not capture frame", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(uiState.isScrubbing, uiState.scrubPositionMs / 2000L, uiState.videoUri) {
        if (uiState.isScrubbing && uiState.videoUri.isNotBlank()) {
            val bitmap = ScrubPreviewCoordinator.loadPreviewFrame(
                context = context,
                videoUri = Uri.parse(uiState.videoUri),
                positionMs = uiState.scrubPositionMs
            )
            scrubPreviewBitmap = bitmap?.asImageBitmap()
        } else if (!uiState.isScrubbing) {
            scrubPreviewBitmap = null
        }
    }

    val activity = context as? Activity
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

    DisposableEffect(activity, orientationSupported) {
        onDispose {
            if (orientationSupported) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    var observedVideoSize by remember(player) {
        mutableStateOf(player?.videoSize ?: androidx.media3.common.VideoSize.UNKNOWN)
    }
    DisposableEffect(player) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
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

    // Auto Match-Video Orientation (FEAT-06, FR-CTRL-008)
    LaunchedEffect(currentOrientationMode, uiState.matchVideoOrientation, videoWidth, videoHeight, orientationSupported) {
        if (orientationSupported && currentOrientationMode == 0) {
            if (uiState.matchVideoOrientation && videoWidth > 0 && videoHeight > 0) {
                if (videoWidth >= videoHeight) {
                    activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                }
            } else {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // Keep screen awake while actively playing video (P-16, spec/10:92, PLY-19)
    val keepScreenOn = uiState.isPlaying && !uiState.isAudioOnly
    DisposableEffect(activity, keepScreenOn) {
        val window = activity?.window
        if (keepScreenOn) {
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Swipe-to-adjust brightness: seeded from the real system brightness and always restored on exit.
    val windowBrightness = remember(activity) {
        WindowBrightness(activity?.window) { WindowBrightness.systemBrightnessFraction(context) }
    }
    DisposableEffect(windowBrightness) {
        onDispose { windowBrightness.restore() }
    }
    // The level as state, so the slider in the tools sheet follows the swipe and the screen-reader actions too.
    var brightnessLevel by remember(windowBrightness) { mutableFloatStateOf(windowBrightness.current()) }
    // One step of the "Increase brightness" and "Decrease brightness" actions (audit A11Y-06): the swipe was the only
    // way to change brightness, which leaves out anyone who cannot make that gesture or who uses a screen reader.
    val stepBrightness: (Float) -> Boolean = { delta ->
        val next = windowBrightness.adjustBy(delta)
        if (next != null) {
            brightnessLevel = next
            onBrightnessPercentChanged((next * 100).roundToInt())
        }
        next != null
    }

    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val maxVolume = remember(audioManager) {
        audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 100
    }

    val stepVolume = remember(audioManager, maxVolume) {
        { delta: Int ->
            if (audioManager != null && maxVolume > 0) {
                val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                val newVol = (currentVol + delta).coerceIn(0, maxVolume)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onVolumePercentChanged((newVol * 100 / maxVolume))
            }
        }
    }

    var lastNonZeroVolume by remember { mutableIntStateOf(maxVolume / 2) }
    val toggleMute = remember(audioManager, maxVolume) {
        {
            if (audioManager != null && maxVolume > 0) {
                val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (currentVol > 0) {
                    lastNonZeroVolume = currentVol
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                    onVolumePercentChanged(0)
                } else {
                    val restoreVol = lastNonZeroVolume.coerceIn(1, maxVolume)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, restoreVol, 0)
                    onVolumePercentChanged((restoreVol * 100 / maxVolume))
                }
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    val dismissAnyActiveSheet = remember(uiState.isAnySheetVisible) {
        {
            if (uiState.isAnySheetVisible) {
                onCloseAllSheets()
                onSpeedSheetVisible(false)
                onAudioSheetVisible(false)
                onSubtitleSheetVisible(false)
                onAdvancedSheetVisible(false)
                onQueueSheetVisible(false)
                onChaptersSheetVisible(false)
                onDismissWhyCompatibilitySheet()
                onDismissWebSearchDialog()
                true
            } else {
                false
            }
        }
    }

    LaunchedEffect(isPipMode) {
        if (isPipMode) {
            dismissAnyActiveSheet()
        }
    }

    val toggleSubtitles = remember(uiState.subtitleTracks, uiState.selectedSubtitleTrackIndex) {
        {
            if (uiState.subtitleTracks.isNotEmpty()) {
                if (uiState.selectedSubtitleTrackIndex != null) {
                    onSubtitleTrackSelected(null)
                } else {
                    onSubtitleTrackSelected(0)
                }
            }
        }
    }

    val seekToFraction = remember(onScrubStart, onScrubEnd, uiState.durationMs) {
        { fraction: Float ->
            if (uiState.durationMs > 0) {
                val targetMs = (uiState.durationMs * fraction).toLong().coerceIn(0L, uiState.durationMs)
                onScrubStart(targetMs)
                onScrubEnd()
            }
        }
    }

    val keyActions = remember(
        onPlayPauseClick,
        onSeekRelative,
        uiState.seekStepMs,
        stepVolume,
        toggleMute,
        onResizeModeToggle,
        toggleSubtitles,
        onSkipNext,
        onSkipPrevious,
        onSeekToNextChapter,
        onSeekToPreviousChapter,
        dismissAnyActiveSheet,
        onBackClick,
        onTriggerLockHint,
        seekToFraction,
        onScrubStart,
        onScrubEnd
    ) {
        PlayerKeyActions(
            onPlayPause = onPlayPauseClick,
            onPlay = { if (!uiState.isPlaying) onPlayPauseClick() },
            onPause = { if (uiState.isPlaying) onPlayPauseClick() },
            onSeekRelative = onSeekRelative,
            onSeekToFraction = seekToFraction,
            onSeekToStart = {
                onScrubStart(0L)
                onScrubEnd()
            },
            onStepVolume = stepVolume,
            onToggleMute = toggleMute,
            onToggleResizeMode = onResizeModeToggle,
            onToggleSubtitles = toggleSubtitles,
            onSkipNext = onSkipNext,
            onSkipPrevious = onSkipPrevious,
            onNextChapter = onSeekToNextChapter,
            onPreviousChapter = onSeekToPreviousChapter,
            onDismissActiveSheet = dismissAnyActiveSheet,
            onBack = onBackClick,
            onTriggerLockHint = onTriggerLockHint
        )
    }

    val playerFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        playerFocusRequester.requestFocus()
    }
    LaunchedEffect(uiState.isAnySheetVisible) {
        if (!uiState.isAnySheetVisible) {
            playerFocusRequester.requestFocus()
        }
    }

    androidx.compose.runtime.DisposableEffect(player) {
        onDispose {
            player?.clearVideoSurface()
        }
    }

    // The player is laid out left to right whatever the system layout direction is (audit I18N-02). A video's position
    // runs left to right in every language, and the gestures are named for the side of the glass they sit on: in
    // Arabic or Hebrew the transport row, the times and the gesture halves all mirrored, so Rewind sat on the right
    // and a double tap on the left half fast-forwarded. The wrapper opens on the next line and closes with this
    // function, so the stage below keeps its indentation. Text still reads right to left by its own content.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            // The player is always dark; keep the letterbox black even on the first frame, before the dark theme
            // override has been applied to the rest of the chrome.
            .background(Color.Black)
            .focusRequester(playerFocusRequester)
            .focusable()
            .onKeyEvent { event ->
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
        // 1. Video Surface (Media3 PlayerView isolated from position ticks)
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

        // 2. Gesture Detector Layer
        var swipeDragAccumulator by remember { mutableFloatStateOf(0f) }
        val swipeSensitivityMsPerPixel = remember(uiState.durationMs) {
            (uiState.durationMs.toFloat() / 1500f).coerceIn(50f, 500f)
        }
        val currentIsLocked by rememberUpdatedState(uiState.isLocked)
        val currentIsPlaying by rememberUpdatedState(uiState.isPlaying)
        val currentDurationMs by rememberUpdatedState(uiState.durationMs)
        val currentSeekDeltaSeconds by rememberUpdatedState(uiState.seekDeltaSeconds)
        val currentDoubleTapSeekSide by rememberUpdatedState(uiState.doubleTapSeekSide)
        val currentSeekStepMs by rememberUpdatedState(uiState.seekStepMs)
        val currentSwipeSensitivity by rememberUpdatedState(swipeSensitivityMsPerPixel)
        val currentSwapSwipeGestures by rememberUpdatedState(uiState.swapSwipeGestures)
        val currentVolumeGestureEnabled by rememberUpdatedState(uiState.volumeGestureEnabled)
        val currentBrightnessGestureEnabled by rememberUpdatedState(uiState.brightnessGestureEnabled)
        val currentDoubleTapToSeekEnabled by rememberUpdatedState(uiState.doubleTapToSeekEnabled)
        val currentHoldFor2xSpeedEnabled by rememberUpdatedState(uiState.holdFor2xSpeedEnabled)
        val currentOnTwoFingerTap by rememberUpdatedState(onTwoFingerTap)
        val currentOnHorizontalSwipeSeekStart by rememberUpdatedState(onHorizontalSwipeSeekStart)
        val currentOnHorizontalSwipeSeek by rememberUpdatedState(onHorizontalSwipeSeek)
        val currentOnHorizontalSwipeSeekCommit by rememberUpdatedState(onHorizontalSwipeSeekCommit)
        val currentOnHorizontalSwipeSeekCancel by rememberUpdatedState(onHorizontalSwipeSeekCancel)
        val currentOnTriggerLockHint by rememberUpdatedState(onTriggerLockHint)
        val currentOnSeekRelativeWithSide by rememberUpdatedState(onSeekRelativeWithSide)
        val currentOnControlsVisibilityToggle by rememberUpdatedState(onControlsVisibilityToggle)
        val currentOnStartHoldSpeed by rememberUpdatedState(onStartHoldSpeed)
        val currentOnEndHoldSpeed by rememberUpdatedState(onEndHoldSpeed)
        val currentOnBrightnessPercentChanged by rememberUpdatedState(onBrightnessPercentChanged)
        val currentPlaybackSpeed by rememberUpdatedState(uiState.playbackSpeed)

        Box(
            modifier = Modifier
                .fillMaxSize()
                // The video area is raw touch handling, which a screen reader cannot see. Without this, once the controls
                // hid a TalkBack user had nothing to focus and no way to bring them back (audit A11Y-01). One labelled
                // action: double-tap shows or hides the controls, the same as a tap does for everyone else.
                .semantics {
                    contentDescription = "Video"
                    onClick(label = if (uiState.isControlsVisible) "Hide playback controls" else "Show playback controls") {
                        onControlsVisibilityToggle()
                        true
                    }
                    // Lock mode turns the brightness swipe off, so it turns these off too.
                    if (!uiState.isLocked && uiState.brightnessGestureEnabled) {
                        customActions = listOf(
                            CustomAccessibilityAction("Increase brightness") { stepBrightness(BRIGHTNESS_ACTION_STEP) },
                            CustomAccessibilityAction("Decrease brightness") { stepBrightness(-BRIGHTNESS_ACTION_STEP) }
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
                                if (twoFingerDetected && !movedPastSlop && elapsed < 500L && !currentIsLocked) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    currentOnTwoFingerTap()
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
                                if (currentDurationMs > 0L) {
                                    swipeDragAccumulator = 0f
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    currentOnHorizontalSwipeSeekStart()
                                }
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                if (currentDurationMs > 0L) {
                                    change.consume()
                                    swipeDragAccumulator += dragAmount
                                    val deltaMs = (swipeDragAccumulator * currentSwipeSensitivity).toLong()
                                    currentOnHorizontalSwipeSeek(deltaMs)
                                }
                            },
                            onDragEnd = {
                                if (currentDurationMs > 0L) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    currentOnHorizontalSwipeSeekCommit()
                                }
                            },
                            onDragCancel = {
                                if (currentDurationMs > 0L) {
                                    currentOnHorizontalSwipeSeekCancel()
                                }
                            }
                        )
                    }
                }
        ) {
            val adjustBrightness: (Float, Float) -> Unit = { dragAmount, heightPx ->
                val oldPercent = (windowBrightness.current() * 100).toInt()
                val newBrightness = windowBrightness.adjustBy(-dragAmount / heightPx)
                if (newBrightness != null) {
                    brightnessLevel = newBrightness
                    val newPercent = (newBrightness * 100).toInt()
                    if (newPercent != oldPercent && (newPercent / 10 != oldPercent / 10 || newPercent == 100 || newPercent == 1)) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    currentOnBrightnessPercentChanged(newPercent)
                }
            }

            val adjustVolume: (Float, Float, (Float) -> Unit) -> Unit = { dragAmount, heightPx, updateAccumulator ->
                if (audioManager != null && maxVolume > 0) {
                    val stepThreshold = (heightPx / maxVolume.toFloat()).coerceIn(20f, 60f)
                    if (dragAmount > stepThreshold) {
                        stepVolume(1)
                        updateAccumulator(0f)
                    } else if (dragAmount < -stepThreshold) {
                        stepVolume(-1)
                        updateAccumulator(0f)
                    }
                }
            }

            Row(modifier = Modifier.fillMaxSize()) {
                // Left half: Brightness (or Volume when swapped) & Rewind
                var leftDragAccumulator by remember { mutableFloatStateOf(0f) }
                var leftBoxHeightPx by remember { mutableFloatStateOf(1000f) }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .onSizeChanged { leftBoxHeightPx = it.height.toFloat().coerceAtLeast(200f) }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = {
                                    if (android.os.SystemClock.uptimeMillis() - lastLongPressReleaseUptimeMs < 350L) {
                                        return@detectTapGestures
                                    }
                                    if (currentIsLocked) {
                                        currentOnTriggerLockHint()
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    } else if (currentDoubleTapToSeekEnabled && currentSeekDeltaSeconds != null && currentDoubleTapSeekSide == SeekTapSide.LEFT) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        currentOnSeekRelativeWithSide(-currentSeekStepMs, SeekTapSide.LEFT)
                                    } else {
                                        currentOnControlsVisibilityToggle()
                                    }
                                },
                                onDoubleTap = {
                                    if (!currentIsLocked) {
                                        if (currentDoubleTapToSeekEnabled) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            currentOnSeekRelativeWithSide(-currentSeekStepMs, SeekTapSide.LEFT)
                                        } else {
                                            currentOnControlsVisibilityToggle()
                                        }
                                    } else {
                                        currentOnTriggerLockHint()
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                },
                                onPress = {
                                    var longPressActive = false
                                    val job = coroutineScope.launch {
                                        kotlinx.coroutines.delay(400L)
                                        if (!currentIsLocked && currentIsPlaying && currentHoldFor2xSpeedEnabled && currentPlaybackSpeed < 2.0f) {
                                            longPressActive = true
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            is2xSpeedActive = true
                                            currentOnStartHoldSpeed()
                                        }
                                    }
                                    try {
                                        tryAwaitRelease()
                                    } finally {
                                        job.cancel()
                                        if (longPressActive) {
                                            lastLongPressReleaseUptimeMs = android.os.SystemClock.uptimeMillis()
                                            is2xSpeedActive = false
                                            currentOnEndHoldSpeed()
                                        }
                                    }
                                }
                            )
                        }
                        .pointerInput(uiState.isLocked, uiState.swapSwipeGestures, uiState.brightnessGestureEnabled, uiState.volumeGestureEnabled) {
                            if (!uiState.isLocked) {
                                val isLeftBrightness = !currentSwapSwipeGestures
                                val isGestureActive = if (isLeftBrightness) currentBrightnessGestureEnabled else currentVolumeGestureEnabled
                                if (isGestureActive) {
                                    detectVerticalDragGestures(
                                        onDragStart = { leftDragAccumulator = 0f },
                                        onVerticalDrag = { change, dragAmount ->
                                            change.consume()
                                            leftDragAccumulator -= dragAmount
                                            if (isLeftBrightness) {
                                                adjustBrightness(dragAmount, leftBoxHeightPx)
                                            } else {
                                                adjustVolume(leftDragAccumulator, leftBoxHeightPx) { leftDragAccumulator = it }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                )

                // Right half: Volume (or Brightness when swapped) & Fast-forward
                var rightDragAccumulator by remember { mutableFloatStateOf(0f) }
                var rightBoxHeightPx by remember { mutableFloatStateOf(1000f) }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .onSizeChanged { rightBoxHeightPx = it.height.toFloat().coerceAtLeast(200f) }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = {
                                    if (android.os.SystemClock.uptimeMillis() - lastLongPressReleaseUptimeMs < 350L) {
                                        return@detectTapGestures
                                    }
                                    if (currentIsLocked) {
                                        currentOnTriggerLockHint()
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    } else if (currentDoubleTapToSeekEnabled && currentSeekDeltaSeconds != null && currentDoubleTapSeekSide == SeekTapSide.RIGHT) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        currentOnSeekRelativeWithSide(currentSeekStepMs, SeekTapSide.RIGHT)
                                    } else {
                                        currentOnControlsVisibilityToggle()
                                    }
                                },
                                onDoubleTap = {
                                    if (!currentIsLocked) {
                                        if (currentDoubleTapToSeekEnabled) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            currentOnSeekRelativeWithSide(currentSeekStepMs, SeekTapSide.RIGHT)
                                        } else {
                                            currentOnControlsVisibilityToggle()
                                        }
                                    } else {
                                        currentOnTriggerLockHint()
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                },
                                onPress = {
                                    var longPressActive = false
                                    val job = coroutineScope.launch {
                                        kotlinx.coroutines.delay(400L)
                                        if (!currentIsLocked && currentIsPlaying && currentHoldFor2xSpeedEnabled && currentPlaybackSpeed < 2.0f) {
                                            longPressActive = true
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            is2xSpeedActive = true
                                            currentOnStartHoldSpeed()
                                        }
                                    }
                                    try {
                                        tryAwaitRelease()
                                    } finally {
                                        job.cancel()
                                        if (longPressActive) {
                                            lastLongPressReleaseUptimeMs = android.os.SystemClock.uptimeMillis()
                                            is2xSpeedActive = false
                                            currentOnEndHoldSpeed()
                                        }
                                    }
                                }
                            )
                        }
                        .pointerInput(uiState.isLocked, uiState.swapSwipeGestures, uiState.brightnessGestureEnabled, uiState.volumeGestureEnabled) {
                            if (!uiState.isLocked) {
                                val isRightVolume = !currentSwapSwipeGestures
                                val isGestureActive = if (isRightVolume) currentVolumeGestureEnabled else currentBrightnessGestureEnabled
                                if (isGestureActive) {
                                    detectVerticalDragGestures(
                                        onDragStart = { rightDragAccumulator = 0f },
                                        onVerticalDrag = { change, dragAmount ->
                                            change.consume()
                                            rightDragAccumulator -= dragAmount
                                            if (isRightVolume) {
                                                adjustVolume(rightDragAccumulator, rightBoxHeightPx) { rightDragAccumulator = it }
                                            } else {
                                                adjustBrightness(dragAmount, rightBoxHeightPx)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                )
            }
        }

        // Auto-Paired Subtitle Feedback Toast Auto-Dismiss Timer
        LaunchedEffect(uiState.autoPairedSubtitleToast) {
            if (uiState.autoPairedSubtitleToast != null) {
                kotlinx.coroutines.delay(4000L)
                onDismissAutoPairToast()
            }
        }

        // Consolidated Top-Center HUD Notification & Overlay Stack (SCR-010e, SCR-010f, SCR-010h, P2-11)
        // Automatically stacks active toasts vertically with 8.dp spacing, eliminating collisions and magic offsets.
        if (!isPipMode) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(top = if (uiState.isControlsVisible) 68.dp else 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Compatibility Mode Notice Chip (SCR-010h)
                if (uiState.isCompatibilityMode && uiState.compatibilityNotice != null && !uiState.isLocked) {
                    Surface(
                        color = ApturaColors.SurfaceElevated1.copy(alpha = 0.94f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, ApturaColors.AccentPrimary.copy(alpha = 0.4f)),
                        shadowElevation = 6.dp
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = null,
                                tint = ApturaColors.AccentPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = uiState.compatibilityNotice.orEmpty(),
                                style = ApturaTypography.labelSmall,
                                color = ApturaColors.TextHighEmphasis
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            // "Why?" Explainer button per SCR-010h and FR-PLAY-003
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = ApturaColors.AccentPrimary.copy(alpha = 0.2f),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clickable { onWhyCompatibilityClick() }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                ) {
                                    Text(
                                        text = "Why?",
                                        style = ApturaTypography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = ApturaColors.AccentPrimary
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            IconButton(
                                onClick = onDismissCompatibilityNotice,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Dismiss",
                                    tint = ApturaColors.TextLowEmphasis,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                // Floating 2.0x Fast-Forward Indicator (SCR-010f)
                AnimatedVisibility(
                    visible = is2xSpeedActive,
                    enter = fadeIn() + scaleIn(),
                    exit = fadeOut() + scaleOut()
                ) {
                    Surface(
                        color = ApturaColors.SurfaceElevated2.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, ApturaColors.AccentPrimary)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FastForward,
                                contentDescription = null,
                                tint = ApturaColors.AccentPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "2.0x Fast-Forward",
                                style = ApturaTypography.labelMedium,
                                color = ApturaColors.AccentPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Momentary Orientation Feedback Toast (SCR-010e)
                AnimatedVisibility(
                    visible = orientationToastMessage != null,
                    enter = fadeIn() + slideInVertically { -it / 2 },
                    exit = fadeOut() + slideOutVertically { -it / 2 }
                ) {
                    Surface(
                        color = ApturaColors.SurfaceElevated2.copy(alpha = 0.95f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, ApturaColors.SurfaceElevated3),
                        shadowElevation = 6.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ScreenRotation,
                                contentDescription = null,
                                tint = ApturaColors.AccentPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = orientationToastMessage.orEmpty(),
                                style = ApturaTypography.labelLarge,
                                color = ApturaColors.TextHighEmphasis
                            )
                        }
                    }
                }

                // Auto-Paired Subtitle Feedback Toast
                AnimatedVisibility(
                    visible = uiState.autoPairedSubtitleToast != null,
                    enter = fadeIn() + slideInVertically { -it / 2 },
                    exit = fadeOut() + slideOutVertically { -it / 2 }
                ) {
                    Surface(
                        color = ApturaColors.SurfaceElevated2.copy(alpha = 0.95f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, ApturaColors.AccentPrimary.copy(alpha = 0.5f)),
                        shadowElevation = 6.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Subtitles,
                                contentDescription = null,
                                tint = ApturaColors.AccentPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = uiState.autoPairedSubtitleToast.orEmpty(),
                                style = ApturaTypography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = ApturaColors.TextHighEmphasis
                            )
                            IconButton(
                                onClick = onDismissAutoPairToast,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss auto-pair notification",
                                    tint = ApturaColors.TextLowEmphasis,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2b. Audio-only panel (the video view is not composed in this mode). It must sit ABOVE the gesture layer:
        // the full-screen gesture detector otherwise swallows the touch and "Show video" can never be pressed.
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
                                onAudioOnlyChanged(false)
                            } else {
                                onTriggerLockHint()
                            }
                        },
                        compact = compact
                    )
                }
            }
        }

        // 3. Transient Feedback Overlays (Volume, Brightness, Double-Tap Seek, Horizontal Swipe Seek, Lock Hint)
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
                    label = "Volume"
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
                    label = "Brightness"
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
                onUnlock = onLockToggle,
                onTapHint = onTriggerLockHint,
                holdToUnlock = effectiveHoldToUnlock,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(16.dp)
            )
        }

        // 5. Main Controls Overlay (Top Bar, Transport, Bottom Bar)
        AnimatedVisibility(
            visible = uiState.isControlsVisible && !uiState.isLocked && !isPipMode && !uiState.isAnySheetVisible,
            enter = fadeIn(animationSpec = tween(150)),
            exit = fadeOut(animationSpec = tween(250)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier.fillMaxSize()
            ) {
                // Top Bar with gradient scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(ApturaColors.SurfaceScrim, Color.Transparent)
                            )
                        )
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown()
                                do {
                                    val event = awaitPointerEvent()
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                ) {
                    Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onBackClick,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = ApturaColors.TextHighEmphasis
                            )
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        // On a phone, a speed other than 1.0x is a suffix at the end of the title line: easy to forget, and the
                        // full set of controls does not fit in the bar. It opens the speed sheet.
                        val compactTitleBar = screenWidth < TOP_BAR_INLINE_MIN_WIDTH
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = uiState.videoTitle,
                                style = ApturaTypography.titleMedium,
                                color = ApturaColors.TextHighEmphasis,
                                maxLines = if (compactTitleBar) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                                // A filling weight, not fill = false: that variant collapsed the text to a single letter.
                                modifier = Modifier.weight(1f)
                            )
                            if (compactTitleBar && uiState.playbackSpeed != 1.0f) {
                                TitleSpeedSuffix(uiState.playbackSpeed) { onSpeedSheetVisible(true) }
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        // Orientation toggle (SCR-010e)
                        val onOrientationClick: () -> Unit = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val isCurrentlyLandscape = configurationOrientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                            currentOrientationMode = when (currentOrientationMode) {
                                0 -> if (isCurrentlyLandscape) 2 else 1
                                1 -> if (isCurrentlyLandscape) 0 else 2
                                else -> if (isCurrentlyLandscape) 1 else 0
                            }
                            when (currentOrientationMode) {
                                1 -> {
                                    activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    orientationToastMessage = "Landscape locked"
                                }
                                2 -> {
                                    activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                    orientationToastMessage = "Portrait locked"
                                }
                                else -> {
                                    if (uiState.matchVideoOrientation && videoWidth > 0 && videoHeight > 0) {
                                        if (videoWidth >= videoHeight) {
                                            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                            orientationToastMessage = "Auto (Landscape)"
                                        } else {
                                            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                            orientationToastMessage = "Auto (Portrait)"
                                        }
                                    } else {
                                        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                        orientationToastMessage = "Auto-rotate"
                                    }
                                }
                            }
                        }
                        val orientationTint = if (currentOrientationMode != 0) ApturaColors.AccentPrimary else ApturaColors.TextMediumEmphasis
                        val aspectTint = if (uiState.resizeMode != AspectRatioMode.FIT) ApturaColors.AccentPrimary else ApturaColors.TextMediumEmphasis

                        // On a phone the title is the primary orientation cue, so the secondary actions move into an
                        // overflow menu instead of squeezing it down to "lo…" (audit P1-10).
                        val compactTopBar = screenWidth < TOP_BAR_INLINE_MIN_WIDTH
                        var overflowOpen by remember { mutableStateOf(false) }
                        LaunchedEffect(overflowOpen) {
                            onPauseAutoHide(overflowOpen)
                        }

                        if (!compactTopBar) {
                            if (orientationSupported) {
                                TopBarIconButton(Icons.Filled.ScreenRotation, "Screen orientation", orientationTint, onOrientationClick)
                            }
                            if (pipSupported) {
                                TopBarIconButton(Icons.Filled.PictureInPictureAlt, "Picture in picture", ApturaColors.TextHighEmphasis, onEnterPip)
                            }
                            TopBarIconButton(Icons.Filled.AspectRatio, "Aspect ratio", aspectTint, onResizeModeToggle)

                            TopBarSpeedChip(uiState.playbackSpeed) { onSpeedSheetVisible(true) }
                        }

                        // Queue button (SCR-010f, FR-CTRL-001) - prominent chip when queue has multiple items
                        if (uiState.queueItems.size > 1) {
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onQueueSheetVisible(true)
                                },
                                shape = RoundedCornerShape(16.dp),
                                color = ApturaColors.AccentSubtle,
                                border = BorderStroke(1.dp, ApturaColors.AccentPrimary),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .padding(horizontal = 2.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                        contentDescription = "Playback queue",
                                        tint = ApturaColors.AccentPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "${uiState.queueItems.size}",
                                        style = ApturaTypography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = ApturaColors.AccentPrimary
                                    )
                                }
                            }
                        }

                        if (compactTopBar) {
                            Box {
                                TopBarIconButton(
                                    icon = Icons.Filled.MoreVert,
                                    description = "More options",
                                    tint = ApturaColors.TextHighEmphasis,
                                    onClick = { overflowOpen = true }
                                )
                                DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                                    OverflowMenuItem(Icons.Filled.Speed, "Playback speed (${uiState.playbackSpeed}x)") {
                                        overflowOpen = false
                                        onSpeedSheetVisible(true)
                                    }
                                    OverflowMenuItem(Icons.Filled.AspectRatio, "Aspect ratio") {
                                        overflowOpen = false
                                        onResizeModeToggle()
                                    }
                                    if (orientationSupported) {
                                        OverflowMenuItem(Icons.Filled.ScreenRotation, "Screen orientation") {
                                            overflowOpen = false
                                            onOrientationClick()
                                        }
                                    }
                                    if (pipSupported) {
                                        OverflowMenuItem(Icons.Filled.PictureInPictureAlt, "Picture in picture") {
                                            overflowOpen = false
                                            onEnterPip()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // A running sleep timer or A-B loop changes what playback will do next, so it stays visible with the
                    // controls instead of living only inside the tools sheet. It sits under the title (past the back
                    // button) on its own line, so it never takes width from the title itself.
                    val sleepLeft = rememberSleepTimerRemainingMs(uiState.sleepTimerEndsAtElapsedRealtime)
                    val looping = uiState.abRepeat.isLooping
                    val sleepAtEnd = uiState.sleepAtEndOfVideo
                    val sleepExpired = uiState.sleepTimerExpired
                    if (sleepLeft != null || sleepAtEnd || sleepExpired || looping) {
                        Row(
                            modifier = Modifier
                                .padding(start = 56.dp)
                                .clip(RoundedCornerShape(8.dp))
                                // After a fired timer the useful action is the offer, not another settings detour.
                                .clickable(role = Role.Button) {
                                    if (sleepExpired) onExtendSleepTimer(5) else onAdvancedSheetVisible(true)
                                }
                                .heightIn(min = 48.dp)
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (sleepLeft != null) {
                                PlaybackStatusLabel(Icons.Filled.Bedtime, "Sleep in ${MediaFormatters.formatDuration(sleepLeft)}")
                            } else if (sleepAtEnd) {
                                PlaybackStatusLabel(Icons.Filled.Bedtime, "Sleep at end")
                            } else if (sleepExpired) {
                                PlaybackStatusLabel(Icons.Filled.Bedtime, "Sleep ended \u00b7 +5 min")
                            }
                            if (looping) {
                                PlaybackStatusLabel(Icons.Filled.Repeat, "A\u2013B loop")
                            }
                        }
                    }
                    }
                }

                // Center Transport Cluster (⏮ Prev • ⏪10s • ⏯ • ⏩10s • ⏭ Next)
                // Window-aware adaptive cluster sizing (R-B09, R-A10):
                // Protects gesture seek zones from being swallowed on narrow split windows (< 340dp).
                val clusterSpacing = transport.spacing
                val playSize = transport.play
                val playIconSize = transport.playIcon
                val seekSize = transport.seek
                val seekIconSize = transport.seekIcon
                val skipSize = transport.skip
                val skipIconSize = transport.skipIcon

                Row(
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
                        ),
                    horizontalArrangement = Arrangement.spacedBy(clusterSpacing),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSkipPrevious()
                        },
                        enabled = uiState.hasPrevious,
                        modifier = Modifier
                            .size(skipSize)
                            .background(ApturaColors.SurfaceScrim, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipPrevious,
                            contentDescription = "Previous video",
                            tint = if (uiState.hasPrevious) ApturaColors.TextHighEmphasis else ApturaColors.TextLowEmphasis.copy(alpha = 0.38f),
                            modifier = Modifier.size(skipIconSize)
                        )
                    }

                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSeekRelative(-uiState.seekStepMs)
                        },
                        modifier = Modifier
                            .size(seekSize)
                            .background(ApturaColors.SurfaceScrim, CircleShape)
                    ) {
                        SeekStepIcon(
                            forward = false,
                            seconds = (uiState.seekStepMs / 1000L).toInt(),
                            iconSize = seekIconSize
                        )
                    }

                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPlayPauseClick()
                        },
                        modifier = Modifier
                            .size(playSize)
                            .background(ApturaColors.AccentPrimary, CircleShape)
                    ) {
                        Icon(
                            imageVector = when {
                                uiState.isEnded -> Icons.Filled.Replay
                                uiState.isPlaying -> Icons.Filled.Pause
                                else -> Icons.Filled.PlayArrow
                            },
                            contentDescription = when {
                                uiState.isEnded -> "Replay"
                                uiState.isPlaying -> "Pause"
                                else -> "Play"
                            },
                            tint = ApturaColors.TextOnAccent,
                            modifier = Modifier.size(playIconSize)
                        )
                    }

                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSeekRelative(uiState.seekStepMs)
                        },
                        modifier = Modifier
                            .size(seekSize)
                            .background(ApturaColors.SurfaceScrim, CircleShape)
                    ) {
                        SeekStepIcon(
                            forward = true,
                            seconds = (uiState.seekStepMs / 1000L).toInt(),
                            iconSize = seekIconSize
                        )
                    }

                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSkipNext()
                        },
                        enabled = uiState.hasNext,
                        modifier = Modifier
                            .size(skipSize)
                            .background(ApturaColors.SurfaceScrim, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipNext,
                            contentDescription = "Next video",
                            tint = if (uiState.hasNext) ApturaColors.TextHighEmphasis else ApturaColors.TextLowEmphasis.copy(alpha = 0.38f),
                            modifier = Modifier.size(skipIconSize)
                        )
                    }
                }

                // Bottom Bar with gradient scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, ApturaColors.SurfaceScrim)
                            )
                        )
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown()
                                do {
                                    val event = awaitPointerEvent()
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Chapter indicator and navigation row (FEAT-10, FR-CTRL-011)
                        if (uiState.chapters.isNotEmpty()) {
                            val activeChapter = uiState.currentChapter
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = ApturaColors.SurfaceElevated2.copy(alpha = 0.85f),
                                    border = BorderStroke(1.dp, ApturaColors.BorderSubtle),
                                    modifier = Modifier
                                        .testTag("CurrentChapterChip")
                                        .clickable { onChaptersSheetVisible(true) }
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
                                            text = activeChapter?.title ?: "Chapters",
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
                                            contentDescription = "Open chapters",
                                            tint = ApturaColors.TextMediumEmphasis,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = onSeekToPreviousChapter,
                                        modifier = Modifier
                                            .size(28.dp)
                                            .testTag("PreviousChapterButton")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.SkipPrevious,
                                            contentDescription = "Previous chapter",
                                            tint = ApturaColors.TextMediumEmphasis,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = onSeekToNextChapter,
                                        modifier = Modifier
                                            .size(28.dp)
                                            .testTag("NextChapterButton")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.SkipNext,
                                            contentDescription = "Next chapter",
                                            tint = ApturaColors.TextMediumEmphasis,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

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
                                onScrubStart = onScrubStart,
                                onScrubMove = onScrubMove,
                                onScrubEnd = onScrubEnd,
                                onSeekRelative = onSeekRelative,
                                previewBitmap = scrubPreviewBitmap,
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

                        // Bottom Actions Row (Lock, Subs, Audio, Repeat)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = onLockToggle,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.LockOpen,
                                    contentDescription = "Lock controls",
                                    tint = ApturaColors.TextMediumEmphasis
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconButton(
                                    onClick = { onSubtitleSheetVisible(true) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Subtitles,
                                        contentDescription = "Subtitles",
                                        tint = if (uiState.selectedSubtitleTrackIndex != null)
                                            ApturaColors.AccentPrimary
                                        else
                                            ApturaColors.TextMediumEmphasis
                                    )
                                }

                                IconButton(
                                    onClick = { onAudioSheetVisible(true) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Audiotrack,
                                        contentDescription = "Audio track",
                                        tint = ApturaColors.TextMediumEmphasis
                                    )
                                }

                                IconButton(
                                    onClick = onPlayModeToggle,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = when (uiState.playMode) {
                                            PlayMode.REPEAT_ONE -> Icons.Filled.RepeatOne
                                            PlayMode.REPEAT_ALL -> Icons.Filled.Repeat
                                            PlayMode.SHUFFLE -> Icons.Filled.Shuffle
                                            PlayMode.NORMAL -> Icons.Filled.PlayArrow
                                        },
                                        contentDescription = "Play mode: " + when (uiState.playMode) {
                                            PlayMode.NORMAL -> "play in order"
                                            PlayMode.REPEAT_ONE -> "repeat this video"
                                            PlayMode.REPEAT_ALL -> "repeat all"
                                            PlayMode.SHUFFLE -> "shuffle"
                                        },
                                        tint = if (uiState.playMode != PlayMode.NORMAL)
                                            ApturaColors.AccentPrimary
                                        else
                                            ApturaColors.TextLowEmphasis
                                    )
                                }

                                IconButton(
                                    onClick = { onAdvancedSheetVisible(true) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    val isToolsActive = uiState.subtitleDelayMs != 0L ||
                                        uiState.audioDelayMs != 0L ||
                                        uiState.sleepTimerEndsAtElapsedRealtime != null ||
                                        uiState.sleepTimerExpired ||
                                        uiState.sleepAtEndOfVideo ||
                                        uiState.abRepeat.pointA != null ||
                                        uiState.pictureAdjustment != org.aptura.player.domain.model.PictureAdjustmentState() ||
                                        uiState.isAudioOnly ||
                                        uiState.isStatsOverlayVisible
                                    Icon(
                                        imageVector = Icons.Filled.Tune,
                                        contentDescription = "Playback tools",
                                        tint = if (isToolsActive)
                                            ApturaColors.AccentPrimary
                                        else
                                            ApturaColors.TextMediumEmphasis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }


        // 5b. Playback Stats Studio HUD Overlay (SCR-010e, FR-DIAG-001)
        if (uiState.isStatsOverlayVisible && !isPipMode && !uiState.isLocked) {
            // Never taller than the room it has (it scrolls inside): above the seek bar in a wide window, above the
            // buttons in a tall one. When the buttons have moved aside it is never wider than the room to their right;
            // a window too narrow even for that keeps a readable width rather than a sliver.
            val dockedMaxWidth = (screenWidth - STATS_DOCK_CLUSTER_MARGIN - transport.clusterWidth - STATS_CLUSTER_GAP - STATS_END_MARGIN)
                .coerceAtLeast(STATS_MIN_DOCKED_WIDTH)
            val bottomClearance = if (isLandscape) STATS_BOTTOM_CLEARANCE else maxHeight / 2 + transport.play / 2 + STATS_CLUSTER_GAP
            PlayerStatsOverlayHost(
                statsProvider = statsProvider,
                onCloseClick = onToggleStatsOverlay,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))
                    .padding(top = 64.dp, end = STATS_END_MARGIN, bottom = bottomClearance)
                    .then(if (statsDocked) Modifier.widthIn(max = dockedMaxWidth) else Modifier)
            )
        }

        // 6. Playback Error State Banner (SCR-010x)
        if (uiState.errorMessage != null && !isPipMode) {
            Surface(
                color = ApturaColors.SurfaceElevated2,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, ApturaColors.BorderSubtle),
                modifier = Modifier
                    .align(Alignment.Center)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(16.dp)
                    .widthIn(max = 440.dp)
            ) {
                // Scrolls: on a landscape phone the card is taller than the screen, and the last actions used to be
                // cut off with no way to reach them.
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(ApturaColors.StatusError.copy(alpha = 0.12f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = ApturaColors.StatusError,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Can't play this video",
                        style = ApturaTypography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = ApturaColors.TextHighEmphasis
                    )
                    uiState.errorTaxonomyCode?.let { code ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            color = ApturaColors.SurfaceElevated1,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, ApturaColors.StatusWarning.copy(alpha = 0.4f)),
                            modifier = Modifier.padding(bottom = 2.dp)
                        ) {
                            Text(
                                text = ErrorTaxonomy.formatTaxonomyLabel(code),
                                style = ApturaTypography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = ApturaColors.StatusWarning,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    val isSoftwareAlreadyAttempted = uiState.isCompatibilityMode || uiState.decoderStrategy == 2
                    val failureExplanation = if (isSoftwareAlreadyAttempted && uiState.errorTaxonomyCode == "UNSUPPORTED_PROFILE") {
                        "Neither hardware nor platform software decoders could play this video profile on this device. Open with an external player."
                    } else {
                        uiState.errorMessage.orEmpty()
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = failureExplanation,
                        style = ApturaTypography.bodyMedium,
                        color = ApturaColors.TextMediumEmphasis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(20.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (uiState.canSwitchToSoftware && !isSoftwareAlreadyAttempted) {
                            Button(
                                onClick = {
                                    onDecoderStrategyChanged(2)
                                    onRetryPlayback()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ApturaColors.AccentPrimary,
                                    contentColor = ApturaColors.TextOnAccent
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Try software decoding", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        if (isSoftwareAlreadyAttempted && uiState.videoUri.isNotBlank()) {
                            Button(
                                onClick = {
                                    val uri = uiState.videoUri.toUri()
                                    if (uri.scheme.equals("file", ignoreCase = true)) {
                                        Toast.makeText(context, "Direct file paths cannot be opened by external apps", Toast.LENGTH_SHORT).show()
                                    } else {
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(uri, "video/*")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.safeStartActivity(intent, chooserTitle = "Open Video With", errorMessage = "No external video player found")
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ApturaColors.AccentPrimary,
                                    contentColor = ApturaColors.TextOnAccent
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Open in another app", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        if (uiState.isRecoverableError) {
                            OutlinedButton(
                                onClick = onRetryPlayback,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = ApturaColors.TextHighEmphasis
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Retry", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        if (!isSoftwareAlreadyAttempted && uiState.videoUri.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    val uri = uiState.videoUri.toUri()
                                    if (uri.scheme.equals("file", ignoreCase = true)) {
                                        Toast.makeText(context, "Direct file paths cannot be opened by external apps", Toast.LENGTH_SHORT).show()
                                    } else {
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(uri, "video/*")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.safeStartActivity(intent, chooserTitle = "Open Video With", errorMessage = "No external video player found")
                                    }
                                },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = ApturaColors.TextHighEmphasis
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Open in another app")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val diagText = ApturaDiagnostics.generateDiagnosticMarkdown(
                                        context = context,
                                        settingsSnapshot = mapOf(
                                            "decoderStrategy" to uiState.decoderStrategy.toString(),
                                            "isCompatibilityMode" to uiState.isCompatibilityMode.toString(),
                                            "errorCode" to (uiState.errorCode ?: "none"),
                                            "videoUriScheme" to (uiState.videoUri.toUri().scheme ?: "none")
                                        )
                                    )
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                    val clip = android.content.ClipData.newPlainText("Aptura Diagnostics", diagText)
                                    clipboard?.setPrimaryClip(clip)
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    Toast.makeText(context, "Diagnostics copied to clipboard", Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = ApturaColors.TextMediumEmphasis
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Diagnostics", style = ApturaTypography.labelMedium)
                            }

                            OutlinedButton(
                                onClick = onBackClick,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = ApturaColors.TextMediumEmphasis
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Go back", style = ApturaTypography.labelMedium)
                            }
                        }
                    }
                }
            }
        }

        // 7. Up Next Auto-Advance Countdown Overlay (SCR-010g)
        if (uiState.isEnded && uiState.autoAdvanceCountdownSeconds != null && !isPipMode) {
            UpNextOverlay(
                countdownSeconds = uiState.autoAdvanceCountdownSeconds,
                nextTitle = uiState.nextItemTitle ?: "Next Video",
                nextDurationMs = uiState.nextItemDurationMs,
                onPlayNow = onPlayNextImmediately,
                onReplay = onReplayCurrentItem,
                onCancel = onCancelAutoAdvance,
                totalSeconds = uiState.autoAdvanceTotalSeconds,
                nextItem = uiState.queueItems.firstOrNull { it.uri == uiState.nextItemUri }
            )
        }

        // 7b. Playback Queue Sheet (SCR-010f, FR-CTRL-001, FR-CTRL-017)
        if (uiState.isQueueSheetVisible && !isPipMode) {
            PlaybackQueueSheet(
                queueItems = uiState.queueItems,
                currentIndex = uiState.currentQueueIndex,
                playMode = uiState.playMode,
                onDismiss = { onQueueSheetVisible(false) },
                onJumpToItem = onJumpToQueueItem,
                onMoveItem = onMoveQueueItem,
                onRemoveItem = onRemoveQueueItem,
                onClearQueue = onClearQueue,
                onTogglePlayMode = onPlayModeToggle,
                onUndoClearQueue = onUndoClearQueue
            )
        }

        // 7c. Speed Selection Sheet (SCR-010b)
        if (uiState.isSpeedSheetVisible && !isPipMode) {
            ModalBottomSheet(
                onDismissRequest = { onSpeedSheetVisible(false) },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = ApturaColors.SurfaceElevated2
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 24.dp)
                ) {
                    PlayerSheetHeader(
                        icon = Icons.Filled.Speed,
                        title = "Playback speed",
                        subtitle = if (uiState.playbackSpeed == 1f) "Normal" else "${uiState.playbackSpeed}x",
                        subtitleIsActive = uiState.playbackSpeed != 1f,
                        onClose = { onSpeedSheetVisible(false) },
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    // The same single ramp as Settings and the advanced sheet. The old two-row list of cards made a
                    // small choice look like a settings table and pushed the sheet taller than the phone.
                    SpeedRail(
                        speeds = PlaybackSpeedOptions.all,
                        selectedSpeed = uiState.playbackSpeed,
                        onSelect = onSpeedSelected,
                        label = "Playback speed"
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    FineSpeedAdjustmentRow(
                        currentSpeed = uiState.playbackSpeed,
                        onSpeedSelected = onSpeedSelected
                    )
                    if (uiState.speedOverridden) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Set for this video",
                                style = ApturaTypography.bodySmall,
                                color = ApturaColors.TextLowEmphasis
                            )
                            ApturaTextButton(
                                text = "Use default",
                                onClick = onResetSpeedToDefault
                            )
                        }
                    }
                }
            }
        }

        // 8. Audio & Sound Enhancements Sheet (SCR-010d, FR-AUD-001..004)
        if (uiState.isAudioSheetVisible && !isPipMode) {
            AudioEnhancementSheet(
                audioTracks = uiState.audioTracks,
                selectedAudioTrackIndex = uiState.selectedAudioTrackIndex,
                audioDelayMs = uiState.audioDelayMs,
                delayStepMs = uiState.delayStepMs,
                audioEnhancement = uiState.audioEnhancement,
                audioDelayOverridden = uiState.audioDelayOverridden,
                onDismissRequest = { onAudioSheetVisible(false) },
                onAudioTrackSelected = onAudioTrackSelected,
                onAudioDelayChanged = onAudioDelayChanged,
                onApplyAudioDelayToAll = onApplyAudioDelayToAll,
                onResetAudioDelayToDefault = onResetAudioDelayToDefault,
                onEqualizerEnabledChanged = onEqualizerEnabledChanged,
                onEqualizerPresetSelected = onEqualizerPresetSelected,
                onEqualizerBandChanged = onEqualizerBandChanged,
                onBassBoostChanged = onBassBoostChanged,
                onVirtualizerChanged = onVirtualizerChanged,
                onLoudnessBoostChanged = onLoudnessBoostChanged
            )
        }

        // 9. Subtitle Track & Sync Sheet (SCR-010c)
        if (uiState.isSubtitleSheetVisible && !isPipMode) {
            SubtitleSheet(
                uiState = uiState,
                onDismissRequest = { onSubtitleSheetVisible(false) },
                onSubtitleTrackSelected = onSubtitleTrackSelected,
                onSubtitleDelayChanged = onSubtitleDelayChanged,
                onImportSubtitleClick = {
                    subtitlePickerLauncher.launch(arrayOf("*/*"))
                },
                onRemoveExternalSubtitle = onRemoveExternalSubtitle,
                onSubtitleFontSizeChanged = onSubtitleFontSizeChanged,
                onSubtitleTextColorChanged = onSubtitleTextColorChanged,
                onSubtitleBackgroundChanged = onSubtitleBackgroundChanged,
                onSubtitleBackgroundOpacityChanged = onSubtitleBackgroundOpacityChanged,
                onSubtitleBottomOffsetChanged = onSubtitleBottomOffsetChanged,
                onSubtitleUseSystemStyleChanged = onSubtitleUseSystemStyleChanged,
                onSubtitleEncodingChanged = onSubtitleEncodingChanged,
                onSearchWebClick = onSearchWebClick,
                onAttachRecentSubtitle = onAttachRecentSubtitle,
                onDismissRecentSubtitle = onDismissRecentSubtitle
            )
        }

        // 9b. Subtitle Web Search Assistant Dialog
        if (uiState.isWebSearchDialogVisible && !isPipMode) {
            WebSearchDialog(
                initialQuery = uiState.cleanSearchQuery.ifBlank { uiState.videoTitle },
                onDismissRequest = onDismissWebSearchDialog,
                onLaunchSearch = onLaunchWebSearch
            )
        }


        // 10. Playback & Display Settings Sheet (SCR-010e)
        if (uiState.isAdvancedSheetVisible && !isPipMode) {
            var selectedTab by rememberSaveable { mutableIntStateOf(0) }
            val playbackTabScrollState = rememberScrollState()
            val pictureTabScrollState = rememberScrollState()
            val chaptersTabScrollState = rememberScrollState()
            val activeTabScrollState = when (selectedTab) {
                0 -> playbackTabScrollState
                1 -> pictureTabScrollState
                else -> chaptersTabScrollState
            }

            ModalBottomSheet(
                onDismissRequest = { onAdvancedSheetVisible(false) },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = ApturaColors.SurfaceElevated2
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bottomSheetScrollInterceptor()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .imePadding()
                        .verticalScroll(activeTabScrollState)
                        .padding(bottom = 24.dp)
                        .padding(horizontal = 24.dp)
                ) {
                    PlayerSheetHeader(
                        icon = Icons.Filled.Tune,
                        title = "Playback tools",
                        subtitle = "Speed, timer, loop, picture and more",
                        onClose = { onAdvancedSheetVisible(false) },
                        modifier = Modifier.padding(bottom = 14.dp)
                    )

                    val tabs = if (uiState.chapters.isNotEmpty()) {
                        listOf(
                            "Playback" to Icons.Filled.Tune,
                            "Picture" to Icons.Filled.AspectRatio,
                            "Chapters" to Icons.AutoMirrored.Filled.List
                        )
                    } else {
                        listOf(
                            "Playback" to Icons.Filled.Tune,
                            "Picture" to Icons.Filled.AspectRatio
                        )
                    }

                    PlayerSheetTabs(
                        tabs = tabs,
                        selectedIndex = selectedTab.coerceIn(0, tabs.size - 1),
                        onSelect = { selectedTab = it }
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    when (selectedTab) {
                        0 -> {
                            PlaybackToolsTab(
                                uiState = uiState,
                                onAudioOnlyChanged = onAudioOnlyChanged,
                                onSkipSilenceChanged = onSkipSilenceChanged,
                                onSpeedSelected = onSpeedSelected,
                                onResetSpeedToDefault = onResetSpeedToDefault,
                                onStartSleepTimer = onStartSleepTimer,
                                onCancelSleepTimer = onCancelSleepTimer,
                                onExtendSleepTimer = onExtendSleepTimer,
                                onSleepAtEndOfVideo = onSleepAtEndOfVideo,
                                onSetAbPointA = onSetAbPointA,
                                onSetAbPointB = onSetAbPointB,
                                onClearAbRepeat = onClearAbRepeat,
                                onStepFrame = onStepFrame,
                                onCaptureFrame = onCaptureFrame ?: defaultOnCaptureFrame,
                                onAddBookmark = onAddBookmark,
                                onSeekTo = { position ->
                                    onScrubStart(position)
                                    onScrubEnd()
                                },
                                onDeleteBookmark = onDeleteBookmark,
                                onUpdateBookmarkNote = onUpdateBookmarkNote,
                                onToggleStatsOverlay = onToggleStatsOverlay,
                                onResetVideoPreferences = onResetVideoPreferences,
                                positionProvider = positionProvider
                            )
                        }
                        1 -> {
                            PictureTab(
                                uiState = uiState,
                                brightness = brightnessLevel,
                                onBrightnessChanged = { level -> windowBrightness.setTo(level)?.let { brightnessLevel = it } },
                                onResizeModeSelected = onResizeModeSelected,
                                onResetResizeModeToDefault = onResetResizeModeToDefault,
                                onRotationChanged = onRotationChanged,
                                onMirrorToggle = onMirrorToggle,
                                onNightModeToggle = onNightModeToggle,
                                onNightModeWarmthChanged = onNightModeWarmthChanged,
                                onContrastChanged = onContrastChanged,
                                onSaturationChanged = onSaturationChanged,
                                onResetPictureAdjustment = onResetPictureAdjustment,
                                onDecoderStrategyChanged = onDecoderStrategyChanged
                            )
                        }
                        else -> {
                            ChaptersTab(
                                chapters = uiState.chapters,
                                currentPositionProvider = { positionProvider().currentPositionMs },
                                onSeekTo = { position ->
                                    onScrubStart(position)
                                    onScrubEnd()
                                }
                            )
                        }
                    }
                }
            }
        }

        // 11. Compatibility Explainer Sheet (SCR-010h, FR-PLAY-003)
        if (uiState.isWhyCompatibilitySheetVisible && !isPipMode) {
            PlayerCompatibilityExplainerHost(
                failedCodecName = uiState.failedCodecName,
                failureReason = uiState.failureReason,
                statsProvider = statsProvider,
                currentStrategy = uiState.decoderStrategy,
                onStrategySelected = onDecoderStrategyChanged,
                onDismissRequest = { onDismissWhyCompatibilitySheet() }
            )
        }

        // 12. Chapters Sheet (FEAT-10, FR-CTRL-011)
        if (uiState.isChaptersSheetVisible && !isPipMode) {
            ModalBottomSheet(
                onDismissRequest = { onChaptersSheetVisible(false) },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = ApturaColors.SurfaceElevated1,
                contentColor = ApturaColors.TextHighEmphasis,
                dragHandle = null
            ) {
                ChaptersSheet(
                    chapters = uiState.chapters,
                    currentPositionProvider = { positionProvider().currentPositionMs },
                    onChapterSelected = { chapter ->
                        onScrubStart(chapter.startTimeMs)
                        onScrubEnd()
                        onChaptersSheetVisible(false)
                    },
                    onDismiss = { onChaptersSheetVisible(false) }
                )
            }
        }
    }
    }
}

/** Width below which the top bar keeps only the title and the most important chips and moves the rest to a menu. */
private val TOP_BAR_INLINE_MIN_WIDTH = 560.dp

// The audio-only panel's region (see the panel's call site): clear of the top bar above and of the centred transport
// cluster below (half of its largest button, 36 dp, plus a gap).
/** Where the transport buttons sit from the left edge while the stats panel is open on a short window. */
private val STATS_DOCK_CLUSTER_MARGIN = 24.dp

/** One step of the screen-reader brightness actions: a tenth of the range, so ten steps cross it. */
private const val BRIGHTNESS_ACTION_STEP = 0.1f

/** The seek bar and the bottom row of buttons (two 48 dp rows and their padding), which the stats panel must stay above. */
private val STATS_BOTTOM_CLEARANCE = 120.dp

private val STATS_MIN_DOCKED_WIDTH = 240.dp
private val STATS_END_MARGIN = 16.dp

/** The breathing room kept between the stats panel and the transport buttons. */
private val STATS_CLUSTER_GAP = 12.dp

/**
 * The sizes of the centre transport buttons for a window this wide (R-B09, R-A10): smaller on a narrow split window so
 * the gesture seek zones are not swallowed, but never below the 48 dp touch-target minimum.
 */
private class TransportSizing(width: Dp) {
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

private val AUDIO_PANEL_TOP_CLEARANCE = 72.dp
private val AUDIO_PANEL_CLUSTER_CLEARANCE = 44.dp

/** Below this much height the panel is one row instead of a column; the column itself needs about 230 dp. */
private val AUDIO_PANEL_COLUMN_HEIGHT = 250.dp

/** A top-bar action with the full 48 dp touch target. */
@Composable
private fun TopBarIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(imageVector = icon, contentDescription = description, tint = tint)
    }
}

@Composable
private fun OverflowMenuItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(label, style = ApturaTypography.bodyMedium) },
        leadingIcon = { Icon(imageVector = icon, contentDescription = null) },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp)
    )
}

@Composable
private fun PlaybackStatusLabel(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(imageVector = icon, contentDescription = null, tint = ApturaColors.AccentPrimary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text = text,
            style = ApturaTypography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = ApturaColors.TextOnScrim
        )
    }
}

/**
 * The playback speed as a suffix on the title line, shown on phones when it is not 1.0x. It is part of the title row
 * (not a floating element) and a real 48 dp target; accent colour marks it as the one interactive piece of the title.
 */
@Composable
private fun TitleSpeedSuffix(speed: Float, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "Playback speed ${speed}x" },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "${speed}x",
            style = ApturaTypography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = ApturaColors.AccentPrimary,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun TopBarSpeedChip(speed: Float, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = ApturaColors.SurfaceScrim.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, ApturaColors.SurfaceElevated3.copy(alpha = 0.6f)),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .padding(horizontal = 2.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Speed,
                contentDescription = "Speed",
                tint = ApturaColors.TextMediumEmphasis,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "${speed}x",
                style = ApturaTypography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = ApturaColors.TextHighEmphasis
            )
        }
    }
}

@Composable
private fun PlayerStatsOverlayHost(
    statsProvider: () -> org.aptura.player.domain.model.PlaybackStatsInfo,
    onCloseClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    StatsOverlay(
        stats = statsProvider(),
        onCloseClick = onCloseClick,
        modifier = modifier
    )
}

@Composable
private fun PlayerCompatibilityExplainerHost(
    failedCodecName: String?,
    failureReason: String?,
    statsProvider: () -> org.aptura.player.domain.model.PlaybackStatsInfo,
    currentStrategy: Int,
    onStrategySelected: (Int) -> Unit,
    onDismissRequest: () -> Unit
) {
    CompatibilityExplainerSheet(
        failedCodecName = failedCodecName,
        failureReason = failureReason,
        activeDecoderPath = statsProvider().decoderPath,
        currentStrategy = currentStrategy,
        onStrategySelected = onStrategySelected,
        onDismissRequest = onDismissRequest
    )
}
