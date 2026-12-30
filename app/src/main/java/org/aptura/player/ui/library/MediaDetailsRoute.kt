package org.aptura.player.ui.library

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.aptura.player.R
import org.aptura.player.core.media.ThumbnailRepository
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.theme.ApturaColors
import org.aptura.player.ui.components.StableStatusBars

/**
 * Full-screen Media Details route entry (SCR-009, FR-LIB-013), extracted from `Navigation.kt`
 * and unified onto shared [rememberMediaRenameFlow], [rememberMediaDeleteFlow], and [rememberMediaTrashFlow].
 */
@Composable
fun MediaDetailsRoute(
    initialVideoUri: String,
    libraryViewModel: MediaLibraryViewModel,
    onClose: () -> Unit,
    onPlayVideo: (DomainMediaItem, List<DomainMediaItem>, Boolean) -> Unit,
    onPlayNext: (DomainMediaItem) -> Unit,
    onAddToQueue: (DomainMediaItem) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var currentVideoUri by rememberSaveable(initialVideoUri) { mutableStateOf(initialVideoUri) }
    val uiState by libraryViewModel.uiState.collectAsStateWithLifecycle()
    val domainItems = (uiState as? MediaLibraryUiState.Success)?.videos?.map { it.rawItem } ?: emptyList()
    val item = domainItems.find { it.uri == currentVideoUri }
        ?: remember(currentVideoUri) {
            val seg = currentVideoUri.substringAfterLast('/')
            DomainMediaItem(
                uri = currentVideoUri,
                title = if (seg.isNotBlank() && !seg.all { it.isDigit() }) seg else AppText.get(R.string.common_external_video),
                durationMs = 0L,
                sizeBytes = 0L,
                mimeType = "video/*"
            )
        }

    var itemToRename by remember { mutableStateOf<DomainMediaItem?>(null) }
    var itemToDelete by remember { mutableStateOf<DomainMediaItem?>(null) }
    var itemToHide by remember { mutableStateOf<DomainMediaItem?>(null) }
    var itemToRemoveMissing by remember { mutableStateOf<DomainMediaItem?>(null) }

    val renameFlow = rememberMediaRenameFlow { oldUri, newName, newUri, newDisplayName ->
        currentVideoUri = newUri
        libraryViewModel.renameVideo(
            uri = oldUri,
            newName = newName,
            newUri = newUri,
            newDisplayName = newDisplayName
        )
    }
    val deleteFlow = rememberMediaDeleteFlow(onDeleted = { uri ->
        coroutineScope.launch(Dispatchers.IO) {
            ThumbnailRepository.deleteThumbnail(context, uri)
        }
        libraryViewModel.onVideoDeleted(uri)
        onClose()
    })
    val trashFlow = rememberMediaTrashFlow { uris ->
        uris.forEach { uri ->
            coroutineScope.launch(Dispatchers.IO) {
                ThumbnailRepository.deleteThumbnail(context, uri)
            }
            libraryViewModel.onVideoDeleted(uri)
        }
        onClose()
    }

    MediaDetailsContent(
        item = item,
        onClose = onClose,
        onPlayClick = { onPlayVideo(item, domainItems, false) },
        onPlayAudioOnlyClick = { onPlayVideo(item, domainItems, true) },
        onOpenWithClick = { openVideoInExternalApp(context, item.uri, item.mimeType) },
        onShareClick = { shareVideos(context, listOf(item.uri), singleMimeTypeHint = item.mimeType) },
        onResetProgressClick = { libraryViewModel.resetVideoProgress(item.uri) },
        onUndoResetProgressClick = { pos, completed ->
            libraryViewModel.restoreVideoProgress(item.uri, pos, completed)
        },
        onRenameClick = { itemToRename = item },
        onHideClick = { itemToHide = item },
        onDeleteClick = { itemToDelete = item },
        onRemoveMissingClick = { itemToRemoveMissing = item },
        onPlayNextClick = {
            onPlayNext(item)
            Toast.makeText(context, AppText.get(R.string.common_will_play_next, item.title), Toast.LENGTH_SHORT).show()
        },
        onAddToQueueClick = {
            onAddToQueue(item)
            Toast.makeText(context, AppText.get(R.string.common_added_to_queue, item.title), Toast.LENGTH_SHORT).show()
        },
        onToggleFavoriteClick = {
            libraryViewModel.setVideoFavorite(item.uri, !item.isFavorite)
        },
        showCloseButton = true,
        modifier = Modifier
            // A page slides over the one beneath it (NavigationTransitions.kt), so it paints its own opaque background.
            .fillMaxSize()
            .background(ApturaColors.SurfaceBase)
            .windowInsetsPadding(StableStatusBars)
            .padding(top = 8.dp)
    )

    itemToRename?.let { target ->
        RenameVideoDialog(
            itemTitle = target.title,
            onConfirm = { newName ->
                renameFlow.rename(target.uri, newName)
                itemToRename = null
            },
            onDismiss = { itemToRename = null }
        )
    }

    itemToHide?.let { target ->
        HideFromLibraryDialog(
            itemTitle = target.title,
            onConfirm = {
                libraryViewModel.hideVideo(target.uri)
                itemToHide = null
                onClose()
            },
            onDismiss = { itemToHide = null }
        )
    }

    itemToRemoveMissing?.let { target ->
        RemoveMissingVideoDialog(
            itemTitle = target.title,
            onConfirm = {
                libraryViewModel.removeMissingVideo(target.uri)
                itemToRemoveMissing = null
                onClose()
            },
            onDismiss = { itemToRemoveMissing = null }
        )
    }

    itemToDelete?.let { target ->
        DeleteFromDeviceDialog(
            itemTitle = target.title,
            onConfirm = {
                deleteFlow.delete(target.uri)
                itemToDelete = null
            },
            allowTrash = canMoveToSystemTrash(listOf(target.uri)),
            onTrashClick = {
                if (trashFlow.trash(listOf(target.uri))) itemToDelete = null
            },
            onDismiss = { itemToDelete = null }
        )
    }
}
