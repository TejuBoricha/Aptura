package org.aptura.player.domain.playlist

import org.aptura.player.domain.model.DomainMediaItem

/** A playlist, and how much of it can be played now. */
data class Playlist(
    val id: Long,
    val name: String,
    val videoCount: Int,
    val totalDurationMs: Long
)

/** One place in a playlist. [itemId] is the place, not the video. */
data class PlaylistVideo(
    val itemId: Long,
    val video: DomainMediaItem
)

/** What came of reading a playlist file. */
data class PlaylistImport(
    val name: String,
    val added: Int,
    /** Entries whose video is not in the library. */
    val notFound: Int
)
