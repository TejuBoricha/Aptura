package org.aptura.player.core.media

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThumbnailRepositoryTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ThumbnailRepository.clearCache(context)
    }

    @Test
    fun testCacheKey_isDeterministicAndCollisionResistant() {
        val uri1 = "content://media/external/video/media/101"
        val uri2 = "content://media/external/video/media/102"

        val key1a = ThumbnailRepository.getCacheKey(uri1)
        val key1b = ThumbnailRepository.getCacheKey(uri1)
        val key2 = ThumbnailRepository.getCacheKey(uri2)

        assertEquals("Same URI must produce identical cache keys", key1a, key1b)
        assertNotEquals("Distinct URIs must produce distinct cache keys", key1a, key2)
        assertEquals("Cache key length must be 16 characters", 16, key1a.length)

        val expectedShaPrefix = java.security.MessageDigest.getInstance("SHA-256")
            .digest(uri1.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(16)
        assertEquals("Cached hex prefix must match exact SHA-256 bytes", expectedShaPrefix, key1a)
    }

    @Test
    fun testThumbnailFileName_formatsWithDateModified() {
        val uri = "content://media/external/video/media/42"
        val dateModified = 1729000000L
        val fileName = ThumbnailRepository.getThumbnailFileName(uri, dateModified)

        assertTrue(fileName.startsWith("thumb_"))
        assertTrue(fileName.endsWith("_1729000000.jpg"))
    }

    @Test
    fun testGetCachedThumbnailFile_returnsNullWhenMissing() {
        val uri = "content://media/external/video/media/999"
        val cached = ThumbnailRepository.getCachedThumbnailFile(context, uri, 1000L)
        assertNull("Missing thumbnail must return null for fast-path check", cached)
    }

    @Test
    fun testSaveBitmapToCache_persistsFileAndAllowsFastPathRetrieval() {
        val uri = "content://media/external/video/media/555"
        val dateModified = 1500L
        val targetFile = ThumbnailRepository.getThumbnailFile(context, uri, dateModified)

        assertFalse(targetFile.exists())

        val bitmap = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
        val savedFile = ThumbnailRepository.saveBitmapToCache(
            context = context,
            targetFile = targetFile,
            bitmap = bitmap,
            uri = uri,
            dateModifiedSec = dateModified
        )

        assertNotNull("Saved file must not be null", savedFile)
        assertTrue("Target file must exist on disk", targetFile.exists())
        assertTrue("Saved thumbnail must have positive length", targetFile.length() > 0L)

        val retrieved = ThumbnailRepository.getCachedThumbnailFile(context, uri, dateModified)
        assertNotNull("getCachedThumbnailFile must return saved file", retrieved)
        assertEquals(targetFile.absolutePath, retrieved?.absolutePath)
    }

    @Test
    fun testCacheInvalidation_whenDateModifiedChanges() {
        val uri = "content://media/external/video/media/777"
        val oldDate = 1000L
        val newDate = 2000L

        val oldTargetFile = ThumbnailRepository.getThumbnailFile(context, uri, oldDate)
        val newTargetFile = ThumbnailRepository.getThumbnailFile(context, uri, newDate)

        // Save thumbnail with old modification date
        val bitmap1 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        ThumbnailRepository.saveBitmapToCache(context, oldTargetFile, bitmap1, uri, oldDate)
        assertTrue(oldTargetFile.exists())

        // Save thumbnail with new modification date (simulates edited/replaced video)
        val bitmap2 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        ThumbnailRepository.saveBitmapToCache(context, newTargetFile, bitmap2, uri, newDate)

        assertTrue("New thumbnail must exist", newTargetFile.exists())
        assertFalse("Stale thumbnail with older timestamp must be purged", oldTargetFile.exists())
    }

    @Test
    fun testCacheSizeBytes_andClearCache() {
        val uri1 = "content://media/external/video/media/1"
        val uri2 = "content://media/external/video/media/2"

        val file1 = ThumbnailRepository.getThumbnailFile(context, uri1, 100L)
        val file2 = ThumbnailRepository.getThumbnailFile(context, uri2, 100L)

        val b1 = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        val b2 = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)

        ThumbnailRepository.saveBitmapToCache(context, file1, b1, uri1, 100L)
        ThumbnailRepository.saveBitmapToCache(context, file2, b2, uri2, 100L)

        val totalSize = ThumbnailRepository.getCacheSizeBytes(context)
        assertEquals(file1.length() + file2.length(), totalSize)
        assertTrue(totalSize > 0L)

        // Clear cache
        ThumbnailRepository.clearCache(context)
        assertEquals(0L, ThumbnailRepository.getCacheSizeBytes(context))
        assertFalse(file1.exists())
        assertFalse(file2.exists())
    }

    @Test
    fun testDeleteThumbnail_removesOnlyTargetUri() {
        val uri1 = "content://media/external/video/media/10"
        val uri2 = "content://media/external/video/media/20"

        val file1 = ThumbnailRepository.getThumbnailFile(context, uri1, 500L)
        val file2 = ThumbnailRepository.getThumbnailFile(context, uri2, 500L)

        val b1 = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        val b2 = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)

        ThumbnailRepository.saveBitmapToCache(context, file1, b1, uri1, 500L)
        ThumbnailRepository.saveBitmapToCache(context, file2, b2, uri2, 500L)

        assertTrue(file1.exists())
        assertTrue(file2.exists())

        ThumbnailRepository.deleteThumbnail(context, uri1)

        assertFalse("Target thumbnail must be deleted", file1.exists())
        assertTrue("Other thumbnail must remain intact", file2.exists())
    }

    @Test
    fun testSubtitleZipImports_areCountedAndCleared() {
        // A zip import keeps its subtitle in a folder of its own (SEC-02); the cache screen must still see and clear it.
        val zip = java.io.ByteArrayOutputStream().also { baos ->
            java.util.zip.ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("Movie.srt"))
                zos.write("1\n00:00:01,000 --> 00:00:02,000\nHello\n".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()
        val imported = SubtitleZipExtractor.extractSubtitleFromStream(context, zip.inputStream()) as ZipExtractionResult.Success

        assertTrue(imported.extractedFile.length() > 0L)
        assertEquals(imported.extractedFile.length(), ThumbnailRepository.getCacheSizeBytes(context))

        ThumbnailRepository.clearCache(context)

        assertFalse("the import's file should be cleared", imported.extractedFile.exists())
        assertEquals(0L, ThumbnailRepository.getCacheSizeBytes(context))
        assertEquals(
            "the import's folder should be gone too",
            emptyList<File>(),
            File(context.cacheDir, SubtitleZipExtractor.EXTRACT_DIR_NAME).listFiles()?.toList().orEmpty()
        )
    }

    @Test
    fun testTrimDiskCacheToLimit_evictsOldestThumbnailsWhenExceedingCap_andPreservesNewest() {
        val dir = ThumbnailRepository.getThumbnailDir(context)
        val oldFile = File(dir, "thumb_1111111111111111_100.jpg").apply {
            writeBytes(ByteArray(1_000) { 0x01 })
            setLastModified(1_000L)
        }
        val midFile = File(dir, "thumb_2222222222222222_100.jpg").apply {
            writeBytes(ByteArray(1_000) { 0x02 })
            setLastModified(2_000L)
        }
        val newFile = File(dir, "thumb_3333333333333333_100.jpg").apply {
            writeBytes(ByteArray(1_000) { 0x03 })
            setLastModified(3_000L)
        }

        // Cap at 2,000 bytes: oldest file (oldFile) must be evicted while midFile and newFile remain
        ThumbnailRepository.trimDiskCacheToLimit(dir, maxBytes = 2_000L, preserveFile = newFile)

        assertFalse("Oldest thumbnail must be evicted when exceeding cap (PERF-04)", oldFile.exists())
        assertTrue("Middle thumbnail within cap must remain", midFile.exists())
        assertTrue("Newest preserved thumbnail must remain", newFile.exists())
    }

    @Test
    fun testGetOrCreateThumbnail_whenExtractionExceedsTimeout_returnsNullAndRecordsFailureKey() =
        kotlinx.coroutines.test.runTest {
            val uri = "content://media/external/video/media/stalled_corrupt"
            val modSec = 5000L

            var extractorCalls = 0
            val result = ThumbnailRepository.getOrCreateThumbnail(
                context = context,
                uri = uri,
                dateModifiedSec = modSec,
                dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler),
                timeoutMs = 1_000L,
                extractor = { _, _ ->
                    extractorCalls++
                    kotlinx.coroutines.delay(10_000L)
                    Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                }
            )

            assertNull("Hung extraction must time out and return null (PERF-04)", result)
            assertEquals(1, extractorCalls)
            assertTrue(
                "Timed-out URI must be recorded in negative cache to prevent repeat stalls",
                ThumbnailRepository.isMarkedFailed(uri, modSec)
            )

            // Subsequent call must short-circuit via negative cache without invoking extractor again
            val second = ThumbnailRepository.getOrCreateThumbnail(
                context = context,
                uri = uri,
                dateModifiedSec = modSec,
                dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler),
                timeoutMs = 1_000L,
                extractor = { _, _ ->
                    extractorCalls++
                    Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                }
            )
            assertNull(second)
            assertEquals("Negative cache must prevent re-probing failed URI", 1, extractorCalls)
        }

    @Test
    fun testDefaultExtractionDispatcher_boundsConcurrentExtractionsToMaxThree() =
        kotlinx.coroutines.runBlocking {
            val activeCount = java.util.concurrent.atomic.AtomicInteger(0)
            val maxObserved = java.util.concurrent.atomic.AtomicInteger(0)
            val holdLatch = java.util.concurrent.CountDownLatch(1)
            val enteredLatch = java.util.concurrent.CountDownLatch(ThumbnailRepository.MAX_PARALLEL_EXTRACTIONS)

            val jobs = (1..8).map { idx ->
                kotlinx.coroutines.CoroutineScope(ThumbnailRepository.defaultExtractionDispatcher).launch(
                    kotlinx.coroutines.CoroutineName("thumb-$idx")
                ) {
                    val current = activeCount.incrementAndGet()
                    maxObserved.accumulateAndGet(current, ::maxOf)
                    enteredLatch.countDown()
                    holdLatch.await(2, java.util.concurrent.TimeUnit.SECONDS)
                    activeCount.decrementAndGet()
                }
            }

            assertTrue(
                "3 workers should start promptly",
                enteredLatch.await(2, java.util.concurrent.TimeUnit.SECONDS)
            )
            // Give any 4th unbounded thread a chance to erroneously enter before releasing
            Thread.sleep(50)
            val peakWhileHeld = maxObserved.get()
            holdLatch.countDown()
            jobs.forEach { it.join() }

            assertTrue(
                "Concurrent thumbnail extractions must not exceed MAX_PARALLEL_EXTRACTIONS (3), was $peakWhileHeld",
                peakWhileHeld <= ThumbnailRepository.MAX_PARALLEL_EXTRACTIONS
            )
        }

    @Test
    fun testDownscaleToFit_scalesOversizedBitmapWithinThumbnailBounds() {
        val oversized = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val scaled = ThumbnailRepository.downscaleToFit(oversized)
        assertTrue("Scaled width must be <= 480, was ${scaled.width}", scaled.width <= 480)
        assertTrue("Scaled height must be <= 270, was ${scaled.height}", scaled.height <= 270)
        assertEquals(480, scaled.width)
        assertEquals(270, scaled.height)

        val small = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        val untouched = ThumbnailRepository.downscaleToFit(small)
        assertTrue("Small bitmaps must be returned unchanged", untouched === small)
    }

    @Test
    fun testTouchForLru_promotesFrequentlyAccessedThumbnailOverOlderUnaccessedOne() {
        val dir = ThumbnailRepository.getThumbnailDir(context)
        val uriHot = "content://media/external/video/media/hot_lru"
        val uriCold = "content://media/external/video/media/cold_lru"
        val hotFile = ThumbnailRepository.getThumbnailFile(context, uriHot, 100L).apply {
            writeBytes(ByteArray(1_500) { 0x01 })
            setLastModified(1_000L)
        }
        val coldFile = ThumbnailRepository.getThumbnailFile(context, uriCold, 100L).apply {
            writeBytes(ByteArray(1_500) { 0x02 })
            setLastModified(2_000L)
        }

        // Reading hotFile via getCachedThumbnailFile refreshes its mtime (nowMs >> 1_000L + 1h)
        assertNotNull(ThumbnailRepository.getCachedThumbnailFile(context, uriHot, 100L))
        assertTrue("LRU touch must advance stale mtime", hotFile.lastModified() > coldFile.lastModified())

        // Trimming to 1,600 bytes must evict coldFile (least recently used), keeping hotFile
        ThumbnailRepository.trimDiskCacheToLimit(dir, maxBytes = 1_600L)
        assertTrue("Recently hit thumbnail must survive LRU eviction", hotFile.exists())
        assertFalse("Unaccessed older thumbnail must be evicted first", coldFile.exists())
    }

    @Test
    fun testGetOrCreateThumbnail_deduplicatesConcurrentInFlightExtractions() =
        kotlinx.coroutines.test.runTest {
            val uri = "content://media/external/video/media/inflight_dedupe"
            val modSec = 9999L
            val extractorCalls = java.util.concurrent.atomic.AtomicInteger(0)
            val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)

            val first = async(dispatcher) {
                ThumbnailRepository.getOrCreateThumbnail(
                    context = context,
                    uri = uri,
                    dateModifiedSec = modSec,
                    dispatcher = dispatcher,
                    extractor = { _, _ ->
                        extractorCalls.incrementAndGet()
                        kotlinx.coroutines.delay(500L)
                        Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
                    }
                )
            }
            val second = async(dispatcher) {
                ThumbnailRepository.getOrCreateThumbnail(
                    context = context,
                    uri = uri,
                    dateModifiedSec = modSec,
                    dispatcher = dispatcher,
                    extractor = { _, _ ->
                        extractorCalls.incrementAndGet()
                        kotlinx.coroutines.delay(500L)
                        Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
                    }
                )
            }

            val file1 = first.await()
            val file2 = second.await()
            assertNotNull(file1)
            assertNotNull(file2)
            assertEquals(file1!!.absolutePath, file2!!.absolutePath)
            assertEquals("Concurrent requests for the same thumbnail must share one extraction", 1, extractorCalls.get())
        }
}
