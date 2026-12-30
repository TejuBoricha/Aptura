package org.aptura.player.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography

internal val CAPTION_SIDE_PADDING = 6.dp

/** Captions grow with the text size, so the room they need grows with it; without that room only the icons show. */
internal fun playerCaptionsFit(width: Dp, fontScale: Float, minWidthAtNormalText: Dp): Boolean =
    width >= minWidthAtNormalText * fontScale.coerceAtLeast(1f)

/** One or two short words: the button already carries the full name for TalkBack. */
internal fun playModeCaption(mode: PlayMode): String = when (mode) {
    PlayMode.NORMAL -> AppText.get(R.string.player_in_order)
    PlayMode.REPEAT_ONE -> AppText.get(R.string.player_repeat_1)
    PlayMode.REPEAT_ALL -> AppText.get(R.string.player_repeat_all)
    PlayMode.SHUFFLE -> AppText.get(R.string.common_shuffle)
}

/** A player action with its name under the icon where there is room (IMP-04). At least 48 dp either way. */
@Composable
internal fun CaptionedIconButton(
    icon: ImageVector,
    description: String,
    caption: String,
    showCaption: Boolean,
    tint: Color,
    onClick: () -> Unit
) {
    if (!showCaption) {
        IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
            Icon(imageVector = icon, contentDescription = description, tint = tint)
        }
        return
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .widthIn(min = 56.dp)
            .heightIn(min = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(imageVector = icon, contentDescription = description, tint = tint, modifier = Modifier.size(24.dp))
        Text(
            text = caption,
            style = ApturaTypography.labelSmall.copy(letterSpacing = 0.sp),
            color = ApturaColors.TextOnScrim,
            maxLines = 1,
            softWrap = false,
            // The description above is the accessible name; reading the caption too would say everything twice.
            // The padding keeps the names of neighbouring buttons apart when large text makes them wider than the button.
            modifier = Modifier.padding(horizontal = CAPTION_SIDE_PADDING).clearAndSetSemantics {}
        )
    }
}
