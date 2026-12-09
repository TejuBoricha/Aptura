package org.aptura.player.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.LibraryLayout
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class LibraryFastScrollerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleItem(
        index: Int,
        title: String = "Video %02d.mp4".format(Locale.US, index),
        dateAddedSec: Long = 1_700_000_000L + index * 86_400L,
        lastPlayedMs: Long = 0L,
        durationMs: Long = 60_000L * (index + 1),
        sizeBytes: Long = 10_485_760L * (index + 1)
    ): DomainMediaItem = DomainMediaItem(
        uri = "content://media/external/video/media/$index",
        title = title,
        durationMs = durationMs,
        sizeBytes = sizeBytes,
        mimeType = "video/mp4",
        dateAddedSec = dateAddedSec,
        lastPlayedTimestamp = lastPlayedMs,
        folderPath = "Movies"
    )

    private fun buildCards(count: Int, sortOrder: LibrarySortOrder = LibrarySortOrder.TITLE_ASC): List<VideoCardUiModel> =
        (1..count).map { i ->
            val raw = sampleItem(
                index = i,
                title = "${('A' + ((i - 1) % 26))} Clip %02d.mp4".format(Locale.US, i)
            )
            VideoCardUiModel(
                uri = raw.uri,
                title = MediaFormatters.cleanTitle(raw.title),
                durationFormatted = MediaFormatters.formatDuration(raw.durationMs),
                fileSizeFormatted = MediaFormatters.formatFileSize(raw.sizeBytes, Locale.US),
                folderName = "Movies",
                rawItem = raw
            )
        }.let { cards ->
            val sortedRaw = cards.map { it.rawItem }.sortedFor(sortOrder)
            val byUri = cards.associateBy { it.uri }
            sortedRaw.map { byUri.getValue(it.uri) }
        }

    @Test
    fun oldestFirstSort_ordersDatedItemsAscending_andPutsUndatedItemsLast() {
        val newest = sampleItem(1, title = "Newest.mp4", dateAddedSec = 3_000L)
        val oldestB = sampleItem(2, title = "Episode 10.mp4", dateAddedSec = 1_000L)
        val oldestA = sampleItem(3, title = "Episode 2.mp4", dateAddedSec = 1_000L)
        val undated = sampleItem(4, title = "Undated.mp4", dateAddedSec = 0L)

        val sorted = listOf(newest, undated, oldestB, oldestA).sortedFor(LibrarySortOrder.DATE_ADDED_ASC)

        assertEquals(
            listOf(oldestA.uri, oldestB.uri, newest.uri, undated.uri),
            sorted.map { it.uri }
        )
    }

    @Test
    fun viewSheet_displaysOldestFirst_andReportsSelection() {
        var chosen: LibrarySortOrder? = null
        composeRule.setContent {
            ApturaTheme {
                LibraryViewSheetContent(
                    prefs = LibraryViewPrefs(),
                    sortOrder = LibrarySortOrder.DATE_ADDED_DESC,
                    onPrefsChange = {},
                    onSortChange = { chosen = it }
                )
            }
        }

        composeRule.onNodeWithText("Oldest first").assertIsDisplayed().performClick()
        assertEquals(LibrarySortOrder.DATE_ADDED_ASC, chosen)
    }

    @Test
    fun fastScrollerSectionLabel_formatsEverySortModeAppropriately() {
        val dated = sampleItem(
            index = 1,
            title = "dune_part_two.mkv",
            dateAddedSec = 1_723_334_400L, // Aug 2024
            lastPlayedMs = 1_723_420_800_000L,
            durationMs = 5_050_000L,
            sizeBytes = 2_684_354_560L
        )
        val numericAndUnplayed = sampleItem(
            index = 2,
            title = "2001_Space_Odyssey.mkv",
            dateAddedSec = 0L,
            lastPlayedMs = 0L
        )

        assertEquals("D", fastScrollerSectionLabel(dated, LibrarySortOrder.TITLE_ASC, Locale.US))
        assertEquals("#", fastScrollerSectionLabel(numericAndUnplayed, LibrarySortOrder.TITLE_ASC, Locale.US))
        assertEquals("1:24:10", fastScrollerSectionLabel(dated, LibrarySortOrder.DURATION_DESC, Locale.US))
        assertEquals("2.5 GB", fastScrollerSectionLabel(dated, LibrarySortOrder.SIZE_DESC, Locale.US))
        assertEquals("Unknown date", fastScrollerSectionLabel(numericAndUnplayed, LibrarySortOrder.DATE_ADDED_ASC, Locale.US))
        assertEquals("Unplayed", fastScrollerSectionLabel(numericAndUnplayed, LibrarySortOrder.LAST_PLAYED_DESC, Locale.US))
        assertTrue(
            "date added label should contain 2024",
            fastScrollerSectionLabel(dated, LibrarySortOrder.DATE_ADDED_DESC, Locale.US).contains("2024")
        )
        assertTrue(
            "recently played label should contain 2024",
            fastScrollerSectionLabel(dated, LibrarySortOrder.LAST_PLAYED_DESC, Locale.US).contains("2024")
        )
    }

    @Test
    fun shortLibrary_doesNotRenderFastScroller() {
        val cards = buildCards(count = 8)
        val state = MediaLibraryUiState.Success(
            videos = cards,
            folders = listOf("Movies"),
            totalCount = cards.size,
            libraryVideoCount = cards.size,
            sortOrder = LibrarySortOrder.TITLE_ASC
        )

        composeRule.setContent {
            ApturaTheme {
                Box(Modifier.size(411.dp, 700.dp)) {
                    LibraryVideoPane(
                        state = state,
                        prefs = LibraryViewPrefs(layout = LibraryLayout.LIST),
                        scopeTitle = "Library",
                        isWideScreen = false,
                        containerWidth = 411.dp,
                        pagePadding = 16.dp,
                        bottomPadding = 0.dp,
                        onResumeContinueWatching = {},
                        onToggleLayout = {},
                        selectedUris = emptySet(),
                        cardActions = VideoCardActions(onClick = {})
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag(LIBRARY_FAST_SCROLLER_TRACK_TAG).assertCountEquals(0)
    }

    @Test
    fun draggingFastScrollerThumb_showsSectionBubble_andScrollsToBottomItems() {
        composeRule.mainClock.autoAdvance = false
        val cards = buildCards(count = 60, sortOrder = LibrarySortOrder.TITLE_ASC)
        val lastTitle = cards.last().title
        val state = MediaLibraryUiState.Success(
            videos = cards,
            folders = listOf("Movies"),
            totalCount = cards.size,
            libraryVideoCount = cards.size,
            sortOrder = LibrarySortOrder.TITLE_ASC
        )

        composeRule.setContent {
            ApturaTheme {
                Box(Modifier.size(411.dp, 640.dp)) {
                    LibraryVideoPane(
                        state = state,
                        prefs = LibraryViewPrefs(layout = LibraryLayout.LIST),
                        scopeTitle = "Library",
                        isWideScreen = false,
                        containerWidth = 411.dp,
                        pagePadding = 16.dp,
                        bottomPadding = 0.dp,
                        onResumeContinueWatching = {},
                        onToggleLayout = {},
                        selectedUris = emptySet(),
                        cardActions = VideoCardActions(onClick = {})
                    )
                }
            }
        }
        // Advance slightly past initial composition and fade-in, well before the 1,800 ms auto-hide timer.
        composeRule.mainClock.advanceTimeBy(250L)

        composeRule.onNodeWithTag(LIBRARY_FAST_SCROLLER_THUMB_TAG).assertIsDisplayed()

        // Press and hold on the top-aligned thumb, drag smoothly to the bottom of the track, and verify bubble + scroll.
        composeRule.onNodeWithTag(LIBRARY_FAST_SCROLLER_TRACK_TAG).performTouchInput {
            down(Offset(width * 0.5f, 20f))
            moveTo(Offset(width * 0.5f, height * 0.96f))
        }
        composeRule.mainClock.advanceTimeBy(200L)

        // While finger is down, floating section bubble must be visible, and the bottom item must be scrolled into view.
        composeRule.onNodeWithTag(LIBRARY_FAST_SCROLLER_BUBBLE_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(lastTitle).assertIsDisplayed()

        // Release finger -> floating bubble hides, and after auto-hide delay the thumb fades away cleanly.
        composeRule.onNodeWithTag(LIBRARY_FAST_SCROLLER_TRACK_TAG).performTouchInput {
            up()
        }
        composeRule.mainClock.advanceTimeBy(FAST_SCROLLER_HIDE_DELAY_MS + 400L)

        composeRule.onAllNodesWithTag(LIBRARY_FAST_SCROLLER_BUBBLE_TAG).assertCountEquals(0)
        composeRule.onAllNodesWithTag(LIBRARY_FAST_SCROLLER_THUMB_TAG).assertCountEquals(0)
    }
}
