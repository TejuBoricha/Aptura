package org.aptura.player.ui.player

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import org.aptura.player.domain.repository.MediaRepository

/** The chapters in the video and the bookmarks the person left in it. */
internal class VideoMarks(private val session: PlayerSession, private val mediaRepository: MediaRepository) {

    private val ui = session.ui
    private var chaptersJob: Job? = null
    private var bookmarksJob: Job? = null

    fun load(uri: String) {
        observeBookmarks(uri)
        loadChapters(uri)
    }

    fun cancelAll() {
        bookmarksJob?.cancel()
    }

    fun loadChapters(uri: String) {
        chaptersJob?.cancel()
        if (uri.isBlank()) {
            ui.update { it.copy(chapters = emptyList()) }
            return
        }
        chaptersJob = session.launch {
            val chapters = mediaRepository.getChapters(uri)
            ui.update { it.copy(chapters = chapters) }
        }
    }

    private fun observeBookmarks(uri: String) {
        bookmarksJob?.cancel()
        bookmarksJob = session.launch {
            mediaRepository.getBookmarks(uri).collect { list ->
                ui.update { it.copy(bookmarks = list) }
            }
        }
    }

    fun addBookmark(note: String = "") {
        val uri = ui.value.videoUri
        val pos = session.currentPositionMs()
        if (uri.isNotBlank()) {
            session.launch {
                mediaRepository.addBookmark(uri, pos, note)
            }
        }
    }

    fun deleteBookmark(id: Long) {
        session.launch {
            mediaRepository.deleteBookmark(id)
        }
    }

    fun updateBookmarkNote(id: Long, note: String) {
        session.launch {
            mediaRepository.updateBookmarkNote(id, note)
        }
    }
}
