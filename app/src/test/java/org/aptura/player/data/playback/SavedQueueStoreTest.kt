package org.aptura.player.data.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.DomainPlaybackQueue
import org.aptura.player.domain.model.SavedQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Launch audit ADD-02: the queue is on disk soon after it changes, and a damaged file only means there is none. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedQueueStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun videos(count: Int) = List(count) {
        DomainMediaItem(uri = "content://media/$it", title = "Video $it", durationMs = 1L, sizeBytes = 1L, mimeType = null)
    }

    @Test
    fun followsTheQueue_andKeepsItWhenThePlayerCloses() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val file = File(folder.root, "queue.json")
        val store = SavedQueueStore(file, dispatcher)
        val queue = MutableStateFlow(DomainPlaybackQueue())
        val job = store.follow(queue, this)

        queue.value = DomainPlaybackQueue(videos(3), 1)
        advanceTimeBy(SavedQueueStore.SAVE_DELAY_MS + 1)
        runCurrent()
        queue.value = DomainPlaybackQueue()
        advanceTimeBy(SavedQueueStore.SAVE_DELAY_MS + 1)
        runCurrent()

        val expected = SavedQueue(listOf("content://media/0", "content://media/1", "content://media/2"), 1)
        assertEquals("another process reads it", expected, SavedQueueStore(file, dispatcher).load())

        store.clear()
        assertNull(store.load())
        job.cancel()
    }

    @Test
    fun aDamagedFile_isNoQueue() = runTest {
        val file = File(folder.root, "queue.json").apply { writeText("{\"index\":") }
        assertNull(SavedQueueStore(file, StandardTestDispatcher(testScheduler)).load())
    }

    @Test
    fun aHugeQueue_isCutAroundTheCurrentVideo() {
        val saved = SavedQueue.of(DomainPlaybackQueue(videos(2_000), 1_000))!!
        assertEquals(SavedQueue.MAX_ITEMS, saved.uris.size)
        assertEquals("content://media/1000", saved.currentUri)

        val atTheEnd = SavedQueue.of(DomainPlaybackQueue(videos(2_000), 1_999))!!
        assertEquals(SavedQueue.MAX_ITEMS, atTheEnd.uris.size)
        assertEquals("content://media/1999", atTheEnd.currentUri)
        assertEquals("content://media/1", SavedQueue.of(DomainPlaybackQueue(videos(3), 1))!!.currentUri)
    }
}
