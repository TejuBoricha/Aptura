package org.aptura.player.ui.library

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.aptura.player.core.media.MediaTransferProgress
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.nowPlayingIn
import org.aptura.player.theme.ApturaTheme
import org.aptura.player.ui.player.PlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What goes on while the library is used: a copy, and the video the player holds (launch audit IMP-11, ADD-04). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class LibraryDockTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = NowPlayingActions(
        onOpen = { calls += "open" },
        onTogglePlay = { calls += "toggle" },
        onClose = { calls += "close" }
    )
    private val paused = NowPlaying(uri = "content://media/1", title = "Harbour Lights", isPlaying = false, isAudioOnly = false)
    private val copying = TransferStatus(
        progress = MediaTransferProgress(
            completedFiles = 1,
            totalFiles = 3,
            copiedBytes = 250,
            totalBytes = 1_000,
            currentName = "Quiet Orbit.mkv"
        ),
        isMove = false,
        isCancelling = false
    )

    @Test
    fun theVideoThePlayerHolds_isOneTapAway_andCanBeClosed() {
        composeRule.setContent {
            ApturaTheme { LibraryDock(null, {}, paused, { 0.5f }, actions) }
        }

        composeRule.onNodeWithText("Harbour Lights").performClick()
        composeRule.onNodeWithContentDescription("Play").performClick()
        composeRule.onNodeWithContentDescription("Close the player").performClick()

        assertEquals(listOf("open", "toggle", "close"), calls)
    }

    @Test
    fun soundOnItsOwn_offersPause() {
        composeRule.setContent {
            ApturaTheme { LibraryDock(null, {}, paused.copy(isPlaying = true, isAudioOnly = true), { 0f }, actions) }
        }

        composeRule.onNodeWithText("Playing, sound only").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Pause").assertIsDisplayed()
    }

    @Test
    fun aCopy_saysWhatItIsDoing_andOpensItsDetails() {
        composeRule.setContent {
            ApturaTheme { LibraryDock(copying, { calls += "details" }, paused, { 0f }, actions) }
        }

        composeRule.onNodeWithText("Quiet Orbit.mkv").assertIsDisplayed()
        composeRule.onNodeWithText("Copying 3 videos").performClick()

        assertEquals(listOf("details"), calls)
    }

    @Test
    fun theLibraryStaysUsable_andTheBarNeverCoversIt() {
        val nowPlaying = mutableStateOf<NowPlaying?>(null)
        val video = DomainMediaItem(
            uri = "content://media/2",
            title = "Wild Coasts",
            durationMs = 60_000L,
            sizeBytes = 1_000L,
            mimeType = "video/mp4",
            folderPath = "Movies"
        )
        val card = VideoCardUiModel(
            uri = video.uri,
            title = video.title,
            durationFormatted = "1:00",
            fileSizeFormatted = "1 KB",
            folderName = "Movies",
            rawItem = video
        )
        composeRule.setContent {
            ApturaTheme {
                MediaLibraryScreen(
                    uiState = MediaLibraryUiState.Success(videos = listOf(card)),
                    onVideoClick = { item, _ -> calls += item.title },
                    onSearchQueryChanged = {},
                    onFolderSelected = {},
                    onSortOrderChanged = {},
                    onRefresh = {},
                    nowPlaying = nowPlaying.value,
                    nowPlayingActions = actions
                )
            }
        }
        composeRule.onNodeWithContentDescription("Close the player").assertDoesNotExist()

        nowPlaying.value = paused
        composeRule.onNodeWithText("Harbour Lights").assertIsDisplayed()
        val bar = composeRule.onNodeWithText("Harbour Lights").getUnclippedBoundsInRoot()
        val list = composeRule.onNodeWithText("Wild Coasts").getUnclippedBoundsInRoot()
        assertTrue("the bar sits below the videos", bar.top > list.bottom)

        composeRule.onNodeWithText("Wild Coasts").performClick()
        assertEquals(listOf("Wild Coasts"), calls)
    }

    @Test
    fun theBar_followsThePlayersQueue() {
        val item = DomainMediaItem("content://media/1", "Harbour Lights", 60_000L, 1_000L, "video/mp4")
        val holding = PlayerUiState(videoUri = item.uri, videoTitle = item.title, queueItems = listOf(item))

        assertEquals(paused, nowPlayingIn(holding))
        // The player's screen keeps the last video's name after its queue is closed; the library must not.
        assertNull(nowPlayingIn(holding.copy(queueItems = emptyList())))
        assertNull(nowPlayingIn(PlayerUiState()))
    }
}
