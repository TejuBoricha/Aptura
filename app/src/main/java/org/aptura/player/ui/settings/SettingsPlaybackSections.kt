package org.aptura.player.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

private val ResizeModeChoices = listOf("Fit", "Fill", "Zoom", "16:9", "4:3")
private val SeekSteps = listOf(5, 10, 15, 30)
private val CountdownChoices = listOf(-1, 0, 5, 10, 15) // seconds: -1 is Off, 0 is Instant
private val DecoderChoices = listOf("Auto", "Hardware", "Software")

/** Theme, true black and accent color. */
@Composable
internal fun AppearanceSection(
    settings: ApturaSettings,
    onUpdateThemeMode: (ThemeMode) -> Unit,
    onUpdateTrueBlack: (Boolean) -> Unit,
    onUpdateAccentColor: (AccentColor) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("Appearance")
        SettingsPanel {
            PickerRow(
                title = "Theme",
                subtitle = "System follows your device. Playback and its menus always stay dark.",
                options = ThemeMode.entries.map { it.label },
                selectedIndex = settings.themeMode.ordinal,
                onSelect = { onUpdateThemeMode(ThemeMode.entries[it]) }
            )
            PanelDivider()
            // Nothing would change with the theme pinned to Light.
            if (settings.themeMode != ThemeMode.LIGHT) {
                ToggleRow(
                    title = "True black",
                    subtitle = "A pure black background when the theme is dark",
                    checked = settings.trueBlack,
                    onCheckedChange = onUpdateTrueBlack
                )
                PanelDivider()
            }
            AccentPickerRow(
                title = "Accent color",
                subtitle = "Controls, selection and progress",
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
        SectionLabel("Playback")
        SettingsPanel {
            // The same eight speeds the player offers, so any speed can also be the default.
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                RowText("Default speed", "Every new video starts at this speed")
                Spacer(Modifier.height(6.dp))
                SpeedRail(
                    speeds = PlaybackSpeedOptions.all,
                    selectedSpeed = settings.defaultPlaybackSpeed,
                    onSelect = onUpdateSpeed,
                    label = "Default speed"
                )
            }
            PanelDivider()
            PickerRow(
                title = "Default aspect ratio",
                subtitle = null,
                options = ResizeModeChoices,
                selectedIndex = settings.defaultResizeMode.takeIf { it in ResizeModeChoices.indices } ?: 0,
                onSelect = onUpdateResizeMode
            )
            PanelDivider()
            PickerRow(
                title = "Double-tap skip",
                subtitle = "How far a double-tap on the video jumps",
                options = SeekSteps.map { "${it}s" },
                selectedIndex = SeekSteps.indexOf(settings.seekDeltaSeconds),
                onSelect = { onUpdateSeekDelta(SeekSteps[it]) }
            )
            PanelDivider()
            PickerRow(
                title = "Up next countdown",
                subtitle = "How long to wait before the next video starts",
                options = CountdownChoices.map {
                    when (it) {
                        -1 -> "Off"
                        0 -> "Instant"
                        else -> "${it}s"
                    }
                },
                selectedIndex = CountdownChoices.indexOf(settings.autoAdvanceCountdownSeconds).coerceAtLeast(0),
                onSelect = { onUpdateAutoAdvanceCountdown(CountdownChoices[it]) }
            )
            PanelDivider()
            ToggleRow(
                title = "Background audio",
                subtitle = "Keep listening when you switch apps or lock the screen",
                checked = settings.backgroundAudioEnabled,
                onCheckedChange = onUpdateBackgroundAudio
            )
            PanelDivider()
            ToggleRow(
                title = "Skip silence",
                subtitle = "Automatically trim silent pauses and dead air during playback",
                checked = settings.skipSilenceEnabled,
                onCheckedChange = onUpdateSkipSilence
            )
            PanelDivider()
            ActionRow(
                icon = Icons.Default.Refresh,
                title = "Reset playback defaults",
                subtitle = "Speed, aspect ratio, skip, gestures, audio sync and decoder",
                trailing = {
                    PillButton(
                        text = "Reset",
                        onClick = { onDialog(SettingsDialog.RESET_PLAYBACK) }
                    )
                }
            )
            PanelDivider()
            // Decoder Engine Strategy (FR-PLAY-003, Q13)
            PickerRow(
                title = "Default decoder",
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
                                text = "${decoderExplanation(strategy)}. A video you changed in the player keeps its own choice.",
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
                    title = "Default audio sync",
                    subtitle = "Global audio delay applied when a video has no per-video override"
                )
                Spacer(Modifier.height(8.dp))
                TimingOffsetControl(
                    offsetMs = settings.defaultAudioDelayMs,
                    onOffsetChange = onUpdateDefaultAudioDelayMs,
                    rangeMs = 1000L,
                    stepMs = 50L,
                    earlierLabel = "Earlier",
                    laterLabel = "Later",
                    label = "Default audio sync",
                    describe = { ms ->
                        when {
                            ms == 0L -> "Sound and picture are in sync"
                            ms > 0L -> "Sound plays ${ms} ms after the picture"
                            else -> "Sound plays ${-ms} ms before the picture"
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
        SectionLabel("Gestures & controls")
        SettingsPanel {
            ToggleRow(
                title = "Match video orientation",
                subtitle = "Automatically rotate screen to match video dimensions when playback begins",
                checked = settings.matchVideoOrientation,
                onCheckedChange = onUpdateMatchVideoOrientation
            )
            PanelDivider()
            ToggleRow(
                title = "Swap swipe sides",
                subtitle = if (settings.swapSwipeGestures) "Volume on left, brightness on right" else "Brightness on left, volume on right",
                checked = settings.swapSwipeGestures,
                onCheckedChange = onUpdateSwapSwipeGestures
            )
            PanelDivider()
            ToggleRow(
                title = "Swipe to seek",
                subtitle = "Swipe horizontally across the screen to scrub through video",
                checked = settings.swipeToSeekEnabled,
                onCheckedChange = onUpdateSwipeToSeekEnabled
            )
            PanelDivider()
            ToggleRow(
                title = "Double-tap to seek",
                subtitle = "Double-tap left or right edge to skip backward or forward",
                checked = settings.doubleTapToSeekEnabled,
                onCheckedChange = onUpdateDoubleTapToSeekEnabled
            )
            PanelDivider()
            ToggleRow(
                title = "Volume gesture",
                subtitle = "Swipe vertically to adjust media volume",
                checked = settings.volumeGestureEnabled,
                onCheckedChange = onUpdateVolumeGestureEnabled
            )
            PanelDivider()
            ToggleRow(
                title = "Brightness gesture",
                subtitle = "Swipe vertically to adjust screen brightness",
                checked = settings.brightnessGestureEnabled,
                onCheckedChange = onUpdateBrightnessGestureEnabled
            )
            PanelDivider()
            ToggleRow(
                title = "Hold for 2x speed",
                subtitle = "Press and hold anywhere on the screen during playback for 2x speed",
                checked = settings.holdFor2xSpeedEnabled,
                onCheckedChange = onUpdateHoldFor2xSpeedEnabled
            )
            PanelDivider()
            ToggleRow(
                title = "Hold to unlock",
                subtitle = "Require touching and holding Unlock so palm contact or children don't exit Lock mode",
                checked = settings.holdToUnlockEnabled,
                onCheckedChange = onUpdateHoldToUnlockEnabled
            )
        }
    }
}

private fun decoderExplanation(strategy: Int): String = when (strategy) {
    1 -> "Hardware only: fastest and coolest, but a format without a hardware decoder won't play"
    2 -> "Software: slower and uses more battery, but can rescue a video the hardware decoder garbles"
    else -> "Auto: hardware first, then software if the hardware decoder fails"
}
