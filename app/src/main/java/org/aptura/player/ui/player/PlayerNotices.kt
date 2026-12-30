package org.aptura.player.ui.player

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.aptura.player.R
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography

/** The short messages at the top of the player. They stack, so two at once never cover each other. */
@Composable
internal fun BoxScope.PlayerNotices(
    uiState: PlayerUiState,
    isPipMode: Boolean,
    isFastForwarding: Boolean,
    orientationMessage: String?,
    onEvent: (PlayerEvent) -> Unit
) {
    LaunchedEffect(uiState.autoPairedSubtitleToast) {
        if (uiState.autoPairedSubtitleToast != null) {
            delay(4000L)
            onEvent(PlayerEvent.DismissNotice)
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
                                .clickable { onEvent(PlayerEvent.ShowSheet(PlayerSheet.WhyCompatibility)) }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.player_why),
                                    style = ApturaTypography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = ApturaColors.AccentPrimary
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = { onEvent(PlayerEvent.DismissCompatibilityNotice) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.common_dismiss),
                                tint = ApturaColors.TextLowEmphasis,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Floating 2.0x Fast-Forward Indicator (SCR-010f)
            AnimatedVisibility(
                visible = isFastForwarding,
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
                            text = stringResource(R.string.player_2_0x_fast_forward),
                            style = ApturaTypography.labelMedium,
                            color = ApturaColors.AccentPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Momentary Orientation Feedback Toast (SCR-010e)
            AnimatedVisibility(
                visible = orientationMessage != null,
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
                            text = orientationMessage.orEmpty(),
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
                            imageVector = Icons.Filled.Info, // the message is not always about subtitles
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
                            onClick = { onEvent(PlayerEvent.DismissNotice) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.player_dismiss_auto_pair_notification),
                                tint = ApturaColors.TextLowEmphasis,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
