package org.aptura.player

import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.DiagnosticStore
import org.aptura.player.core.media.VideoTransfers
import org.aptura.player.core.platform.AppText
import org.aptura.player.core.platform.openAppDetailsSettings
import org.aptura.player.core.platform.safeStartActivity
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.data.scanner.MediaScanScheduler
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.aptura.player.ui.library.LibraryViewPrefs
import org.aptura.player.ui.library.MediaFormatters
import org.aptura.player.ui.library.MediaLibraryScreen
import org.aptura.player.ui.library.MediaLibraryViewModel
import org.aptura.player.ui.library.NowPlayingActions
import org.aptura.player.ui.player.PlayerViewModel
import org.aptura.player.ui.playlist.PlaylistsViewModel

/** The library. [scope] belongs to the app, so what is being saved is finished even when the library is left. */
@Composable
internal fun LibraryRoute(
    libraryViewModel: MediaLibraryViewModel,
    playerViewModel: PlayerViewModel,
    playlistsViewModel: PlaylistsViewModel,
    settings: ApturaSettings,
    settingsRepository: ApturaSettingsRepository,
    transfers: VideoTransfers,
    backStack: MutableList<NavKey>,
    player: PlayerNavigator,
    scope: CoroutineScope,
    onPickFile: () -> Unit,
    onPickFolder: () -> Unit,
    onRequestVideoAccess: () -> Unit
) {
    val context = LocalContext.current
    val uiState by libraryViewModel.uiState.collectAsStateWithLifecycle()
    // Read off the main thread: the crash log is a file.
    var pendingCrash by remember { mutableStateOf<DiagnosticStore.StoredCrash?>(null) }
    LaunchedEffect(Unit) {
        pendingCrash = withContext(Dispatchers.IO) { ApturaDiagnostics.pendingCrashNotice() }
    }
    val playerState by playerViewModel.uiState.collectAsStateWithLifecycle()
    val playerPosition = playerViewModel.positionState.collectAsStateWithLifecycle()
    val nowPlaying by remember { derivedStateOf { nowPlayingIn(playerState) } }
    val openNowPlaying: () -> Unit = {
        nowPlaying?.let { playing ->
            if (!playing.isPlaying) playerViewModel.togglePlayPause()
            player.show(playing.uri)
        }
    }
    MediaLibraryScreen(
        transfers = transfers,
        uiState = uiState,
        nowPlaying = nowPlaying,
        nowPlayingProgress = {
            MediaFormatters.calculateProgressFraction(playerPosition.value.currentPositionMs, playerState.durationMs)
        },
        nowPlayingActions = NowPlayingActions(
            onOpen = openNowPlaying,
            // A video needs its picture, so Play goes back to the player; sound alone is played from here.
            onTogglePlay = {
                if (nowPlaying?.let { it.isAudioOnly || it.isPlaying } == true) playerViewModel.togglePlayPause() else openNowPlaying()
            },
            onClose = playerViewModel::closePlayback
        ),
        showCrashNotice = pendingCrash != null,
        onShareCrashDetails = {
            pendingCrash?.let { crash ->
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Aptura Redacted Diagnostic Report")
                    putExtra(Intent.EXTRA_TEXT, ApturaDiagnostics.generateDiagnosticMarkdown(context))
                }
                context.safeStartActivity(shareIntent, AppText.get(R.string.app_share_crash_details))
                ApturaDiagnostics.acknowledgeCrash(crash.name)
            }
            pendingCrash = null
        },
        onDismissCrashNotice = {
            pendingCrash?.let { ApturaDiagnostics.acknowledgeCrash(it.name) }
            pendingCrash = null
        },
        showSettingsResetNotice = settings.wasResetByCorruption,
        onDismissSettingsResetNotice = { scope.launch { settingsRepository.acknowledgeSettingsReset() } },
        onVideoClick = { item, items -> player.play(item, items) },
        onResumeVideo = { item, items -> player.resume(item, items) },
        onPlayAudioOnly = { item, items -> player.play(item, items, audioOnly = true) },
        onShowDetails = { item ->
            if (backStack.lastOrNull() is MediaDetailsKey) {
                popBackStack(backStack)
            }
            navigateSingleTop(backStack, MediaDetailsKey(item.uri))
        },
        onSearchQueryChanged = libraryViewModel::onSearchQueryChanged,
        onFolderSelected = libraryViewModel::onFolderSelected,
        onSortOrderChanged = { order ->
            libraryViewModel.onSortOrderChanged(order)
            scope.launch { settingsRepository.updateLibrarySortName(order.name) }
        },
        viewPrefs = LibraryViewPrefs(
            layout = settings.libraryLayout,
            density = settings.libraryDensity,
            detail = settings.libraryDetail,
            folderLayout = settings.folderLayout
        ),
        onViewPrefsChanged = { new ->
            // Only what changed is written, so a tap on a layout button is one small edit.
            scope.launch {
                if (new.layout != settings.libraryLayout) settingsRepository.updateLibraryLayout(new.layout)
                if (new.density != settings.libraryDensity) settingsRepository.updateLibraryDensity(new.density)
                if (new.detail != settings.libraryDetail) settingsRepository.updateLibraryDetail(new.detail)
                if (new.folderLayout != settings.folderLayout) settingsRepository.updateFolderLayout(new.folderLayout)
            }
        },
        onRefresh = { libraryViewModel.onRefresh { MediaScanScheduler.scheduleImmediateScan(context) } },
        onSettingsClick = { navigateSingleTop(backStack, Settings) },
        onOpenPlaylists = { navigateSingleTop(backStack, PlaylistsKey) },
        onAddToPlaylist = playlistsViewModel::choosePlaylistFor,
        onOpenFilePicker = onPickFile,
        onRequestPermission = onRequestVideoAccess,
        onOpenAppSettings = { context.openAppDetailsSettings() },
        onRemoveVideo = { uri ->
            playerViewModel.closePlaybackOf(uri)
            libraryViewModel.hideVideo(uri)
        },
        onUnhideVideo = libraryViewModel::unhideVideo,
        onToggleFavorite = libraryViewModel::setVideoFavorite,
        onVideoDeleted = { uri ->
            playerViewModel.closePlaybackOf(uri)
            libraryViewModel.onVideoDeleted(uri)
        },
        onVideoMovedAway = libraryViewModel::onVideoMovedAway,
        onResetProgress = libraryViewModel::resetVideoProgress,
        onRestoreProgress = libraryViewModel::restoreVideoProgress,
        onRenameVideo = libraryViewModel::renameVideo,
        onRemoveMissingVideo = libraryViewModel::removeMissingVideo,
        onAddFolderClick = onPickFolder,
        onPlayNext = { videoItem ->
            playerViewModel.playNext(videoItem)
            Toast.makeText(context, AppText.get(R.string.common_will_play_next, videoItem.title), Toast.LENGTH_SHORT).show()
        },
        onAddToQueue = { videoItem ->
            playerViewModel.addToQueue(videoItem)
            Toast.makeText(context, AppText.get(R.string.common_added_to_queue, videoItem.title), Toast.LENGTH_SHORT).show()
        }
    )
}
