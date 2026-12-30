package org.aptura.player.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.aptura.player.R
import org.aptura.player.core.media.FrameCaptureCoordinator
import org.aptura.player.core.platform.AppText
import org.aptura.player.core.playback.PlaybackSpeedOptions
import org.aptura.player.domain.model.Chapter
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaButton
import org.aptura.player.ui.components.ApturaOutlinedButton
import org.aptura.player.ui.components.ApturaTextButton
import org.aptura.player.ui.components.ApturaTone
import org.aptura.player.ui.components.SpeedRail
import org.aptura.player.ui.library.MediaFormatters
import org.aptura.player.ui.settings.SegmentedPicker

/*
 * The two tabs of the Playback tools sheet, built only from the shared player controls. Every section is a labelled
 * panel; every on/off is a switch; every one-of-N is the selector switch Settings uses; every slider is ApturaSlider.
 */

@Composable
internal fun PlaybackToolsTab(
    uiState: PlayerUiState,
    onAudioOnlyChanged: (Boolean) -> Unit,
    onSkipSilenceChanged: (Boolean) -> Unit = {},
    onSpeedSelected: (Float) -> Unit,
    onResetSpeedToDefault: () -> Unit = {},
    onStartSleepTimer: (Int) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onExtendSleepTimer: (Int) -> Unit,
    onSleepAtEndOfVideo: () -> Unit,
    onSetAbPointA: () -> Unit,
    onSetAbPointB: () -> Unit,
    onClearAbRepeat: () -> Unit,
    onStepFrame: (Boolean) -> Unit,
    onCaptureFrame: () -> Unit = {},
    onAddBookmark: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onUpdateBookmarkNote: (Long, String) -> Unit,
    onToggleStatsOverlay: () -> Unit,
    onResetVideoPreferences: () -> Unit,
    positionProvider: () -> PlayerPositionState = {
        PlayerPositionState(uiState.currentPositionMs, uiState.bufferedPositionMs)
    }
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
        SheetSection(stringResource(R.string.common_playback)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SheetRowText(
                    title = stringResource(R.string.player_speed),
                    subtitle = if (uiState.speedOverridden) stringResource(R.string.player_set_for_this_video) else stringResource(R.string.player_using_the_default)
                )
                if (uiState.speedOverridden) {
                    ApturaTextButton(
                        text = stringResource(R.string.player_use_default),
                        onClick = onResetSpeedToDefault
                    )
                }
            }
            SpeedRail(
                speeds = PlaybackSpeedOptions.all,
                selectedSpeed = uiState.playbackSpeed,
                onSelect = onSpeedSelected,
                label = stringResource(R.string.common_playback_speed)
            )
            FineSpeedAdjustmentRow(
                currentSpeed = uiState.playbackSpeed,
                onSpeedSelected = onSpeedSelected
            )
            SheetSwitchRow(
                title = stringResource(R.string.common_audio_only),
                subtitle = stringResource(R.string.player_turn_the_picture_off_and_keep),
                checked = uiState.isAudioOnly,
                onCheckedChange = onAudioOnlyChanged
            )
            SheetSwitchRow(
                title = stringResource(R.string.common_skip_silence),
                subtitle = stringResource(R.string.player_fast_forward_past_quiet_pauses_in),
                checked = uiState.skipSilenceEnabled,
                onCheckedChange = onSkipSilenceChanged
            )
        }

        SleepTimerSection(
            endsAtElapsedRealtime = uiState.sleepTimerEndsAtElapsedRealtime,
            remainingMs = rememberSleepTimerRemainingMs(uiState.sleepTimerEndsAtElapsedRealtime),
            totalMs = uiState.sleepTimerTotalMs,
            expired = uiState.sleepTimerExpired,
            atEndOfVideo = uiState.sleepAtEndOfVideo,
            onStart = onStartSleepTimer,
            onCancel = onCancelSleepTimer,
            onExtend = onExtendSleepTimer,
            onSleepAtEndOfVideo = onSleepAtEndOfVideo
        )

        val pointA = uiState.abRepeat.pointA
        val pointB = uiState.abRepeat.pointB
        SheetSection(
            stringResource(R.string.player_repeat_a_part),
            trailing = if (pointA != null || pointB != null) {
                { ApturaTextButton(text = AppText.get(R.string.common_clear), onClick = onClearAbRepeat) }
            } else null
        ) {
            SheetRowText(
                title = when {
                    pointA != null && pointB != null ->
                        stringResource(R.string.player_looping, MediaFormatters.formatDuration(pointA), MediaFormatters.formatDuration(pointB))
                    pointA != null -> stringResource(R.string.player_start_set_at, MediaFormatters.formatDuration(pointA))
                    else -> stringResource(R.string.player_a_b_repeat)
                },
                subtitle = when {
                    pointA != null && pointB != null -> null
                    pointA != null -> stringResource(R.string.player_play_to_where_the_part_ends)
                    else -> stringResource(R.string.player_set_where_the_part_starts_and)
                }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AbButton(
                    label = if (pointA != null) stringResource(R.string.player_start, MediaFormatters.formatDuration(pointA)) else stringResource(R.string.player_set_start),
                    set = pointA != null,
                    onClick = onSetAbPointA,
                    modifier = Modifier.weight(1f)
                )
                AbButton(
                    label = if (pointB != null) stringResource(R.string.player_end, MediaFormatters.formatDuration(pointB)) else stringResource(R.string.player_set_end),
                    set = pointB != null,
                    onClick = onSetAbPointB,
                    enabled = pointA != null,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        SheetSection(
            stringResource(R.string.player_frame_by_frame),
            trailing = if (FrameCaptureCoordinator.isSupported) {
                { ApturaTextButton(text = AppText.get(R.string.player_save_frame), onClick = onCaptureFrame) }
            } else null
        ) {
            // To the millisecond: frame stepping is how people find an exact cut, and m:ss can't tell frames apart.
            FrameStepPositionRow(positionProvider = positionProvider)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ApturaOutlinedButton(
                    text = stringResource(R.string.player_previous),
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    onClick = { onStepFrame(false) },
                    modifier = Modifier.weight(1f)
                )
                ApturaOutlinedButton(
                    text = stringResource(R.string.player_next),
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    onClick = { onStepFrame(true) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        SheetSection(
            stringResource(R.string.player_bookmarks),
            trailing = {
                AddBookmarkAtPositionButton(
                    positionProvider = positionProvider,
                    onClick = onAddBookmark
                )
            }
        ) {
            if (uiState.bookmarks.isEmpty()) {
                SheetRowText(stringResource(R.string.player_no_bookmarks_yet), stringResource(R.string.player_add_one_to_jump_back_to))
            } else {
                var editingId by remember { mutableStateOf<Long?>(null) }
                var editingText by remember { mutableStateOf("") }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    uiState.bookmarks.forEach { bookmark ->
                        BookmarkRow(
                            time = MediaFormatters.formatDuration(bookmark.timestampMs),
                            note = bookmark.note,
                            editing = editingId == bookmark.id,
                            editingText = editingText,
                            onEditingTextChange = { editingText = it },
                            onJump = { onSeekTo(bookmark.timestampMs) },
                            onEdit = {
                                if (editingId == bookmark.id) {
                                    editingId = null
                                } else {
                                    editingId = bookmark.id
                                    editingText = bookmark.note
                                }
                            },
                            onSave = {
                                onUpdateBookmarkNote(bookmark.id, editingText)
                                editingId = null
                            },
                            onDelete = { onDeleteBookmark(bookmark.id) }
                        )
                    }
                }
            }
        }

        SheetSection(stringResource(R.string.player_for_troubleshooting)) {
            SheetSwitchRow(
                title = stringResource(R.string.player_playback_stats),
                subtitle = stringResource(R.string.player_decoder_resolution_frame_rate_and_dropped),
                checked = uiState.isStatsOverlayVisible,
                onCheckedChange = { onToggleStatsOverlay() }
            )
            SheetRowText(
                title = stringResource(R.string.player_reset_this_video),
                subtitle = stringResource(R.string.player_speed_aspect_ratio_decoder_and_audio)
            )
            ApturaOutlinedButton(
                text = stringResource(R.string.player_reset_to_defaults),
                onClick = {
                    onResetVideoPreferences()
                    android.widget.Toast.makeText(context, AppText.get(R.string.player_this_videos_settings_were_reset), android.widget.Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun FrameStepPositionRow(positionProvider: () -> PlayerPositionState) {
    val posMs = positionProvider().currentPositionMs
    SheetRowText(
        title = stringResource(R.string.player_at_position, "${MediaFormatters.formatDuration(posMs)}.${java.lang.String.format(java.util.Locale.US, "%03d", posMs.coerceAtLeast(0L) % 1000)}"),
        subtitle = stringResource(R.string.player_pauses_the_video_and_moves_one)
    )
}

@Composable
private fun AddBookmarkAtPositionButton(
    positionProvider: () -> PlayerPositionState,
    onClick: () -> Unit
) {
    val posMs = positionProvider().currentPositionMs
    ApturaTextButton(
        text = stringResource(R.string.player_add_at, MediaFormatters.formatDuration(posMs)),
        onClick = onClick,
        tone = ApturaTone.Accent
    )
}

@Composable
private fun AbButton(label: String, set: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean = true) {
    if (set) {
        ApturaButton(text = label, icon = Icons.Default.Check, onClick = onClick, tone = ApturaTone.Neutral, enabled = enabled, modifier = modifier)
    } else {
        ApturaOutlinedButton(text = label, onClick = onClick, enabled = enabled, modifier = modifier)
    }
}

@Composable
private fun BookmarkRow(
    time: String,
    note: String,
    editing: Boolean,
    editingText: String,
    onEditingTextChange: (String) -> Unit,
    onJump: () -> Unit,
    onEdit: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button, onClick = onJump)
                    .padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = time,
                    style = ApturaTypography.labelLarge,
                    color = ApturaColors.AccentPrimary,
                    modifier = Modifier
                        .background(ApturaColors.AccentSubtle, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = note.ifBlank { stringResource(R.string.player_untitled_bookmark) },
                    style = ApturaTypography.bodyLarge,
                    color = if (note.isBlank()) ApturaColors.TextMediumEmphasis else ApturaColors.TextHighEmphasis,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.player_rename_bookmark), tint = ApturaColors.TextMediumEmphasis, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.player_delete_bookmark), tint = ApturaColors.TextMediumEmphasis, modifier = Modifier.size(20.dp))
            }
        }
        if (editing) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)) {
                OutlinedTextField(
                    value = editingText,
                    onValueChange = onEditingTextChange,
                    placeholder = { Text(stringResource(R.string.player_name_this_moment), color = ApturaColors.TextLowEmphasis) },
                    singleLine = true,
                    textStyle = ApturaTypography.bodyLarge.copy(color = ApturaColors.TextHighEmphasis),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ApturaColors.AccentPrimary,
                        unfocusedBorderColor = ApturaColors.BorderSubtle,
                        cursorColor = ApturaColors.AccentPrimary
                    ),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                ApturaButton(text = stringResource(R.string.player_save), onClick = onSave)
            }
        }
    }
}

@Composable
internal fun PictureTab(
    uiState: PlayerUiState,
    /** The screen's brightness for this player, 0.01..1, or null where there is no window to set it on. */
    brightness: Float? = null,
    onBrightnessChanged: (Float) -> Unit = {},
    onResizeModeSelected: (AspectRatioMode) -> Unit,
    onResetResizeModeToDefault: () -> Unit = {},
    onRotationChanged: (Int) -> Unit = {},
    onMirrorToggle: (Boolean) -> Unit = {},
    onNightModeToggle: (Boolean) -> Unit,
    onNightModeWarmthChanged: (Float) -> Unit,
    onContrastChanged: (Float) -> Unit,
    onSaturationChanged: (Float) -> Unit,
    onResetPictureAdjustment: () -> Unit,
    onDecoderStrategyChanged: (Int) -> Unit
) {
    val picture = uiState.pictureAdjustment
    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
        SheetSection(
            stringResource(R.string.player_aspect_ratio),
            trailing = if (uiState.resizeModeOverridden) {
                { ApturaTextButton(text = AppText.get(R.string.player_use_default), onClick = onResetResizeModeToDefault) }
            } else {
                {
                    Text(
                        text = AppText.get(R.string.player_using_the_default),
                        style = ApturaTypography.bodySmall,
                        color = ApturaColors.TextLowEmphasis,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }
        ) {
            SegmentedPicker(
                options = AspectRatioMode.entries.map { it.label },
                selectedIndex = uiState.resizeMode.ordinal,
                onSelect = { index ->
                    val mode = AspectRatioMode.entries[index]
                    if (mode != uiState.resizeMode) onResizeModeSelected(mode)
                },
                label = stringResource(R.string.player_aspect_ratio)
            )
        }

        SheetSection(stringResource(R.string.player_transform)) {
            SegmentedPicker(
                options = listOf("0°", "90°", "180°", "270°"),
                selectedIndex = listOf(0, 90, 180, 270).indexOf(picture.rotationDegrees).coerceAtLeast(0),
                onSelect = { index ->
                    val degrees = listOf(0, 90, 180, 270)[index]
                    onRotationChanged(degrees)
                },
                label = stringResource(R.string.player_rotation)
            )
            SheetSwitchRow(
                title = stringResource(R.string.player_mirror_flip),
                subtitle = stringResource(R.string.player_flip_video_horizontally),
                checked = picture.isMirrored,
                onCheckedChange = onMirrorToggle
            )
        }

        SheetSection(
            stringResource(R.string.player_picture),
            trailing = if (picture.contrast != 1f || picture.saturation != 1f || picture.isNightModeEnabled || picture.rotationDegrees != 0 || picture.isMirrored) {
                { ApturaTextButton(text = AppText.get(R.string.common_reset), onClick = onResetPictureAdjustment) }
            } else null
        ) {
            // The same brightness the swipe on the left half of the picture changes, for anyone who cannot make that
            // gesture: a tap on the track sets it (audit A11Y-06). It is not part of Reset: it is the screen, not the picture.
            if (brightness != null) {
                SheetSliderRow(
                    title = stringResource(R.string.common_brightness),
                    subtitle = stringResource(R.string.player_of_the_screen_until_you_leave),
                    valueText = "${(brightness * 100).roundToInt()}%",
                    value = brightness,
                    onValueChange = onBrightnessChanged,
                    valueRange = WindowBrightness.MIN..1f
                )
            }
            SheetSliderRow(
                title = stringResource(R.string.player_contrast),
                valueText = relativePercent(picture.contrast),
                value = picture.contrast,
                onValueChange = { onContrastChanged(snapToPercent(it)) },
                valueRange = 0.5f..1.5f,
                origin = 1f
            )
            SheetSliderRow(
                title = stringResource(R.string.player_color),
                valueText = relativePercent(picture.saturation),
                value = picture.saturation,
                onValueChange = { onSaturationChanged(snapToPercent(it)) },
                valueRange = 0f..2f,
                origin = 1f
            )
            SheetSwitchRow(
                title = stringResource(R.string.player_night_mode),
                subtitle = stringResource(R.string.player_warmer_colors_for_watching_in_the),
                checked = picture.isNightModeEnabled,
                onCheckedChange = onNightModeToggle
            )
            if (picture.isNightModeEnabled) {
                SheetSliderRow(
                    title = stringResource(R.string.player_warmth),
                    valueText = "${(picture.nightModeWarmth * 100).roundToInt()}%",
                    value = picture.nightModeWarmth,
                    onValueChange = onNightModeWarmthChanged,
                    valueRange = 0.1f..0.8f
                )
            }
        }

        SheetSection(
            stringResource(R.string.player_decoder),
            trailing = {
                Text(
                    text = if (uiState.decoderOverridden) stringResource(R.string.player_set_for_this_video) else stringResource(R.string.player_using_the_default),
                    style = ApturaTypography.bodySmall,
                    color = ApturaColors.TextLowEmphasis,
                    modifier = Modifier.padding(end = 4.dp)
                )
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Triple(0, stringResource(R.string.player_auto), stringResource(R.string.player_hardware_first_then_software_if_the)),
                    Triple(1, stringResource(R.string.common_hardware), stringResource(R.string.player_fastest_and_coolest_but_some_formats)),
                    Triple(2, stringResource(R.string.common_software), stringResource(R.string.player_slower_and_uses_more_battery_but))
                ).forEach { (strategy, title, description) ->
                    SheetOptionRow(
                        title = title,
                        subtitle = description,
                        selected = uiState.decoderStrategy == strategy,
                        onClick = { onDecoderStrategyChanged(strategy) }
                    )
                }
            }
        }
    }
}

/** 1.10 → "+10%", 0.90 → "−10%", 1.0 → "Normal": how far a picture setting is from the original. */
private fun relativePercent(factor: Float): String {
    val percent = ((factor - 1f) * 100f).roundToInt()
    return when {
        percent == 0 -> AppText.get(R.string.player_normal)
        percent > 0 -> AppText.leftToRight("+$percent%")
        else -> AppText.leftToRight("−${-percent}%")
    }
}

/** Whole percent steps, so "Normal" is reachable by dragging and the value never reads +0.3%. */
private fun snapToPercent(factor: Float): Float = (factor * 100f).roundToInt() / 100f

@Composable
internal fun ChaptersTab(
    chapters: List<Chapter>,
    currentPositionProvider: () -> Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    if (chapters.isEmpty()) {
        androidx.compose.foundation.layout.Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 32.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.player_no_chapters_available_for_this_video),
                style = ApturaTypography.bodyMedium,
                color = ApturaColors.TextMediumEmphasis
            )
        }
    } else {
        val currentPos = currentPositionProvider()
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = modifier
                .fillMaxWidth()
                .testTag("ChaptersTab")
        ) {
            chapters.forEachIndexed { index, chapter ->
                val nextChapter = chapters.getOrNull(index + 1)
                val chapterEndMs = chapter.endTimeMs ?: nextChapter?.startTimeMs
                val isActive = if (chapterEndMs != null) {
                    currentPos in chapter.startTimeMs until chapterEndMs
                } else {
                    currentPos >= chapter.startTimeMs && (index == chapters.lastIndex || currentPos < (nextChapter?.startTimeMs ?: Long.MAX_VALUE))
                }

                ChapterItemRow(
                    index = index + 1,
                    chapter = chapter,
                    isActive = isActive,
                    onClick = { onSeekTo(chapter.startTimeMs) }
                )
            }
        }
    }
}
