package org.aptura.player.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.core.media.MediaPlayability
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import org.aptura.player.ui.components.ApturaTextButton
import org.aptura.player.ui.components.NoticeBanner
import org.aptura.player.ui.components.ApturaTone
import androidx.compose.ui.text.style.Hyphens

/** A compact fact over the title ("MKV", "4K", "3.9 GB"). */
@Composable
internal fun SpecChip(text: String) {
    Text(
        text = text,
        style = ApturaTypography.labelMedium,
        color = ApturaColors.TextMediumEmphasis,
        maxLines = 1,
        modifier = Modifier
            .background(ApturaColors.SurfaceElevated3, RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    )
}

/** Warning compatibility badge shown when the file requires a codec this device lacks (audit PROD-G3). */
@Composable
internal fun WarningSpecChip(text: String) {
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = text,
        style = ApturaTypography.labelMedium,
        color = ApturaColors.StatusWarning,
        maxLines = 1,
        modifier = Modifier
            .background(ApturaColors.SurfaceElevated3, shape)
            .border(1.dp, ApturaColors.StatusWarning.copy(alpha = 0.4f), shape)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    )
}

@Composable
internal fun PlayabilityNotice(
    playability: MediaPlayability,
    canOpenInExternalApp: Boolean,
    onOpenWithClick: () -> Unit
) {
    val (title, message) = when (playability) {
        is MediaPlayability.VideoUnsupported ->
            stringResource(R.string.library_may_not_play_here) to
                stringResource(R.string.library_this_device_has_no_video_decoder, playability.codecLabel)
        is MediaPlayability.AudioUnsupported -> {
            val codecs = playability.unsupportedCodecs.joinToString(", ")
            stringResource(R.string.library_audio_may_not_play_here) to
                stringResource(R.string.library_this_device_has_no_decoder_for, codecs)
        }
        MediaPlayability.Unknown, MediaPlayability.Playable -> return
    }
    NoticeBanner(
        icon = Icons.Default.WarningAmber,
        title = title,
        message = message,
        tint = ApturaColors.StatusWarning
    ) {
        if (canOpenInExternalApp) {
            ApturaTextButton(
                text = stringResource(R.string.library_open_in_another_player),
                onClick = onOpenWithClick,
                tone = ApturaTone.Accent
            )
        }
    }
    Spacer(Modifier.height(14.dp))
}

/** An icon over a short label: the secondary actions as one even row instead of a wall of outlined buttons. */
@Composable
internal fun QuickAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .background(ApturaColors.SurfaceElevated2, CircleShape)
                .border(1.dp, ApturaColors.BorderSubtle, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = ApturaColors.TextHighEmphasis, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            // A word too long for its column is split with a hyphen, not anywhere.
            style = ApturaTypography.labelMedium.copy(fontFeatureSettings = "", hyphens = Hyphens.Auto),
            color = ApturaColors.TextMediumEmphasis,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

/** A labelled group of rows on its own panel, the same grouping Settings uses. */
@Composable
internal fun DetailsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Spacer(Modifier.height(22.dp))
    Text(
        text = title.uppercase(),
        style = ApturaTypography.labelSmall.copy(letterSpacing = 1.4.sp),
        color = ApturaColors.TextMediumEmphasis,
        modifier = Modifier
            .padding(start = 4.dp, bottom = 8.dp)
            .semantics { heading() }
    )
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ApturaColors.SurfaceElevated2)
            .border(1.dp, ApturaColors.BorderSubtle, shape)
            .padding(vertical = 4.dp),
        content = content
    )
}

/**
 * A missing item is not a broken item: the file is gone, so every action that needs bytes is replaced by
 * the one action that makes sense. This keeps Play, Rename, Share and Delete from failing silently.
 */
@Composable
internal fun MissingVideoNotice(onRemoveMissingClick: () -> Unit) {
    NoticeBanner(
        icon = Icons.Default.FolderOff,
        title = stringResource(R.string.library_file_unavailable),
        message = stringResource(R.string.library_it_may_have_been_moved_deleted),
        tint = ApturaColors.StatusError
    ) {
        ApturaTextButton(text = stringResource(R.string.library_remove_from_library), onClick = onRemoveMissingClick, tone = ApturaTone.Destructive)
    }
}

@Composable
internal fun MetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = ApturaTypography.bodyMedium,
            color = ApturaColors.TextMediumEmphasis,
            modifier = Modifier.width(112.dp)
        )
        Text(
            text = value,
            style = ApturaTypography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            color = ApturaColors.TextHighEmphasis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}
