package org.aptura.player.ui.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.test.platform.app.InstrumentationRegistry
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The advanced sheet used to repeat the old two-row speed grid even though Settings had moved to the ramp, and the
 * quick sheet kept a vertical list of eight rows after that (audit 2026-10-24, F-21). All three surfaces now share
 * SpeedRail, so the same speed is one drag away wherever it is used.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerSpeedRailTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun showSheet(
        speed: Float = 1.0f,
        speedOverridden: Boolean = false,
        sheet: PlayerSheet = PlayerSheet.Advanced,
        onSpeed: (Float) -> Unit = {},
        onResetSpeedToDefault: () -> Unit = {}
    ) {
        composeRule.setContent {
            ApturaTheme {
                PlayerScreen(
                    uiState = PlayerUiState(
                        videoTitle = "Inception",
                        durationMs = 120_000L,
                        isPlaying = true,
                        isControlsVisible = true,
                        activeSheet = sheet,
                        playbackSpeed = speed,
                        speedOverridden = speedOverridden
                    ),
                    player = null,
                    onEvent = { event ->
                        when (event) {
                            is PlayerEvent.SetSpeed -> onSpeed(event.speed)
                            PlayerEvent.ResetSpeed -> onResetSpeedToDefault()
                            else -> Unit
                        }
                    }
                )
            }
        }
    }

    /**
     * Opened by touch, the ramp took focus and its sheet scrolled to it; at large text sizes that hid the top of the
     * sheet's title (seen in the pictures of the translated screens).
     */
    @Test
    fun openedByTouch_theRampTakesNoFocus() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        showSheet()

        composeRule.onNodeWithTag("speed_rail").assertIsNotFocused()
    }

    @Test
    fun withAKeyboard_theRampCanStillBeFocused() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        showSheet()

        composeRule.onNodeWithTag("speed_rail").requestFocus()

        composeRule.onNodeWithTag("speed_rail").assertIsFocused()
    }

    @Test
    fun theAdvancedSheet_offersTheSameRampAsSettings() {
        showSheet()

        composeRule.onNodeWithTag("speed_rail").assertExists()
    }

    @Test
    fun theRamp_reportsTheChosenSpeedToThePlayer() {
        var chosen: Float? = null
        showSheet(onSpeed = { chosen = it })

        composeRule.onNodeWithTag("speed_rail").performSemanticsAction(SemanticsActions.SetProgress) { it(7f) }

        assertEquals(2.0f, chosen)
    }

    @Test
    fun theQuickSheet_isTheSameRamp_notAListOfRows() {
        showSheet(sheet = PlayerSheet.Speed)

        composeRule.onNodeWithTag("speed_rail").assertExists()
        // Eight separate rows were the old design; the ramp is the only control now.
        composeRule.onNodeWithText("Normal (1.0x)").assertDoesNotExist()
    }

    @Test
    fun theQuickSheet_reportsTheChosenSpeedToThePlayer() {
        var chosen: Float? = null
        showSheet(sheet = PlayerSheet.Speed, onSpeed = { chosen = it })

        composeRule.onNodeWithTag("speed_rail").performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }

        assertEquals(0.75f, chosen)
    }

    @Test
    fun fineSpeedAdjustment_stepsSpeedBy005x_andSupportsHighSpeedPresets() {
        var chosen: Float? = null
        showSheet(speed = 1.0f, sheet = PlayerSheet.Speed, onSpeed = { chosen = it })

        composeRule.onNodeWithContentDescription("Increase speed by 0.05x").performClick()
        assertEquals(1.05f, chosen)

        composeRule.onNodeWithContentDescription("Decrease speed by 0.05x").performClick()
        assertEquals(0.95f, chosen)

        composeRule.onNodeWithText("3.0x").performClick()
        assertEquals(3.0f, chosen)
    }

    @Test
    fun tappingMaxRailDetent_whenAt25x_stepsBackTo20x_andUseDefaultResetsOverride() {
        var chosen: Float? = null
        var resetCalled = false
        showSheet(
            speed = 2.5f,
            speedOverridden = true,
            sheet = PlayerSheet.Speed,
            onSpeed = { chosen = it },
            onResetSpeedToDefault = { resetCalled = true }
        )

        composeRule.onNodeWithTag("speed_rail").performTouchInput {
            click(Offset(width * 0.98f, height / 2f))
        }
        assertEquals(2.0f, chosen)

        composeRule.onNodeWithText("Use default").assertIsDisplayed().performClick()
        assertTrue(resetCalled)
    }
}
