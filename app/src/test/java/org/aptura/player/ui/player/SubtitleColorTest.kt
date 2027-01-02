package org.aptura.player.ui.player

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SubtitleColorTest {

    @Test
    fun aStoredColour_isUsed() {
        assertEquals(Color.YELLOW, subtitleColorOrWhite("#FFFF00"))
    }

    @Test
    fun aValueThatIsNoColour_showsAsWhite() {
        listOf("", "#", "#12", "#GGGGGG", "yellowish").forEach { value ->
            assertEquals("\"$value\"", Color.WHITE, subtitleColorOrWhite(value))
        }
    }
}
