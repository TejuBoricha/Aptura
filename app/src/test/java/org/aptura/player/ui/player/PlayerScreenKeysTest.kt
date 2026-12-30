package org.aptura.player.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A headset or keyboard's own Play and Pause keys, which must act on what the video does now. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class PlayerScreenKeysTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pauseKey_pausesAVideoThatStartedAfterTheScreenOpened() {
        var state by mutableStateOf(PlayerUiState(videoTitle = "Clip", durationMs = 120_000L, isPlaying = false))
        val events = mutableListOf<PlayerEvent>()
        composeRule.setContent {
            ApturaTheme { PlayerScreen(uiState = state, player = null, onEvent = { events += it }) }
        }
        fun presses(key: Key): Int {
            events.clear()
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
            return events.count { it == PlayerEvent.PlayPause }
        }

        assertEquals("already paused", 0, presses(Key.MediaPause))
        assertEquals(1, presses(Key.MediaPlay))

        state = state.copy(isPlaying = true)
        composeRule.waitForIdle()

        assertEquals("already playing", 0, presses(Key.MediaPlay))
        assertEquals(1, presses(Key.MediaPause))
    }
}
