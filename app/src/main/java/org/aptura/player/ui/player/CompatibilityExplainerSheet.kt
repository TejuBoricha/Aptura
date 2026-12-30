@file:kotlin.OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class
)

package org.aptura.player.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.bottomSheetScrollInterceptor

/**
 * Factual explainer sheet launched from "Why?" on the compatibility mode chip (SCR-010h, FR-PLAY-003).
 * Explains which codec failed, which platform software path is used, battery impact, and provides
 * manual decoder override controls with required plain-language descriptions.
 */
@Composable
fun CompatibilityExplainerSheet(
    failedCodecName: String?,
    failureReason: String?,
    activeDecoderPath: String,
    currentStrategy: Int,
    onStrategySelected: (Int) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ApturaColors.SurfaceElevated2,
        modifier = modifier.testTag("compatibility_explainer_sheet")
    ) {
        CompatibilityExplainerContent(
            failedCodecName = failedCodecName,
            failureReason = failureReason,
            activeDecoderPath = activeDecoderPath,
            currentStrategy = currentStrategy,
            onStrategySelected = onStrategySelected,
            onDismissRequest = onDismissRequest
        )
    }
}

@Composable
fun CompatibilityExplainerContent(
    failedCodecName: String?,
    failureReason: String?,
    activeDecoderPath: String,
    currentStrategy: Int,
    onStrategySelected: (Int) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .bottomSheetScrollInterceptor()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp)
    ) {
        PlayerSheetHeader(
            icon = Icons.Filled.Tune,
            title = stringResource(R.string.player_software_decoding),
            subtitle = stringResource(R.string.player_why_is_this_video_using_software),
            onClose = onDismissRequest,
            modifier = Modifier.padding(bottom = 16.dp)
        )

            // Factual Section 1: What Happened
            ExplainerFactCard(
                icon = Icons.Filled.Memory,
                title = stringResource(R.string.player_what_happened),
                description = if (!failedCodecName.isNullOrBlank()) {
                    stringResource(R.string.player_the_device_hardware_decoder_could_not, failedCodecName)
                } else {
                    stringResource(R.string.player_hardware_acceleration_could_not_decode_this)
                },
                detail = failureReason
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Factual Section 2: What is Being Used
            ExplainerFactCard(
                icon = Icons.Filled.Info,
                title = stringResource(R.string.player_what_is_being_used_instead),
                description = stringResource(R.string.player_aptura_switched_to_androids_software_decoder),
                detail = activeDecoderPath.takeIf { it.isNotBlank() }
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Factual Section 3: Trade-off / Impact
            ExplainerFactCard(
                icon = Icons.Filled.BatteryAlert,
                title = stringResource(R.string.player_what_it_means_for_you),
                description = stringResource(R.string.player_software_decoding_provides_maximum_format),
                detail = null
            )

            Spacer(modifier = Modifier.height(24.dp))

            // Manual Decoder Engine Strategy chooser (FR-PLAY-003, Q13)
            Text(
                text = stringResource(R.string.player_decoder_override),
                style = ApturaTypography.labelSmall,
                color = ApturaColors.TextMediumEmphasis,
                modifier = Modifier.padding(bottom = 10.dp)
            )

            val strategies = listOf(
                Triple(0, stringResource(R.string.player_auto), stringResource(R.string.player_hardware_first_then_software_if_the)),
                Triple(1, stringResource(R.string.common_hardware), stringResource(R.string.player_fastest_and_coolest_but_some_formats)),
                Triple(2, stringResource(R.string.common_software), stringResource(R.string.player_slower_and_uses_more_battery_but))
            )

            Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
                strategies.forEach { (strategy, title, description) ->
                    val isSelected = currentStrategy == strategy
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) ApturaColors.AccentPrimary.copy(alpha = 0.12f) else ApturaColors.SurfaceElevated3,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) ApturaColors.AccentPrimary else ApturaColors.BorderSubtle
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onStrategySelected(strategy) }
                            )
                    ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = ApturaTypography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSelected) ApturaColors.AccentPrimary else ApturaColors.TextHighEmphasis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = description,
                                style = ApturaTypography.bodySmall,
                                color = ApturaColors.TextMediumEmphasis
                            )
                        }

                        if (isSelected) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = stringResource(R.string.common_selected),
                                tint = ApturaColors.AccentPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

            Spacer(modifier = Modifier.height(20.dp))

            // Dismiss Button
            Button(
                onClick = onDismissRequest,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ApturaColors.SurfaceElevated3,
                    contentColor = ApturaColors.TextHighEmphasis
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(R.string.common_got_it),
                    style = ApturaTypography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

@Composable
private fun ExplainerFactCard(
    icon: ImageVector,
    title: String,
    description: String,
    detail: String?
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ApturaColors.SurfaceElevated3,
        border = BorderStroke(1.dp, ApturaColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = ApturaColors.AccentPrimary,
                modifier = Modifier
                    .size(20.dp)
                    .padding(top = 2.dp)
            )
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = title,
                    style = ApturaTypography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ApturaColors.TextHighEmphasis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = description,
                    style = ApturaTypography.bodySmall,
                    color = ApturaColors.TextMediumEmphasis
                )
                if (!detail.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = detail,
                        style = ApturaTypography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        // The card is SurfaceElevated3, the one surface low-emphasis text does not reach 4.5:1 on.
                        color = ApturaColors.TextMediumEmphasis
                    )
                }
            }
        }
    }
}
