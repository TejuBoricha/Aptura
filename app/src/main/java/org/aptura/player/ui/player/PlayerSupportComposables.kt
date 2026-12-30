package org.aptura.player.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Replay5
import org.aptura.player.R
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography

/**
 * Transport seek button icon that follows the user's seek-step setting.
 */
@Composable
fun SeekStepIcon(forward: Boolean, seconds: Int, iconSize: Dp) {
    val label = stringResource(if (forward) R.string.player_forward_short else R.string.player_rewind_short, seconds)
    val dedicated = when (seconds) {
        5 -> if (forward) Icons.Filled.Forward5 else Icons.Filled.Replay5
        10 -> if (forward) Icons.Filled.Forward10 else Icons.Filled.Replay10
        30 -> if (forward) Icons.Filled.Forward30 else Icons.Filled.Replay30
        else -> null
    }
    if (dedicated != null) {
        Icon(
            imageVector = dedicated,
            contentDescription = label,
            tint = ApturaColors.TextHighEmphasis,
            modifier = Modifier.size(iconSize)
        )
    } else {
        Box(
            modifier = Modifier
                .size(iconSize)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.Replay,
                contentDescription = null,
                tint = ApturaColors.TextHighEmphasis,
                modifier = Modifier
                    .size(iconSize)
                    .graphicsLayer { scaleX = if (forward) -1f else 1f }
            )
            Text(
                text = seconds.toString(),
                style = ApturaTypography.labelSmall,
                color = ApturaColors.TextHighEmphasis,
                fontSize = (iconSize.value * 0.34f).sp
            )
        }
    }
}

internal const val AUDIO_ONLY_PANEL_TAG = "audio_only_panel"

/**
 * What the screen shows instead of the picture in audio-only mode.
 *
 * It is laid out for the room it is given: a column (artwork, title, reason, button) when there is height for it, and
 * one row (smaller artwork beside the title and the button) when there is not, as on a phone held sideways. The caller
 * gives it a region that the transport buttons and the top bar do not use.
 */
@Composable
fun AudioOnlyPanel(
    title: String,
    onShowVideo: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val buttonColors = ButtonDefaults.buttonColors(
        containerColor = ApturaColors.AccentPrimary,
        contentColor = ApturaColors.TextOnAccent
    )
    if (compact) {
        Row(
            modifier = modifier.testTag(AUDIO_ONLY_PANEL_TAG).padding(horizontal = 32.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(ApturaColors.SurfaceElevated2, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Headphones,
                    contentDescription = null,
                    tint = ApturaColors.AccentPrimary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.widthIn(max = 360.dp)) {
                Text(
                    text = title,
                    style = ApturaTypography.titleMedium,
                    color = ApturaColors.TextHighEmphasis,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = onShowVideo,
                    colors = buttonColors,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(stringResource(R.string.player_show_video))
                }
            }
        }
        return
    }
    Column(
        modifier = modifier.testTag(AUDIO_ONLY_PANEL_TAG).padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .background(ApturaColors.SurfaceElevated2, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.Headphones,
                contentDescription = null,
                tint = ApturaColors.AccentPrimary,
                modifier = Modifier.size(44.dp)
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = title,
            style = ApturaTypography.titleMedium,
            color = ApturaColors.TextHighEmphasis,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.player_audio_only_video_is_off_to),
            style = ApturaTypography.bodyMedium,
            color = ApturaColors.TextMediumEmphasis,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(onClick = onShowVideo, colors = buttonColors) {
            Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.size(8.dp))
            Text(stringResource(R.string.player_show_video))
        }
    }
}
