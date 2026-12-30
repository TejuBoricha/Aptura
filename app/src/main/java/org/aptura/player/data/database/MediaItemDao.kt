package org.aptura.player.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object (DAO) for local media indexing and playback progress tracking.
 * Reactive queries return Kotlin Coroutines Flow for instant UI updates.
 */
@Dao
interface MediaItemDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(item: MediaItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateAll(items: List<MediaItemEntity>)

    @Query("SELECT * FROM media_items WHERE isHidden = 0 ORDER BY dateAddedSec DESC")
    fun getAllVideosSortedByDate(): Flow<List<MediaItemEntity>>

    /** Started and not finished, last played first; [excludedFolder] holds the videos other apps opened, which the library leaves out. */
    @Query("SELECT * FROM media_items WHERE isHidden = 0 AND isMissing = 0 AND isCompleted = 0 AND playbackPositionMs > 0 AND folderPath != :excludedFolder ORDER BY lastPlayedTimestamp DESC")
    fun observeStartedVideos(excludedFolder: String): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE isHidden = 0 ORDER BY title ASC")
    fun getAllVideosSortedByTitle(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE isHidden = 0 AND folderPath = :folderPath ORDER BY title ASC")
    fun getVideosByFolder(folderPath: String): Flow<List<MediaItemEntity>>

    @Query("SELECT DISTINCT folderPath FROM media_items WHERE isHidden = 0 AND isMissing = 0 AND folderPath != '' ORDER BY folderPath ASC")
    fun getAllFolders(): Flow<List<String>>

    @Query("SELECT * FROM media_items WHERE uri = :uri LIMIT 1")
    suspend fun getVideoByUri(uri: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE mediaStoreId = :mediaStoreId LIMIT 1")
    suspend fun getVideoByMediaStoreId(mediaStoreId: Long): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE isHidden = 0 AND (title LIKE '%' || :query || '%' OR displayName LIKE '%' || :query || '%' OR customTitle LIKE '%' || :query || '%') ORDER BY title ASC")
    fun searchVideos(query: String): Flow<List<MediaItemEntity>>

    @Query("UPDATE media_items SET playbackPositionMs = :positionMs, isCompleted = :isCompleted, lastPlayedTimestamp = :timestamp WHERE uri = :uri")
    suspend fun updatePlaybackPosition(uri: String, positionMs: Long, isCompleted: Boolean, timestamp: Long)

    @Query("UPDATE media_items SET resizeMode = :resizeMode, resizeModeOverridden = :resizeModeOverridden, playbackSpeed = :playbackSpeed, speedOverridden = :speedOverridden, decoderStrategy = :decoderStrategy, decoderOverridden = :decoderOverridden, audioDelayMs = :audioDelayMs, audioDelayOverridden = :audioDelayOverridden, subtitleDelayMs = :subtitleDelayMs WHERE uri = :uri")
    suspend fun updatePlaybackPreferences(
        uri: String,
        resizeMode: String,
        resizeModeOverridden: Boolean,
        playbackSpeed: Float,
        speedOverridden: Boolean,
        decoderStrategy: Int,
        decoderOverridden: Boolean,
        audioDelayMs: Long,
        audioDelayOverridden: Boolean,
        subtitleDelayMs: Long
    )

    @Query("UPDATE media_items SET resizeMode = 'FIT', resizeModeOverridden = 0, playbackSpeed = 1.0, speedOverridden = 0, decoderStrategy = 0, decoderOverridden = 0, audioDelayMs = 0, audioDelayOverridden = 0, subtitleDelayMs = 0 WHERE uri = :uri")
    suspend fun resetPlaybackPreferences(uri: String)

    @Query("UPDATE media_items SET audioDelayOverridden = 0, audioDelayMs = 0")
    suspend fun clearAllAudioDelayOverrides()

    @Query("UPDATE media_items SET customTitle = :customTitle WHERE uri = :uri")
    suspend fun updateCustomTitle(uri: String, customTitle: String?)

    /**
     * Persists a rename, including the case where a SAF provider allocated a new document URI. Keeping the
     * progress, per-video settings and bookmarks attached depends on this row continuing to exist under the
     * new URI (audit 2026-10-24, section 4.2).
     */
    @Query(
        "UPDATE media_items SET uri = :newUri, displayName = :newDisplayName, " +
            "title = :newTitle, customTitle = :newTitle WHERE uri = :oldUri"
    )
    suspend fun renameAndRemapUri(
        oldUri: String,
        newUri: String,
        newDisplayName: String,
        newTitle: String
    )

    @Query("UPDATE media_items SET isHidden = 1 WHERE uri = :uri")
    suspend fun hideByUri(uri: String)

    @Query("UPDATE media_items SET isFavorite = :isFavorite WHERE uri = :uri")
    suspend fun setFavoriteByUri(uri: String, isFavorite: Boolean)

    @Query("UPDATE media_items SET isHidden = 0 WHERE isHidden = 1")
    suspend fun restoreAllHidden()

    @Query("SELECT * FROM media_items WHERE isHidden = 1 ORDER BY title ASC")
    fun getHiddenVideos(): Flow<List<MediaItemEntity>>

    @Query("SELECT COUNT(*) FROM media_items WHERE isHidden = 1")
    fun getHiddenCount(): Flow<Int>

    @Query("SELECT * FROM media_items")
    suspend fun getAllVideosRaw(): List<MediaItemEntity>

    @Query("DELETE FROM media_items WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM media_items WHERE uri = :uri")
    suspend fun deleteByUri(uri: String)

    /**
     * Deletes the videos under one folder. [uriPrefix] is the folder's own URI (a SAF tree URI), and a video is under
     * it when its URI is that folder followed by `/`.
     *
     * The comparison is plain text, never a `LIKE` pattern: `%` and `_` are wildcards there, and every tree URI
     * carries a `%` (the encoded colon). A folder that merely starts the same, such as `Movies2` next to `Movies`, is
     * another folder and keeps its rows, with their progress and bookmarks (audit DATA-12).
     */
    @Query(
        "DELETE FROM media_items WHERE uri = :uriPrefix " +
            "OR (substr(uri, 1, length(:uriPrefix)) = :uriPrefix AND substr(uri, length(:uriPrefix) + 1, 1) = '/')"
    )
    suspend fun deleteByUriPrefix(uriPrefix: String)

    @Query("UPDATE media_items SET isMissing = :isMissing WHERE id IN (:ids)")
    suspend fun updateMissingStatusByIds(ids: List<Long>, isMissing: Boolean)

    @Query("UPDATE media_items SET isMissing = :isMissing WHERE uri = :uri")
    suspend fun updateMissingStatusByUri(uri: String, isMissing: Boolean)

    @Query("SELECT * FROM media_items WHERE isMissing = 1 AND isHidden = 0")
    fun getMissingVideos(): Flow<List<MediaItemEntity>>

    /**
     * The missing videos a person can see and may remove. Hidden ones are left out: they are not in the count shown,
     * and without its row a hidden video would come back visible with its storage (launch audit BUG-03).
     */
    @Query("SELECT uri FROM media_items WHERE isMissing = 1 AND isHidden = 0 AND folderPath != :excludedFolder")
    suspend fun getRemovableMissingUris(excludedFolder: String): List<String>

    @Query("SELECT COUNT(*) FROM media_items WHERE isHidden = 0")
    suspend fun getMediaItemCount(): Int

    @Query("SELECT SUM(durationMs) FROM media_items WHERE isHidden = 0")
    suspend fun getTotalDurationMs(): Long?

    @Query("SELECT SUM(sizeBytes) FROM media_items WHERE isHidden = 0")
    suspend fun getTotalSizeBytes(): Long?

    @Query("UPDATE media_items SET playbackPositionMs = 0, isCompleted = 0, lastPlayedTimestamp = 0")
    suspend fun clearAllPlaybackHistory()

    @Query("DELETE FROM media_items")
    suspend fun clearAll()
}
