package org.aptura.player.data.database

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A list of videos the person made and named (launch audit ADD-02). */
@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val createdAtSec: Long = System.currentTimeMillis() / 1000L
)

/**
 * One video of a playlist. Like a bookmark it names the video by its URI, and follows it when the file moves. A video
 * whose file is away for now (a memory card taken out) stays in the playlist, and is shown again when it is back.
 */
@Entity(
    tableName = "playlist_items",
    indices = [
        Index(value = ["playlistId", "position"]),
        Index(value = ["mediaUri"])
    ]
)
data class PlaylistItemEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val playlistId: Long,
    val mediaUri: String,
    val position: Int
)

/** A playlist with what can be played of it now. */
data class PlaylistSummaryRow(
    val id: Long,
    val name: String,
    val videoCount: Int,
    val totalDurationMs: Long
)

data class PlaylistVideoRow(
    val itemId: Long,
    @Embedded val video: MediaItemEntity
)
