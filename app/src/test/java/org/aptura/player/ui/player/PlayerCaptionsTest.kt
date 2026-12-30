package org.aptura.player.ui.player

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.theme.ApturaTheme
import org.aptura.player.theme.ApturaTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The player's buttons carry their names where there is room, and never push each other off the screen (IMP-04). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class PlayerCaptionsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val bottomRow = listOf("Lock controls", "Subtitles", "Audio track", "Play mode: repeat all", "Playback tools")

    private fun show(fontScale: Float = 1f) {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ApturaTheme {
                    PlayerScreen(
                        uiState = PlayerUiState(
                            videoTitle = "Show.S01E01", durationMs = 120_000L, isPlaying = true, isControlsVisible = true,
                            playMode = PlayMode.REPEAT_ALL
                        ),
                        player = null,
                        onBackClick = {}, onPlayPauseClick = {}, onSeekRelative = {}, onScrubStart = {}, onScrubMove = {},
                        onScrubEnd = {}, onControlsVisibilityToggle = {}, onLockToggle = {}, onSpeedSelected = {},
                        onResizeModeToggle = {}, onSpeedSheetVisible = {}, onAudioSheetVisible = {}, onSubtitleSheetVisible = {},
                        onAudioTrackSelected = {}, onSubtitleTrackSelected = {}, onVolumePercentChanged = {},
                        onBrightnessPercentChanged = {}, onRetryPlayback = {}
                    )
                }
            }
        }
    }

    private fun bounds(description: String) =
        composeRule.onNodeWithContentDescription(description).getUnclippedBoundsInRoot()

    private fun assertInOrderAndOnScreen() {
        val row = bottomRow.map(::bounds)
        row.zipWithNext { a, b -> assertTrue("buttons overlap: $a then $b", a.right <= b.left) }
        assertTrue(row.first().left >= 0.dp)
        assertTrue(row.last().right <= composeRule.onRoot().getUnclippedBoundsInRoot().right)
    }

    @Test
    fun onA360dpPhone_theBottomRowHasRoomForItsNames() {
        show()
        bottomRow.forEach { assertTrue("$it is captioned", bounds(it).width >= 56.dp) }
        assertInOrderAndOnScreen()
    }

    @Test
    fun atLargeText_onlyTheIconsShow() {
        show(fontScale = 2f)
        bottomRow.forEach { assertTrue("$it is an icon", bounds(it).width < 56.dp) }
        assertInOrderAndOnScreen()
    }

    @Test
    fun atLargeText_neighbouringNamesStayApart() {
        var nameWidth = 0.dp
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                val measured = rememberTextMeasurer().measure(
                    "Subtitles", ApturaTypography.labelSmall.copy(letterSpacing = 0.sp), maxLines = 1, softWrap = false
                )
                nameWidth = with(LocalDensity.current) { measured.size.width.toDp() }
                CaptionedIconButton(Icons.Filled.Subtitles, "Subtitles", "Subtitles", true, Color.White, onClick = {})
            }
        }
        val button = bounds("Subtitles").width
        assertTrue("$button leaves no room beside a $nameWidth name", button >= nameWidth + CAPTION_SIDE_PADDING * 2 - 1.dp)
    }

    @Test
    fun theRoomNeededGrowsWithTheText_butNeverShrinks() {
        assertTrue(playerCaptionsFit(360.dp, 1f, 360.dp))
        assertFalse(playerCaptionsFit(360.dp, 1.3f, 360.dp))
        assertTrue(playerCaptionsFit(480.dp, 1.3f, 360.dp))
        assertFalse(playerCaptionsFit(340.dp, 0.85f, 360.dp))
    }

    @Test
    fun everyPlayModeHasItsOwnCaption() {
        assertEquals(PlayMode.entries.size, PlayMode.entries.map(::playModeCaption).distinct().size)
    }
}
