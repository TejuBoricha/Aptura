package org.aptura.player.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.aptura.player.R
import org.aptura.player.core.media.ThumbnailRepository
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DomainMediaItem

/**
 * What the library asks of the app around it. One object, so that a new action is added in one place and not in the
 * parameter list of everything between the screen and the button (launch audit IMP-03).
 */
internal class LibraryActions(
    val onVideoClick: (DomainMediaItem, List<DomainMediaItem>) -> Unit,
    val onResumeVideo: (DomainMediaItem, List<DomainMediaItem>) -> Unit,
    val onSearchQueryChanged: (String) -> Unit,
    val onFolderSelected: (String?) -> Unit,
    val onSortOrderChanged: (LibrarySortOrder) -> Unit,
    val onRefresh: () -> Unit,
    val onSettingsClick: () -> Unit,
    val onOpenFilePicker: () -> Unit,
    val onRequestPermission: () -> Unit,
    val onOpenAppSettings: () -> Unit,
    val onRemoveVideo: (String) -> Unit,
    val onUnhideVideo: (String) -> Unit,
    val onToggleFavorite: (String, Boolean) -> Unit,
    val onResetProgress: (String) -> Unit,
    val onRestoreProgress: (String, Long, Boolean) -> Unit,
    val onShowUndo: (String, () -> Unit) -> Unit,
    val onDismissUndo: () -> Unit,
    val onRenameVideo: (String, String, String?, String?) -> Unit,
    val onRemoveMissingVideo: (String) -> Unit,
    val onShowDetails: ((DomainMediaItem) -> Unit)?,
    val onAddFolderClick: () -> Unit,
    val onPlayNext: (DomainMediaItem) -> Unit,
    val onAddToQueue: (DomainMediaItem) -> Unit,
    val onOpenPlaylists: (() -> Unit)?,
    val onAddToPlaylist: ((List<String>) -> Unit)?,
    val onPlayAudioOnly: (DomainMediaItem, List<DomainMediaItem>) -> Unit,
    val onVideoDeleted: (String) -> Unit,
    val onVideoMovedAway: (String) -> Unit,
    val onViewPrefsChanged: (LibraryViewPrefs) -> Unit
) {
    /** Hides a video from the library, with a moment to take it back. The file stays. */
    fun hideWithUndo(item: DomainMediaItem) {
        onRemoveVideo(item.uri)
        onShowUndo(AppText.get(R.string.library_hidden_from_library, MediaFormatters.cleanTitle(item.title))) { onUnhideVideo(item.uri) }
    }

    /** The details page where the app has one, a sheet over the library otherwise. */
    fun showDetails(item: DomainMediaItem, modals: LibraryModals) {
        val openPage = onShowDetails
        if (openPage != null) openPage(item) else modals.active = LibraryActiveModal.Details(item)
    }
}

/** Renaming, deleting, trashing and moving files, each with the permission Android asks for on the way. */
internal class LibraryFileFlows(
    val rename: MediaRenameFlow,
    val delete: MediaDeleteFlow,
    val trash: MediaTrashFlow,
    val move: MediaMoveFlow,
    /**
     * Removes the originals of a move once their copy is made. Removing the file is the same as with [delete], but the
     * video was not deleted: its index row keeps its progress, settings and bookmarks and is marked missing, and the next
     * scan pairs the copy with it. Using [delete] here dropped them with the row (audit DATA-01).
     */
    val removeOriginals: MediaDeleteFlow
)

@Composable
internal fun rememberLibraryFileFlows(
    actions: LibraryActions,
    selection: LibrarySelection,
    modals: LibraryModals
): LibraryFileFlows {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fileIsGone: (String) -> Unit = { uri ->
        scope.launch(Dispatchers.IO) { ThumbnailRepository.deleteThumbnail(context, uri) }
        selection.forget(listOf(uri))
    }
    return LibraryFileFlows(
        rename = rememberMediaRenameFlow(actions.onRenameVideo),
        move = rememberMediaMoveFlow(onMoved = fileIsGone),
        delete = rememberMediaDeleteFlow(onDeleted = { uri ->
            fileIsGone(uri)
            actions.onVideoDeleted(uri)
        }),
        removeOriginals = rememberMediaDeleteFlow(onDeleted = { uri ->
            fileIsGone(uri)
            actions.onVideoMovedAway(uri)
        }),
        trash = rememberMediaTrashFlow { uris ->
            uris.forEach { uri ->
                fileIsGone(uri)
                actions.onVideoDeleted(uri)
            }
            modals.active = null
            selection.clear()
        }
    )
}
