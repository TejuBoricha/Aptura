package org.aptura.player.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.database.BookmarkEntity
import org.aptura.player.data.database.MediaItemEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Launch audit BUG-03: "Remove missing videos" removes what it says, and nothing it does not mention. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClearMissingVideosTest {

    private lateinit var db: ApturaDatabase
    private lateinit var repository: MediaRepositoryImpl

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ApturaDatabase::class.java).allowMainThreadQueries().build()
        repository = MediaRepositoryImpl(db.mediaItemDao(), db.bookmarkDao(), context, Dispatchers.IO, db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun store(name: String, id: Long, edit: MediaItemEntity.() -> MediaItemEntity) {
        val uri = "content://media/$id"
        db.mediaItemDao().insertOrUpdate(
            MediaItemEntity(
                mediaStoreId = id,
                uri = uri,
                title = name,
                displayName = name,
                durationMs = 1_000L,
                sizeBytes = id,
                mimeType = "video/mp4",
                folderPath = "Movies"
            ).edit()
        )
        db.bookmarkDao().insertBookmark(BookmarkEntity(mediaUri = uri, timestampMs = 1L, note = name))
    }

    @Test
    fun removesVisibleMissingVideosWithTheirBookmarks_andKeepsTheRest() = runBlocking {
        store("present", 1L) { this }
        store("missing", 2L) { copy(isMissing = true) }
        store("hidden and missing", 3L) { copy(isMissing = true, isHidden = true) }
        store("opened from another app", 4L) {
            copy(isMissing = true, folderPath = MediaRepositoryImpl.EXTERNAL_FOLDER_PATH)
        }

        repository.clearMissingVideos()

        val kept = listOf("hidden and missing", "opened from another app", "present")
        assertEquals(kept, db.mediaItemDao().getAllVideosRaw().map { it.title }.sorted())
        assertEquals(kept, db.bookmarkDao().getAllBookmarksRaw().map { it.note }.sorted())
    }

    /** Launch audit BUG-13: the bookmarks of a removed folder used to stay behind, attached to nothing. */
    @Test
    fun removingAFolder_removesItsBookmarksToo_andNoOthers() = runBlocking {
        val folder = "content://com.android.externalstorage.documents/tree/primary%3AMovies"
        store("in the folder", 1L) { copy(uri = "$folder/document/1") }
        store("in a similar folder", 2L) { copy(uri = "${folder}2/document/2") }
        db.bookmarkDao().insertBookmark(BookmarkEntity(mediaUri = "$folder/document/1", timestampMs = 2L, note = "gone"))
        db.bookmarkDao().insertBookmark(BookmarkEntity(mediaUri = "${folder}2/document/2", timestampMs = 2L, note = "kept"))

        repository.removeVideosByUriPrefix(folder)

        assertEquals(listOf("in a similar folder"), db.mediaItemDao().getAllVideosRaw().map { it.title })
        val notes = db.bookmarkDao().getAllBookmarksRaw().map { it.note }
        assertEquals("kept" to false, notes.first { it == "kept" } to ("gone" in notes))
    }
}
