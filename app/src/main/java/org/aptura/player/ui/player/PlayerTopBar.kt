package org.aptura.player.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.library.MediaFormatters

/** Width below which the top bar keeps only the title and the most important chips and moves the rest to a menu. */
private val TOP_BAR_INLINE_MIN_WIDTH = 560.dp

/** The title, what the player is doing next, and the actions for the picture's shape and place. */
@Composable
internal fun PlayerTopBar(
    uiState: PlayerUiState,
    screenWidth: Dp,
    orientation: PlayerOrientation,
    orientationSupported: Boolean,
    pipSupported: Boolean,
    onEvent: (PlayerEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(ApturaColors.SurfaceScrim, Color.Transparent)
                )
            )
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .keepTouches()
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { onEvent(PlayerEvent.Back) },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.common_back),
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
                        TitleSpeedSuffix(uiState.playbackSpeed) { onEvent(PlayerEvent.ShowSheet(PlayerSheet.Speed)) }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                val orientationTint = if (orientation.isLocked) ApturaColors.AccentPrimary else ApturaColors.TextMediumEmphasis
                val aspectTint = if (uiState.resizeMode != AspectRatioMode.FIT) ApturaColors.AccentPrimary else ApturaColors.TextMediumEmphasis

                // On a phone the title is the primary orientation cue, so the secondary actions move into an
                // overflow menu instead of squeezing it down to "lo…" (audit P1-10).
                val compactTopBar = screenWidth < TOP_BAR_INLINE_MIN_WIDTH
                val showCaptions = playerCaptionsFit(screenWidth, LocalDensity.current.fontScale, TOP_BAR_INLINE_MIN_WIDTH)
                var overflowOpen by remember { mutableStateOf(false) }
                LaunchedEffect(overflowOpen) {
                    onEvent(PlayerEvent.PauseAutoHide(overflowOpen))
                }

                if (!compactTopBar) {
                    if (orientationSupported) {
                        CaptionedIconButton(Icons.Filled.ScreenRotation, stringResource(R.string.player_screen_orientation), stringResource(R.string.player_rotate), showCaptions, orientationTint, orientation.onToggle)
                    }
                    if (pipSupported) {
                        CaptionedIconButton(Icons.Filled.PictureInPictureAlt, stringResource(R.string.player_picture_in_picture), stringResource(R.string.player_pop_up), showCaptions, ApturaColors.TextHighEmphasis) {
                            onEvent(PlayerEvent.EnterPip)
                        }
                    }
                    CaptionedIconButton(Icons.Filled.AspectRatio, stringResource(R.string.player_aspect_ratio), stringResource(R.string.player_aspect), showCaptions, aspectTint) {
                        onEvent(PlayerEvent.NextResizeMode)
                    }

                    TopBarSpeedChip(uiState.playbackSpeed) { onEvent(PlayerEvent.ShowSheet(PlayerSheet.Speed)) }
                }

                // Queue button (SCR-010f, FR-CTRL-001) - prominent chip when queue has multiple items
                if (uiState.queueItems.size > 1) {
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onEvent(PlayerEvent.ShowSheet(PlayerSheet.Queue))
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
                                contentDescription = stringResource(R.string.player_playback_queue),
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
                            description = stringResource(R.string.player_more_options),
                            tint = ApturaColors.TextHighEmphasis,
                            onClick = { overflowOpen = true }
                        )
                        DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                            OverflowMenuItem(Icons.Filled.Speed, stringResource(R.string.player_playback_speed_x_2, uiState.playbackSpeed)) {
                                overflowOpen = false
                                onEvent(PlayerEvent.ShowSheet(PlayerSheet.Speed))
                            }
                            OverflowMenuItem(Icons.Filled.AspectRatio, stringResource(R.string.player_aspect_ratio)) {
                                overflowOpen = false
                                onEvent(PlayerEvent.NextResizeMode)
                            }
                            if (orientationSupported) {
                                OverflowMenuItem(Icons.Filled.ScreenRotation, stringResource(R.string.player_screen_orientation)) {
                                    overflowOpen = false
                                    orientation.onToggle()
                                }
                            }
                            if (pipSupported) {
                                OverflowMenuItem(Icons.Filled.PictureInPictureAlt, stringResource(R.string.player_picture_in_picture)) {
                                    overflowOpen = false
                                    onEvent(PlayerEvent.EnterPip)
                                }
                            }
                        }
                    }
                }
            }
            PlaybackStatusRow(uiState, onEvent)
        }
    }
}

@Composable
private fun PlaybackStatusRow(uiState: PlayerUiState, onEvent: (PlayerEvent) -> Unit) {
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
                    if (sleepExpired) onEvent(PlayerEvent.ExtendSleepTimer(5)) else onEvent(PlayerEvent.ShowSheet(PlayerSheet.Advanced))
                }
                .heightIn(min = 48.dp)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (sleepLeft != null) {
                PlaybackStatusLabel(Icons.Filled.Bedtime, stringResource(R.string.player_sleep_in, MediaFormatters.formatDuration(sleepLeft)))
            } else if (sleepAtEnd) {
                PlaybackStatusLabel(Icons.Filled.Bedtime, stringResource(R.string.player_sleep_at_end))
            } else if (sleepExpired) {
                PlaybackStatusLabel(Icons.Filled.Bedtime, stringResource(R.string.player_sleep_ended_5_min))
            }
            if (looping) {
                PlaybackStatusLabel(Icons.Filled.Repeat, stringResource(R.string.player_a_b_loop))
            }
        }
    }
}

/** Touches on the bar stay there: they must not reach the gesture layer behind it. */
internal fun Modifier.keepTouches(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown()
        do {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}

/** A top-bar action with the full 48 dp touch target. */
@Composable
private fun TopBarIconButton(
    icon: ImageVector,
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
    icon: ImageVector,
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
private fun PlaybackStatusLabel(icon: ImageVector, text: String) {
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
            .semantics(mergeDescendants = true) { contentDescription = AppText.get(R.string.player_playback_speed_x, speed) },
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
                contentDescription = stringResource(R.string.player_speed),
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
