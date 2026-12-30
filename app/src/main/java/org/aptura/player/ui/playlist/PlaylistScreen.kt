package org.aptura.player.ui.playlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.playlist.Playlist
import org.aptura.player.domain.playlist.PlaylistVideo
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaButton
import org.aptura.player.ui.components.ApturaDialog
import org.aptura.player.ui.components.ApturaMenuItem
import org.aptura.player.ui.components.ApturaOutlinedButton
import org.aptura.player.ui.components.ApturaTone
import org.aptura.player.ui.library.MediaFormatters
import org.aptura.player.ui.library.VideoThumbnail

/** What can be done with one playlist. */
class PlaylistActions(
    /** Plays these videos in this order, starting with the one at the index. */
    val onPlay: (List<DomainMediaItem>, Int) -> Unit,
    /** Moves one place to where another one is now. */
    val onMove: (itemId: Long, targetItemId: Long) -> Unit,
    val onRemove: (itemId: Long) -> Unit,
    val onRename: (String) -> Unit,
    val onExport: () -> Unit,
    val onDelete: () -> Unit
)

/** One playlist and its videos (launch audit ADD-02). [videos] is null until they have been read. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistScreen(
    playlist: Playlist,
    videos: List<PlaylistVideo>?,
    otherNames: List<String>,
    actions: PlaylistActions,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    PlaylistPage(
        title = playlist.name,
        onBackClick = onBackClick,
        modifier = modifier,
        actions = {
            PlaylistMenu(
                canExport = !videos.isNullOrEmpty(),
                onRename = { renaming = true },
                onExport = actions.onExport,
                onDelete = { deleting = true }
            )
        }
    ) { padding ->
        when {
            videos == null -> Unit
            videos.isEmpty() -> PlaylistEmptyState(
                icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                title = stringResource(R.string.playlist_nothing_in_this_playlist),
                message = stringResource(R.string.playlist_in_the_library_choose_add_to),
                padding = padding
            )
            else -> LazyColumn(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item(key = "actions", contentType = "actions") {
                    Column(modifier = Modifier.padding(bottom = 12.dp)) {
                        Text(
                            text = playlistSummary(playlist),
                            style = ApturaTypography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = ApturaColors.TextMediumEmphasis,
                            modifier = Modifier.padding(start = 8.dp, bottom = 12.dp)
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val items = videos.map { it.video }
                            ApturaButton(stringResource(R.string.common_play_all), onClick = { actions.onPlay(items, 0) }, icon = Icons.Default.PlayArrow)
                            ApturaOutlinedButton(stringResource(R.string.common_shuffle), onClick = { actions.onPlay(items.shuffled(), 0) }, icon = Icons.Default.Shuffle)
                        }
                    }
                }
                itemsIndexed(videos, key = { _, entry -> entry.itemId }, contentType = { _, _ -> "video" }) { index, entry ->
                    PlaylistVideoRow(
                        video = entry.video,
                        onClick = { actions.onPlay(videos.map { it.video }, index) },
                        onMoveUp = videos.getOrNull(index - 1)?.let { above -> { actions.onMove(entry.itemId, above.itemId) } },
                        onMoveDown = videos.getOrNull(index + 1)?.let { below -> { actions.onMove(entry.itemId, below.itemId) } },
                        onRemove = { actions.onRemove(entry.itemId) },
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }
    }
    if (renaming) {
        PlaylistNameDialog(
            title = stringResource(R.string.playlist_rename_playlist),
            confirmLabel = stringResource(R.string.common_rename),
            takenNames = otherNames,
            initialName = playlist.name,
            onConfirm = {
                renaming = false
                actions.onRename(it)
            },
            onDismiss = { renaming = false }
        )
    }
    if (deleting) {
        ApturaDialog(
            onDismissRequest = { deleting = false },
            icon = Icons.Default.DeleteOutline,
            title = stringResource(R.string.playlist_delete_playlist_2),
            message = stringResource(R.string.playlist_is_deleted_its_videos_stay_on, playlist.name),
            confirmLabel = stringResource(R.string.playlist_delete_playlist),
            confirmTone = ApturaTone.Destructive,
            onConfirm = {
                deleting = false
                actions.onDelete()
            }
        )
    }
}

@Composable
private fun PlaylistMenu(canExport: Boolean, onRename: () -> Unit, onExport: () -> Unit, onDelete: () -> Unit) {
    OverflowMenu(description = stringResource(R.string.playlist_playlist_options)) { close ->
        ApturaMenuItem(stringResource(R.string.common_rename), Icons.Default.DriveFileRenameOutline, onClick = { close(); onRename() })
        if (canExport) ApturaMenuItem(stringResource(R.string.playlist_export_as_m3u_file), Icons.Default.Save, onClick = { close(); onExport() })
        ApturaMenuItem(stringResource(R.string.playlist_delete_playlist), Icons.Default.DeleteOutline, onClick = { close(); onDelete() }, tone = ApturaTone.Destructive)
    }
}

@Composable
private fun PlaylistVideoRow(
    video: DomainMediaItem,
    onClick: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val title = remember(video.title) { MediaFormatters.cleanTitle(video.title) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.playlist_play_from_here), onClick = onClick)
            .padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(104.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(ApturaColors.SurfaceElevated2)
        ) {
            VideoThumbnail(video.uri, video.dateModifiedSec, contentDescription = null, modifier = Modifier.fillMaxSize())
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                text = title,
                style = ApturaTypography.titleMedium,
                color = ApturaColors.TextHighEmphasis,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (video.durationMs > 0L) {
                Text(
                    text = MediaFormatters.formatDuration(video.durationMs),
                    style = ApturaTypography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = ApturaColors.TextMediumEmphasis
                )
            }
        }
        OverflowMenu(description = stringResource(R.string.common_more_actions_for, title)) { close ->
            onMoveUp?.let { ApturaMenuItem(stringResource(R.string.playlist_move_up), Icons.Default.ArrowUpward, onClick = { close(); it() }) }
            onMoveDown?.let { ApturaMenuItem(stringResource(R.string.playlist_move_down), Icons.Default.ArrowDownward, onClick = { close(); it() }) }
            ApturaMenuItem(stringResource(R.string.playlist_remove_from_playlist), Icons.Default.RemoveCircleOutline, onClick = { close(); onRemove() })
        }
    }
}

@Composable
private fun OverflowMenu(description: String, content: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.MoreVert, contentDescription = description, tint = ApturaColors.TextMediumEmphasis)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = ApturaColors.SurfaceElevated2,
            shape = RoundedCornerShape(16.dp)
        ) { content { open = false } }
    }
}
