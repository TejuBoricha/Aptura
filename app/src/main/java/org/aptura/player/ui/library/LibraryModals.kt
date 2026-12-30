package org.aptura.player.ui.library

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.ui.components.ApturaDialog
import org.aptura.player.ui.components.DialogOptionRow

/**
 * Algebraic sum type representing the single active modal/dialog on the Media Library screen.
 * Enforces mutual exclusion per Aptura Coding Standards §6 (at most one active modal at a time).
 */
internal sealed interface LibraryActiveModal {
    data class Details(val item: DomainMediaItem) : LibraryActiveModal
    data class Rename(val item: DomainMediaItem) : LibraryActiveModal
    data class Hide(val item: DomainMediaItem) : LibraryActiveModal
    data class Delete(val item: DomainMediaItem) : LibraryActiveModal
    data class RemoveMissing(val item: DomainMediaItem) : LibraryActiveModal
    data class MoreFileActions(val item: DomainMediaItem) : LibraryActiveModal
    data class DeleteSelection(val items: List<DomainMediaItem>) : LibraryActiveModal
    data class HideSelection(val items: List<DomainMediaItem>) : LibraryActiveModal
    data class MoveToFolder(
        val uris: List<String>,
        val fromClipboard: Boolean = false,
        val isMove: Boolean = true
    ) : LibraryActiveModal
    data object ViewOptions : LibraryActiveModal
    data object FolderBrowser : LibraryActiveModal

    /** What it takes to open this dialog again: its name, then its videos. Empty when that is too much to save. */
    fun toSaved(): List<String> = when (this) {
        is Details -> listOf("details", item.uri)
        is Rename -> listOf("rename", item.uri)
        is Hide -> listOf("hide", item.uri)
        is Delete -> listOf("delete", item.uri)
        is RemoveMissing -> listOf("removeMissing", item.uri)
        is MoreFileActions -> listOf("moreFileActions", item.uri)
        is DeleteSelection -> listOf("deleteSelection") + items.map { it.uri }
        is HideSelection -> listOf("hideSelection") + items.map { it.uri }
        is MoveToFolder -> listOf(
            when {
                !fromClipboard -> if (isMove) "move" else "copy"
                else -> if (isMove) "moveClipboard" else "copyClipboard"
            }
        ) + uris
        ViewOptions -> listOf("viewOptions")
        FolderBrowser -> listOf("folderBrowser")
    }.takeIf { it.size <= MAX_SAVED }.orEmpty()

    companion object {
        /** Android limits what a screen may save; a dialog about more videos than this is not brought back. */
        private const val MAX_SAVED = 200

        /** @return null when a video of the dialog is not in [videos]: a question about it would be about something else. */
        fun fromSaved(saved: List<String>, videos: Map<String, DomainMediaItem>): LibraryActiveModal? {
            val uris = saved.drop(1)
            val items = uris.mapNotNull { videos[it] }
            if (items.size != uris.size) return null
            val item = items.firstOrNull()
            return when (saved.firstOrNull()) {
                "details" -> item?.let(::Details)
                "rename" -> item?.let(::Rename)
                "hide" -> item?.let(::Hide)
                "delete" -> item?.let(::Delete)
                "removeMissing" -> item?.let(::RemoveMissing)
                "moreFileActions" -> item?.let(::MoreFileActions)
                "deleteSelection" -> DeleteSelection(items)
                "hideSelection" -> HideSelection(items)
                "move" -> MoveToFolder(uris)
                "copy" -> MoveToFolder(uris, isMove = false)
                "moveClipboard" -> MoveToFolder(uris, fromClipboard = true)
                "copyClipboard" -> MoveToFolder(uris, fromClipboard = true, isMove = false)
                "viewOptions" -> ViewOptions
                "folderBrowser" -> FolderBrowser
                else -> null
            }
        }
    }
}

/** The one dialog or sheet that is open. Saved by name and videos, for when Android recreates the screen (BUG-15). */
@Stable
internal class LibraryModals {
    var active by mutableStateOf<LibraryActiveModal?>(null)
}

/** A saved dialog opens again once the library has loaded, so that it shows the videos as they are then. */
@Composable
internal fun rememberLibraryModals(videos: List<VideoCardUiModel>): LibraryModals {
    val modals = remember { LibraryModals() }
    var saved by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var toReopen by remember { mutableStateOf(saved) }
    LaunchedEffect(videos, toReopen) {
        if (toReopen.isEmpty()) return@LaunchedEffect
        val reopened = LibraryActiveModal.fromSaved(toReopen, videos.associate { it.uri to it.rawItem })
        if (reopened == null && videos.isEmpty()) return@LaunchedEffect // still loading
        if (modals.active == null) modals.active = reopened
        toReopen = emptyList()
    }
    LaunchedEffect(modals.active, toReopen) {
        if (toReopen.isEmpty()) saved = modals.active?.toSaved().orEmpty()
    }
    return modals
}

@Composable
internal fun LibraryModalSurfaces(
    state: MediaLibraryUiState.Success,
    labels: Map<String, String>,
    viewPrefs: LibraryViewPrefs,
    actions: LibraryActions,
    modals: LibraryModals,
    selection: LibrarySelection,
    flows: LibraryFileFlows,
    transfers: LibraryTransfers,
    onPickFolder: (uris: List<String>, isMove: Boolean, fromClipboard: Boolean) -> Unit
) {
    val context = LocalContext.current
    val allRawVideos = remember(state.videos) { state.videos.map { it.rawItem } }
    // Single mutually-exclusive modal surface (Coding Standards §6, F-21)
    when (val modal = modals.active) {
        is LibraryActiveModal.Details -> {
            val item = modal.item
            MediaDetailsSheet(
                item = item,
                onDismiss = { modals.active = null },
                onPlayClick = {
                    modals.active = null
                    actions.onVideoClick(item, allRawVideos)
                },
                onPlayAudioOnlyClick = {
                    modals.active = null
                    actions.onPlayAudioOnly(item, allRawVideos)
                },
                onPlayNextClick = {
                    modals.active = null
                    actions.onPlayNext(item)
                },
                onAddToQueueClick = {
                    modals.active = null
                    actions.onAddToQueue(item)
                },
                onOpenWithClick = {
                    openVideoInExternalApp(context, item.uri, item.mimeType)
                },
                onShareClick = {
                    shareVideos(context, listOf(item.uri), singleMimeTypeHint = item.mimeType)
                },
                onResetProgressClick = {
                    val prevPos = item.playbackPositionMs
                    val prevCompleted = item.isCompleted
                    actions.onResetProgress(item.uri)
                    modals.active = LibraryActiveModal.Details(item.copy(playbackPositionMs = 0L, isCompleted = false))
                    actions.onShowUndo(AppText.get(R.string.library_progress_reset_for, MediaFormatters.cleanTitle(item.title))) {
                        actions.onRestoreProgress(item.uri, prevPos, prevCompleted)
                        if ((modals.active as? LibraryActiveModal.Details)?.item?.uri == item.uri) {
                            modals.active = LibraryActiveModal.Details(
                                item.copy(playbackPositionMs = prevPos, isCompleted = prevCompleted)
                            )
                        }
                    }
                },
                onUndoResetProgressClick = { pos, completed ->
                    actions.onRestoreProgress(item.uri, pos, completed)
                    modals.active = LibraryActiveModal.Details(
                        item.copy(playbackPositionMs = pos, isCompleted = completed)
                    )
                    actions.onDismissUndo()
                },
                onRenameClick = {
                    modals.active = LibraryActiveModal.Rename(item)
                },
                onHideClick = {
                    modals.active = null
                    actions.hideWithUndo(item)
                },
                onDeleteClick = {
                    modals.active = LibraryActiveModal.Delete(item)
                },
                onRemoveMissingClick = {
                    modals.active = LibraryActiveModal.RemoveMissing(item)
                },
                onToggleFavoriteClick = {
                    val nextFav = !item.isFavorite
                    actions.onToggleFavorite(item.uri, nextFav)
                    modals.active = LibraryActiveModal.Details(item.copy(isFavorite = nextFav))
                }
            )
        }

        is LibraryActiveModal.MoreFileActions -> {
            val item = modal.item
            ApturaDialog(
                onDismissRequest = { modals.active = null },
                title = stringResource(R.string.library_more_file_actions),
                message = MediaFormatters.cleanTitle(item.title),
                confirmLabel = null,
                onConfirm = {},
                dismissLabel = stringResource(R.string.common_close)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogOptionRow(
                        icon = Icons.Default.DriveFileRenameOutline,
                        title = stringResource(R.string.common_rename),
                        subtitle = stringResource(R.string.library_change_the_file_name_on_your),
                        onClick = { modals.active = LibraryActiveModal.Rename(item) }
                    )
                    DialogOptionRow(
                        icon = Icons.Outlined.ContentCopy,
                        title = stringResource(R.string.library_copy),
                        subtitle = stringResource(R.string.library_keep_this_file_and_paste_a),
                        onClick = {
                            selection.putOnClipboard(listOf(item.uri), isCut = false)
                            modals.active = null
                        }
                    )
                    DialogOptionRow(
                        icon = Icons.Outlined.ContentCut,
                        title = stringResource(R.string.library_cut),
                        subtitle = stringResource(R.string.library_move_it_to_the_folder_you),
                        onClick = {
                            selection.putOnClipboard(listOf(item.uri), isCut = true)
                            modals.active = null
                        }
                    )
                }
            }
        }

        is LibraryActiveModal.Rename -> {
            val item = modal.item
            RenameVideoDialog(
                itemTitle = MediaFormatters.cleanTitle(item.title),
                onConfirm = { newName ->
                    flows.rename.rename(item.uri, newName)
                    modals.active = null
                },
                onDismiss = { modals.active = null }
            )
        }

        is LibraryActiveModal.Delete -> {
            val item = modal.item
            DeleteFromDeviceDialog(
                itemTitle = MediaFormatters.cleanTitle(item.title),
                onConfirm = {
                    flows.delete.delete(item.uri)
                    modals.active = null
                },
                allowTrash = canMoveToSystemTrash(listOf(item.uri)),
                onTrashClick = {
                    if (flows.trash.trash(listOf(item.uri))) modals.active = null
                },
                onDismiss = { modals.active = null }
            )
        }

        is LibraryActiveModal.Hide -> {
            val item = modal.item
            HideFromLibraryDialog(
                itemTitle = MediaFormatters.cleanTitle(item.title),
                onConfirm = {
                    modals.active = null
                    actions.hideWithUndo(item)
                },
                onDismiss = { modals.active = null }
            )
        }

        is LibraryActiveModal.RemoveMissing -> {
            val item = modal.item
            RemoveMissingVideoDialog(
                itemTitle = MediaFormatters.cleanTitle(item.title),
                onConfirm = {
                    actions.onRemoveMissingVideo(item.uri)
                    modals.active = null
                },
                onDismiss = { modals.active = null }
            )
        }

        is LibraryActiveModal.DeleteSelection -> {
            val items = modal.items
            DeleteFromDeviceDialog(
                itemTitle = items.singleOrNull()?.title.orEmpty(),
                itemCount = items.size,
                onConfirm = {
                    modals.active = null
                    flows.delete.deleteAll(items.map { it.uri }) { deletion ->
                        selection.selectedUris = deletion.failedUris.toSet()
                    }
                },
                allowTrash = canMoveToSystemTrash(items.map { it.uri }),
                onTrashClick = {
                    if (flows.trash.trash(items.map { it.uri })) modals.active = null
                },
                onDismiss = { modals.active = null }
            )
        }

        is LibraryActiveModal.HideSelection -> {
            val items = modal.items
            ApturaDialog(
                onDismissRequest = { modals.active = null },
                icon = Icons.Default.VisibilityOff,
                title = pluralStringResource(R.plurals.library_hide_question, items.size, items.size),
                message = stringResource(R.string.library_the_files_stay_on_your_device),
                confirmLabel = stringResource(R.string.library_hide_videos),
                onConfirm = {
                    val hiddenUris = items.map { it.uri }
                    items.forEach { actions.onRemoveVideo(it.uri) }
                    selection.clear()
                    modals.active = null
                    actions.onShowUndo(AppText.count(R.plurals.library_videos_hidden, items.size, items.size)) {
                        hiddenUris.forEach { actions.onUnhideVideo(it) }
                    }
                }
            )
        }

        is LibraryActiveModal.MoveToFolder -> MoveToFolderSurface(modal, state, labels, modals, transfers, onPickFolder)

        LibraryActiveModal.ViewOptions -> {
            LibraryViewSheet(
                prefs = viewPrefs,
                sortOrder = state.sortOrder,
                onPrefsChange = actions.onViewPrefsChanged,
                onSortChange = actions.onSortOrderChanged,
                onDismiss = { modals.active = null }
            )
        }

        LibraryActiveModal.FolderBrowser -> {
            FolderBrowserSheet(
                folders = state.folders,
                labels = labels,
                summaries = state.folderSummaries,
                libraryVideoCount = state.libraryVideoCount,
                libraryDurationMs = state.libraryDurationMs,
                librarySizeBytes = state.librarySizeBytes,
                selectedFolder = state.selectedFolder,
                layout = viewPrefs.folderLayout,
                onLayoutChange = { actions.onViewPrefsChanged(viewPrefs.copy(folderLayout = it)) },
                onSelect = {
                    modals.active = null
                    actions.onFolderSelected(it)
                },
                onAddFolder = {
                    modals.active = null
                    actions.onAddFolderClick()
                },
                onDismiss = { modals.active = null }
            )
        }

        null -> Unit
    }
}

@Composable
private fun MoveToFolderSurface(
    modal: LibraryActiveModal.MoveToFolder,
    state: MediaLibraryUiState.Success,
    labels: Map<String, String>,
    modals: LibraryModals,
    transfers: LibraryTransfers,
    onPickFolder: (uris: List<String>, isMove: Boolean, fromClipboard: Boolean) -> Unit
) {
    val uris = modal.uris
    val pickFolder = {
        modals.active = null
        onPickFolder(uris, modal.isMove, modal.fromClipboard)
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        // Android 8 and 9 (API < 29) lack RELATIVE_PATH in MediaStore.
        // Route directly to the SAF folder picker so files can be transferred safely (audit DATA-13).
        LaunchedEffect(modal) { pickFolder() }
        return
    }
    val sourceFolders = remember(uris, state.videos) { state.foldersOf(uris) }
    val count = pluralStringResource(R.plurals.common_videos, uris.size, uris.size)
    FolderDestinationSheet(
        title = if (modal.isMove) stringResource(R.string.library_move_to, count) else stringResource(R.string.library_copy_to, count),
        folders = state.folders,
        labels = labels,
        summaries = state.folderSummaries,
        currentFolders = sourceFolders,
        isMove = modal.isMove,
        onSelectDestination = { folder ->
            modals.active = null
            transfers.sendTo(folder, labels[folder] ?: friendlyFolderName(folder), uris, modal.isMove, modal.fromClipboard)
        },
        onBrowseStorage = pickFolder,
        onDismiss = { modals.active = null }
    )
}

/** The folders these videos are in now. */
internal fun MediaLibraryUiState.Success.foldersOf(uris: Collection<String>): Set<String> =
    uris.mapNotNull { uri -> videos.firstOrNull { it.uri == uri }?.rawItem?.folderPath }.toSet()
