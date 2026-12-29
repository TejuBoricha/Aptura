package org.aptura.player.ui.player

import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the rotation lock really asks the system for (UX-08), not only what the player says about it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerOrientationLockTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var orientationSupported by mutableStateOf(true)

    @Composable
    private fun Player() {
        ApturaTheme {
            PlayerScreen(
                uiState = PlayerUiState(videoTitle = "Inception", durationMs = 120_000L, isPlaying = true, isControlsVisible = true),
                player = null,
                orientationSupported = orientationSupported,
                onBackClick = {}, onPlayPauseClick = {}, onSeekRelative = {}, onScrubStart = {}, onScrubMove = {},
                onScrubEnd = {}, onControlsVisibilityToggle = {}, onLockToggle = {}, onSpeedSelected = {},
                onResizeModeToggle = {}, onSpeedSheetVisible = {}, onAudioSheetVisible = {}, onSubtitleSheetVisible = {},
                onAudioTrackSelected = {}, onSubtitleTrackSelected = {}, onVolumePercentChanged = {},
                onBrightnessPercentChanged = {}, onRetryPlayback = {}
            )
        }
    }

    private fun tapScreenOrientation() {
        composeRule.onNodeWithContentDescription("More options").performClick()
        composeRule.onNodeWithText("Screen orientation").performClick()
        composeRule.waitForIdle()
    }

    private fun assertRequested(expected: Int) {
        composeRule.waitForIdle()
        assertEquals(expected, composeRule.activity.requestedOrientation)
    }

    @Test
    fun onAPhone_theLockIsRequestedFromTheSystem() {
        composeRule.setContent { Player() }

        tapScreenOrientation()
        assertRequested(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
        tapScreenOrientation()
        assertRequested(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT)
        tapScreenOrientation()
        assertRequested(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
    }

    @Test
    fun openingAFoldableReleasesTheLock_andClosingItAppliesTheLockAgain() {
        composeRule.setContent { Player() }
        tapScreenOrientation()

        orientationSupported = false
        assertRequested(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)

        orientationSupported = true
        assertRequested(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
    }

    @Test
    fun theLockIsAppliedAgainWhenTheScreenIsRecreated() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { Player() }
        tapScreenOrientation()

        restoration.emulateSavedInstanceStateRestore()

        assertRequested(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
    }

    @Test
    fun automaticFollowsTheVideoOnlyWhenAskedAndItsSizeIsKnown() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, playerOrientationRequest(0, true, 1920, 1080))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, playerOrientationRequest(0, true, 1080, 1920))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, playerOrientationRequest(0, false, 1920, 1080))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, playerOrientationRequest(0, true, 0, 0))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, playerOrientationRequest(2, true, 1920, 1080))
    }
}
