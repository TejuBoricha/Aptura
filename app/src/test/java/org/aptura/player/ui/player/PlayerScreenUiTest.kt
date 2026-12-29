package org.aptura.player.ui.player

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.longClick
import org.aptura.player.domain.model.Chapter
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose UI tests for PlayerScreen on JVM via Robolectric.
 * Validates semantic node tree, button click callbacks, transport visibility,
 * and lock mode transitions without requiring an emulator.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerScreenUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun playerScreen_rendersTitle_andTransportButtonsWork() {
        var playPauseClicked = false
        var seekDelta: Long? = null

        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Inception",
                        durationMs = 120_000L,
                        currentPositionMs = 30_000L,
                        isPlaying = true,
                        isControlsVisible = true
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = { playPauseClicked = true },
                    onSeekRelative = { seekDelta = it },
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = {},
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {}
                )
            }
        }

        // 1. Verify Video Title is rendered
        composeTestRule.onNodeWithText("Inception").assertIsDisplayed()

        // 2. Verify Pause button is rendered when playing, and click works
        composeTestRule.onNodeWithContentDescription("Pause").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Pause").performClick()
        assertTrue(playPauseClicked)

        // 3. Verify Rewind 10s button triggers callback
        composeTestRule.onNodeWithContentDescription("Rewind 10s").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Rewind 10s").performClick()
        assertEquals(-10_000L, seekDelta)

        // 4. Verify Forward 10s button triggers callback
        composeTestRule.onNodeWithContentDescription("Forward 10s").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Forward 10s").performClick()
        assertEquals(10_000L, seekDelta)
    }

    /**
     * Audit A11Y-01: the video area was raw touch handling with no semantics, so once the controls hid a TalkBack user
     * had nothing to focus and no way to bring them back. The area now exposes one labelled action.
     */
    @Test
    fun playerScreen_withControlsHidden_offersAScreenReaderActionToShowThem() {
        var toggles = 0

        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Inception",
                        durationMs = 120_000L,
                        currentPositionMs = 30_000L,
                        isPlaying = true,
                        isControlsVisible = false
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = {},
                    onSeekRelative = {},
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = { toggles++ },
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {}
                )
            }
        }

        val videoArea = composeTestRule.onNode(
            androidx.compose.ui.test.hasContentDescription("Video") and androidx.compose.ui.test.hasClickAction()
        )
        videoArea.assertExists()
        videoArea.assert(
            androidx.compose.ui.test.SemanticsMatcher("click label is Show playback controls") { node ->
                node.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == "Show playback controls"
            }
        )
        videoArea.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(1, toggles)
    }

    @Test
    fun playerScreen_whenPaused_displaysPlayButton() {
        var playClicked = false

        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Interstellar",
                        durationMs = 60_000L,
                        currentPositionMs = 0L,
                        isPlaying = false,
                        isControlsVisible = true
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = { playClicked = true },
                    onSeekRelative = {},
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = {},
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {}
                )
            }
        }

        // Verify Play button is displayed when paused
        composeTestRule.onNodeWithContentDescription("Play").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Play").performClick()
        assertTrue(playClicked)
    }

    @Test
    fun playerScreen_whenLocked_showsLockPill_andHidesTransport() {
        var unlockClicked = false

        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Dune",
                        durationMs = 90_000L,
                        currentPositionMs = 10_000L,
                        isPlaying = true,
                        isLocked = true,
                        isControlsVisible = false
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = {},
                    onSeekRelative = {},
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = {},
                    onLockToggle = { unlockClicked = true },
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {}
                )
            }
        }

        // In locked mode, transport buttons must not exist
        composeTestRule.onNodeWithContentDescription("Pause").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Rewind 10s").assertDoesNotExist()

        // Locked indicator pill must be visible and long-clickable to unlock (FEAT-11)
        composeTestRule.onNodeWithText("Unlock").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unlock").performTouchInput { longClick() }
        assertTrue(unlockClicked)
    }

    @Test
    fun playerScreen_displaysSpeedBadge_andTriggersSpeedSheet() {
        var speedSheetTriggered = false

        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Oppenheimer",
                        durationMs = 100_000L,
                        currentPositionMs = 10_000L,
                        playbackSpeed = 1.25f,
                        isControlsVisible = true
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = {},
                    onSeekRelative = {},
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = {},
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = { speedSheetTriggered = it },
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {}
                )
            }
        }

        // Verify speed text is rendered on the badge
        composeTestRule.onNodeWithText("1.25x").assertIsDisplayed()
        composeTestRule.onNodeWithText("1.25x").performClick()
        assertTrue(speedSheetTriggered)
    }

    @Test
    fun playerScreen_whenErrorState_displaysErrorBanner() {
        var retryTriggered = false

        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Corrupted.mkv",
                        errorMessage = "Unsupported video track",
                        isControlsVisible = true
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = {},
                    onSeekRelative = {},
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = {},
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = { retryTriggered = true }
                )
            }
        }

        // Verify error message is rendered
        composeTestRule.onNodeWithText("Unsupported video track").assertIsDisplayed()

        // Verify Retry button exists and triggers callback
        composeTestRule.onNodeWithText("Retry").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").performClick()
        assertTrue(retryTriggered)
    }

    @Test
    fun playerScreen_whenOrientationToggleClicked_cyclesModes() {
        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Landscape Movie",
                        durationMs = 60_000L,
                        currentPositionMs = 10_000L,
                        isPlaying = true,
                        isControlsVisible = true,
                        matchVideoOrientation = true
                    ),
                    player = null,
                    orientationSupported = true,
                    onBackClick = {},
                    onPlayPauseClick = {},
                    onSeekRelative = {},
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = {},
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {}
                )
            }
        }

        // Click 1: Landscape locked via More options
        composeTestRule.onNodeWithContentDescription("More options").performClick()
        composeTestRule.onNodeWithText("Screen orientation").performClick()
        composeTestRule.onNodeWithText("Landscape locked").assertExists()

        // Click 2: Portrait locked via More options
        composeTestRule.onNodeWithContentDescription("More options").performClick()
        composeTestRule.onNodeWithText("Screen orientation").performClick()
        composeTestRule.onNodeWithText("Portrait locked").assertExists()

        // Click 3: Auto-rotate via More options
        composeTestRule.onNodeWithContentDescription("More options").performClick()
        composeTestRule.onNodeWithText("Screen orientation").performClick()
        composeTestRule.onNodeWithText("Auto", substring = true).assertExists()
    }

    @Test
    fun playerScreen_whenDoubleTapToSeekDisabled_doubleTapTogglesControlsInsteadOfSeeking() {
        var seekRelativeInvoked = false
        var controlsVisibilityToggled = false

        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Tutorial",
                        durationMs = 60_000L,
                        currentPositionMs = 10_000L,
                        isPlaying = true,
                        isControlsVisible = false,
                        doubleTapToSeekEnabled = false
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = {},
                    onSeekRelative = { seekRelativeInvoked = true },
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = { controlsVisibilityToggled = true },
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {}
                )
            }
        }

        // Double-tap right half with doubleTapToSeekEnabled=false
        val videoNode = composeTestRule.onNodeWithContentDescription("Video")
        videoNode.performTouchInput {
            doubleClick(Offset(x = width * 0.75f, y = height * 0.5f))
        }

        assertFalse(seekRelativeInvoked)
        assertTrue(controlsVisibilityToggled)
    }

    @Test
    fun playerScreen_whenSwipeGesturesSwapped_gaugeHudDisplays() {
        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Tutorial",
                        durationMs = 60_000L,
                        currentPositionMs = 10_000L,
                        isPlaying = true,
                        isControlsVisible = false,
                        swapSwipeGestures = true,
                        volumePercent = 75,
                        brightnessPercent = 50
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = {},
                    onSeekRelative = {},
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = {},
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {}
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Volume").assertExists()
        composeTestRule.onNodeWithText("75%").assertExists()
        composeTestRule.onNodeWithContentDescription("Brightness").assertExists()
        composeTestRule.onNodeWithText("50%").assertExists()
    }

    @Test
    fun playerScreen_whenChaptersPresent_rendersCurrentChapterChipAndButtons() {
        var prevChapterClicked = false
        var nextChapterClicked = false
        var chaptersSheetVisibleRequested = false

        val testChapters = listOf(
            Chapter("ch1", "Prologue", 0L, 30_000L),
            Chapter("ch2", "The Climax", 30_000L, 60_000L)
        )

        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Movie",
                        durationMs = 60_000L,
                        currentPositionMs = 35_000L,
                        isPlaying = true,
                        isControlsVisible = true,
                        chapters = testChapters
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = {},
                    onSeekRelative = {},
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = {},
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {},
                    onSeekToPreviousChapter = { prevChapterClicked = true },
                    onSeekToNextChapter = { nextChapterClicked = true },
                    onChaptersSheetVisible = { chaptersSheetVisibleRequested = it }
                )
            }
        }

        composeTestRule.onNodeWithTag("CurrentChapterChip").assertExists()
        composeTestRule.onNodeWithText("The Climax").assertExists()

        // Side by side, so each needs its full touch area (launch audit IMP-06).
        for (tag in listOf("PreviousChapterButton", "NextChapterButton")) {
            composeTestRule.onNodeWithTag(tag).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        composeTestRule.onNodeWithTag("CurrentChapterChip").assertTouchHeightIsEqualTo(48.dp)

        composeTestRule.onNodeWithTag("NextChapterButton").assertExists()
        composeTestRule.onNodeWithTag("NextChapterButton").performClick()
        assertTrue(nextChapterClicked)

        composeTestRule.onNodeWithTag("PreviousChapterButton").assertExists()
        composeTestRule.onNodeWithTag("PreviousChapterButton").performClick()
        assertTrue(prevChapterClicked)

        composeTestRule.onNodeWithTag("CurrentChapterChip").performClick()
        assertTrue(chaptersSheetVisibleRequested)
    }

    @Test
    fun playerScreen_whenChaptersEmpty_doesNotRenderChapterChip() {
        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Movie",
                        durationMs = 60_000L,
                        currentPositionMs = 15_000L,
                        isPlaying = true,
                        isControlsVisible = true,
                        chapters = emptyList()
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = {},
                    onSeekRelative = {},
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = {},
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("CurrentChapterChip").assertDoesNotExist()
        composeTestRule.onNodeWithTag("NextChapterButton").assertDoesNotExist()
        composeTestRule.onNodeWithTag("PreviousChapterButton").assertDoesNotExist()
    }

    @Test
    fun advancedSheet_assertsAtMostOneDialogInSemanticsTree() {
        composeTestRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Movie",
                        durationMs = 60_000L,
                        currentPositionMs = 15_000L,
                        isPlaying = false,
                        activeSheet = PlayerSheet.Advanced
                    ),
                    player = null,
                    onBackClick = {},
                    onPlayPauseClick = {},
                    onSeekRelative = {},
                    onScrubStart = {},
                    onScrubMove = {},
                    onScrubEnd = {},
                    onControlsVisibilityToggle = {},
                    onLockToggle = {},
                    onSpeedSelected = {},
                    onResizeModeToggle = {},
                    onSpeedSheetVisible = {},
                    onAudioSheetVisible = {},
                    onSubtitleSheetVisible = {},
                    onAudioTrackSelected = {},
                    onSubtitleTrackSelected = {},
                    onVolumePercentChanged = {},
                    onBrightnessPercentChanged = {},
                    onRetryPlayback = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodes(isDialog()).assertCountEquals(1)
    }
}
