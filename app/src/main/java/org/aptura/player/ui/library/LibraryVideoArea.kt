package org.aptura.player.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.LibraryLayout

/** The videos, in the folder a sideways swipe moves through. */
@Composable
internal fun LibraryVideoArea(
    state: MediaLibraryUiState.Success,
    labels: Map<String, String>,
    viewPrefs: LibraryViewPrefs,
    actions: LibraryActions,
    selection: LibrarySelection,
    modals: LibraryModals,
    windowWidth: Dp,
    isWideScreen: Boolean,
    isExpandedSidebar: Boolean,
    shortWindow: Boolean,
    pagePadding: Dp,
    bottomPadding: Dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var swipeHint by remember { mutableStateOf<FolderSwipeHint?>(null) }
    val allRawVideos = remember(state.videos) { state.videos.map { it.rawItem } }
    val isSelecting = selection.selectedUris.isNotEmpty()
    val haptic = LocalHapticFeedback.current

    // A swipe moves one folder along and says where it landed. At either end it stays put (no wrap-around) and
    // the pill still names the folder, so the viewer sees it is the end rather than wondering if anything happened.
    val swipeToFolder: (Int) -> Unit = { delta ->
        val includeFavs = state.favoriteCount > 0 || state.selectedFolder == FAVORITES_COLLECTION_KEY
        val order = folderOrder(state.folders, includeFavorites = includeFavs)
        val target = neighbouringFolder(state.folders, state.selectedFolder, delta, includeFavorites = includeFavs)
        // "All videos" is the folder null, so a null folder from `target` is a destination, not "no target".
        val landed = if (target != null) target.second else state.selectedFolder
        val position = (target?.first ?: order.indexOf(state.selectedFolder).coerceAtLeast(0)) + 1
        if (target != null) actions.onFolderSelected(landed)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        swipeHint = FolderSwipeHint(
            label = landed?.let { labels[it] ?: friendlyFolderName(it) } ?: AppText.get(R.string.library_all_videos),
            position = position,
            total = order.size,
            token = (swipeHint?.token ?: 0L) + 1L
        )
    }
    LaunchedEffect(swipeHint?.token) {
        if (swipeHint != null) {
            kotlinx.coroutines.delay(1400)
            swipeHint = null
        }
    }

    // The cards are drawn often, so what they can do is one object that never changes and reads the newest state.
    val currentActions by rememberUpdatedState(actions)
    val currentVideos by rememberUpdatedState(allRawVideos)
    val canAddToPlaylist = actions.onAddToPlaylist != null
    val cardActions = remember(context, selection, modals, canAddToPlaylist) {
        VideoCardActions(
            onClick = { card ->
                when {
                    selection.selectedUris.isEmpty() -> currentActions.onVideoClick(card.rawItem, currentVideos)
                    !card.isMissing -> selection.toggle(card.uri)
                }
            },
            onLongClick = { card -> if (!card.isMissing) selection.select(card.uri) },
            onMore = { card -> currentActions.showDetails(card.rawItem, modals) },
            onPlayNext = { card -> currentActions.onPlayNext(card.rawItem) },
            onAddToQueue = { card -> currentActions.onAddToQueue(card.rawItem) },
            onAddToPlaylist = if (canAddToPlaylist) {
                { card: VideoCardUiModel -> currentActions.onAddToPlaylist?.invoke(listOf(card.uri)) ?: Unit }
            } else {
                null
            },
            onToggleFavorite = { card -> currentActions.onToggleFavorite(card.uri, !card.isFavorite) },
            onHide = { card -> currentActions.hideWithUndo(card.rawItem) },
            onDelete = { card -> modals.active = LibraryActiveModal.Delete(card.rawItem) },
            onRemoveMissing = { card -> modals.active = LibraryActiveModal.RemoveMissing(card.rawItem) },
            onMoreFileActions = { card -> modals.active = LibraryActiveModal.MoreFileActions(card.rawItem) },
            onShare = { card -> shareVideos(context, listOf(card.uri)) },
            onMove = { card -> modals.active = LibraryActiveModal.MoveToFolder(listOf(card.uri)) },
            onSelect = { card -> selection.select(card.uri) }
        )
    }

    Box(modifier = modifier) {
        LibraryVideoPaneHost(
            state = state,
            swipeEnabled = !isSelecting && (state.folders.isNotEmpty() || state.favoriteCount > 0),
            onSwipe = swipeToFolder,
            modifier = Modifier.fillMaxSize()
        ) { paneState, paneModifier ->
            val effectivePaneWidth = when {
                !isWideScreen -> windowWidth
                isExpandedSidebar -> (windowWidth - 249.dp).coerceAtLeast(320.dp)
                else -> (windowWidth - 81.dp).coerceAtLeast(320.dp)
            }
            LibraryVideoPane(
                state = paneState,
                prefs = viewPrefs,
                scopeTitle = when {
                    paneState.searchQuery.isNotBlank() -> stringResource(R.string.library_results)
                    paneState.selectedFolder != null -> labels[paneState.selectedFolder] ?: friendlyFolderName(paneState.selectedFolder)
                    else -> stringResource(R.string.library_library)
                },
                isWideScreen = isWideScreen,
                containerWidth = effectivePaneWidth,
                pagePadding = pagePadding,
                bottomPadding = bottomPadding,
                onResumeContinueWatching = { card -> actions.onResumeVideo(card.rawItem, allRawVideos) },
                onToggleLayout = {
                    actions.onViewPrefsChanged(
                        viewPrefs.copy(
                            layout = if (viewPrefs.layout == LibraryLayout.LIST) LibraryLayout.GRID else LibraryLayout.LIST
                        )
                    )
                },
                selectedUris = selection.selectedUris,
                cardActions = cardActions,
                modifier = paneModifier,
                shortWindow = shortWindow
            )
        }
        // At the bottom, where the thumb is and nothing is being read: it must not cover the folder's title.
        FolderSwipeHintPill(
            swipeHint,
            Modifier.align(Alignment.BottomCenter).padding(bottom = bottomPadding + 24.dp)
        )
    }
}
