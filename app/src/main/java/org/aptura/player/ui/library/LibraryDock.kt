package org.aptura.player.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.aptura.player.R
import org.aptura.player.core.media.MediaTransferProgress
import org.aptura.player.core.platform.AppText
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.StableSystemBars

internal const val LIBRARY_DOCK_TAG = "library_dock"

/** The video the player holds while the library is on screen. */
data class NowPlaying(
    val uri: String,
    val title: String,
    val isPlaying: Boolean,
    /** Sound without the picture: it goes on in the library, and is paused and resumed there. */
    val isAudioOnly: Boolean
)

/** What the person can do with [NowPlaying]. */
class NowPlayingActions(
    /** Back to the player, playing. */
    val onOpen: () -> Unit,
    val onTogglePlay: () -> Unit,
    val onClose: () -> Unit
)

/** A copy or move under way, as the dock shows it. */
internal data class TransferStatus(
    val progress: MediaTransferProgress,
    val isMove: Boolean,
    val isCancelling: Boolean
)

/**
 * What goes on while the library is used: a copy or move, and the video the player still holds. It sits at the bottom,
 * under the list, and never covers it (launch audit IMP-11 and ADD-04).
 */
@Composable
internal fun LibraryDock(
    transfer: TransferStatus?,
    onOpenTransfer: () -> Unit,
    nowPlaying: NowPlaying?,
    nowPlayingProgress: () -> Float,
    nowPlayingActions: NowPlayingActions?,
    modifier: Modifier = Modifier
) {
    val playing = nowPlaying.takeIf { nowPlayingActions != null }
    if (transfer == null && playing == null) return
    Surface(color = ApturaColors.SurfaceElevated1, modifier = modifier.fillMaxWidth().testTag(LIBRARY_DOCK_TAG)) {
        Column {
            HorizontalDivider(color = ApturaColors.BorderSubtle)
            Column(
                modifier = Modifier.windowInsetsPadding(
                    StableSystemBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                )
            ) {
                if (transfer != null) TransferBar(transfer, onOpenTransfer)
                if (transfer != null && playing != null) HorizontalDivider(color = ApturaColors.BorderSubtle)
                if (playing != null && nowPlayingActions != null) {
                    NowPlayingBar(playing, nowPlayingProgress, nowPlayingActions)
                }
            }
        }
    }
}

@Composable
private fun NowPlayingBar(nowPlaying: NowPlaying, progress: () -> Float, actions: NowPlayingActions) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClickLabel = stringResource(R.string.library_open_the_player), role = Role.Button, onClick = actions.onOpen)
                    .heightIn(min = 60.dp)
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (nowPlaying.isAudioOnly) {
                    Icon(
                        imageVector = Icons.Rounded.Headphones,
                        contentDescription = null,
                        tint = ApturaColors.AccentPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = nowPlaying.title,
                        style = ApturaTypography.titleSmall,
                        color = ApturaColors.TextHighEmphasis,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            nowPlaying.isPlaying && nowPlaying.isAudioOnly -> stringResource(R.string.library_playing_sound_only)
                            nowPlaying.isPlaying -> stringResource(R.string.library_playing)
                            nowPlaying.isAudioOnly -> stringResource(R.string.library_paused_sound_only)
                            else -> stringResource(R.string.library_paused)
                        },
                        style = ApturaTypography.bodySmall,
                        color = ApturaColors.TextMediumEmphasis,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(onClick = actions.onTogglePlay, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = if (nowPlaying.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (nowPlaying.isPlaying) stringResource(R.string.common_pause) else stringResource(R.string.common_play),
                    tint = ApturaColors.TextHighEmphasis
                )
            }
            IconButton(onClick = actions.onClose, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.library_close_the_player),
                    tint = ApturaColors.TextMediumEmphasis
                )
            }
        }
        DockProgress(progress)
    }
}

@Composable
private fun TransferBar(transfer: TransferStatus, onOpen: () -> Unit) {
    val progress = transfer.progress
    val percent = "${(progress.fraction * 100f).roundToInt()}%"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.library_show_details), role = Role.Button, onClick = onOpen)
            .semantics(mergeDescendants = true) { stateDescription = percent }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (transfer.isCancelling) stringResource(R.string.library_cancelling) else transferTitle(progress, transfer.isMove),
                    style = ApturaTypography.titleSmall,
                    color = ApturaColors.TextHighEmphasis,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = progress.currentName.ifBlank { stringResource(R.string.library_preparing) },
                    style = ApturaTypography.bodySmall,
                    color = ApturaColors.TextMediumEmphasis,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(modifier = Modifier.clearAndSetSemantics {}) {
                Text(
                    text = percent,
                    style = ApturaTypography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    color = ApturaColors.TextHighEmphasis
                )
            }
        }
        DockProgress { progress.fraction }
    }
}

/** "Copying 3 videos", in the dock and in the dialog it opens. */
internal fun transferTitle(progress: MediaTransferProgress, isMove: Boolean): String =
    AppText.count(if (isMove) R.plurals.library_moving else R.plurals.library_copying, progress.totalFiles, progress.totalFiles)

/** Only drawing: the text beside it says the same to a screen reader. */
@Composable
private fun DockProgress(progress: () -> Float) {
    LinearProgressIndicator(
        progress = progress,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 6.dp)
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
            .clearAndSetSemantics {},
        color = ApturaColors.AccentPrimary,
        trackColor = ApturaColors.ControlTrack,
        gapSize = 0.dp,
        drawStopIndicator = {}
    )
}
