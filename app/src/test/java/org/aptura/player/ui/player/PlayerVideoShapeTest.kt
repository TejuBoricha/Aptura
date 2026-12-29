@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.ui.player

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.VideoSize
import androidx.media3.ui.AspectRatioFrameLayout
import org.aptura.player.domain.model.PictureAdjustmentState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The shape the picture is really drawn in when the video size arrives after the saved choice was applied, which is the
 * order when a video is opened. A saved 4:3 was marked in the player but drawn at 16:9.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerVideoShapeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var resizeMode by mutableStateOf(AspectRatioMode.FIT)

    /** A player that has opened a video but does not know its size until [videoSizeArrives]. */
    private class OpeningPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        private var size = VideoSize.UNKNOWN

        override fun getState(): State = State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder()
                    .addAll(Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TRACKS)
                    .build()
            )
            .setPlaylist(listOf(MediaItemData.Builder("video").build()))
            .setPlaybackState(Player.STATE_READY)
            .setVideoSize(size)
            .build()

        fun videoSizeArrives(width: Int, height: Int) {
            size = VideoSize(width, height)
            invalidateState()
        }
    }

    private fun open(mode: AspectRatioMode, width: Int, height: Int) {
        resizeMode = mode
        val player = OpeningPlayer()
        composeRule.setContent {
            PlayerVideoSurface(
                player = player,
                resizeMode = resizeMode,
                pictureAdjustment = PictureAdjustmentState(),
                isAudioOnly = false,
                subtitleTextColorHex = "#FFFFFF",
                subtitleBackgroundEnabled = true,
                subtitleFontSizeSp = 18
            )
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { player.videoSizeArrives(width, height) }
        composeRule.waitForIdle()
    }

    private fun View.contentFrame(): AspectRatioFrameLayout? = when (this) {
        is AspectRatioFrameLayout -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).contentFrame() }
        else -> null
    }

    private fun drawnShape(): Float = composeRule.runOnUiThread<Float> {
        val frame = composeRule.activity.window.decorView.contentFrame()
        assertNotNull("the video frame is not on screen", frame)
        // Measured again here, so the result does not depend on when Robolectric runs a layout pass.
        frame!!.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        )
        frame.measuredWidth.toFloat() / frame.measuredHeight
    }

    @Test
    fun aSavedFourByThree_isKeptWhenTheVideoSizeArrives() {
        open(AspectRatioMode.FIXED_4_3, width = 1920, height = 1080)
        assertEquals(4f / 3f, drawnShape(), 0.01f)
    }

    @Test
    fun aSavedSixteenByNine_isKeptWhenTheVideoSizeArrives() {
        open(AspectRatioMode.FIXED_16_9, width = 640, height = 480)
        assertEquals(16f / 9f, drawnShape(), 0.01f)
    }

    @Test
    fun fit_followsTheVideo_alsoAfterAFixedShapeIsLeft() {
        open(AspectRatioMode.FIT, width = 640, height = 480)
        assertEquals(4f / 3f, drawnShape(), 0.01f)

        composeRule.runOnUiThread { resizeMode = AspectRatioMode.FIXED_16_9 }
        composeRule.waitForIdle()
        assertEquals(16f / 9f, drawnShape(), 0.01f)

        composeRule.runOnUiThread { resizeMode = AspectRatioMode.FIT }
        composeRule.waitForIdle()
        assertEquals(4f / 3f, drawnShape(), 0.01f)
    }
}
