package org.aptura.player.domain.repository

import kotlinx.coroutines.flow.Flow
import org.aptura.player.domain.playlist.Playlist
import org.aptura.player.domain.playlist.PlaylistImport
import org.aptura.player.domain.playlist.PlaylistVideo

/** The person's named playlists (launch audit ADD-02). */
interface PlaylistRepository {
    fun observePlaylists(): Flow<List<Playlist>>
    fun observeVideos(playlistId: Long): Flow<List<PlaylistVideo>>

    /** Returns the new playlist's id. */
    suspend fun create(name: String, uris: List<String> = emptyList()): Long
    suspend fun rename(playlistId: Long, name: String)
    suspend fun delete(playlistId: Long)

    /** Returns how many were added; a video that is already in the playlist is not added twice. */
    suspend fun add(playlistId: Long, uris: List<String>): Int
    suspend fun remove(itemId: Long)

    /** Moves one place to where another one is now. */
    suspend fun move(playlistId: Long, itemId: Long, targetItemId: Long)

    /** The playlist as an M3U file. */
    suspend fun exportM3u(playlistId: Long): String

    /** Makes a playlist from an M3U file, or none (null) when the library has none of its videos. */
    suspend fun importM3u(text: String, fallbackName: String): PlaylistImport?
}
