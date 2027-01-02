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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import org.aptura.player.R
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.ErrorTaxonomy
import org.aptura.player.core.platform.AppText
import org.aptura.player.core.platform.safeStartActivity
import org.aptura.player.core.playback.PlaybackSpeedOptions
import org.aptura.player.domain.model.DecoderStrategy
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
    onEvent: (PlayerEvent) -> Unit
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
                text = stringResource(R.string.player_cant_play_this_video),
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
            val isSoftwareAlreadyAttempted = uiState.isCompatibilityMode || uiState.decoderStrategy == DecoderStrategy.SOFTWARE
            val failureExplanation = if (isSoftwareAlreadyAttempted && uiState.errorTaxonomyCode == "UNSUPPORTED_PROFILE") {
                stringResource(R.string.player_neither_hardware_nor_platform_software_decoders)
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
                    Toast.makeText(context, AppText.get(R.string.common_direct_file_paths_cannot_be_opened), Toast.LENGTH_SHORT).show()
                } else {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "video/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.safeStartActivity(intent, chooserTitle = AppText.get(R.string.player_open_video_with), errorMessage = AppText.get(R.string.player_no_external_video_player_found))
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (uiState.canSwitchToSoftware && !isSoftwareAlreadyAttempted) {
                    Button(
                        onClick = {
                            onEvent(PlayerEvent.SetDecoder(2))
                            onEvent(PlayerEvent.Retry)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ApturaColors.AccentPrimary,
                            contentColor = ApturaColors.TextOnAccent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.player_try_software_decoding), fontWeight = FontWeight.SemiBold)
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
                        Text(stringResource(R.string.player_open_in_another_app), fontWeight = FontWeight.SemiBold)
                    }
                }

                if (uiState.isRecoverableError) {
                    OutlinedButton(
                        onClick = { onEvent(PlayerEvent.Retry) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ApturaColors.TextHighEmphasis),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.player_retry), fontWeight = FontWeight.SemiBold)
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
                        Text(stringResource(R.string.player_open_in_another_app))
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
                            Toast.makeText(context, AppText.get(R.string.player_diagnostics_copied_to_clipboard), Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ApturaColors.TextMediumEmphasis),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.player_diagnostics), style = ApturaTypography.labelMedium)
                    }

                    OutlinedButton(
                        onClick = { onEvent(PlayerEvent.Back) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ApturaColors.TextMediumEmphasis),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.player_go_back), style = ApturaTypography.labelMedium)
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
    onPickSubtitle: () -> Unit,
    onCaptureFrame: () -> Unit,
    onEvent: (PlayerEvent) -> Unit
) {
    if (isPipMode) return

    // 7. Up Next Auto-Advance Countdown Overlay (SCR-010g)
    if (uiState.isEnded && uiState.autoAdvanceCountdownSeconds != null) {
        UpNextOverlay(
            countdownSeconds = uiState.autoAdvanceCountdownSeconds,
            nextTitle = uiState.nextItemTitle ?: stringResource(R.string.player_next_video),
            nextDurationMs = uiState.nextItemDurationMs,
            onPlayNow = { onEvent(PlayerEvent.PlayNextNow) },
            onReplay = { onEvent(PlayerEvent.Replay) },
            onCancel = { onEvent(PlayerEvent.CancelUpNext) },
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
            onDismiss = { onEvent(PlayerEvent.ShowSheet(null)) },
            onJumpToItem = { onEvent(PlayerEvent.JumpToQueueItem(it)) },
            onMoveItem = { from, to -> onEvent(PlayerEvent.MoveQueueItem(from, to)) },
            onRemoveItem = { onEvent(PlayerEvent.RemoveQueueItem(it)) },
            onClearQueue = { onEvent(PlayerEvent.ClearQueue) },
            onTogglePlayMode = { onEvent(PlayerEvent.NextPlayMode) },
            onUndoClearQueue = { onEvent(PlayerEvent.UndoClearQueue) }
        )
    }

    // 7c. Speed Selection Sheet (SCR-010b)
    if (uiState.isSpeedSheetVisible) {
        ModalBottomSheet(
            onDismissRequest = { onEvent(PlayerEvent.ShowSheet(null)) },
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
                    title = stringResource(R.string.common_playback_speed),
                    subtitle = if (uiState.playbackSpeed == 1f) stringResource(R.string.player_normal) else "${uiState.playbackSpeed}x",
                    subtitleIsActive = uiState.playbackSpeed != 1f,
                    onClose = { onEvent(PlayerEvent.ShowSheet(null)) },
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                SpeedRail(
                    speeds = PlaybackSpeedOptions.all,
                    selectedSpeed = uiState.playbackSpeed,
                    onSelect = { onEvent(PlayerEvent.SetSpeed(it)) },
                    label = stringResource(R.string.common_playback_speed)
                )
                Spacer(modifier = Modifier.height(12.dp))
                FineSpeedAdjustmentRow(
                    currentSpeed = uiState.playbackSpeed,
                    onSpeedSelected = { onEvent(PlayerEvent.SetSpeed(it)) }
                )
                if (uiState.speedOverridden) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.player_set_for_this_video),
                            style = ApturaTypography.bodySmall,
                            color = ApturaColors.TextLowEmphasis
                        )
                        ApturaTextButton(
                            text = stringResource(R.string.player_use_default),
                            onClick = { onEvent(PlayerEvent.ResetSpeed) }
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
            onDismissRequest = { onEvent(PlayerEvent.ShowSheet(null)) },
            onAudioTrackSelected = { onEvent(PlayerEvent.SelectAudioTrack(it)) },
            onAudioDelayChanged = { onEvent(PlayerEvent.SetAudioDelay(it)) },
            onApplyAudioDelayToAll = { onEvent(PlayerEvent.ApplyAudioDelayToAll) },
            onResetAudioDelayToDefault = { onEvent(PlayerEvent.ResetAudioDelay) },
            onEqualizerEnabledChanged = { onEvent(PlayerEvent.SetEqualizerEnabled(it)) },
            onEqualizerPresetSelected = { onEvent(PlayerEvent.SetEqualizerPreset(it)) },
            onEqualizerBandChanged = { bandIndex, levelMilliBels -> onEvent(PlayerEvent.SetEqualizerBand(bandIndex, levelMilliBels)) },
            onBassBoostChanged = { onEvent(PlayerEvent.SetBassBoost(it)) },
            onVirtualizerChanged = { onEvent(PlayerEvent.SetVirtualizer(it)) },
            onLoudnessBoostChanged = { onEvent(PlayerEvent.SetLoudnessBoost(it)) }
        )
    }

    // 9. Subtitle Track & Sync Sheet (SCR-010c)
    if (uiState.isSubtitleSheetVisible) {
        SubtitleSheet(
            uiState = uiState,
            onDismissRequest = { onEvent(PlayerEvent.ShowSheet(null)) },
            onSubtitleTrackSelected = { onEvent(PlayerEvent.SelectSubtitleTrack(it)) },
            onSubtitleDelayChanged = { onEvent(PlayerEvent.SetSubtitleDelay(it)) },
            onImportSubtitleClick = onPickSubtitle,
            onRemoveExternalSubtitle = { onEvent(PlayerEvent.RemoveSubtitleFile(it)) },
            onSubtitleFontSizeChanged = { onEvent(PlayerEvent.SetSubtitleFontSize(it)) },
            onSubtitleTextColorChanged = { onEvent(PlayerEvent.SetSubtitleTextColor(it)) },
            onSubtitleBackgroundChanged = { onEvent(PlayerEvent.SetSubtitleBackground(it)) },
            onSubtitleBackgroundOpacityChanged = { onEvent(PlayerEvent.SetSubtitleBackgroundOpacity(it)) },
            onSubtitleBottomOffsetChanged = { onEvent(PlayerEvent.SetSubtitleBottomOffset(it)) },
            onSubtitleUseSystemStyleChanged = { onEvent(PlayerEvent.SetSubtitleSystemStyle(it)) },
            onSubtitleEncodingChanged = { onEvent(PlayerEvent.SetSubtitleEncoding(it)) },
            onSearchWebClick = { onEvent(PlayerEvent.ShowSheet(PlayerSheet.WebSearch)) },
            onAttachRecentSubtitle = { onEvent(PlayerEvent.AttachRecentSubtitle(it)) },
            onDismissRecentSubtitle = { onEvent(PlayerEvent.DismissRecentSubtitle) }
        )
    }

    // 9b. Subtitle Web Search Assistant Dialog
    if (uiState.isWebSearchDialogVisible) {
        WebSearchDialog(
            initialQuery = uiState.cleanSearchQuery.ifBlank { uiState.videoTitle },
            onDismissRequest = { onEvent(PlayerEvent.ShowSheet(null)) },
            onLaunchSearch = { query, provider -> onEvent(PlayerEvent.SearchWebForSubtitles(query, provider)) }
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
            onDismissRequest = { onEvent(PlayerEvent.ShowSheet(null)) },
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
                    title = stringResource(R.string.player_playback_tools),
                    subtitle = stringResource(R.string.player_speed_timer_loop_picture_and_more),
                    onClose = { onEvent(PlayerEvent.ShowSheet(null)) },
                    modifier = Modifier.padding(bottom = 14.dp)
                )

                val tabs = if (uiState.chapters.isNotEmpty()) {
                    listOf(
                        stringResource(R.string.common_playback) to Icons.Filled.Tune,
                        stringResource(R.string.player_picture) to Icons.Filled.AspectRatio,
                        stringResource(R.string.player_chapters) to Icons.AutoMirrored.Filled.List
                    )
                } else {
                    listOf(
                        stringResource(R.string.common_playback) to Icons.Filled.Tune,
                        stringResource(R.string.player_picture) to Icons.Filled.AspectRatio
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
                            onAudioOnlyChanged = { onEvent(PlayerEvent.SetAudioOnly(it)) },
                            onSkipSilenceChanged = { onEvent(PlayerEvent.SetSkipSilence(it)) },
                            onSpeedSelected = { onEvent(PlayerEvent.SetSpeed(it)) },
                            onResetSpeedToDefault = { onEvent(PlayerEvent.ResetSpeed) },
                            onStartSleepTimer = { onEvent(PlayerEvent.StartSleepTimer(it)) },
                            onCancelSleepTimer = { onEvent(PlayerEvent.CancelSleepTimer) },
                            onExtendSleepTimer = { onEvent(PlayerEvent.ExtendSleepTimer(it)) },
                            onSleepAtEndOfVideo = { onEvent(PlayerEvent.SleepAtEndOfVideo) },
                            onSetAbPointA = { onEvent(PlayerEvent.SetLoopStart) },
                            onSetAbPointB = { onEvent(PlayerEvent.SetLoopEnd) },
                            onClearAbRepeat = { onEvent(PlayerEvent.ClearLoop) },
                            onStepFrame = { onEvent(PlayerEvent.StepFrame(it)) },
                            onCaptureFrame = onCaptureFrame,
                            onAddBookmark = { onEvent(PlayerEvent.AddBookmark) },
                            onSeekTo = { position ->
                                onEvent(PlayerEvent.ScrubStart(position))
                                onEvent(PlayerEvent.ScrubEnd)
                            },
                            onDeleteBookmark = { onEvent(PlayerEvent.DeleteBookmark(it)) },
                            onUpdateBookmarkNote = { id, note -> onEvent(PlayerEvent.UpdateBookmarkNote(id, note)) },
                            onToggleStatsOverlay = { onEvent(PlayerEvent.ToggleStats) },
                            onResetVideoPreferences = { onEvent(PlayerEvent.ResetVideoChoices) },
                            positionProvider = positionProvider
                        )
                    }
                    1 -> {
                        PictureTab(
                            uiState = uiState,
                            brightness = brightnessLevel,
                            onBrightnessChanged = onBrightnessLevelChange,
                            onResizeModeSelected = { onEvent(PlayerEvent.SetResizeMode(it)) },
                            onResetResizeModeToDefault = { onEvent(PlayerEvent.ResetResizeMode) },
                            onRotationChanged = { onEvent(PlayerEvent.SetRotation(it)) },
                            onMirrorToggle = { onEvent(PlayerEvent.SetMirrored(it)) },
                            onNightModeToggle = { onEvent(PlayerEvent.SetNightMode(it)) },
                            onNightModeWarmthChanged = { onEvent(PlayerEvent.SetNightWarmth(it)) },
                            onContrastChanged = { onEvent(PlayerEvent.SetContrast(it)) },
                            onSaturationChanged = { onEvent(PlayerEvent.SetSaturation(it)) },
                            onResetPictureAdjustment = { onEvent(PlayerEvent.ResetPicture) },
                            onDecoderStrategyChanged = { onEvent(PlayerEvent.SetDecoder(it)) }
                        )
                    }
                    else -> {
                        ChaptersTab(
                            chapters = uiState.chapters,
                            currentPositionProvider = { positionProvider().currentPositionMs },
                            onSeekTo = { position ->
                                onEvent(PlayerEvent.ScrubStart(position))
                                onEvent(PlayerEvent.ScrubEnd)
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
            activeDecoderPath = statsProvider().decoderPath.ifBlank { stringResource(R.string.player_auto_hardware) },
            currentStrategy = uiState.decoderStrategy,
            onStrategySelected = { onEvent(PlayerEvent.SetDecoder(it)) },
            onDismissRequest = { onEvent(PlayerEvent.ShowSheet(null)) }
        )
    }

    // 12. Chapters Sheet (FEAT-10, FR-CTRL-011)
    if (uiState.isChaptersSheetVisible) {
        ModalBottomSheet(
            onDismissRequest = { onEvent(PlayerEvent.ShowSheet(null)) },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = ApturaColors.SurfaceElevated1,
            contentColor = ApturaColors.TextHighEmphasis,
            dragHandle = null
        ) {
            ChaptersSheet(
                chapters = uiState.chapters,
                currentPositionProvider = { positionProvider().currentPositionMs },
                onChapterSelected = { chapter ->
                    onEvent(PlayerEvent.ScrubStart(chapter.startTimeMs))
                    onEvent(PlayerEvent.ScrubEnd)
                    onEvent(PlayerEvent.ShowSheet(null))
                },
                onDismiss = { onEvent(PlayerEvent.ShowSheet(null)) }
            )
        }
    }
}
