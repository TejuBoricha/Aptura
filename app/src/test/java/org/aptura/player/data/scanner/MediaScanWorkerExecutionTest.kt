package org.aptura.player.data.scanner

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.test.runTest
import org.aptura.player.data.database.ApturaDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Direct Robolectric execution tests for [MediaScanWorker.doWork] (audit QA-1 & DAT-14):
 * covers permission-denied early exit, MediaStore unavailability retry/failure bounds, and end-to-end DB ingest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaScanWorkerExecutionTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        FakeMediaStoreProvider.queryBehavior = { null }
    }

    @After
    fun tearDown() {
        FakeMediaStoreProvider.queryBehavior = { null }
    }

    @Test
    fun doWork_failsEarlyWhenNeitherStoragePermissionNorSafFoldersExist() = runTest {
        shadowOf(app).denyPermissions(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )

        val worker = TestListenableWorkerBuilder<MediaScanWorker>(app).build()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.failure(), result)
    }

    @Test
    fun doWork_retriesWhenMediaStoreQueryReturnsNullBelowMaxAttempts() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        Robolectric.buildContentProvider(FakeMediaStoreProvider::class.java).create("media")
        FakeMediaStoreProvider.queryBehavior = { null }

        val worker = TestListenableWorkerBuilder<MediaScanWorker>(app)
            .setRunAttemptCount(0)
            .build()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.retry(), result)
    }

    @Test
    fun doWork_failsWhenMediaStoreQueryReturnsNullAtMaxAttempts() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        Robolectric.buildContentProvider(FakeMediaStoreProvider::class.java).create("media")
        FakeMediaStoreProvider.queryBehavior = { null }

        val worker = TestListenableWorkerBuilder<MediaScanWorker>(app)
            .setRunAttemptCount(3)
            .build()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.failure(), result)
    }

    @Test
    fun doWork_persistsScannedMediaStoreVideosIntoRoomDatabase() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        Robolectric.buildContentProvider(FakeMediaStoreProvider::class.java).create("media")
        FakeMediaStoreProvider.queryBehavior = { projection ->
            val cols = projection ?: arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.TITLE,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATE_ADDED,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT,
                MediaStore.Video.Media.MIME_TYPE,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Video.Media.RELATIVE_PATH,
                MediaStore.Video.Media.VOLUME_NAME,
                MediaStore.Video.Media.DATA
            )
            MatrixCursor(cols).apply {
                val values = mapOf<String, Any?>(
                    MediaStore.Video.Media._ID to 42L,
                    MediaStore.Video.Media.DISPLAY_NAME to "demo_clip.mp4",
                    MediaStore.Video.Media.TITLE to "demo_clip",
                    MediaStore.Video.Media.DURATION to 12_000L,
                    MediaStore.Video.Media.SIZE to 102_400L,
                    MediaStore.Video.Media.DATE_ADDED to 1_700_000_000L,
                    MediaStore.Video.Media.DATE_MODIFIED to 1_700_000_100L,
                    MediaStore.Video.Media.WIDTH to 1920,
                    MediaStore.Video.Media.HEIGHT to 1080,
                    MediaStore.Video.Media.MIME_TYPE to "video/mp4",
                    MediaStore.Video.Media.BUCKET_DISPLAY_NAME to "Movies",
                    MediaStore.Video.Media.RELATIVE_PATH to "Movies/",
                    MediaStore.Video.Media.VOLUME_NAME to "external_primary",
                    MediaStore.Video.Media.DATA to "/storage/emulated/0/Movies/demo_clip.mp4"
                )
                addRow(cols.map { values[it] }.toTypedArray())
            }
        }

        val worker = TestListenableWorkerBuilder<MediaScanWorker>(app).build()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        val rows = ApturaDatabase.getInstance(app).mediaItemDao().getAllVideosRaw()
        assertTrue(rows.any { it.mediaStoreId == 42L && it.displayName == "demo_clip.mp4" })
    }

    class FakeMediaStoreProvider : ContentProvider() {
        companion object {
            var queryBehavior: (Array<out String>?) -> Cursor? = { null }
        }

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? = queryBehavior(projection)

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
