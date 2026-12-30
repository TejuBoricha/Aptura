package org.aptura.player.data.repository

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.aptura.player.data.database.MediaItemDao
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.database.PlaylistDao
import org.aptura.player.data.database.toDomainMediaItem
import org.aptura.player.domain.playlist.LibraryFile
import org.aptura.player.domain.playlist.M3uEntry
import org.aptura.player.domain.playlist.M3uPlaylist
import org.aptura.player.domain.playlist.Playlist
import org.aptura.player.domain.playlist.PlaylistImport
import org.aptura.player.domain.playlist.PlaylistVideo
import org.aptura.player.domain.repository.PlaylistRepository

class PlaylistRepositoryImpl(
    private val playlistDao: PlaylistDao,
    private val mediaItemDao: MediaItemDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : PlaylistRepository {

    override fun observePlaylists(): Flow<List<Playlist>> = playlistDao.observePlaylists()
        .map { rows -> rows.map { Playlist(it.id, it.name, it.videoCount, it.totalDurationMs) } }
        .flowOn(ioDispatcher)

    override fun observeVideos(playlistId: Long): Flow<List<PlaylistVideo>> = playlistDao.observeVideos(playlistId)
        .map { rows -> rows.map { PlaylistVideo(it.itemId, it.video.toDomainMediaItem()) } }
        .flowOn(ioDispatcher)

    override suspend fun create(name: String, uris: List<String>): Long = withContext(ioDispatcher) {
        playlistDao.create(name.trim(), uris)
    }

    override suspend fun rename(playlistId: Long, name: String): Unit = withContext(ioDispatcher) {
        if (name.isNotBlank()) playlistDao.rename(playlistId, name.trim())
    }

    override suspend fun delete(playlistId: Long): Unit = withContext(ioDispatcher) { playlistDao.delete(playlistId) }

    override suspend fun add(playlistId: Long, uris: List<String>): Int = withContext(ioDispatcher) {
        playlistDao.append(playlistId, uris)
    }

    override suspend fun remove(itemId: Long): Unit = withContext(ioDispatcher) { playlistDao.deleteItem(itemId) }

    override suspend fun move(playlistId: Long, itemId: Long, targetItemId: Long): Unit = withContext(ioDispatcher) {
        playlistDao.move(playlistId, itemId, targetItemId)
    }

    override suspend fun exportM3u(playlistId: Long): String = withContext(ioDispatcher) {
        val name = playlistDao.getAllPlaylists().firstOrNull { it.id == playlistId }?.name.orEmpty()
        val videos = playlistDao.observeVideos(playlistId).first().map { it.video }
        M3uPlaylist.write(name, videos.map { M3uEntry(it.filePath(), it.customTitle ?: it.title, it.durationMs) })
    }

    override suspend fun importM3u(text: String, fallbackName: String): PlaylistImport? = withContext(ioDispatcher) {
        val content = M3uPlaylist.parse(text)
        // Hidden videos stay out: a playlist must not say that they exist.
        val library = mediaItemDao.getAllVideosRaw()
            .filter { !it.isHidden && !it.isMissing && it.folderPath != MediaRepositoryImpl.EXTERNAL_FOLDER_PATH }
            .map { LibraryFile(it.uri, it.filePath()) }
        val matches = M3uPlaylist.match(content.entries, library)
        val found = matches.filterNotNull().distinct()
        if (found.isEmpty()) return@withContext null
        val name = freeName(content.name ?: fallbackName)
        playlistDao.create(name, found)
        PlaylistImport(name, added = found.size, notFound = matches.count { it == null })
    }

    /** "Weekend", or "Weekend (2)" when there is one already: two of one name could not be told apart. */
    private suspend fun freeName(wanted: String): String {
        val taken = playlistDao.getAllPlaylists().mapTo(HashSet()) { it.name.lowercase() }
        return (sequenceOf(wanted) + generateSequence(2) { it + 1 }.map { "$wanted ($it)" }).first { it.lowercase() !in taken }
    }

    /** A real path for the phone's own files. A folder reached through a file app has none, so there it is the name. */
    private fun MediaItemEntity.filePath(): String =
        if (folderPath.startsWith("/")) "${folderPath.trimEnd('/')}/$displayName" else displayName
}
