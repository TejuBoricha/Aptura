package org.aptura.player.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaMenuItem
import org.aptura.player.ui.components.ApturaTone

/**
 * What can be done with the selected videos, and with the ones on the clipboard. Selecting is a mode, so the bar has a
 * visible way out of it.
 */
@Composable
internal fun LibrarySelectionBar(
    state: MediaLibraryUiState.Success,
    labels: Map<String, String>,
    pagePadding: Dp,
    selection: LibrarySelection,
    actions: LibraryActions,
    modals: LibraryModals,
    transfers: LibraryTransfers
) {
    val selectedItems = remember(state.videos, selection.selectedUris) {
        state.videos.filter { it.uri in selection.selectedUris }.map { it.rawItem }
    }
    val hasClipboard = selection.clipboardUris.isNotEmpty()
    if (selectedItems.isEmpty() && !hasClipboard) return
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("selection_action_bar_container"),
        contentAlignment = Alignment.TopCenter
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = pagePadding, vertical = 6.dp)
                .widthIn(max = 680.dp)
                .fillMaxWidth()
                .testTag("selection_action_bar"),
            color = ApturaColors.SurfaceElevated2,
            border = BorderStroke(1.dp, ApturaColors.AccentPrimary.copy(alpha = 0.35f)),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
                if (selectedItems.isNotEmpty()) SelectedVideosRow(state, selectedItems, selection, actions, modals)
                if (selectedItems.isNotEmpty() && hasClipboard) HorizontalDivider(color = ApturaColors.BorderSubtle)
                if (hasClipboard) ClipboardRow(state, labels, selection, modals, transfers)
            }
        }
    }
}

/** One row: leave, count, then the actions. */
@Composable
private fun SelectedVideosRow(
    state: MediaLibraryUiState.Success,
    items: List<DomainMediaItem>,
    selection: LibrarySelection,
    actions: LibraryActions,
    modals: LibraryModals
) {
    val context = LocalContext.current
    val addToPlaylist = actions.onAddToPlaylist
    var selectionActionsExpanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { selection.clear() }, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Clear selection",
                tint = ApturaColors.TextHighEmphasis
            )
        }
        Text(
            text = "${items.size} selected",
            style = ApturaTypography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = ApturaColors.TextHighEmphasis,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        BarButton("Move") { modals.active = LibraryActiveModal.MoveToFolder(items.map { it.uri }) }
        BarButton("Share") { shareVideos(context, items.map { it.uri }) }
        Box {
            IconButton(
                onClick = { selectionActionsExpanded = true },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "More actions for selected videos",
                    tint = ApturaColors.TextMediumEmphasis
                )
            }
            DropdownMenu(
                expanded = selectionActionsExpanded,
                onDismissRequest = { selectionActionsExpanded = false },
                containerColor = ApturaColors.SurfaceElevated2,
                shape = RoundedCornerShape(16.dp)
            ) {
                val selectableVideos = state.videos.filter { !it.isMissing }
                val allSelected = selectableVideos.isNotEmpty() && items.size >= selectableVideos.size
                ApturaMenuItem(
                    text = if (allSelected) "Clear" else "Select all",
                    icon = if (allSelected) Icons.Default.Close else Icons.Default.Check,
                    onClick = {
                        selectionActionsExpanded = false
                        selection.selectedUris = if (allSelected) {
                            emptySet()
                        } else {
                            selectableVideos.mapTo(mutableSetOf()) { it.uri }
                        }
                    }
                )
                MenuDivider()
                if (items.size == 1) {
                    ApturaMenuItem("Rename", Icons.Default.DriveFileRenameOutline, onClick = {
                        selectionActionsExpanded = false
                        modals.active = LibraryActiveModal.Rename(items.single())
                    })
                    ApturaMenuItem("Details", Icons.Outlined.Info, onClick = {
                        selectionActionsExpanded = false
                        val item = items.single()
                        selection.clear()
                        actions.showDetails(item, modals)
                    })
                }
                if (addToPlaylist != null) {
                    ApturaMenuItem("Add to playlist", Icons.Outlined.LibraryAdd, onClick = {
                        selectionActionsExpanded = false
                        addToPlaylist(items.map { it.uri })
                        selection.clear()
                    })
                }
                ApturaMenuItem("Copy", Icons.Outlined.ContentCopy, onClick = {
                    selectionActionsExpanded = false
                    selection.putOnClipboard(items.map { it.uri }, isCut = false)
                })
                ApturaMenuItem("Cut", Icons.Outlined.ContentCut, onClick = {
                    selectionActionsExpanded = false
                    selection.putOnClipboard(items.map { it.uri }, isCut = true)
                })
                ApturaMenuItem("Hide from library", Icons.Default.VisibilityOff, onClick = {
                    selectionActionsExpanded = false
                    modals.active = LibraryActiveModal.HideSelection(items)
                })
                MenuDivider()
                ApturaMenuItem("Delete videos", Icons.Default.DeleteOutline, tone = ApturaTone.Destructive, onClick = {
                    selectionActionsExpanded = false
                    modals.active = LibraryActiveModal.DeleteSelection(items)
                })
            }
        }
    }
}

@Composable
private fun ClipboardRow(
    state: MediaLibraryUiState.Success,
    labels: Map<String, String>,
    selection: LibrarySelection,
    modals: LibraryModals,
    transfers: LibraryTransfers
) {
    val uris = selection.clipboardUris
    val isCut = selection.clipboardIsCut
    val sourceFolders = remember(uris, state.videos) { state.foldersOf(uris) }
    // The folder on screen, when these videos can go there.
    val pasteFolder = state.selectedFolder?.takeIf { folder ->
        folder != FAVORITES_COLLECTION_KEY && (!isCut || folder !in sourceFolders)
    }
    val pasteLabel = pasteFolder?.let { labels[it] ?: friendlyFolderName(it) }
    val chooseFolder = { modals.active = LibraryActiveModal.MoveToFolder(uris, fromClipboard = true, isMove = isCut) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 12.dp)
    ) {
        Icon(
            imageVector = if (isCut) Icons.Outlined.ContentCut else Icons.Outlined.ContentCopy,
            contentDescription = null,
            tint = ApturaColors.TextMediumEmphasis,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = buildString {
                append("${uris.size} ${if (uris.size == 1) "video" else "videos"} ")
                append(if (isCut) "ready to move" else "copied")
                if (pasteLabel != null) append(" · $pasteLabel")
            },
            style = ApturaTypography.bodyMedium,
            color = ApturaColors.TextMediumEmphasis,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (pasteFolder != null && pasteLabel != null) {
            BarButton(if (isCut) "Move here" else "Paste here") {
                transfers.sendTo(pasteFolder, pasteLabel, uris, isMove = isCut, fromClipboard = true)
            }
            IconButton(onClick = chooseFolder, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.DriveFileMove,
                    contentDescription = "Choose another folder",
                    tint = ApturaColors.TextMediumEmphasis,
                    modifier = Modifier.size(20.dp)
                )
            }
        } else {
            BarButton(if (isCut) "Move" else "Paste", onClick = chooseFolder)
        }
        BarButton("Clear", color = ApturaColors.TextMediumEmphasis, onClick = selection::clearClipboard)
    }
}

@Composable
private fun BarButton(text: String, color: Color = ApturaColors.AccentPrimary, onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(text, style = ApturaTypography.labelLarge, color = color) }
}
