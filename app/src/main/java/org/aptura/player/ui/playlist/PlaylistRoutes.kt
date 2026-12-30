package org.aptura.player.ui.playlist

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aptura.player.R
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.core.media.PlaylistFiles
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.playlist.PlaylistImport
import org.aptura.player.domain.repository.PlaylistRepository
import org.aptura.player.ui.library.showMainThreadToast

/** The playlists page, with the file picker for importing one. */
@Composable
fun PlaylistsRoute(
    viewModel: PlaylistsViewModel,
    repository: PlaylistRepository,
    onBackClick: () -> Unit,
    onOpen: (Long) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val importer = rememberLauncherForActivityResult(remember { ActivityResultContracts.OpenDocument() }) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val message = try {
                val file = withContext(Dispatchers.IO) { PlaylistFiles.read(context, uri) }
                importedText(repository.importM3u(file.text, file.name))
            } catch (e: IOException) {
                fileFailure("importPlaylist", e, AppText.get(R.string.playlist_file_could_not_be_read))
            } catch (e: SecurityException) {
                fileFailure("importPlaylist", e, AppText.get(R.string.playlist_file_could_not_be_read))
            }
            showMainThreadToast(context, message, Toast.LENGTH_LONG)
        }
    }
    PlaylistsScreen(
        playlists = playlists,
        onBackClick = onBackClick,
        onOpen = { onOpen(it.id) },
        onCreate = { name -> viewModel.create(name, onOpen) },
        // File apps report M3U under many types, some of them as plain data, so the picker offers every file.
        onImport = { importer.launch(arrayOf("*/*")) }
    )
}

/** One playlist's page, with the file picker for exporting it. */
@Composable
fun PlaylistRoute(
    playlistId: Long,
    viewModel: PlaylistsViewModel,
    repository: PlaylistRepository,
    onPlay: (List<DomainMediaItem>, Int) -> Unit,
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val videos by remember(playlistId) { viewModel.videos(playlistId) }.collectAsStateWithLifecycle(initialValue = null)
    val all = playlists ?: return
    val found = all.firstOrNull { it.id == playlistId }
    // Kept while the page slides away after its playlist was deleted.
    var lastFound by remember { mutableStateOf(found) }
    SideEffect { if (found != null) lastFound = found }
    if (found == null) {
        // A playlist made a moment ago may not be in the list yet; one that stays away was deleted before a restart.
        LaunchedEffect(Unit) {
            delay(GONE_AFTER_MS)
            onBackClick()
        }
    }
    val playlist = found ?: lastFound ?: return
    // The type is "any data", so that file apps keep the .m3u8 ending instead of adding one of their own.
    val exporter = rememberLauncherForActivityResult(remember { ActivityResultContracts.CreateDocument("application/octet-stream") }) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val message = try {
                val text = repository.exportM3u(playlistId)
                withContext(Dispatchers.IO) { PlaylistFiles.write(context, uri, text) }
                AppText.get(R.string.playlist_playlist_exported)
            } catch (e: IOException) {
                fileFailure("exportPlaylist", e, AppText.get(R.string.app_export_failed))
            } catch (e: SecurityException) {
                fileFailure("exportPlaylist", e, AppText.get(R.string.app_export_failed))
            }
            showMainThreadToast(context, message, Toast.LENGTH_LONG)
        }
    }
    PlaylistScreen(
        playlist = playlist,
        videos = videos,
        otherNames = all.filter { it.id != playlistId }.map { it.name },
        actions = PlaylistActions(
            onPlay = onPlay,
            onMove = { itemId, targetItemId -> viewModel.move(playlistId, itemId, targetItemId) },
            onRemove = viewModel::remove,
            onRename = { viewModel.rename(playlistId, it) },
            onExport = { exporter.launch(PlaylistFiles.fileNameFor(playlist.name)) },
            onDelete = {
                viewModel.delete(playlistId)
                onBackClick()
            }
        ),
        onBackClick = onBackClick
    )
}

/** Shows the "Add to playlist" sheet while videos are waiting for a playlist. */
@Composable
fun AddToPlaylistHost(viewModel: PlaylistsViewModel) {
    val context: Context = LocalContext.current.applicationContext
    val uris by viewModel.urisToAdd.collectAsStateWithLifecycle()
    if (uris.isEmpty()) return
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val say: (String) -> Unit = { showMainThreadToast(context, it, Toast.LENGTH_SHORT) }
    AddToPlaylistSheet(
        videoCount = uris.size,
        playlists = playlists,
        onAddTo = { viewModel.addChosenTo(it, say) },
        onAddToNew = { viewModel.addChosenToNew(it, say) },
        onDismiss = viewModel::closeChooser
    )
}

private const val GONE_AFTER_MS = 2_000L

internal fun importedText(result: PlaylistImport?): String = when {
    result == null -> AppText.get(R.string.playlist_none_of_these_videos_are_in)
    result.notFound == 0 -> AppText.count(R.plurals.playlist_imported, result.added, result.added, result.name)
    else -> AppText.count(R.plurals.playlist_imported, result.added, result.added, result.name) + ". " + AppText.count(R.plurals.playlist_not_in_library, result.notFound, result.notFound)
}

private fun fileFailure(action: String, error: Exception, message: String): String {
    ApturaDiagnostics.logEvent(EventCode.EV_006, payload = mapOf("action" to action, "error" to error.javaClass.simpleName))
    return message
}
