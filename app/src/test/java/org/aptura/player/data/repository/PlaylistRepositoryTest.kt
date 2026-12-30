package org.aptura.player.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.scanner.MediaScanWorker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Playlists against a real database (launch audit ADD-02). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistRepositoryTest {

    private lateinit var db: ApturaDatabase
    private lateinit var playlists: PlaylistRepositoryImpl
    private lateinit var library: MediaRepositoryImpl

    @Before
    fun setUp() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ApturaDatabase::class.java).allowMainThreadQueries().build()
        playlists = PlaylistRepositoryImpl(db.playlistDao(), db.mediaItemDao())
        library = MediaRepositoryImpl(db.mediaItemDao(), db.bookmarkDao(), context, database = db)
        db.mediaItemDao().insertOrUpdateAll((1..4).map(::video))
    }

    @After
    fun tearDown() = db.close()

    private fun uri(n: Int) = "content://media/external/video/media/$n"

    private fun video(n: Int) = MediaItemEntity(
        mediaStoreId = n.toLong(), uri = uri(n), title = "Movie $n", displayName = "Movie $n.mkv", durationMs = 60_000L * n,
        sizeBytes = 1_000L + n, mimeType = "video/x-matroska", folderPath = "/storage/emulated/0/Movies"
    )

    private suspend fun shown(id: Long) = playlists.observeVideos(id).first().map { it.video.uri }

    private suspend fun kept(id: Long) = db.playlistDao().getItems(id).map { it.mediaUri }

    @Test
    fun aVideoIsInAPlaylistOnce_andInTheOrderItWasAdded() = runBlocking {
        val id = playlists.create(" Weekend ", listOf(uri(3), uri(1), uri(3)))
        assertEquals(1, playlists.add(id, listOf(uri(1), uri(2))))
        assertEquals(listOf(uri(3), uri(1), uri(2)), shown(id))

        val summary = playlists.observePlaylists().first().single()
        assertEquals("Weekend", summary.name)
        assertEquals(3, summary.videoCount)
        assertEquals(360_000L, summary.totalDurationMs)
    }

    @Test
    fun moving_keepsThePlaceOfAVideoThatIsAway() = runBlocking {
        val id = playlists.create("P", listOf(uri(1), uri(2), uri(3)))
        db.mediaItemDao().insertOrUpdate(db.mediaItemDao().getVideoByUri(uri(2))!!.copy(isMissing = true))

        val places = playlists.observeVideos(id).first()
        assertEquals(listOf(uri(1), uri(3)), places.map { it.video.uri })
        playlists.move(id, places[1].itemId, places[0].itemId)

        assertEquals(listOf(uri(3), uri(1)), shown(id))
        assertEquals(listOf(uri(3), uri(1), uri(2)), kept(id))
    }

    @Test
    fun aHiddenVideo_isNeitherShownCountedNorExported() = runBlocking {
        val id = playlists.create("P", listOf(uri(1), uri(2)))
        library.hideVideo(uri(2))

        assertEquals(listOf(uri(1)), shown(id))
        assertEquals(1, playlists.observePlaylists().first().single().videoCount)
        assertTrue("Movie 2" !in playlists.exportM3u(id))
    }

    @Test
    fun deletingAPlaylist_leavesTheVideos() = runBlocking {
        val id = playlists.create("P", listOf(uri(1)))
        playlists.delete(id)
        assertTrue(playlists.observePlaylists().first().isEmpty())
        assertTrue(db.playlistDao().getAllItems().isEmpty())
        assertEquals(4, db.mediaItemDao().getAllVideosRaw().size)
    }

    @Test
    fun removingAVideoOrAFolderFromTheLibrary_takesItOutOfPlaylists() = runBlocking {
        val tree = "content://docs/tree/films"
        db.mediaItemDao().insertOrUpdate(video(9).copy(uri = "$tree/9", mediaStoreId = -9L))
        val id = playlists.create("P", listOf(uri(1), "$tree/9", uri(2)))
        library.removeVideosByUriPrefix(tree)
        assertEquals(listOf(uri(1), uri(2)), kept(id))
    }

    @Test
    fun aScan_keepsAMissingVideoThatIsInAPlaylist() = runBlocking {
        val id = playlists.create("P", listOf(uri(1)))
        MediaScanWorker.persistScan(db, listOf(video(3), video(4)), db.mediaItemDao().getAllVideosRaw(), hasStorage = true)

        val rows = db.mediaItemDao().getAllVideosRaw().associateBy { it.uri }
        assertTrue("the playlist's video is only away", rows.getValue(uri(1)).isMissing)
        assertNull("a video nobody used is forgotten", rows[uri(2)])
        assertEquals(listOf(uri(1)), kept(id))
    }

    @Test
    fun anExportedPlaylist_canBeImported() = runBlocking {
        val id = playlists.create("Weekend", listOf(uri(2), uri(1)))
        val result = playlists.importM3u(playlists.exportM3u(id) + "/elsewhere/Unknown.mkv\n", "File name")!!

        assertEquals("Weekend (2)", result.name)
        assertEquals(2, result.added)
        assertEquals(1, result.notFound)
        val imported = playlists.observePlaylists().first().single { it.name == "Weekend (2)" }
        assertEquals(listOf(uri(2), uri(1)), shown(imported.id))
    }

    @Test
    fun anImport_doesNotTouchHiddenVideosOrMakeAnEmptyPlaylist() = runBlocking {
        library.hideVideo(uri(1))
        assertNull(playlists.importM3u("Movie 1.mkv\nNope.mkv", "P"))
        assertTrue(playlists.observePlaylists().first().isEmpty())
    }
}
