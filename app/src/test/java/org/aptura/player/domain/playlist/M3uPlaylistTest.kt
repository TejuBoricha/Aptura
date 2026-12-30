package org.aptura.player.domain.playlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uPlaylistTest {

    private fun file(path: String) = LibraryFile(uri = "content://$path", path = path)

    @Test
    fun writtenPlaylist_readsBackTheSame() {
        val entries = listOf(
            M3uEntry("/storage/emulated/0/Movies/One, two.mkv", "One, two", 61_000L),
            M3uEntry("Été.mp4", "Été", 0L)
        )
        val content = M3uPlaylist.parse(M3uPlaylist.write("Weekend", entries))
        assertEquals("Weekend", content.name)
        assertEquals(entries, content.entries)
    }

    @Test
    fun plainListWithWindowsLineEndsAndByteOrderMark_isRead() {
        val content = M3uPlaylist.parse("\uFEFF#EXTM3U\r\n\r\n# a comment\r\nC:\\Films\\a.mkv\r\nb.mp4\r\n")
        assertNull(content.name)
        assertEquals(listOf("C:\\Films\\a.mkv", "b.mp4"), content.entries.map { it.location })
    }

    @Test
    fun lineBreaksInATitle_cannotAddLinesToTheFile() {
        val text = M3uPlaylist.write("My\nlist", listOf(M3uEntry("a.mkv", "Bad\r\n/etc/passwd", 1_000L)))
        assertEquals(4, text.trimEnd().lines().size)
        assertEquals(1, M3uPlaylist.parse(text).entries.size)
    }

    @Test
    fun anUnknownLength_isNotReadAsAnAnswer() {
        assertEquals(0L, M3uPlaylist.parse("#EXTINF:-1,Live\na.mkv").entries.single().durationMs)
        assertEquals(12_500L, M3uPlaylist.parse("#EXTINF:12.5 group=\"x\",T\na.mkv").entries.single().durationMs)
    }

    @Test
    fun aFileIsFoundByName_andTheFoldersDecideBetweenTwo() {
        val library = listOf(file("/storage/emulated/0/Show A/01.mkv"), file("/storage/emulated/0/Show B/01.mkv"))
        val found = M3uPlaylist.match(listOf(M3uEntry("D:\\Videos\\show b\\01.MKV"), M3uEntry("02.mkv")), library)
        assertEquals(listOf(library[1].uri, null), found)
    }

    @Test
    fun aFileAddress_isDecoded_butAPlainPathKeepsItsPercentSigns() {
        val library = listOf(file("/storage/Été 1.mkv"), file("/storage/100%25.mkv"))
        val found = M3uPlaylist.match(listOf(M3uEntry("file:///x/%C3%89t%C3%A9%201.mkv"), M3uEntry("/x/100%25.mkv")), library)
        assertEquals(library.map { it.uri }, found)
    }

    @Test
    fun anEmptyFile_hasNoEntries() {
        assertTrue(M3uPlaylist.parse("").entries.isEmpty())
    }
}
