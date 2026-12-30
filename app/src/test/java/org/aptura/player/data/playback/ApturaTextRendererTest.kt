@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import org.junit.Assert.assertEquals
import org.junit.Test

class ApturaTextRendererTest {

    private val noOpOutput = TextOutput { _: CueGroup -> }

    @Test
    fun defaultSubtitleDelay_isZero() {
        val renderer = ApturaTextRenderer(noOpOutput, null)
        assertEquals(0L, renderer.subtitleDelayMs)
        assertEquals(5_000_000L, renderer.computeAdjustedPositionUs(5_000_000L))
    }

    @Test
    fun positiveSubtitleDelay_shiftsPositionEarlierToDelayCues() {
        val renderer = ApturaTextRenderer(noOpOutput, null)
        // Subtitle delay +1000ms: subtitles appear 1000ms later in real time.
        // At video position 5000ms (5_000_000us), query cues for 4000ms (4_000_000us).
        renderer.subtitleDelayMs = 1000L
        assertEquals(4_000_000L, renderer.computeAdjustedPositionUs(5_000_000L))
    }

    @Test
    fun negativeSubtitleDelay_shiftsPositionLaterToAdvanceCues() {
        val renderer = ApturaTextRenderer(noOpOutput, null)
        // Subtitle delay -500ms: subtitles appear 500ms earlier in real time.
        // At video position 5000ms (5_000_000us), query cues for 5500ms (5_500_000us).
        renderer.subtitleDelayMs = -500L
        assertEquals(5_500_000L, renderer.computeAdjustedPositionUs(5_000_000L))
    }

    @Test
    fun arbitraryFineGrainedOffsets_accurateToMicrosecond() {
        val renderer = ApturaTextRenderer(noOpOutput, null)
        renderer.subtitleDelayMs = 250L
        assertEquals(1_750_000L, renderer.computeAdjustedPositionUs(2_000_000L))

        renderer.subtitleDelayMs = -50L
        assertEquals(2_050_000L, renderer.computeAdjustedPositionUs(2_000_000L))
    }

    @Test
    fun positiveDelay_exceedingCurrentPosition_clampsToZeroWithoutNegativePosition() {
        val renderer = ApturaTextRenderer(noOpOutput, null)
        // Subtitle delay +3000ms at video position 1000ms (1_000_000us) -> clamped to 0us
        renderer.subtitleDelayMs = 3000L
        assertEquals(0L, renderer.computeAdjustedPositionUs(1_000_000L))
    }

    /** What the player asks of the renderer reaches the real one at the shifted position, whichever call it is. */
    @Test
    fun everyCallThatCarriesAPosition_isShifted() {
        val seen = mutableListOf<String>()
        val renderer = ApturaTextRenderer(noOpOutput, null, delegate = object : ForwardingRenderer(TextRenderer(noOpOutput, null)) {
            override fun render(positionUs: Long, elapsedRealtimeUs: Long) { seen += "render $positionUs" }
            override fun resetPosition(positionUs: Long, sampleStreamIsResetToKeyFrame: Boolean) {
                seen += "reset $positionUs $sampleStreamIsResetToKeyFrame"
            }
            override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long): Long {
                seen += "progress $positionUs"
                return 7L
            }
        })
        renderer.subtitleDelayMs = 1000L

        renderer.render(5_000_000L, 0L)
        renderer.resetPosition(6_000_000L, false)
        val progress = renderer.getDurationToProgressUs(7_000_000L, 0L)

        assertEquals(listOf("render 4000000", "reset 5000000 false", "progress 6000000"), seen)
        assertEquals(7L, progress)
    }
}
