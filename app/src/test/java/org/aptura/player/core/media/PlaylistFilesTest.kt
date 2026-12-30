package org.aptura.player.core.media

import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PlaylistFilesTest {

    @Test
    fun textIsReadAsUtf8_andAsLatin1WhenItIsNot() {
        assertEquals("Été", PlaylistFiles.decode("Été".toByteArray(Charsets.UTF_8)))
        assertEquals("Été", PlaylistFiles.decode("Été".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test
    fun aVideoPickedByMistake_isRefusedInsteadOfReadWhole() {
        assertEquals(PlaylistFiles.MAX_BYTES, PlaylistFiles.readLimited(ByteArrayInputStream(ByteArray(PlaylistFiles.MAX_BYTES))).size)
        assertThrows(IOException::class.java) {
            PlaylistFiles.readLimited(ByteArrayInputStream(ByteArray(PlaylistFiles.MAX_BYTES + 1)))
        }
    }

    @Test
    fun theFileNameIsOneThatEveryStorageTakes() {
        assertEquals("AC_DC_ live_.m3u8", PlaylistFiles.fileNameFor("AC/DC: live?"))
        assertEquals("Playlist.m3u8", PlaylistFiles.fileNameFor("  "))
    }
}
