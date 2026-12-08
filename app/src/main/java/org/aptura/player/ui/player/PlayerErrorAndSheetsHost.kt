package org.aptura.player.ui.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.ErrorTaxonomy
import org.aptura.player.core.platform.safeStartActivity
import org.aptura.player.core.playback.PlaybackSpeedOptions
import org.aptura.player.domain.model.DetectedSidecarSubtitle
import org.aptura.player.domain.model.EqualizerPreset
import org.aptura.player.domain.model.PlaybackStatsInfo
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaTextButton
import org.aptura.player.ui.components.SpeedRail
import org.aptura.player.ui.components.bottomSheetScrollInterceptor

/**
 * Playback Error State Banner (SCR-010x, FR-PLAY-003), extracted from `PlayerScreen.kt`.
 */
@Composable
internal fun BoxScope.PlayerErrorOverlay(
    uiState: PlayerUiState,
    onDecoderStrategyChanged: (Int) -> Unit,
    onRetryPlayback: () -> Unit,
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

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
                        style = ApturaTypography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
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
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(20.dp))

            val openExternalVideo: () -> Unit = {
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
            }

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
                        onClick = openExternalVideo,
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
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ApturaColors.TextHighEmphasis),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Retry", fontWeight = FontWeight.SemiBold)
                    }
                }

                if (!isSoftwareAlreadyAttempted && uiState.videoUri.isNotBlank()) {
                    OutlinedButton(
                        onClick = openExternalVideo,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ApturaColors.TextHighEmphasis),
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
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clip = ClipData.newPlainText("Aptura Diagnostics", diagText)
                            clipboard?.setPrimaryClip(clip)
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            Toast.makeText(context, "Diagnostics copied to clipboard", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ApturaColors.TextMediumEmphasis),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Diagnostics", style = ApturaTypography.labelMedium)
                    }

                    OutlinedButton(
                        onClick = onBackClick,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ApturaColors.TextMediumEmphasis),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Go back", style = ApturaTypography.labelMedium)
                    }
                }
            }
        }
    }
}

/**
 * Unified modal sheet and Up Next overlay host for `PlayerScreen` (SCR-010b..SCR-010h).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerModalSheetsHost(
    uiState: PlayerUiState,
    isPipMode: Boolean,
    brightnessLevel: Float,
    onBrightnessLevelChange: (Float) -> Unit,
    positionProvider: () -> PlayerPositionState,
    statsProvider: () -> PlaybackStatsInfo,
    onPlayNextImmediately: () -> Unit,
    onReplayCurrentItem: () -> Unit,
    onCancelAutoAdvance: () -> Unit,
    onQueueSheetVisible: (Boolean) -> Unit,
    onJumpToQueueItem: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onRemoveQueueItem: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onPlayModeToggle: () -> Unit,
    onUndoClearQueue: () -> Unit,
    onSpeedSheetVisible: (Boolean) -> Unit,
    onSpeedSelected: (Float) -> Unit,
    onResetSpeedToDefault: () -> Unit,
    onAudioSheetVisible: (Boolean) -> Unit,
    onAudioTrackSelected: (Int?) -> Unit,
    onAudioDelayChanged: (Long) -> Unit,
    onApplyAudioDelayToAll: () -> Unit,
    onResetAudioDelayToDefault: () -> Unit,
    onEqualizerEnabledChanged: (Boolean) -> Unit,
    onEqualizerPresetSelected: (EqualizerPreset) -> Unit,
    onEqualizerBandChanged: (Int, Int) -> Unit,
    onBassBoostChanged: (Int) -> Unit,
    onVirtualizerChanged: (Int) -> Unit,
    onLoudnessBoostChanged: (Int) -> Unit,
    onSubtitleSheetVisible: (Boolean) -> Unit,
    onSubtitleTrackSelected: (Int?) -> Unit,
    onSubtitleDelayChanged: (Long) -> Unit,
    onLaunchSubtitlePicker: () -> Unit,
    onRemoveExternalSubtitle: (String) -> Unit,
    onSubtitleFontSizeChanged: (Int) -> Unit,
    onSubtitleTextColorChanged: (String) -> Unit,
    onSubtitleBackgroundChanged: (Boolean) -> Unit,
    onSubtitleBackgroundOpacityChanged: (Int) -> Unit,
    onSubtitleBottomOffsetChanged: (Int) -> Unit,
    onSubtitleUseSystemStyleChanged: (Boolean) -> Unit,
    onSubtitleEncodingChanged: (String?) -> Unit,
    onSearchWebClick: () -> Unit,
    onAttachRecentSubtitle: (DetectedSidecarSubtitle) -> Unit,
    onDismissRecentSubtitle: () -> Unit,
    onDismissWebSearchDialog: () -> Unit,
    onLaunchWebSearch: (String, Int) -> Unit,
    onAdvancedSheetVisible: (Boolean) -> Unit,
    onAudioOnlyChanged: (Boolean) -> Unit,
    onSkipSilenceChanged: (Boolean) -> Unit,
    onStartSleepTimer: (Int) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onExtendSleepTimer: (Int) -> Unit,
    onSleepAtEndOfVideo: () -> Unit,
    onSetAbPointA: () -> Unit,
    onSetAbPointB: () -> Unit,
    onClearAbRepeat: () -> Unit,
    onStepFrame: (Boolean) -> Unit,
    onCaptureFrame: () -> Unit,
    onAddBookmark: () -> Unit,
    onScrubStart: (Long) -> Unit,
    onScrubEnd: () -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onUpdateBookmarkNote: (Long, String) -> Unit,
    onToggleStatsOverlay: () -> Unit,
    onResetVideoPreferences: () -> Unit,
    onResizeModeSelected: (AspectRatioMode) -> Unit,
    onResetResizeModeToDefault: () -> Unit,
    onRotationChanged: (Int) -> Unit,
    onMirrorToggle: (Boolean) -> Unit,
    onNightModeToggle: (Boolean) -> Unit,
    onNightModeWarmthChanged: (Float) -> Unit,
    onContrastChanged: (Float) -> Unit,
    onSaturationChanged: (Float) -> Unit,
    onResetPictureAdjustment: () -> Unit,
    onDecoderStrategyChanged: (Int) -> Unit,
    onDismissWhyCompatibilitySheet: () -> Unit,
    onChaptersSheetVisible: (Boolean) -> Unit
) {
    if (isPipMode) return

    // 7. Up Next Auto-Advance Countdown Overlay (SCR-010g)
    if (uiState.isEnded && uiState.autoAdvanceCountdownSeconds != null) {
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
    if (uiState.isQueueSheetVisible) {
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
    if (uiState.isSpeedSheetVisible) {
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
    if (uiState.isAudioSheetVisible) {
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
    if (uiState.isSubtitleSheetVisible) {
        SubtitleSheet(
            uiState = uiState,
            onDismissRequest = { onSubtitleSheetVisible(false) },
            onSubtitleTrackSelected = onSubtitleTrackSelected,
            onSubtitleDelayChanged = onSubtitleDelayChanged,
            onImportSubtitleClick = onLaunchSubtitlePicker,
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
    if (uiState.isWebSearchDialogVisible) {
        WebSearchDialog(
            initialQuery = uiState.cleanSearchQuery.ifBlank { uiState.videoTitle },
            onDismissRequest = onDismissWebSearchDialog,
            onLaunchSearch = onLaunchWebSearch
        )
    }

    // 10. Playback & Display Settings Sheet (SCR-010e)
    if (uiState.isAdvancedSheetVisible) {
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
                            onCaptureFrame = onCaptureFrame,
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
                            onBrightnessChanged = onBrightnessLevelChange,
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
    if (uiState.isWhyCompatibilitySheetVisible) {
        CompatibilityExplainerSheet(
            failedCodecName = uiState.failedCodecName,
            failureReason = uiState.failureReason,
            activeDecoderPath = statsProvider().decoderPath,
            currentStrategy = uiState.decoderStrategy,
            onStrategySelected = onDecoderStrategyChanged,
            onDismissRequest = onDismissWhyCompatibilitySheet
        )
    }

    // 12. Chapters Sheet (FEAT-10, FR-CTRL-011)
    if (uiState.isChaptersSheetVisible) {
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
