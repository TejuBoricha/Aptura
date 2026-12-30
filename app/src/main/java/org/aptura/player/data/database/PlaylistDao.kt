package org.aptura.player.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** The person's playlists (launch audit ADD-02). A hidden video, or one whose file is away, is never shown. */
@Dao
interface PlaylistDao {

    @Query(
        "SELECT p.id AS id, p.name AS name, COUNT(m.id) AS videoCount, COALESCE(SUM(m.durationMs), 0) AS totalDurationMs " +
            "FROM playlists p LEFT JOIN playlist_items i ON i.playlistId = p.id " +
            "LEFT JOIN media_items m ON m.uri = i.mediaUri AND m.isHidden = 0 AND m.isMissing = 0 " +
            "GROUP BY p.id ORDER BY p.name COLLATE NOCASE, p.id"
    )
    fun observePlaylists(): Flow<List<PlaylistSummaryRow>>

    @Query(
        "SELECT i.id AS itemId, m.* FROM playlist_items i JOIN media_items m ON m.uri = i.mediaUri " +
            "WHERE i.playlistId = :playlistId AND m.isHidden = 0 AND m.isMissing = 0 ORDER BY i.position, i.id"
    )
    fun observeVideos(playlistId: Long): Flow<List<PlaylistVideoRow>>

    @Insert
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("SELECT * FROM playlists ORDER BY id")
    suspend fun getAllPlaylists(): List<PlaylistEntity>

    @Query("SELECT * FROM playlist_items ORDER BY playlistId, position, id")
    suspend fun getAllItems(): List<PlaylistItemEntity>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId ORDER BY position, id")
    suspend fun getItems(playlistId: Long): List<PlaylistItemEntity>

    @Insert
    suspend fun insertItems(items: List<PlaylistItemEntity>)

    @Query("UPDATE playlist_items SET position = :position WHERE id = :itemId")
    suspend fun setPosition(itemId: Long, position: Int)

    @Query("DELETE FROM playlist_items WHERE id = :itemId")
    suspend fun deleteItem(itemId: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId")
    suspend fun deleteItemsOf(playlistId: Long)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylistRow(playlistId: Long)

    @Query("DELETE FROM playlist_items WHERE mediaUri = :mediaUri")
    suspend fun deleteItemsForMedia(mediaUri: String)

    /** The entries of the videos that [MediaItemDao.deleteByUriPrefix] deletes, by the same comparison. */
    @Query(
        "DELETE FROM playlist_items WHERE mediaUri = :uriPrefix " +
            "OR (substr(mediaUri, 1, length(:uriPrefix)) = :uriPrefix AND substr(mediaUri, length(:uriPrefix) + 1, 1) = '/')"
    )
    suspend fun deleteItemsByUriPrefix(uriPrefix: String)

    /** Keeps playlists whole when a file moves or is renamed and its URI changes. */
    @Query("UPDATE playlist_items SET mediaUri = :newUri WHERE mediaUri = :oldUri")
    suspend fun remapMediaUri(oldUri: String, newUri: String)

    @Transaction
    suspend fun create(name: String, uris: List<String>): Long {
        val id = insertPlaylist(PlaylistEntity(name = name))
        append(id, uris)
        return id
    }

    /** Adds the videos that are not in the playlist yet, at its end. Returns how many were added. */
    @Transaction
    suspend fun append(playlistId: Long, uris: List<String>): Int {
        val existing = getItems(playlistId)
        val known = existing.mapTo(HashSet()) { it.mediaUri }
        val next = (existing.maxOfOrNull { it.position } ?: -1) + 1
        val added = uris.filter(known::add)
        insertItems(added.mapIndexed { index, uri -> PlaylistItemEntity(playlistId = playlistId, mediaUri = uri, position = next + index) })
        return added.size
    }

    /**
     * Moves [itemId] to the place [targetItemId] has now. Both are named, not numbered: the list on screen leaves out
     * videos that are away, and those keep their places.
     */
    @Transaction
    suspend fun move(playlistId: Long, itemId: Long, targetItemId: Long) {
        val order = getItems(playlistId).map { it.id }.toMutableList()
        val from = order.indexOf(itemId)
        val to = order.indexOf(targetItemId)
        if (from < 0 || to < 0 || from == to) return
        order.add(to, order.removeAt(from))
        order.forEachIndexed { position, id -> setPosition(id, position) }
    }

    @Transaction
    suspend fun delete(playlistId: Long) {
        deleteItemsOf(playlistId)
        deletePlaylistRow(playlistId)
    }
}
