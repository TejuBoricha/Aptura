@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Through the factory the player uses, so a change there that skips the repair is caught as well. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LenientSubripParserTest {

    private fun parse(srt: String): List<CuesWithTiming> {
        val format = Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).build()
        val bytes = srt.toByteArray(Charsets.UTF_8)
        val out = mutableListOf<CuesWithTiming>()
        ApturaSubtitleParserFactory().create(format)
            .parse(bytes, 0, bytes.size, SubtitleParser.OutputOptions.allCues()) { out += it }
        return out.filter { it.cues.isNotEmpty() }
    }

    private fun texts(cues: List<CuesWithTiming>) = cues.map { it.cues.single().text.toString() }

    @Test
    fun aFileWithProperTimecodes_isLeftAlone() {
        val srt = "1\n00:00:01,000 --> 00:00:02,500\nHello\n\n"

        assertNull(LenientSubripParser.repairMilliseconds(srt.toByteArray(), 0, srt.length))
        assertEquals(listOf("Hello"), texts(parse(srt)))
    }

    @Test
    fun linesWithShortOrLongMilliseconds_areKept() {
        val cues = parse(
            "1\n00:00:01,5 --> 00:00:02,50\nShort\n\n" +
                "2\n00:00:03,0000 --> 00:00:04,000\nLong\n\n" +
                "3\n00:00:05,000 --> 00:00:06,000\nProper\n\n"
        )

        assertEquals(listOf("Short", "Long", "Proper"), texts(cues))
        assertEquals(1_005_000L, cues[0].startTimeUs)
        assertEquals(3_000_000L, cues[1].startTimeUs)
    }

    @Test
    fun theWordsThemselves_areNeverTouched() {
        val said = "\u0928\u092e\u0938\u094d\u0924\u0947, at 10:30,5 \u00e9"
        val cues = parse("1\r\n00:00:01,5 --> 00:00:02,5\r\n$said\r\n\r\n")

        assertEquals(listOf(said), texts(cues))
    }
}
