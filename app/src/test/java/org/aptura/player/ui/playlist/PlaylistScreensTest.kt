package org.aptura.player.ui.playlist

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.playlist.Playlist
import org.aptura.player.domain.playlist.PlaylistImport
import org.aptura.player.domain.playlist.PlaylistVideo
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class PlaylistScreensTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val weekend = Playlist(1L, "Weekend", 3, 3_600_000L)

    private val videos = (1..3).map {
        PlaylistVideo(
            itemId = 10L + it,
            video = DomainMediaItem(uri = "content://media/$it", title = "Clip $it", durationMs = 60_000L, sizeBytes = 1L, mimeType = "video/mp4")
        )
    }

    private val played = mutableListOf<Pair<List<String>, Int>>()
    private val moves = mutableListOf<Pair<Long, Long>>()
    private val removed = mutableListOf<Long>()
    private var deleted = false

    private fun show(content: @Composable () -> Unit) = composeRule.setContent { ApturaTheme { content() } }

    private fun showPlaylist() = show {
        PlaylistScreen(
            playlist = weekend,
            videos = videos,
            otherNames = listOf("Holiday"),
            actions = PlaylistActions(
                onPlay = { items, index -> played += items.map { it.uri } to index },
                onMove = { item, target -> moves += item to target },
                onRemove = { removed += it },
                onRename = {},
                onExport = {},
                onDelete = { deleted = true }
            ),
            onBackClick = {}
        )
    }

    @Test
    fun aTapPlaysFromThatVideo_andPlayAllFromTheFirst() {
        showPlaylist()
        composeRule.onNodeWithText("Clip 2").performClick()
        composeRule.onNodeWithText("Play all").performClick()
        val uris = videos.map { it.video.uri }
        assertEquals(listOf(uris to 1, uris to 0), played)
    }

    @Test
    fun shufflePlaysEveryVideoOnce() {
        showPlaylist()
        composeRule.onNodeWithText("Shuffle").performClick()
        assertEquals(videos.map { it.video.uri }, played.single().first.sorted())
    }

    @Test
    fun aVideoMovesToItsNeighboursPlace_andTheEndsOfferOnlyOneWay() {
        showPlaylist()
        composeRule.onNodeWithContentDescription("More actions for Clip 2").performClick()
        composeRule.onNodeWithText("Move up").performClick()
        assertEquals(listOf(12L to 11L), moves)

        composeRule.onNodeWithContentDescription("More actions for Clip 1").performClick()
        composeRule.onNodeWithText("Move up").assertDoesNotExist()
        composeRule.onNodeWithText("Remove from playlist").performClick()
        assertEquals(listOf(11L), removed)
    }

    @Test
    fun deletingAPlaylist_asksFirst() {
        showPlaylist()
        composeRule.onNodeWithContentDescription("Playlist options").performClick()
        composeRule.onNodeWithText("Delete playlist").performClick()
        assertTrue(!deleted)
        composeRule.onNodeWithText("Delete playlist?").assertIsDisplayed()
        composeRule.onNodeWithText("Delete playlist").performClick()
        assertTrue(deleted)
    }

    /**
     * On 320 dp: Robolectric's Compose rule asks for one layout after another, for ever, when any dialog with a text field
     * is open on a 360 dp wide screen, our dialog or a bare Material one. The app itself comes to rest there: on an
     * emulator the open dialog drew no frames and used no processor time.
     */
    @Config(qualifiers = "w320dp-h800dp-xhdpi")
    @Test
    fun aNewPlaylistNeedsANameThatIsFree() {
        val created = mutableListOf<String>()
        show { PlaylistsScreen(listOf(weekend), onBackClick = {}, onOpen = {}, onCreate = { created += it }, onImport = {}) }
        composeRule.onNodeWithText("New playlist").performClick()
        composeRule.onNodeWithText("Create").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput("weekend")
        composeRule.onNodeWithText("Create").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput(" trip")
        composeRule.onNodeWithText("Create").assertIsEnabled().performClick()
        assertEquals(1, created.size)
    }

    @Test
    fun theFirstPlaylist_isExplained() {
        show { PlaylistsScreen(emptyList(), onBackClick = {}, onOpen = {}, onCreate = {}, onImport = {}) }
        composeRule.onNodeWithText("No playlists yet").assertIsDisplayed()
        composeRule.onNodeWithText("Import a file").assertIsDisplayed()
    }

    @Test
    fun theSheetOffersANewPlaylistAndTheOnesThereAre() {
        var chosen: Playlist? = null
        show { AddToPlaylistContent(videoCount = 2, playlists = listOf(weekend), onNew = {}, onAddTo = { chosen = it }) }
        composeRule.onNodeWithText("Add 2 videos to playlist").assertIsDisplayed()
        composeRule.onNodeWithText("New playlist").assertIsDisplayed()
        composeRule.onNodeWithText("Weekend").performClick()
        assertEquals(weekend, chosen)
    }

    @Test
    fun resultsAreSaidInWords() {
        assertEquals("Already in \"Weekend\"", addedText(0, "Weekend"))
        assertEquals("Added 1 video to \"Weekend\"", addedText(1, "Weekend"))
        assertEquals("None of these videos are in your library", importedText(null))
        assertEquals(
            "Imported \"W\" with 2 videos. 1 video not in your library.",
            importedText(PlaylistImport("W", added = 2, notFound = 1))
        )
    }
}
