package org.aptura.player.core.media

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScrubPreviewCoordinatorTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        ScrubPreviewCoordinator.clear()
    }

    @Test
    fun cacheKey_groupsWithinSameBucket() {
        val uri = "content://media/external/video/media/42"
        val key1 = ScrubPreviewCoordinator.cacheKey(uri, 1200L)
        val key2 = ScrubPreviewCoordinator.cacheKey(uri, 1800L)
        val key3 = ScrubPreviewCoordinator.cacheKey(uri, 2500L)

        assertEquals(key1, key2)
        assertNotEquals(key1, key3)
    }

    @Test
    fun cache_storesAndRetrievesBitmaps_evictsOldestBeyondCap_andClearsCorrectly() = runTest {
        val uri = "content://media/external/video/media/99"
        val dummy = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        var extractions = 0

        // Empty cache before load
        assertNull(ScrubPreviewCoordinator.getCachedFrame(uri, 5000L))

        // First load invokes extractor and caches result
        val loaded = ScrubPreviewCoordinator.loadPreviewFrame(context, Uri.parse(uri), 5000L) { _, _, _ ->
            extractions++
            dummy
        }
        assertEquals(dummy, loaded)
        assertEquals(1, extractions)
        assertEquals(dummy, ScrubPreviewCoordinator.getCachedFrame(uri, 5500L))

        // Second load inside same 2-second bucket hits cache without extracting again
        val cached = ScrubPreviewCoordinator.loadPreviewFrame(context, Uri.parse(uri), 5900L) { _, _, _ ->
            extractions++
            null
        }
        assertEquals(dummy, cached)
        assertEquals(1, extractions)

        // Filling 40 more buckets evicts the oldest entry (MAX_CACHE_ENTRIES = 40)
        for (bucket in 1..40) {
            val frame = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888)
            ScrubPreviewCoordinator.loadPreviewFrame(context, Uri.parse(uri), 5000L + bucket * 2000L) { _, _, _ ->
                frame
            }
        }
        assertNull(ScrubPreviewCoordinator.getCachedFrame(uri, 5000L))
        assertNotNull(ScrubPreviewCoordinator.getCachedFrame(uri, 5000L + 40 * 2000L))

        // Default retriever path returns null safely for non-existent URI
        assertNull(ScrubPreviewCoordinator.loadPreviewFrame(context, Uri.parse(uri), 5000L))

        // Test clear
        ScrubPreviewCoordinator.clear()
        assertNull(ScrubPreviewCoordinator.getCachedFrame(uri, 5000L + 40 * 2000L))
    }
}
