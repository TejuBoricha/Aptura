package org.aptura.player.ui.player

import org.aptura.player.domain.model.Chapter
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which chapter the chapter lists mark as playing. */
class ChapterPlayingTest {

    private fun playingAt(chapters: List<Chapter>, positionMs: Long) =
        chapters.indices.filter { chapters.isPlayingAt(it, positionMs) }

    @Test
    fun chaptersWithoutAnEnd_lastUntilTheNextOne_andTheLastUntilTheVideoEnds() {
        val chapters = listOf(
            Chapter(id = "a", title = "A", startTimeMs = 0L, endTimeMs = null),
            Chapter(id = "b", title = "B", startTimeMs = 10_000L, endTimeMs = null)
        )

        assertEquals(listOf(0), playingAt(chapters, 0L))
        assertEquals(listOf(0), playingAt(chapters, 9_999L))
        assertEquals(listOf(1), playingAt(chapters, 10_000L))
        assertEquals(listOf(1), playingAt(chapters, 9_000_000L))
    }

    @Test
    fun aGapBetweenTwoChapters_belongsToNeither() {
        val chapters = listOf(
            Chapter(id = "a", title = "A", startTimeMs = 1_000L, endTimeMs = 5_000L),
            Chapter(id = "b", title = "B", startTimeMs = 8_000L, endTimeMs = 9_000L)
        )

        assertEquals(emptyList<Int>(), playingAt(chapters, 0L))
        assertEquals(listOf(0), playingAt(chapters, 4_999L))
        assertEquals(emptyList<Int>(), playingAt(chapters, 5_000L))
        assertEquals(emptyList<Int>(), playingAt(chapters, 9_000L))
    }
}
