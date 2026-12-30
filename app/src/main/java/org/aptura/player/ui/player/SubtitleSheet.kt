@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.ui.player

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.selectable
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.ui.components.ApturaTextButton
import org.aptura.player.ui.components.ApturaOutlinedButton
import org.aptura.player.ui.components.ApturaButton
import org.aptura.player.ui.components.NoticeBanner
import org.aptura.player.ui.components.bottomSheetScrollInterceptor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography

import androidx.compose.material.icons.filled.Info
import org.aptura.player.domain.model.DetectedSidecarSubtitle

/**
 * Studio-Grade Subtitle Control & Calibration Sheet.
 *
 * Provides a 3-tab segmented interface:
 * 1. Tracks & Import (manage embedded tracks, sidecars, web search, and recent downloads)
 * 2. Synchronization (tactile delay calibration with offset visualizer and continuous slider)
 * 3. Style & Appearance (live cinematic subtitle preview, font size, palette swatches, backdrop mode)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubtitleSheet(
    uiState: PlayerUiState,
    onDismissRequest: () -> Unit,
    onSubtitleTrackSelected: (Int?) -> Unit,
    onSubtitleDelayChanged: (Long) -> Unit,
    onImportSubtitleClick: () -> Unit,
    onRemoveExternalSubtitle: (String) -> Unit = {},
    onSubtitleFontSizeChanged: (Int) -> Unit,
    onSubtitleTextColorChanged: (String) -> Unit,
    onSubtitleBackgroundChanged: (Boolean) -> Unit,
    onSubtitleBackgroundOpacityChanged: (Int) -> Unit = {},
    onSubtitleBottomOffsetChanged: (Int) -> Unit = {},
    onSubtitleUseSystemStyleChanged: (Boolean) -> Unit = {},
    onSubtitleEncodingChanged: (String?) -> Unit = {},
    onSearchWebClick: () -> Unit = {},
    onAttachRecentSubtitle: (DetectedSidecarSubtitle) -> Unit = {},
    onDismissRecentSubtitle: () -> Unit = {},
    initialTab: Int = 0,
    modifier: Modifier = Modifier
) {
    var selectedTab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab) }
    val haptic = LocalHapticFeedback.current

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ApturaColors.SurfaceElevated2,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            val activeTrackLabel = remember(uiState.selectedSubtitleTrackIndex, uiState.subtitleTracks) {
                val active = uiState.subtitleTracks.firstOrNull { it.index == uiState.selectedSubtitleTrackIndex }
                active?.label ?: if (uiState.selectedSubtitleTrackIndex == null) AppText.get(R.string.common_off) else AppText.get(R.string.player_default)
            }
            PlayerSheetHeader(
                icon = Icons.Default.Subtitles,
                title = stringResource(R.string.common_subtitles),
                subtitle = stringResource(R.string.player_showing, activeTrackLabel),
                subtitleIsActive = uiState.selectedSubtitleTrackIndex != null,
                onClose = onDismissRequest
            )

            Spacer(modifier = Modifier.height(14.dp))

            PlayerSheetTabs(
                tabs = listOf(
                    stringResource(R.string.player_tracks) to Icons.Default.Subtitles,
                    stringResource(R.string.player_timing) to Icons.Default.Sync,
                    stringResource(R.string.player_style) to Icons.Default.Palette
                ),
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it }
            )

            Spacer(modifier = Modifier.height(16.dp))

            val tracksScrollState = rememberScrollState()
            val timingScrollState = rememberScrollState()
            val styleScrollState = rememberScrollState()
            val activeTabScrollState = when (selectedTab) {
                0 -> tracksScrollState
                1 -> timingScrollState
                else -> styleScrollState
            }

            // Tab Content
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .bottomSheetScrollInterceptor()
                    .verticalScroll(activeTabScrollState)
            ) {
                when (selectedTab) {
                    0 -> SubtitleTracksTab(
                        uiState = uiState,
                        onSubtitleTrackSelected = onSubtitleTrackSelected,
                        onImportSubtitleClick = onImportSubtitleClick,
                        onRemoveExternalSubtitle = onRemoveExternalSubtitle,
                        onSearchWebClick = onSearchWebClick,
                        onAttachRecentSubtitle = onAttachRecentSubtitle,
                        onDismissRecentSubtitle = onDismissRecentSubtitle
                    )
                    1 -> SubtitleSyncTab(
                        subtitleDelayMs = uiState.subtitleDelayMs,
                        onSubtitleDelayChanged = onSubtitleDelayChanged
                    )
                    2 -> {
                        val activeTrack = uiState.subtitleTracks.firstOrNull {
                            it.index == uiState.selectedSubtitleTrackIndex
                        }
                        SubtitleStyleTab(
                            useSystemStyle = uiState.subtitleUseSystemStyle,
                            onUseSystemStyleChanged = onSubtitleUseSystemStyleChanged,
                            subtitleEncoding = uiState.subtitleEncoding,
                            onSubtitleEncodingChanged = onSubtitleEncodingChanged,
                            fontSizeSp = uiState.subtitleFontSizeSp,
                            textColorHex = uiState.subtitleTextColorHex,
                            backgroundEnabled = uiState.subtitleBackgroundEnabled,
                            backgroundOpacityPercent = uiState.subtitleBackgroundOpacityPercent,
                            bottomOffsetPercent = uiState.subtitleBottomOffsetPercent,
                            isActiveTrackImageSubtitle = activeTrack?.isImageSubtitle == true,
                            activeImageSubtitleFormatLabel = activeTrack?.imageSubtitleFormatLabel,
                            onFontSizeChanged = onSubtitleFontSizeChanged,
                            onTextColorChanged = onSubtitleTextColorChanged,
                            onBackgroundChanged = onSubtitleBackgroundChanged,
                            onBackgroundOpacityChanged = onSubtitleBackgroundOpacityChanged,
                            onBottomOffsetChanged = onSubtitleBottomOffsetChanged
                        )
                    }
                }
            }
        }
    }
}

/**
 * Tab 2: subtitle timing. The same timing control as audio sync, then tap-to-sync for when you can't tell by how much
 * the text is off: mark when the line is spoken and when its subtitle appears, in either order.
 */
@Composable
private fun SubtitleSyncTab(
    subtitleDelayMs: Long,
    onSubtitleDelayChanged: (Long) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
        SheetSection(stringResource(R.string.player_subtitle_timing)) {
            TimingOffsetControl(
                offsetMs = subtitleDelayMs,
                onOffsetChange = onSubtitleDelayChanged,
                rangeMs = 5_000L,
                stepMs = 50L,
                earlierLabel = stringResource(R.string.player_text_earlier),
                laterLabel = stringResource(R.string.player_text_later),
                label = stringResource(R.string.player_subtitle_timing),
                describe = { ms ->
                    when {
                        ms == 0L -> AppText.get(R.string.player_subtitles_follow_the_files_own_timing)
                        ms > 0L -> AppText.get(R.string.player_text_appears_later, formatOffset(ms).drop(1))
                        else -> AppText.get(R.string.player_text_appears_earlier, formatOffset(ms).drop(1))
                    }
                }
            )
        }

        var speechTimestamp by remember { mutableStateOf<Long?>(null) }
        var subtitleTimestamp by remember { mutableStateOf<Long?>(null) }
        SheetSection(
            stringResource(R.string.player_tap_to_sync),
            trailing = if (speechTimestamp != null || subtitleTimestamp != null) {
                {
                    ApturaTextButton(text = AppText.get(R.string.player_start_over), onClick = {
                        speechTimestamp = null
                        subtitleTimestamp = null
                    })
                }
            } else null
        ) {
            Text(
                text = stringResource(R.string.player_play_the_video_tap_the_first),
                style = ApturaTypography.bodyMedium,
                color = ApturaColors.TextMediumEmphasis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TapMarkButton(
                    text = if (speechTimestamp != null) stringResource(R.string.player_line_heard) else stringResource(R.string.player_i_heard_it),
                    marked = speechTimestamp != null,
                    modifier = Modifier.weight(1f)
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val now = System.currentTimeMillis()
                    val sub = subtitleTimestamp
                    if (sub != null) {
                        val delta = now - sub
                        if (delta in -10_000L..10_000L) {
                            val newDelay = (subtitleDelayMs + delta).coerceIn(-5_000L, 5_000L)
                            onSubtitleDelayChanged(newDelay)
                        }
                        speechTimestamp = null
                        subtitleTimestamp = null
                    } else {
                        speechTimestamp = now
                    }
                }
                TapMarkButton(
                    text = if (subtitleTimestamp != null) stringResource(R.string.player_text_seen) else stringResource(R.string.player_i_saw_it),
                    marked = subtitleTimestamp != null,
                    modifier = Modifier.weight(1f)
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val now = System.currentTimeMillis()
                    val voice = speechTimestamp
                    if (voice != null) {
                        val delta = voice - now
                        if (delta in -10_000L..10_000L) {
                            val newDelay = (subtitleDelayMs + delta).coerceIn(-5_000L, 5_000L)
                            onSubtitleDelayChanged(newDelay)
                        }
                        speechTimestamp = null
                        subtitleTimestamp = null
                    } else {
                        subtitleTimestamp = now
                    }
                }
            }
        }
    }
}

@Composable
private fun TapMarkButton(text: String, marked: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (marked) {
        ApturaButton(text = text, icon = Icons.Default.Check, onClick = onClick, modifier = modifier)
    } else {
        ApturaOutlinedButton(text = text, onClick = onClick, modifier = modifier)
    }
}

/** Tab 3: how subtitles look, with a preview that uses exactly these settings. */
@Composable
private fun SubtitleStyleTab(
    useSystemStyle: Boolean,
    onUseSystemStyleChanged: (Boolean) -> Unit,
    subtitleEncoding: String? = null,
    onSubtitleEncodingChanged: (String?) -> Unit = {},
    fontSizeSp: Int,
    textColorHex: String,
    backgroundEnabled: Boolean,
    backgroundOpacityPercent: Int = 70,
    bottomOffsetPercent: Int = 9,
    isActiveTrackImageSubtitle: Boolean = false,
    activeImageSubtitleFormatLabel: String? = null,
    onFontSizeChanged: (Int) -> Unit,
    onTextColorChanged: (String) -> Unit,
    onBackgroundChanged: (Boolean) -> Unit,
    onBackgroundOpacityChanged: (Int) -> Unit = {},
    onBottomOffsetChanged: (Int) -> Unit = {}
) {
    val haptic = LocalHapticFeedback.current
    val previewTextColor = remember(textColorHex) {
        try {
            Color(android.graphics.Color.parseColor(textColorHex))
        } catch (_: Throwable) {
            Color.White
        }
    }
    val previewBottomPadding = (bottomOffsetPercent.coerceIn(2, 25) * 1.8f).dp
    val previewBoxAlpha = (backgroundOpacityPercent.coerceIn(25, 100) / 100f)

    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
        if (isActiveTrackImageSubtitle) {
            val formatName = activeImageSubtitleFormatLabel ?: stringResource(R.string.player_image)
            NoticeBanner(
                icon = Icons.Default.Info,
                title = stringResource(R.string.player_image_subtitles_active),
                message = stringResource(R.string.player_tracks_contain_pre_rendered_bitmap_images, formatName),
                tint = ApturaColors.StatusInfo
            ) {}
        }
        // A frame-like preview: the subtitle sits where it will on the video, over a picture-like gradient.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Brush.verticalGradient(listOf(Color(0xFF2A3442), Color(0xFF151A22), Color(0xFF0A0C10)))
                )
                .border(1.dp, ApturaColors.BorderSubtle, RoundedCornerShape(16.dp))
                .semantics(mergeDescendants = true) { contentDescription = AppText.get(R.string.player_subtitle_preview) },
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = Modifier
                    .padding(bottom = previewBottomPadding, start = 16.dp, end = 16.dp)
                    .then(
                        if (backgroundEnabled) {
                            Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color.Black.copy(alpha = previewBoxAlpha))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        } else {
                            Modifier
                        }
                    )
            ) {
                Text(
                    text = stringResource(R.string.player_where_are_you_taking_me),
                    style = TextStyle(
                        fontSize = fontSizeSp.sp,
                        fontWeight = FontWeight.Medium,
                        color = previewTextColor,
                        textAlign = TextAlign.Center,
                        shadow = if (!backgroundEnabled) Shadow(Color.Black, Offset(2f, 2f), 4f) else null
                    )
                )
            }
        }

        SheetSection(stringResource(R.string.player_style_source)) {
            SheetSwitchRow(
                title = stringResource(R.string.player_use_system_caption_style),
                subtitle = stringResource(R.string.player_follow_android_accessibility_settings),
                checked = useSystemStyle,
                onCheckedChange = onUseSystemStyleChanged
            )
        }

        SheetSection(stringResource(R.string.player_text), modifier = Modifier.alpha(if (useSystemStyle) 0.45f else 1f)) {
            if (useSystemStyle) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ApturaColors.SurfaceElevated1,
                    border = BorderStroke(1.dp, ApturaColors.BorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.player_custom_font_size_and_color_are),
                        style = ApturaTypography.labelSmall,
                        color = ApturaColors.TextMediumEmphasis,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
            val sizes = listOf(14, 18, 22, 26)
            SheetRowText(stringResource(R.string.common_size), null)
            org.aptura.player.ui.settings.SegmentedPicker(
                options = listOf(stringResource(R.string.player_small), stringResource(R.string.player_medium), stringResource(R.string.common_large), stringResource(R.string.player_huge)),
                selectedIndex = sizes.indexOf(fontSizeSp),
                onSelect = { if (!useSystemStyle) onFontSizeChanged(sizes[it]) },
                label = stringResource(R.string.player_subtitle_size)
            )
            SheetRowText(stringResource(R.string.player_color), null)
            val palette = listOf(stringResource(R.string.player_white) to "#FFFFFF", stringResource(R.string.player_yellow) to "#FFEB3B", stringResource(R.string.settings_cyan) to "#00E5FF", stringResource(R.string.player_green) to "#00E676")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                palette.forEach { (name, hex) ->
                    val selected = textColorHex.equals(hex, ignoreCase = true)
                    val swatch = remember(hex) { Color(android.graphics.Color.parseColor(hex)) }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(selected = selected, enabled = !useSystemStyle, role = Role.RadioButton) {
                                if (!useSystemStyle) {
                                    if (!selected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onTextColorChanged(hex)
                                }
                            }
                            .padding(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .border(2.dp, if (selected) ApturaColors.AccentPrimary else Color.Transparent, CircleShape)
                                .padding(4.dp)
                                .clip(CircleShape)
                                .background(swatch),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = name,
                            style = ApturaTypography.labelMedium,
                            color = if (selected) ApturaColors.TextHighEmphasis else ApturaColors.TextMediumEmphasis
                        )
                    }
                }
            }
        }

        SheetSection(stringResource(R.string.player_readability), modifier = Modifier.alpha(if (useSystemStyle) 0.45f else 1f)) {
            SheetRowText(stringResource(R.string.player_background), stringResource(R.string.player_a_box_is_easiest_to_read))
            org.aptura.player.ui.settings.SegmentedPicker(
                options = listOf(stringResource(R.string.player_shadow), stringResource(R.string.player_box)),
                selectedIndex = if (backgroundEnabled) 1 else 0,
                onSelect = { if (!useSystemStyle) onBackgroundChanged(it == 1) },
                label = stringResource(R.string.player_subtitle_background)
            )
            if (backgroundEnabled) {
                SheetSliderRow(
                    title = stringResource(R.string.player_box_opacity),
                    subtitle = stringResource(R.string.player_how_solid_the_backdrop_sits_behind),
                    valueText = "${backgroundOpacityPercent.coerceIn(25, 100)}%",
                    value = backgroundOpacityPercent.coerceIn(25, 100).toFloat(),
                    onValueChange = { raw ->
                        if (!useSystemStyle) {
                            onBackgroundOpacityChanged(((raw / 5f).roundToInt() * 5).coerceIn(25, 100))
                        }
                    },
                    valueRange = 25f..100f
                )
            }
        }

        SheetSection(stringResource(R.string.player_position)) {
            SheetSliderRow(
                title = stringResource(R.string.player_bottom_offset),
                subtitle = stringResource(R.string.player_raise_captions_to_clear_burned_in),
                valueText = "${bottomOffsetPercent.coerceIn(2, 25)}%",
                value = bottomOffsetPercent.coerceIn(2, 25).toFloat(),
                onValueChange = { raw -> onBottomOffsetChanged(raw.roundToInt().coerceIn(2, 25)) },
                valueRange = 2f..25f
            )
        }

        SheetSection(stringResource(R.string.player_encoding)) {
            SheetRowText(stringResource(R.string.player_character_set), stringResource(R.string.player_override_encoding_if_non_english_subtitle))
            val group1 = listOf(null to stringResource(R.string.player_auto), "UTF-8" to "UTF-8", "windows-1252" to stringResource(R.string.player_western), "windows-1256" to stringResource(R.string.player_arabic))
            val group2 = listOf("GB18030" to stringResource(R.string.player_chinese), "Shift_JIS" to stringResource(R.string.player_japanese), "windows-1251" to stringResource(R.string.player_cyrillic))

            val selectedInGroup1 = group1.indexOfFirst { it.first.equals(subtitleEncoding, ignoreCase = true) }
            val selectedInGroup2 = group2.indexOfFirst { it.first.equals(subtitleEncoding, ignoreCase = true) }

            org.aptura.player.ui.settings.SegmentedPicker(
                options = group1.map { it.second },
                selectedIndex = if (selectedInGroup2 >= 0) -1 else if (selectedInGroup1 >= 0) selectedInGroup1 else 0,
                onSelect = { onSubtitleEncodingChanged(group1[it].first) },
                label = stringResource(R.string.player_common_character_encodings)
            )
            Spacer(Modifier.height(8.dp))
            org.aptura.player.ui.settings.SegmentedPicker(
                options = group2.map { it.second },
                selectedIndex = selectedInGroup2,
                onSelect = { onSubtitleEncodingChanged(group2[it].first) },
                label = stringResource(R.string.player_regional_character_encodings)
            )
        }
    }
}
