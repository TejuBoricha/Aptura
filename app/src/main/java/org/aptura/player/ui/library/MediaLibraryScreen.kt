package org.aptura.player.ui.library

import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Scaffold
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.aptura.player.core.media.VideoTransfers
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.theme.ApturaColors
import org.aptura.player.ui.components.SHORT_WINDOW_HEIGHT
import org.aptura.player.ui.components.StableSystemBars

internal data class LibraryUndoPrompt(
    val message: String,
    val token: Long,
    val onUndo: () -> Unit
)

/** The collection index needs at least this much height: below it the rail is used, however wide the window is. */
private val SIDEBAR_MIN_HEIGHT = 600.dp

/**
 * Media Library Grid Screen (SCR-001, FR-LIB-001..015).
 * Built with Jetpack Compose following anti-slop taste guidelines and adaptive breakpoints. In a short window
 * ([SHORT_WINDOW_HEIGHT]) the rail drops its text labels, the shelf's cards shrink and the spacing tightens.
 */
@Composable
fun MediaLibraryScreen(
    uiState: MediaLibraryUiState,
    onVideoClick: (DomainMediaItem, List<DomainMediaItem>) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onFolderSelected: (String?) -> Unit,
    onSortOrderChanged: (LibrarySortOrder) -> Unit,
    onRefresh: () -> Unit,
    onSettingsClick: () -> Unit = {},
    onOpenFilePicker: () -> Unit = {},
    onRequestPermission: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onRemoveVideo: (String) -> Unit = {},
    onUnhideVideo: (String) -> Unit = {},
    onToggleFavorite: (String, Boolean) -> Unit = { _, _ -> },
    onResetProgress: (String) -> Unit = {},
    onRestoreProgress: (String, Long, Boolean) -> Unit = { _, _, _ -> },
    onRenameVideo: (String, String, String?, String?) -> Unit = { _, _, _, _ -> },
    onRemoveMissingVideo: (String) -> Unit = {},
    onShowDetails: ((DomainMediaItem) -> Unit)? = null,
    onAddFolderClick: () -> Unit = {},
    onPlayNext: (DomainMediaItem) -> Unit = {},
    onAddToQueue: (DomainMediaItem) -> Unit = {},
    onOpenPlaylists: (() -> Unit)? = null,
    onAddToPlaylist: ((List<String>) -> Unit)? = null,
    onResumeVideo: (DomainMediaItem, List<DomainMediaItem>) -> Unit = onVideoClick,
    onPlayAudioOnly: (DomainMediaItem, List<DomainMediaItem>) -> Unit = onVideoClick,
    onVideoDeleted: (String) -> Unit = onRemoveVideo,
    onVideoMovedAway: (String) -> Unit = {},
    showCrashNotice: Boolean = false,
    onShareCrashDetails: () -> Unit = {},
    onDismissCrashNotice: () -> Unit = {},
    showSettingsResetNotice: Boolean = false,
    onDismissSettingsResetNotice: () -> Unit = {},
    viewPrefs: LibraryViewPrefs = LibraryViewPrefs(),
    onViewPrefsChanged: (LibraryViewPrefs) -> Unit = {},
    nowPlaying: NowPlaying? = null,
    nowPlayingProgress: () -> Float = { 0f },
    nowPlayingActions: NowPlayingActions? = null,
    transfers: VideoTransfers = VideoTransfers.None,
    modifier: Modifier = Modifier
) {
    var transferStatus by remember { mutableStateOf<TransferStatus?>(null) }
    var transferDetailsOpen by remember { mutableStateOf(false) }
    var undoPrompt by remember { mutableStateOf<LibraryUndoPrompt?>(null) }
    val a11yContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(undoPrompt?.token) {
        if (undoPrompt != null) {
            val a11yManager = a11yContext.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager
            val timeout = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                a11yManager?.getRecommendedTimeoutMillis(
                    6000,
                    android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS
                )?.toLong() ?: 6000L
            } else {
                6000L
            }
            kotlinx.coroutines.delay(timeout)
            undoPrompt = null
        }
    }

    val actions = LibraryActions(
        onVideoClick = onVideoClick,
        onResumeVideo = onResumeVideo,
        onSearchQueryChanged = onSearchQueryChanged,
        onFolderSelected = onFolderSelected,
        onSortOrderChanged = onSortOrderChanged,
        onRefresh = onRefresh,
        onSettingsClick = onSettingsClick,
        onOpenFilePicker = onOpenFilePicker,
        onRequestPermission = onRequestPermission,
        onOpenAppSettings = onOpenAppSettings,
        onRemoveVideo = onRemoveVideo,
        onUnhideVideo = onUnhideVideo,
        onToggleFavorite = onToggleFavorite,
        onResetProgress = onResetProgress,
        onRestoreProgress = onRestoreProgress,
        onShowUndo = { message, onUndo ->
            undoPrompt = LibraryUndoPrompt(message = message, token = (undoPrompt?.token ?: 0L) + 1L, onUndo = onUndo)
        },
        onDismissUndo = { undoPrompt = null },
        onRenameVideo = onRenameVideo,
        onRemoveMissingVideo = onRemoveMissingVideo,
        onShowDetails = onShowDetails,
        onAddFolderClick = onAddFolderClick,
        onPlayNext = onPlayNext,
        onAddToQueue = onAddToQueue,
        onOpenPlaylists = onOpenPlaylists,
        onAddToPlaylist = onAddToPlaylist,
        onPlayAudioOnly = onPlayAudioOnly,
        onVideoDeleted = onVideoDeleted,
        onVideoMovedAway = onVideoMovedAway,
        onViewPrefsChanged = onViewPrefsChanged
    )
    val notices = LibraryNotices(
        showCrash = showCrashNotice,
        onShareCrashDetails = onShareCrashDetails,
        onDismissCrash = onDismissCrashNotice,
        showSettingsReset = showSettingsResetNotice,
        onDismissSettingsReset = onDismissSettingsResetNotice
    )

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = ApturaColors.SurfaceBase,
        // The player hides the system bars and shows them again as it closes. With the default, visibility-aware
        // insets the library lays out without them for the first frames of the way back and then jumps down by the
        // height of the status bar; the sizes themselves never change, so use those.
        contentWindowInsets = StableSystemBars,
        bottomBar = {
            LibraryDock(
                transfer = transferStatus,
                onOpenTransfer = { transferDetailsOpen = true },
                nowPlaying = nowPlaying,
                nowPlayingProgress = nowPlayingProgress,
                nowPlayingActions = nowPlayingActions
            )
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (uiState) {
                is MediaLibraryUiState.Loading -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                top = innerPadding.calculateTopPadding(),
                                bottom = innerPadding.calculateBottomPadding()
                            )
                    ) {
                        LibraryAppBar(onSettingsClick = onSettingsClick)
                        Box(modifier = Modifier.weight(1f)) {
                            // Loading that is over in a moment (every normal start) shows nothing, not a flash of skeleton.
                            AfterDelay { MediaLibraryLoadingView() }
                        }
                    }
                }

                is MediaLibraryUiState.Empty -> {
                    if (uiState.isFiltered) {
                        BackHandler {
                            onSearchQueryChanged("")
                            onFolderSelected(null)
                        }
                    }
                    // Without videos there is no sidebar or search row, but Settings (theme, folders, the guide) must
                    // still be one tap away: an empty library used to be a dead end.
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                top = innerPadding.calculateTopPadding(),
                                bottom = innerPadding.calculateBottomPadding()
                            )
                    ) {
                        LibraryAppBar(onSettingsClick = onSettingsClick)
                        MediaLibraryEmptyView(
                            isFiltered = uiState.isFiltered,
                            query = uiState.query,
                            isPermissionDenied = uiState.isPermissionDenied,
                            isPartialMediaAccess = uiState.isPartialMediaAccess,
                            onClearSearch = { onSearchQueryChanged("") },
                            onShowAllVideos = {
                                onFolderSelected(null)
                                onSearchQueryChanged("")
                            },
                            onRefresh = onRefresh,
                            onOpenFilePicker = onOpenFilePicker,
                            onRequestPermission = onRequestPermission,
                            onOpenAppSettings = onOpenAppSettings,
                            onAddFolderClick = onAddFolderClick,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MediaLibraryUiState.Success -> {
                    MediaLibraryContentView(
                        state = uiState,
                        actions = actions,
                        notices = notices,
                        viewPrefs = viewPrefs,
                        transfers = transfers,
                        onTransferStatus = {
                            transferStatus = it
                            if (it == null) transferDetailsOpen = false
                        },
                        transferDetailsOpen = transferDetailsOpen,
                        onHideTransferDetails = { transferDetailsOpen = false },
                        topPadding = innerPadding.calculateTopPadding(),
                        bottomPadding = innerPadding.calculateBottomPadding()
                    )
                }
            }

            LibraryUndoSnackbar(
                prompt = undoPrompt,
                onUndo = {
                    val current = undoPrompt
                    undoPrompt = null
                    current?.onUndo?.invoke()
                },
                onDismiss = { undoPrompt = null },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = innerPadding.calculateBottomPadding() + 16.dp
                    )
            )
        }
    }
}

@Composable
private fun MediaLibraryContentView(
    state: MediaLibraryUiState.Success,
    actions: LibraryActions,
    notices: LibraryNotices,
    viewPrefs: LibraryViewPrefs,
    transfers: VideoTransfers,
    onTransferStatus: (TransferStatus?) -> Unit,
    transferDetailsOpen: Boolean,
    onHideTransferDetails: () -> Unit,
    topPadding: Dp,
    bottomPadding: Dp,
    modifier: Modifier = Modifier
) {
    // The full index is the better default on a tablet; the rail is one tap away when the viewer would
    // rather spend the width on the grid. Saved so a rotation does not undo the choice.
    var sidebarExpanded by rememberSaveable { mutableStateOf(true) }
    val focusManager = LocalFocusManager.current
    val modals = rememberLibraryModals(state.videos)
    val selection = rememberLibrarySelection(state.videos)
    val flows = rememberLibraryFileFlows(actions, selection, modals)
    val libraryTransfers = rememberLibraryTransfers(
        transfers,
        selection,
        TransferHost(state.videos, flows.move, flows.removeOriginals, actions.onRefresh)
    )
    val pickFolder = rememberFolderPickerForTransfer(libraryTransfers)
    val underWay = libraryTransfers.underWay
    // The dock shows it, outside this view, so that the library stays usable meanwhile (launch audit IMP-11).
    LaunchedEffect(underWay) { onTransferStatus(underWay) }
    DisposableEffect(Unit) { onDispose { onTransferStatus(null) } }

    // Selection is a mode, so Back leaves it before it navigates away from the library.
    BackHandler(enabled = selection.selectedUris.isNotEmpty()) {
        selection.clear()
    }

    // When searching, Back clears the query first before exiting the library.
    BackHandler(enabled = selection.selectedUris.isEmpty() && state.searchQuery.isNotBlank()) {
        actions.onSearchQueryChanged("")
    }

    // When filtered to a folder, Back returns to the full library before exiting the app.
    BackHandler(enabled = selection.selectedUris.isEmpty() && state.searchQuery.isBlank() && state.selectedFolder != null) {
        actions.onFolderSelected(null)
    }

    val windowAdaptiveInfo = currentWindowAdaptiveInfoV2()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerWidth = maxWidth
        val isWideScreen = containerWidth >= 600.dp && windowAdaptiveInfo.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
        // At 700 dp there is room for the full collection index. Above 150% font the labels cannot breathe in
        // 248 dp, so the rail compresses instead of truncating every folder name.
        // The index's fixed parts (brand, summary, tools, the offline promise) take about 450 dp before a single folder
        // row, so a phone held sideways (about 400 dp tall) has no room left for the folders: it gets the rail, with the
        // folder bar in the content, whatever its width.
        val tallEnoughForSidebar = maxHeight >= SIDEBAR_MIN_HEIGHT
        val canExpandSidebar = isWideScreen && containerWidth >= 700.dp && tallEnoughForSidebar && LocalDensity.current.fontScale < 1.5f
        val isExpandedSidebar = canExpandSidebar && sidebarExpanded
        val shortWindow = maxHeight < SHORT_WINDOW_HEIGHT

        Row(modifier = Modifier.fillMaxSize()) {
            if (isWideScreen) {
                AnimatedContent(
                    targetState = isExpandedSidebar,
                    transitionSpec = {
                        val expanding = targetState
                        val enter = fadeIn(tween(180)) +
                            slideInHorizontally(tween(220)) { width -> if (expanding) -width / 10 else width / 10 }
                        val exit = fadeOut(tween(140)) +
                            slideOutHorizontally(tween(220)) { width -> if (expanding) width / 10 else -width / 10 }
                        (enter togetherWith exit).using(
                            SizeTransform(clip = true, sizeAnimationSpec = { _, _ -> tween(220) })
                        )
                    },
                    label = "librarySidebar"
                ) { expanded ->
                    if (expanded) {
                        LibrarySidebar(
                            state = state,
                            topPadding = topPadding,
                            bottomPadding = bottomPadding,
                            onFolderSelected = actions.onFolderSelected,
                            onAddFolderClick = actions.onAddFolderClick,
                            onOpenFilePicker = actions.onOpenFilePicker,
                            onRefresh = actions.onRefresh,
                            onSettingsClick = actions.onSettingsClick,
                            onCollapse = { sidebarExpanded = false },
                            onOpenPlaylists = actions.onOpenPlaylists
                        )
                    } else {
                        LibraryCompactRail(
                            state = state,
                            topPadding = topPadding,
                            bottomPadding = bottomPadding,
                            canExpand = canExpandSidebar,
                            shortWindow = shortWindow,
                            onExpand = { sidebarExpanded = true },
                            onOpenFilePicker = actions.onOpenFilePicker,
                            onRefresh = actions.onRefresh,
                            onSettingsClick = actions.onSettingsClick,
                            onFolderSelected = actions.onFolderSelected
                        )
                    }
                }
                // The sidebar and the collection are both near-white in the light theme; a hairline keeps the
                // boundary intentional instead of letting the panel dissolve into the grid.
                VerticalDivider(color = ApturaColors.BorderSubtle)
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(top = topPadding)
            ) {
                // One page gutter for the header, chips, banners and grid, so every edge lines up.
                val pagePadding = if (isWideScreen) 24.dp else 16.dp

                val labels = remember(state.folders) { folderLabels(state.folders) }

                LibraryHeader(
                    query = state.searchQuery,
                    scopeName = state.selectedFolder?.let { labels[it] ?: friendlyFolderName(it) },
                    isRefreshing = state.isRefreshing,
                    showRefreshAndSettings = !isWideScreen,
                    pagePadding = pagePadding,
                    onQueryChange = actions.onSearchQueryChanged,
                    onSearchDone = { focusManager.clearFocus() },
                    onViewOptions = { modals.active = LibraryActiveModal.ViewOptions },
                    onRefresh = actions.onRefresh,
                    onSettingsClick = actions.onSettingsClick
                )

                // The folder strip (FR-LIB-009, FR-LIB-018). The expanded sidebar owns this job on wide screens and
                // keeps the top edge quiet; the compact rail still relies on the strip.
                if ((state.folders.isNotEmpty() || state.favoriteCount > 0 || state.selectedFolder == FAVORITES_COLLECTION_KEY) && !isExpandedSidebar) {
                    FolderStrip(
                        folders = state.folders,
                        labels = labels,
                        counts = state.folderCounts,
                        totalCount = state.libraryVideoCount,
                        selectedFolder = state.selectedFolder,
                        onFolderSelected = actions.onFolderSelected,
                        onBrowseFolders = { modals.active = LibraryActiveModal.FolderBrowser },
                        onAddFolder = actions.onAddFolderClick,
                        favoriteCount = state.favoriteCount,
                        onOpenPlaylists = actions.onOpenPlaylists,
                        horizontalPadding = pagePadding
                    )
                }

                LibraryNoticeCards(state, notices, pagePadding, actions)
                LibrarySelectionBar(state, labels, pagePadding, selection, actions, modals, libraryTransfers)
                LibraryVideoArea(
                    state = state,
                    labels = labels,
                    viewPrefs = viewPrefs,
                    actions = actions,
                    selection = selection,
                    modals = modals,
                    windowWidth = containerWidth,
                    isWideScreen = isWideScreen,
                    isExpandedSidebar = isExpandedSidebar,
                    shortWindow = shortWindow,
                    pagePadding = pagePadding,
                    bottomPadding = bottomPadding,
                    modifier = Modifier.weight(1f)
                )
                LibraryModalSurfaces(
                    state = state,
                    labels = labels,
                    viewPrefs = viewPrefs,
                    actions = actions,
                    modals = modals,
                    selection = selection,
                    flows = flows,
                    transfers = libraryTransfers,
                    onPickFolder = pickFolder
                )
                LibraryTransferDialogs(libraryTransfers, transferDetailsOpen, onHideTransferDetails)
            }
        }
    }
}
