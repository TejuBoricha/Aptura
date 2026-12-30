package org.aptura.player.ui.playlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.aptura.player.R
import org.aptura.player.core.diagnostics.ApturaErrorHandler
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.playlist.Playlist
import org.aptura.player.domain.playlist.PlaylistVideo
import org.aptura.player.domain.repository.PlaylistRepository

/** The playlists page, one playlist's page and the "Add to playlist" sheet (launch audit ADD-02). */
class PlaylistsViewModel(
    private val repository: PlaylistRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main
) : ViewModel() {

    private val errorHandler = ApturaErrorHandler.create("playlists_vm", EventCode.EV_006)

    /** Null until they have been read. */
    val playlists: StateFlow<List<Playlist>?> = repository.observePlaylists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), null)

    private val _urisToAdd = MutableStateFlow<List<String>>(emptyList())

    /** The videos the "Add to playlist" sheet is open for; empty when it is closed. Kept here so turning the phone keeps it. */
    val urisToAdd: StateFlow<List<String>> = _urisToAdd

    fun videos(playlistId: Long): Flow<List<PlaylistVideo>> = repository.observeVideos(playlistId)

    fun choosePlaylistFor(uris: List<String>) {
        _urisToAdd.value = uris
    }

    fun closeChooser() {
        _urisToAdd.value = emptyList()
    }

    /** Adds the chosen videos to [playlist] and says what happened. */
    fun addChosenTo(playlist: Playlist, onResult: (String) -> Unit) {
        val uris = takeChosen()
        launch { onResult(addedText(repository.add(playlist.id, uris), playlist.name)) }
    }

    /** Makes a playlist of the chosen videos. */
    fun addChosenToNew(name: String, onResult: (String) -> Unit) {
        val uris = takeChosen()
        launch {
            repository.create(name, uris)
            onResult(addedText(uris.size, name.trim()))
        }
    }

    fun create(name: String, onCreated: (Long) -> Unit) = launch { onCreated(repository.create(name)) }

    fun rename(playlistId: Long, name: String) = launch { repository.rename(playlistId, name) }

    fun delete(playlistId: Long) = launch { repository.delete(playlistId) }

    fun remove(itemId: Long) = launch { repository.remove(itemId) }

    fun move(playlistId: Long, itemId: Long, targetItemId: Long) = launch { repository.move(playlistId, itemId, targetItemId) }

    private fun takeChosen(): List<String> = _urisToAdd.value.also { closeChooser() }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch(dispatcher + errorHandler) { block() }
    }

    private companion object {
        const val STOP_AFTER_MS = 5_000L
    }
}

internal fun videosText(count: Int): String = AppText.count(R.plurals.common_videos, count, count)

internal fun addedText(added: Int, playlistName: String): String =
    if (added == 0) AppText.get(R.string.playlist_already_in, playlistName) else AppText.count(R.plurals.playlist_added, added, added, playlistName)
