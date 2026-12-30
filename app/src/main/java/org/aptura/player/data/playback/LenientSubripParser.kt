@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import androidx.media3.common.util.Consumer
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser

/**
 * Lets SubRip files whose milliseconds are not written with three digits ("00:01:02,5") keep all their lines.
 *
 * Media3 took any number of digits up to 1.5 and drops such a line without a word since. The digits are read the way it
 * read them then, and the way other players do, as a count of milliseconds: ",5" is 5 ms.
 */
internal class LenientSubripParser(private val delegate: SubtitleParser) : SubtitleParser {

    override fun parse(
        data: ByteArray,
        offset: Int,
        length: Int,
        outputOptions: SubtitleParser.OutputOptions,
        output: Consumer<CuesWithTiming>
    ) {
        val repaired = repairMilliseconds(data, offset, length)
        if (repaired == null) {
            delegate.parse(data, offset, length, outputOptions, output)
        } else {
            delegate.parse(repaired, 0, repaired.size, outputOptions, output)
        }
    }

    override fun reset() = delegate.reset()

    override fun getCueReplacementBehavior(): Int = delegate.cueReplacementBehavior

    internal companion object {
        private val TIMING_LINE = Regex("(?m)^[^\\r\\n]*-->[^\\r\\n]*")
        private val MILLISECONDS = Regex("(?<=:\\d{1,2}),(\\d+)")
        private const val DIGITS = 3

        /** The text with every timecode given three digits, or null when it needs no change, which is nearly always. */
        fun repairMilliseconds(data: ByteArray, offset: Int, length: Int): ByteArray? {
            // One character per byte and back again, so the text of the subtitles comes out exactly as it went in.
            val text = String(data, offset, length, Charsets.ISO_8859_1)
            var changed = false
            val repaired = TIMING_LINE.replace(text) { line ->
                MILLISECONDS.replace(line.value) { time ->
                    val digits = time.groupValues[1]
                    if (digits.length != DIGITS) changed = true
                    "," + digits.padStart(DIGITS, '0').take(DIGITS)
                }
            }
            return if (changed) repaired.toByteArray(Charsets.ISO_8859_1) else null
        }
    }
}
