package org.aptura.player.core.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.database.BookmarkEntity
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.scanner.MediaScanWorker
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Launch audit LB-01 to LB-03 (2026-12-29): the ways a restore used to lose or misplace what the person saved.
 *
 * A MediaStore URI is only a number the phone hands out, so on another phone, or after a reinstall that rebuilt the
 * index, the same URI can name a different video. These tests restore a backup the way a person would and then look at
 * which video ended up with which progress.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupRestoreDataLossTest {

    private lateinit var db: ApturaDatabase
    private lateinit var settingsRepo: ApturaSettingsRepository

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ApturaDatabase::class.java).allowMainThreadQueries().build()
        settingsRepo = ApturaSettingsRepository(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** The video [n], stored on this phone under [mediaId]. Its name, size and length are what make it that video. */
    private fun video(n: Int, mediaId: Long = n.toLong()) = MediaItemEntity(
        mediaStoreId = mediaId,
        uri = "content://media/external/video/media/$mediaId",
        title = "Movie $n",
        displayName = "Movie $n.mkv",
        durationMs = 60_000L * n,
        sizeBytes = 1_000_000L + n,
        mimeType = "video/x-matroska",
        folderPath = "Movies"
    )

    private fun position(n: Int) = 1_000L * n

    private fun watched(n: Int, mediaId: Long = n.toLong()) = video(n, mediaId).copy(playbackPositionMs = position(n))

    private suspend fun backupOf(items: List<MediaItemEntity>, bookmarks: List<BookmarkEntity> = emptyList()): ByteArray =
        ByteArrayOutputStream().also {
            ApturaBackupCoordinator.exportToStream(it, ApturaSettings(), items, bookmarks)
        }.toByteArray()

    /** A file written by a build before the backup recorded size and length. */
    private fun oldBackup(vararg items: MediaItemEntity): ByteArray = JSONObject()
        .put("format", "aptura_backup")
        .put("version", 1)
        .put(
            "mediaItems",
            JSONArray(
                items.map {
                    JSONObject()
                        .put("uri", it.uri)
                        .put("title", it.title)
                        .put("displayName", it.displayName)
                        .put("playbackPositionMs", it.playbackPositionMs)
                }
            )
        )
        .toString().toByteArray()

    private suspend fun restore(backup: ByteArray) =
        ApturaBackupCoordinator.restoreFromStream(ByteArrayInputStream(backup), settingsRepo, db)

    private suspend fun scanFinds(items: List<MediaItemEntity>) {
        MediaScanWorker.persistScan(db, items, db.mediaItemDao().getAllVideosRaw(), hasStorage = true)
    }

    private suspend fun positionsByName(): Map<String, Long> =
        db.mediaItemDao().getAllVideosRaw().associate { it.displayName to it.playbackPositionMs }

    @Test
    fun videosThePhoneDoesNotKnowYet_areAllKept() = runBlocking {
        restore(backupOf((1..50).map { watched(it) }))

        assertEquals(50, db.mediaItemDao().getAllVideosRaw().size)
        assertEquals((1..50).associate { "Movie $it.mkv" to position(it) }, positionsByName())
    }

    @Test
    fun aScanAfterTheRestore_givesEachWaitingVideoItsOwnProgress() = runBlocking {
        restore(backupOf((1..10).map { watched(it) }, listOf(BookmarkEntity(mediaUri = video(3).uri, timestampMs = 7L))))

        // The new phone numbered the same files in the opposite order.
        scanFinds((1..10).map { video(it, mediaId = 11L - it) })

        val rows = db.mediaItemDao().getAllVideosRaw()
        assertEquals(10, rows.size)
        assertTrue("every video was found", rows.none { it.isMissing })
        assertEquals((1..10).associate { "Movie $it.mkv" to position(it) }, positionsByName())
        assertEquals(listOf(video(3, mediaId = 8L).uri), db.bookmarkDao().getAllBookmarksRaw().map { it.mediaUri })
    }

    /** Launch audit ADD-02: a playlist's videos are found like a bookmark's, also when nothing else was saved of them. */
    @Test
    fun playlists_followTheirVideosToAnotherPhone_andRestoringTwiceAddsNothing() = runBlocking {
        val backup = ByteArrayOutputStream().also {
            ApturaBackupCoordinator.exportToStream(
                it, ApturaSettings(), (1..3).map { n -> video(n) }, emptyList(),
                listOf(SavedPlaylist("Weekend", createdAtSec = 5L, uris = listOf(video(3).uri, video(1).uri)))
            )
        }.toByteArray()

        restore(backup)
        scanFinds((1..3).map { video(it, mediaId = 14L - it) })
        restore(backup)

        assertEquals(
            listOf(SavedPlaylist("Weekend", 5L, listOf(video(3, mediaId = 11L).uri, video(1, mediaId = 13L).uri))),
            ApturaBackupCoordinator.playlistsOf(db)
        )
    }

    @Test
    fun aDifferentVideoUnderTheSameUri_doesNotReceiveTheProgress() = runBlocking {
        (1..10).forEach { db.mediaItemDao().insertOrUpdate(video(it, mediaId = 11L - it)) }

        restore(backupOf((1..10).map { watched(it) }, listOf(BookmarkEntity(mediaUri = video(3).uri, timestampMs = 7L))))

        assertEquals(10, db.mediaItemDao().getAllVideosRaw().size)
        assertEquals((1..10).associate { "Movie $it.mkv" to position(it) }, positionsByName())
        assertEquals(listOf(video(3, mediaId = 8L).uri), db.bookmarkDao().getAllBookmarksRaw().map { it.mediaUri })
    }

    @Test
    fun aScanThatFindsAnotherVideoUnderTheOldUri_leavesItUntouched() = runBlocking {
        restore(backupOf(listOf(watched(1, mediaId = 5L))))

        scanFinds(listOf(video(2, mediaId = 5L)))

        assertEquals(mapOf("Movie 1.mkv" to position(1), "Movie 2.mkv" to 0L), positionsByName())
        assertEquals("no two rows share a URI", 2, db.mediaItemDao().getAllVideosRaw().distinctBy { it.uri }.size)
    }

    @Test
    fun anOldBackup_neverOverwritesAVideoWithAnotherName() = runBlocking {
        db.mediaItemDao().insertOrUpdate(video(2, mediaId = 5L).copy(playbackPositionMs = 42L))

        restore(oldBackup(watched(1, mediaId = 5L)))

        assertEquals(mapOf("Movie 1.mkv" to position(1), "Movie 2.mkv" to 42L), positionsByName())
    }

    @Test
    fun anOldBackup_restoredBeforeTheFirstScan_reachesItsVideos() = runBlocking {
        restore(oldBackup(watched(1), watched(2)))

        scanFinds(listOf(video(1), video(2, mediaId = 9L)))

        val rows = db.mediaItemDao().getAllVideosRaw()
        assertEquals(2, rows.size)
        assertTrue(rows.none { it.isMissing })
        assertEquals(mapOf("Movie 1.mkv" to position(1), "Movie 2.mkv" to position(2)), positionsByName())
    }

    @Test
    fun aVideoWithOnlyBookmarks_keepsThemWhenItsUriChanges() = runBlocking {
        db.mediaItemDao().insertOrUpdate(video(1, mediaId = 77L))

        restore(backupOf(listOf(video(1)), listOf(BookmarkEntity(mediaUri = video(1).uri, timestampMs = 7L, note = "here"))))

        assertEquals(listOf(video(1, mediaId = 77L).uri), db.bookmarkDao().getAllBookmarksRaw().map { it.mediaUri })
    }

    @Test
    fun aDamagedEntry_changesNothingAtAll() = runBlocking {
        settingsRepo.updateSeekDeltaSeconds(10)
        db.mediaItemDao().insertOrUpdate(video(1).copy(playbackPositionMs = 5L))
        val root = JSONObject(String(backupOf(listOf(watched(1), watched(2)))))
        root.getJSONObject("settings").put("seekDeltaSeconds", 30)
        root.getJSONArray("mediaItems").getJSONObject(1).remove("uri")

        val outcome = runCatching { restore(root.toString().toByteArray()) }

        assertTrue("the restore reports the problem", outcome.isFailure)
        assertEquals("the setting", 10, settingsRepo.settingsFlow.first().seekDeltaSeconds)
        assertEquals("the video before the damaged one", mapOf("Movie 1.mkv" to 5L), positionsByName())
    }

    @Test
    fun restoringTwice_doesNotRepeatBookmarksOrVideos() = runBlocking {
        db.mediaItemDao().insertOrUpdate(video(1))
        val backup = backupOf(
            listOf(watched(1), watched(2)),
            listOf(
                BookmarkEntity(mediaUri = video(1).uri, timestampMs = 7L, note = "a"),
                BookmarkEntity(mediaUri = video(2).uri, timestampMs = 8L, note = "b")
            )
        )

        restore(backup)
        restore(backup)

        assertEquals(2, db.mediaItemDao().getAllVideosRaw().size)
        assertEquals(listOf("a", "b"), db.bookmarkDao().getAllBookmarksRaw().map { it.note }.sorted())
    }

    @Test
    fun aHiddenVideoFromTheBackup_isNotHandedToAStranger() = runBlocking {
        db.mediaItemDao().insertOrUpdate(video(2, mediaId = 1L))

        restore(backupOf(listOf(video(1).copy(isHidden = true))))

        val stranger = db.mediaItemDao().getAllVideosRaw().single { it.displayName == "Movie 2.mkv" }
        assertFalse(stranger.isHidden)
    }
}
