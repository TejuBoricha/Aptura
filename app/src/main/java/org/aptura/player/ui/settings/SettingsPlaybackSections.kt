package org.aptura.player.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DecoderStrategy
import org.aptura.player.ui.player.TimingOffsetControl
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.aptura.player.core.playback.PlaybackSpeedOptions
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.theme.AccentColor
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.theme.ThemeMode
import org.aptura.player.ui.components.SpeedRail

private val ResizeModeChoices: List<String> get() = listOf(AppText.get(R.string.common_fit), AppText.get(R.string.common_fill), AppText.get(R.string.common_zoom), "16:9", "4:3")
private val SeekSteps = listOf(5, 10, 15, 30)
private val CountdownChoices = listOf(-1, 0, 5, 10, 15) // seconds: -1 is Off, 0 is Instant
private val DecoderChoices: List<String> get() = listOf(AppText.get(R.string.player_auto), AppText.get(R.string.common_hardware), AppText.get(R.string.common_software))

/** Theme, true black and accent color. */
@Composable
internal fun AppearanceSection(
    settings: ApturaSettings,
    onUpdateThemeMode: (ThemeMode) -> Unit,
    onUpdateTrueBlack: (Boolean) -> Unit,
    onUpdateAccentColor: (AccentColor) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.settings_appearance))
        SettingsPanel {
            PickerRow(
                title = stringResource(R.string.settings_theme),
                subtitle = stringResource(R.string.settings_system_follows_your_device_playback_and),
                options = ThemeMode.entries.map { it.label },
                selectedIndex = settings.themeMode.ordinal,
                onSelect = { onUpdateThemeMode(ThemeMode.entries[it]) }
            )
            PanelDivider()
            // Nothing would change with the theme pinned to Light.
            if (settings.themeMode != ThemeMode.LIGHT) {
                ToggleRow(
                    title = stringResource(R.string.settings_true_black),
                    subtitle = stringResource(R.string.settings_a_pure_black_background_when_the),
                    checked = settings.trueBlack,
                    onCheckedChange = onUpdateTrueBlack
                )
                PanelDivider()
            }
            AccentPickerRow(
                title = stringResource(R.string.settings_accent_color),
                subtitle = stringResource(R.string.settings_controls_selection_and_progress),
                selected = settings.accentColor,
                onSelect = onUpdateAccentColor
            )
        }
    }
}

/** How a new video starts and plays (SCR-013). */
@Composable
internal fun PlaybackSection(
    settings: ApturaSettings,
    onUpdateSpeed: (Float) -> Unit,
    onUpdateResizeMode: (Int) -> Unit,
    onUpdateSeekDelta: (Int) -> Unit,
    onUpdateBackgroundAudio: (Boolean) -> Unit,
    onUpdateSkipSilence: (Boolean) -> Unit,
    onUpdateAutoAdvanceCountdown: (Int) -> Unit,
    onUpdateDefaultAudioDelayMs: (Long) -> Unit,
    onUpdateDecoderStrategy: (Int) -> Unit,
    onDialog: (SettingsDialog) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.common_playback))
        SettingsPanel {
            // The same eight speeds the player offers, so any speed can also be the default.
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                RowText(stringResource(R.string.settings_default_speed), stringResource(R.string.settings_every_new_video_starts_at_this))
                Spacer(Modifier.height(6.dp))
                SpeedRail(
                    speeds = PlaybackSpeedOptions.all,
                    selectedSpeed = settings.defaultPlaybackSpeed,
                    onSelect = onUpdateSpeed,
                    label = stringResource(R.string.settings_default_speed)
                )
            }
            PanelDivider()
            PickerRow(
                title = stringResource(R.string.settings_default_aspect_ratio),
                subtitle = null,
                options = ResizeModeChoices,
                selectedIndex = settings.defaultResizeMode.takeIf { it in ResizeModeChoices.indices } ?: 0,
                onSelect = onUpdateResizeMode
            )
            PanelDivider()
            PickerRow(
                title = stringResource(R.string.settings_double_tap_skip),
                subtitle = stringResource(R.string.settings_how_far_a_double_tap_on),
                options = SeekSteps.map { stringResource(R.string.common_seconds_short, it) },
                selectedIndex = SeekSteps.indexOf(settings.seekDeltaSeconds),
                onSelect = { onUpdateSeekDelta(SeekSteps[it]) }
            )
            PanelDivider()
            PickerRow(
                title = stringResource(R.string.settings_up_next_countdown),
                subtitle = stringResource(R.string.settings_how_long_to_wait_before_the),
                options = CountdownChoices.map {
                    when (it) {
                        -1 -> stringResource(R.string.settings_countdown_off)
                        0 -> stringResource(R.string.settings_instant)
                        else -> stringResource(R.string.common_seconds_short, it)
                    }
                },
                selectedIndex = CountdownChoices.indexOf(settings.autoAdvanceCountdownSeconds).coerceAtLeast(0),
                onSelect = { onUpdateAutoAdvanceCountdown(CountdownChoices[it]) }
            )
            PanelDivider()
            ToggleRow(
                title = stringResource(R.string.settings_background_audio),
                subtitle = stringResource(R.string.settings_keep_listening_when_you_switch_apps),
                checked = settings.backgroundAudioEnabled,
                onCheckedChange = onUpdateBackgroundAudio
            )
            PanelDivider()
            ToggleRow(
                title = stringResource(R.string.common_skip_silence),
                subtitle = stringResource(R.string.settings_automatically_trim_silent_pauses_and_dead),
                checked = settings.skipSilenceEnabled,
                onCheckedChange = onUpdateSkipSilence
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Refresh,
                title = stringResource(R.string.settings_reset_playback_defaults_2),
                subtitle = stringResource(R.string.settings_speed_aspect_ratio_skip_gestures_audio),
                trailing = {
                    PillButton(
                        text = stringResource(R.string.common_reset),
                        onClick = { onDialog(SettingsDialog.RESET_PLAYBACK) }
                    )
                }
            )
            PanelDivider()
            // Decoder Engine Strategy (FR-PLAY-003, Q13)
            PickerRow(
                title = stringResource(R.string.settings_default_decoder),
                subtitle = null,
                options = DecoderChoices,
                selectedIndex = settings.defaultDecoderStrategy.takeIf { it in DecoderChoices.indices } ?: -1,
                onSelect = onUpdateDecoderStrategy,
                footer = {
                    Column {
                        AnimatedContent(
                            targetState = settings.defaultDecoderStrategy,
                            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                            label = "decoder-note"
                        ) { strategy ->
                            Text(
                                text = stringResource(R.string.settings_a_video_you_changed_in_the, decoderExplanation(strategy)),
                                style = ApturaTypography.bodySmall,
                                color = ApturaColors.TextMediumEmphasis,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                        }
                    }
                }
            )
            PanelDivider()
            // Default audio sync offset (APP-8)
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                RowText(
                    title = stringResource(R.string.settings_default_audio_sync),
                    subtitle = stringResource(R.string.settings_global_audio_delay_applied_when_a)
                )
                Spacer(Modifier.height(8.dp))
                TimingOffsetControl(
                    offsetMs = settings.defaultAudioDelayMs,
                    onOffsetChange = onUpdateDefaultAudioDelayMs,
                    rangeMs = 1000L,
                    stepMs = 50L,
                    earlierLabel = stringResource(R.string.settings_earlier),
                    laterLabel = stringResource(R.string.settings_later),
                    label = stringResource(R.string.settings_default_audio_sync),
                    describe = { ms ->
                        when {
                            ms == 0L -> AppText.get(R.string.common_sound_and_picture_are_in_sync)
                            ms > 0L -> AppText.get(R.string.settings_sound_plays_ms_after_the_picture, ms)
                            else -> AppText.get(R.string.settings_sound_plays_ms_before_the_picture, -ms)
                        }
                    }
                )
            }
        }
    }
}

/** Rotation, swipes, taps and the lock (FEAT-06, FR-CTRL-005, FR-CTRL-008). */
@Composable
internal fun GesturesSection(
    settings: ApturaSettings,
    onUpdateMatchVideoOrientation: (Boolean) -> Unit,
    onUpdateSwapSwipeGestures: (Boolean) -> Unit,
    onUpdateSwipeToSeekEnabled: (Boolean) -> Unit,
    onUpdateDoubleTapToSeekEnabled: (Boolean) -> Unit,
    onUpdateVolumeGestureEnabled: (Boolean) -> Unit,
    onUpdateBrightnessGestureEnabled: (Boolean) -> Unit,
    onUpdateHoldFor2xSpeedEnabled: (Boolean) -> Unit,
    onUpdateHoldToUnlockEnabled: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.settings_gestures_controls))
        SettingsPanel {
            ToggleRow(
                title = stringResource(R.string.settings_match_video_orientation),
                subtitle = stringResource(R.string.settings_automatically_rotate_screen_to_match_video),
                checked = settings.matchVideoOrientation,
                onCheckedChange = onUpdateMatchVideoOrientation
            )
            PanelDivider()
            ToggleRow(
                title = stringResource(R.string.settings_swap_swipe_sides),
                subtitle = if (settings.swapSwipeGestures) stringResource(R.string.settings_volume_on_left_brightness_on_right) else stringResource(R.string.settings_brightness_on_left_volume_on_right),
                checked = settings.swapSwipeGestures,
                onCheckedChange = onUpdateSwapSwipeGestures
            )
            PanelDivider()
            ToggleRow(
                title = stringResource(R.string.settings_swipe_to_seek),
                subtitle = stringResource(R.string.settings_swipe_horizontally_across_the_screen_to),
                checked = settings.swipeToSeekEnabled,
                onCheckedChange = onUpdateSwipeToSeekEnabled
            )
            PanelDivider()
            ToggleRow(
                title = stringResource(R.string.settings_double_tap_to_seek),
                subtitle = stringResource(R.string.settings_double_tap_left_or_right_edge),
                checked = settings.doubleTapToSeekEnabled,
                onCheckedChange = onUpdateDoubleTapToSeekEnabled
            )
            PanelDivider()
            ToggleRow(
                title = stringResource(R.string.settings_volume_gesture),
                subtitle = stringResource(R.string.settings_swipe_vertically_to_adjust_media_volume),
                checked = settings.volumeGestureEnabled,
                onCheckedChange = onUpdateVolumeGestureEnabled
            )
            PanelDivider()
            ToggleRow(
                title = stringResource(R.string.settings_brightness_gesture),
                subtitle = stringResource(R.string.settings_swipe_vertically_to_adjust_screen_brightness),
                checked = settings.brightnessGestureEnabled,
                onCheckedChange = onUpdateBrightnessGestureEnabled
            )
            PanelDivider()
            ToggleRow(
                title = stringResource(R.string.settings_hold_for_2x_speed),
                subtitle = stringResource(R.string.settings_press_and_hold_anywhere_on_the),
                checked = settings.holdFor2xSpeedEnabled,
                onCheckedChange = onUpdateHoldFor2xSpeedEnabled
            )
            PanelDivider()
            ToggleRow(
                title = stringResource(R.string.settings_hold_to_unlock),
                subtitle = stringResource(R.string.settings_require_touching_and_holding_unlock_so),
                checked = settings.holdToUnlockEnabled,
                onCheckedChange = onUpdateHoldToUnlockEnabled
            )
        }
    }
}

private fun decoderExplanation(strategy: Int): String = when (strategy) {
    DecoderStrategy.HARDWARE -> AppText.get(R.string.settings_hardware_only_fastest_and_coolest_but)
    DecoderStrategy.SOFTWARE -> AppText.get(R.string.settings_software_slower_and_uses_more_battery)
    else -> AppText.get(R.string.settings_auto_hardware_first_then_software_if)
}
