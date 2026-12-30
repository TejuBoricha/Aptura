package org.aptura.player.ui

import java.util.Locale
import org.aptura.player.core.media.MediaMetadataInspector
import org.aptura.player.ui.library.MediaFormatters
import org.aptura.player.ui.player.formatOffset
import org.aptura.player.ui.player.formatOffsetSize
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Numbers with a Latin unit or a sign in a right-to-left language: one left-to-right piece with Latin digits, so
 * "3.9 GB" is not drawn as "GB 3.9" and "−200 ms" keeps its sign in front (launch audit IMP-01).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ValuesInOtherLanguagesTest {

    private fun isolated(value: String) = "\u2066$value\u2069"

    @Test
    @Config(qualifiers = "ar-ldrtl")
    fun arabic_keepsNumberUnitAndSignInOrder() {
        assertEquals(isolated("3.9 GB"), MediaFormatters.formatFileSize(4_200_000_000L, Locale.forLanguageTag("ar-EG")))
        assertEquals(isolated("0 B"), MediaFormatters.formatFileSize(0L))
        assertEquals(isolated("3840 × 2160 (4K UHD · 16:9)"), MediaFormatters.formatResolution(3840, 2160))
        assertEquals(isolated("2.5 Mbps"), MediaMetadataInspector.formatBitrate(2_500_000L))
        assertEquals(isolated("48.0 kHz"), MediaMetadataInspector.formatSampleRate(48_000))
        assertEquals(isolated("+150 ms"), formatOffset(150L))
        assertEquals(isolated("−1.2 s"), formatOffset(-1_200L))
        assertEquals(isolated("0 ms"), formatOffset(0L))
        assertEquals(isolated("200 ms"), formatOffsetSize(-200L))
        assertEquals("1,234,567 بايت", MediaFormatters.formatExactBytes(1_234_567L, Locale.forLanguageTag("ar-EG")))
    }

    @Test
    @Config(qualifiers = "de")
    fun german_usesItsOwnSeparatorsAndWords() {
        assertEquals("3,9 GB", MediaFormatters.formatFileSize(4_200_000_000L, Locale.GERMANY))
        assertEquals("1.234.567 Bytes", MediaFormatters.formatExactBytes(1_234_567L, Locale.GERMANY))
    }

    @Test
    fun english_addsNothing() {
        assertEquals("−250 ms", formatOffset(-250L))
        assertEquals("1.25 s", formatOffsetSize(1_250L))
        assertEquals("3.9 GB", MediaFormatters.formatFileSize(4_200_000_000L, Locale.US))
    }
}
