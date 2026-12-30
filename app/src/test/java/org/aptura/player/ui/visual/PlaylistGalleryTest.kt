package org.aptura.player.ui.visual

import org.aptura.player.domain.playlist.Playlist
import org.aptura.player.domain.playlist.PlaylistVideo
import org.aptura.player.theme.ThemeMode
import org.aptura.player.ui.playlist.AddToPlaylistSheet
import org.aptura.player.ui.playlist.PlaylistActions
import org.aptura.player.ui.playlist.PlaylistScreen
import org.aptura.player.ui.playlist.PlaylistsScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The playlist pages and the sheet that adds videos to one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class PlaylistGalleryTest : GalleryBase() {

    private val playlists = listOf(
        Playlist(1L, "Weekend", 3, 11_400_000L),
        Playlist(2L, "Harbour walks and other evenings by the water", 24, 52_000_000L),
        Playlist(3L, "Empty for now", 0, 0L)
    )

    private fun lists(mode: ThemeMode, content: List<Playlist> = playlists) = themed(mode) {
        PlaylistsScreen(playlists = content, onBackClick = {}, onOpen = {}, onCreate = {}, onImport = {})
    }

    @Test fun playlistsLight() { lists(ThemeMode.LIGHT); shoot("playlists_light") }
    @Test fun playlistsDark() { lists(ThemeMode.DARK); shoot("playlists_dark") }
    @Test fun playlistsNone() { lists(ThemeMode.LIGHT, emptyList()); shoot("playlists_none") }

    private fun playlist(mode: ThemeMode, count: Int = 4) = themed(mode) {
        PlaylistScreen(
            playlist = playlists.first(),
            videos = sampleItems.take(count).mapIndexed { index, video -> PlaylistVideo(index.toLong(), video) },
            otherNames = emptyList(),
            actions = PlaylistActions(
                onPlay = { _, _ -> }, onMove = { _, _ -> }, onRemove = {}, onRename = {}, onExport = {}, onDelete = {}
            ),
            onBackClick = {}
        )
    }

    @Test fun playlistLight() { playlist(ThemeMode.LIGHT); shoot("playlist_light") }
    @Test fun playlistDark() { playlist(ThemeMode.DARK); shoot("playlist_dark") }
    @Test fun playlistEmpty() { playlist(ThemeMode.LIGHT, count = 0); shoot("playlist_empty") }

    @Config(fontScale = 2.0f)
    @Test fun playlistFont200() { playlist(ThemeMode.LIGHT); shoot("playlist_font200") }

    @Test fun addToPlaylist() {
        themed(ThemeMode.LIGHT) {
            AddToPlaylistSheet(videoCount = 2, playlists = playlists, onAddTo = {}, onAddToNew = {}, onDismiss = {})
        }
        shoot("playlist_add_sheet")
    }
}
