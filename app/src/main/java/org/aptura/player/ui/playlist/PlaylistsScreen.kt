package org.aptura.player.ui.playlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.playlist.Playlist
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaButton
import org.aptura.player.ui.components.ApturaOutlinedButton
import org.aptura.player.ui.library.MediaFormatters

/** Every playlist (launch audit ADD-02). [playlists] is null until they have been read. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistsScreen(
    playlists: List<Playlist>?,
    onBackClick: () -> Unit,
    onOpen: (Playlist) -> Unit,
    onCreate: (String) -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    var naming by rememberSaveable { mutableStateOf(false) }
    PlaylistPage(title = stringResource(R.string.common_playlists), onBackClick = onBackClick, modifier = modifier) { padding ->
        val buttons: @Composable () -> Unit = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ApturaButton(stringResource(R.string.playlist_new_playlist), onClick = { naming = true }, icon = Icons.Default.Add)
                ApturaOutlinedButton(stringResource(R.string.playlist_import_a_file), onClick = onImport, icon = Icons.Default.FolderOpen)
            }
        }
        when {
            playlists == null -> Unit
            playlists.isEmpty() -> PlaylistEmptyState(
                icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                title = stringResource(R.string.playlist_no_playlists_yet),
                message = stringResource(R.string.playlist_make_one_here_or_choose_add),
                padding = padding,
                action = buttons
            )
            else -> LazyColumn(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item(key = "actions", contentType = "actions") { Box(Modifier.padding(bottom = 12.dp)) { buttons() } }
                items(playlists, key = { it.id }, contentType = { "playlist" }) { playlist ->
                    PlaylistRow(
                        icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                        title = playlist.name,
                        subtitle = playlistSummary(playlist),
                        onClick = { onOpen(playlist) }
                    )
                }
            }
        }
    }
    if (naming) {
        PlaylistNameDialog(
            title = stringResource(R.string.playlist_new_playlist),
            confirmLabel = stringResource(R.string.playlist_create),
            takenNames = playlists.orEmpty().map { it.name },
            onConfirm = {
                naming = false
                onCreate(it)
            },
            onDismiss = { naming = false }
        )
    }
}

/** Where to put the videos chosen in the library: a new playlist first, then the ones there are. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet(
    videoCount: Int,
    playlists: List<Playlist>?,
    onAddTo: (Playlist) -> Unit,
    onAddToNew: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var naming by rememberSaveable { mutableStateOf(false) }
    if (naming) {
        PlaylistNameDialog(
            title = stringResource(R.string.playlist_new_playlist),
            confirmLabel = stringResource(R.string.playlist_create),
            takenNames = playlists.orEmpty().map { it.name },
            onConfirm = onAddToNew,
            onDismiss = onDismiss
        )
        return
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ApturaColors.SurfaceElevated1
    ) {
        AddToPlaylistContent(videoCount, playlists.orEmpty(), onNew = { naming = true }, onAddTo = onAddTo)
    }
}

@Composable
internal fun AddToPlaylistContent(videoCount: Int, playlists: List<Playlist>, onNew: () -> Unit, onAddTo: (Playlist) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Text(
            text = if (videoCount == 1) stringResource(R.string.common_add_to_playlist) else pluralStringResource(R.plurals.playlist_add_to_playlist_count, videoCount, videoCount),
            style = ApturaTypography.titleLarge,
            color = ApturaColors.TextHighEmphasis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp).semantics { heading() }
        )
        LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
            item(key = "new", contentType = "new") { PlaylistRow(Icons.Default.Add, stringResource(R.string.playlist_new_playlist), null, onNew) }
            items(playlists, key = { it.id }, contentType = { "playlist" }) { playlist ->
                PlaylistRow(Icons.AutoMirrored.Filled.PlaylistPlay, playlist.name, playlistSummary(playlist)) { onAddTo(playlist) }
            }
        }
    }
}

@Composable
private fun PlaylistRow(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(ApturaColors.AccentSubtle),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = ApturaColors.AccentPrimary, modifier = Modifier.size(24.dp))
        }
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = title,
                style = ApturaTypography.titleMedium,
                color = ApturaColors.TextHighEmphasis,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = ApturaTypography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = ApturaColors.TextMediumEmphasis
                )
            }
        }
    }
}

internal fun playlistSummary(playlist: Playlist): String = when (playlist.videoCount) {
    0 -> AppText.get(R.string.playlist_empty)
    else -> "${videosText(playlist.videoCount)} · ${MediaFormatters.formatRuntime(playlist.totalDurationMs)}"
}
