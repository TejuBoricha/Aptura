package org.aptura.player.data.repository

import app.cash.turbine.test
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.aptura.player.data.database.BookmarkDao
import org.aptura.player.data.database.BookmarkEntity
import org.aptura.player.data.database.MediaItemDao
import org.aptura.player.data.database.MediaItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests for MediaRepositoryImpl using Turbine and Coroutines Test.
 * Verifies reactive Flow streaming, sorting, search filtering, and state restoration progress updates.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeMediaItemDao : MediaItemDao {
        val items = MutableStateFlow<List<MediaItemEntity>>(emptyList())

        override suspend fun insertOrUpdate(item: MediaItemEntity): Long {
            items.value = items.value.filter { it.uri != item.uri } + item
            return item.id
        }

        override suspend fun insertOrUpdateAll(items: List<MediaItemEntity>) {
            this.items.value = items
        }


        override fun getAllVideosSortedByDate(): Flow<List<MediaItemEntity>> {
            return items.map { list -> list.sortedByDescending { it.dateAddedSec } }
        }

        override fun observeStartedVideos(excludedFolder: String): Flow<List<MediaItemEntity>> = items.map { list ->
            list.filter { !it.isHidden && !it.isMissing && !it.isCompleted && it.playbackPositionMs > 0L && it.folderPath != excludedFolder }
                .sortedByDescending { it.lastPlayedTimestamp }
        }

        override fun getAllVideosSortedByTitle(): Flow<List<MediaItemEntity>> {
            return items.map { list -> list.sortedBy { it.title } }
        }

        override fun getVideosByFolder(folderPath: String): Flow<List<MediaItemEntity>> {
            return items.map { list ->
                list.filter { it.folderPath == folderPath }.sortedBy { it.title }
            }
        }

        override fun getAllFolders(): Flow<List<String>> {
            return items.map { list ->
                list.map { it.folderPath }.filter { it.isNotBlank() }.distinct().sorted()
            }
        }

        override suspend fun getVideoByUri(uri: String): MediaItemEntity? {
            return items.value.find { it.uri == uri }
        }

        override suspend fun getVideoByMediaStoreId(mediaStoreId: Long): MediaItemEntity? {
            return items.value.find { it.mediaStoreId == mediaStoreId }
        }

        override fun searchVideos(query: String): Flow<List<MediaItemEntity>> {
            return items.map { list ->
                list.filter {
                    it.title.contains(query, ignoreCase = true) ||
                        it.displayName.contains(query, ignoreCase = true)
                }.sortedBy { it.title }
            }
        }

        override suspend fun updatePlaybackPosition(
            uri: String,
            positionMs: Long,
            isCompleted: Boolean,
            timestamp: Long
        ) {
            items.value = items.value.map {
                if (it.uri == uri) {
                    it.copy(
                        playbackPositionMs = positionMs,
                        isCompleted = isCompleted,
                        lastPlayedTimestamp = timestamp
                    )
                } else it
            }
        }

        override suspend fun updateCustomTitle(uri: String, customTitle: String?) {
            items.value = items.value.map { if (it.uri == uri) it.copy(customTitle = customTitle) else it }
        }

        override suspend fun renameAndRemapUri(
            oldUri: String,
            newUri: String,
            newDisplayName: String,
            newTitle: String
        ) {
            items.value = items.value.map {
                if (it.uri == oldUri) {
                    it.copy(
                        uri = newUri,
                        displayName = newDisplayName,
                        title = newTitle,
                        customTitle = newTitle
                    )
                } else {
                    it
                }
            }
        }

        override suspend fun hideByUri(uri: String) {
            items.value = items.value.map { if (it.uri == uri) it.copy(isHidden = true) else it }
        }

        override suspend fun setFavoriteByUri(uri: String, isFavorite: Boolean) {
            items.value = items.value.map { if (it.uri == uri) it.copy(isFavorite = isFavorite) else it }
        }

        override suspend fun restoreAllHidden() {
            items.value = items.value.map { it.copy(isHidden = false) }
        }

        override fun getHiddenVideos(): kotlinx.coroutines.flow.Flow<List<MediaItemEntity>> =
            kotlinx.coroutines.flow.flowOf(emptyList())

        override fun getHiddenCount(): Flow<Int> = items.map { list -> list.count { it.isHidden } }

        override suspend fun getAllVideosRaw(): List<MediaItemEntity> = items.value

        override suspend fun deleteByIds(ids: List<Long>) {
            items.value = items.value.filter { it.id !in ids }
        }

        override suspend fun deleteByUri(uri: String) {
            items.value = items.value.filter { it.uri != uri }
        }

        override suspend fun deleteByUriPrefix(uriPrefix: String) {
            items.value = items.value.filter { !it.uri.startsWith(uriPrefix) }
        }

        override suspend fun updateMissingStatusByIds(ids: List<Long>, isMissing: Boolean) {
            items.value = items.value.map {
                if (it.id in ids) it.copy(isMissing = isMissing) else it
            }
        }

        override suspend fun updateMissingStatusByUri(uri: String, isMissing: Boolean) {
            items.value = items.value.map {
                if (it.uri == uri) it.copy(isMissing = isMissing) else it
            }
        }

        override fun getMissingVideos(): Flow<List<MediaItemEntity>> {
            return items.map { list -> list.filter { it.isMissing } }
        }

        override suspend fun getRemovableMissingUris(excludedFolder: String): List<String> =
            items.value.filter { it.isMissing && !it.isHidden && it.folderPath != excludedFolder }.map { it.uri }

        override suspend fun getMediaItemCount(): Int = items.value.size

        override suspend fun getTotalDurationMs(): Long? =
            items.value.sumOf { it.durationMs }.takeIf { items.value.isNotEmpty() }

        override suspend fun getTotalSizeBytes(): Long? =
            items.value.sumOf { it.sizeBytes }.takeIf { items.value.isNotEmpty() }

        override suspend fun updatePlaybackPreferences(
            uri: String,
            resizeMode: String,
            resizeModeOverridden: Boolean,
            playbackSpeed: Float,
            speedOverridden: Boolean,
            decoderStrategy: Int,
            decoderOverridden: Boolean,
            audioDelayMs: Long,
            audioDelayOverridden: Boolean,
            subtitleDelayMs: Long
        ) {
            items.value = items.value.map {
                if (it.uri == uri) {
                    it.copy(
                        resizeMode = resizeMode,
                        resizeModeOverridden = resizeModeOverridden,
                        playbackSpeed = playbackSpeed,
                        speedOverridden = speedOverridden,
                        decoderStrategy = decoderStrategy,
                        decoderOverridden = decoderOverridden,
                        audioDelayMs = audioDelayMs,
                        audioDelayOverridden = audioDelayOverridden,
                        subtitleDelayMs = subtitleDelayMs
                    )
                } else it
            }
        }

        override suspend fun resetPlaybackPreferences(uri: String) {
            items.value = items.value.map {
                if (it.uri == uri) {
                    it.copy(
                        resizeMode = "FIT",
                        resizeModeOverridden = false,
                        playbackSpeed = 1.0f,
                        speedOverridden = false,
                        decoderStrategy = 0,
                        decoderOverridden = false,
                        audioDelayMs = 0L,
                        audioDelayOverridden = false,
                        subtitleDelayMs = 0L
                    )
                } else it
            }
        }

        override suspend fun clearAllAudioDelayOverrides() {
            items.value = items.value.map {
                it.copy(audioDelayOverridden = false, audioDelayMs = 0L)
            }
        }

        override suspend fun clearAll() {
            items.value = emptyList()
        }

        override suspend fun clearAllPlaybackHistory() {
            items.value = items.value.map {
                it.copy(playbackPositionMs = 0L, isCompleted = false, lastPlayedTimestamp = 0L)
            }
        }
    }

    private class FakeBookmarkDao : BookmarkDao {
        val bookmarks = MutableStateFlow<List<BookmarkEntity>>(emptyList())
        private var autoId = 1L

        override fun getBookmarksForMedia(mediaUri: String): Flow<List<BookmarkEntity>> {
            return bookmarks.map { list -> list.filter { it.mediaUri == mediaUri } }
        }

        override suspend fun insertBookmark(bookmark: BookmarkEntity): Long {
            val assignedId = if (bookmark.id == 0L) autoId++ else bookmark.id
            val entity = bookmark.copy(id = assignedId)
            bookmarks.value = bookmarks.value + entity
            return assignedId
        }

        override suspend fun deleteBookmark(bookmark: BookmarkEntity) {
            bookmarks.value = bookmarks.value.filter { it.id != bookmark.id }
        }

        override suspend fun deleteBookmarkById(id: Long) {
            bookmarks.value = bookmarks.value.filter { it.id != id }
        }

        override suspend fun updateBookmarkNote(id: Long, note: String) {
            bookmarks.value = bookmarks.value.map { if (it.id == id) it.copy(note = note) else it }
        }

        override suspend fun deleteBookmarksByUriPrefix(uriPrefix: String) {
            bookmarks.value = bookmarks.value.filterNot { it.mediaUri == uriPrefix || it.mediaUri.startsWith("$uriPrefix/") }
        }

        override suspend fun deleteBookmarksForMedia(mediaUri: String) {
            bookmarks.value = bookmarks.value.filter { it.mediaUri != mediaUri }
        }

        override suspend fun remapMediaUri(oldUri: String, newUri: String) {
            bookmarks.value = bookmarks.value.map { if (it.mediaUri == oldUri) it.copy(mediaUri = newUri) else it }
        }

        override suspend fun getAllBookmarksRaw(): List<BookmarkEntity> = bookmarks.value
    }

    @Test
    fun getAllVideos_emitsSortedByDateDescending() = runTest(testDispatcher) {
        val fakeDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeDao, testDispatcher)

        val item1 = MediaItemEntity(
            id = 1,
            mediaStoreId = 101,
            uri = "content://media/1",
            title = "Alpha",
            displayName = "alpha.mp4",
            durationMs = 10000,
            sizeBytes = 1024,
            mimeType = "video/mp4",
            dateAddedSec = 1000
        )
        val item2 = MediaItemEntity(
            id = 2,
            mediaStoreId = 102,
            uri = "content://media/2",
            title = "Beta",
            displayName = "beta.mp4",
            durationMs = 20000,
            sizeBytes = 2048,
            mimeType = "video/mp4",
            dateAddedSec = 2000
        )

        fakeDao.insertOrUpdateAll(listOf(item1, item2))

        repo.getAllVideos().test {
            val list = awaitItem()
            assertEquals(2, list.size)
            // Beta has higher dateAddedSec (2000 vs 1000)
            assertEquals("Beta", list[0].title)
            assertEquals("Alpha", list[1].title)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun searchVideos_filtersMatchesAccurately() = runTest(testDispatcher) {
        val fakeDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeDao, testDispatcher)

        val item1 = MediaItemEntity(
            id = 1,
            mediaStoreId = 101,
            uri = "content://media/1",
            title = "Nature Documentary",
            displayName = "nature.mkv",
            durationMs = 60000,
            sizeBytes = 4096,
            mimeType = "video/mkv"
        )
        val item2 = MediaItemEntity(
            id = 2,
            mediaStoreId = 102,
            uri = "content://media/2",
            title = "City Tour",
            displayName = "city.mp4",
            durationMs = 30000,
            sizeBytes = 2048,
            mimeType = "video/mp4"
        )

        fakeDao.insertOrUpdateAll(listOf(item1, item2))

        repo.searchVideos("nature").test {
            val list = awaitItem()
            assertEquals(1, list.size)
            assertEquals("Nature Documentary", list[0].title)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun savePlaybackPosition_updatesEntityInDao() = runTest(testDispatcher) {
        val fakeDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeDao, testDispatcher)

        val item = MediaItemEntity(
            id = 1,
            mediaStoreId = 101,
            uri = "content://media/1",
            title = "Movie",
            displayName = "movie.mp4",
            durationMs = 120000,
            sizeBytes = 8192,
            mimeType = "video/mp4",
            playbackPositionMs = 0
        )
        fakeDao.insertOrUpdate(item)

        repo.savePlaybackPosition("content://media/1", 45000L, false)

        val updated = fakeDao.getVideoByUri("content://media/1")
        assertNotNull(updated)
        assertEquals(45000L, updated?.playbackPositionMs)
    }

    // --- Audit FUNC-08: one near-end rule at save ---

    private fun aTwoMinuteMovie(durationMs: Long = 120_000L) = MediaItemEntity(
        id = 1,
        mediaStoreId = 101,
        uri = "content://media/1",
        title = "Movie",
        displayName = "movie.mp4",
        durationMs = durationMs,
        sizeBytes = 8192,
        mimeType = "video/mp4"
    )

    @Test
    fun savePlaybackPosition_justBeforeTheEnd_isStoredAsWatched() = runTest(testDispatcher) {
        val fakeDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeDao, testDispatcher)
        fakeDao.insertOrUpdate(aTwoMinuteMovie())

        // A last paused tick at the end can arrive after, or instead of, the "ended" save.
        repo.savePlaybackPosition("content://media/1", 119_800L, false)

        assertEquals(true, fakeDao.getVideoByUri("content://media/1")?.isCompleted)
    }

    @Test
    fun savePlaybackPosition_midVideo_staysUnfinished() = runTest(testDispatcher) {
        val fakeDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeDao, testDispatcher)
        fakeDao.insertOrUpdate(aTwoMinuteMovie())

        repo.savePlaybackPosition("content://media/1", 60_000L, false)

        assertEquals(false, fakeDao.getVideoByUri("content://media/1")?.isCompleted)
    }

    @Test
    fun savePlaybackPosition_keepsAFinishedFlagTheCallerSet() = runTest(testDispatcher) {
        val fakeDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeDao, testDispatcher)
        fakeDao.insertOrUpdate(aTwoMinuteMovie())

        repo.savePlaybackPosition("content://media/1", 60_000L, true)

        assertEquals(true, fakeDao.getVideoByUri("content://media/1")?.isCompleted)
    }

    @Test
    fun savePlaybackPosition_whenTheLengthIsNotKnown_trustsTheCaller() = runTest(testDispatcher) {
        val fakeDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeDao, testDispatcher)
        fakeDao.insertOrUpdate(aTwoMinuteMovie(durationMs = 0L))

        repo.savePlaybackPosition("content://media/1", 119_800L, false)

        assertEquals(false, fakeDao.getVideoByUri("content://media/1")?.isCompleted)
    }

    @Test
    fun removeVideoFromLibrary_deletesFromDao() = runTest(testDispatcher) {
        val fakeDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeDao, testDispatcher)

        val item = MediaItemEntity(
            id = 1,
            mediaStoreId = 101,
            uri = "content://media/1",
            title = "Movie",
            displayName = "movie.mp4",
            durationMs = 120000,
            sizeBytes = 8192,
            mimeType = "video/mp4"
        )
        fakeDao.insertOrUpdate(item)

        repo.removeVideoFromLibrary("content://media/1")

        val result = fakeDao.getVideoByUri("content://media/1")
        assertEquals(null, result)
    }

    @Test
    fun getLibraryStatistics_computesTotalsCorrectly() = runTest(testDispatcher) {
        val fakeDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeDao, testDispatcher)

        val item1 = MediaItemEntity(
            id = 1,
            mediaStoreId = 101,
            uri = "content://media/1",
            title = "Movie 1",
            displayName = "movie1.mp4",
            durationMs = 60000L,
            sizeBytes = 1000L,
            mimeType = "video/mp4"
        )
        val item2 = MediaItemEntity(
            id = 2,
            mediaStoreId = 102,
            uri = "content://media/2",
            title = "Movie 2",
            displayName = "movie2.mp4",
            durationMs = 140000L,
            sizeBytes = 3000L,
            mimeType = "video/mp4"
        )
        fakeDao.insertOrUpdateAll(listOf(item1, item2))

        val stats = repo.getLibraryStatistics()
        assertEquals(2, stats.totalVideos)
        assertEquals(200000L, stats.totalDurationMs)
        assertEquals(4000L, stats.totalSizeBytes)
    }

    @Test
    fun bookmarks_insertQueryAndDelete_worksCorrectly() = runTest(testDispatcher) {
        val fakeMediaDao = FakeMediaItemDao()
        val fakeBookmarkDao = FakeBookmarkDao()
        val repo = MediaRepositoryImpl(fakeMediaDao, fakeBookmarkDao, testDispatcher)

        val uri = "content://media/test"

        repo.getBookmarks(uri).test {
            // Initial empty
            assertEquals(emptyList<org.aptura.player.domain.model.Bookmark>(), awaitItem())

            // Add first bookmark
            val id1 = repo.addBookmark(uri, 5000L, "Intro")
            val list1 = awaitItem()
            assertEquals(1, list1.size)
            assertEquals("Intro", list1.first().note)
            assertEquals(5000L, list1.first().timestampMs)

            // Add second bookmark
            val id2 = repo.addBookmark(uri, 12000L, "Climax")
            val list2 = awaitItem()
            assertEquals(2, list2.size)

            // Delete first bookmark
            repo.deleteBookmark(id1)
            val list3 = awaitItem()
            assertEquals(1, list3.size)
            assertEquals(id2, list3.first().id)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun renameVideo_setsCustomTitle_shownByRepository() = runTest(testDispatcher) {
        val fakeMediaDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeMediaDao, testDispatcher)

        val item = MediaItemEntity(
            id = 1L,
            mediaStoreId = 100L,
            uri = "content://media/1",
            title = "Original Title",
            displayName = "Original Title.mp4",
            durationMs = 60000L,
            sizeBytes = 1024L,
            mimeType = "video/mp4",
            dateAddedSec = 1000L,
            folderPath = "Movies"
        )
        fakeMediaDao.insertOrUpdate(item)

        repo.renameVideo("content://media/1", "New Cinematic Title")

        val updated = repo.getVideoByUri("content://media/1")
        assertNotNull(updated)
        assertEquals("New Cinematic Title", updated?.title)
    }

    @Test
    fun renameVideo_withANewSafUri_movesTheRowAndBookmarks_andKeepsProgress() = runTest(testDispatcher) {
        val fakeMediaDao = FakeMediaItemDao()
        val fakeBookmarkDao = FakeBookmarkDao()
        val repo = MediaRepositoryImpl(fakeMediaDao, fakeBookmarkDao, testDispatcher)

        val oldUri =
            "content://com.android.externalstorage.documents/document/primary%3AMovies%2FClip.mp4"
        val newUri =
            "content://com.android.externalstorage.documents/document/primary%3AMovies%2FHoliday.mp4"
        fakeMediaDao.insertOrUpdate(
            MediaItemEntity(
                id = 1L,
                mediaStoreId = 0L,
                uri = oldUri,
                title = "Clip",
                displayName = "Clip.mp4",
                durationMs = 60_000L,
                sizeBytes = 1024L,
                mimeType = "video/mp4",
                playbackPositionMs = 42_000L,
                folderPath = "Movies"
            )
        )
        repo.addBookmark(oldUri, 5_000L, "Opening")

        repo.renameVideo(oldUri, "Holiday", newUri, "Holiday.mp4")

        val moved = repo.getVideoByUri(newUri)
        assertNotNull(moved)
        assertEquals("Holiday", moved?.title)
        assertEquals(42_000L, moved?.playbackPositionMs)
        assertNull(repo.getVideoByUri(oldUri))

        val bookmarks = repo.getBookmarks(newUri).first()
        assertEquals(1, bookmarks.size)
        assertEquals("Opening", bookmarks.single().note)
    }

    @Test
    fun savePlaybackPreferences_persistsPerVideoSettings_and_resetRestoresDefaults() = runTest(testDispatcher) {
        val fakeMediaDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeMediaDao, testDispatcher)

        val item = MediaItemEntity(
            id = 1L,
            mediaStoreId = 100L,
            uri = "content://media/sample_vid",
            title = "Sample Video",
            displayName = "sample.mp4",
            durationMs = 120000L,
            sizeBytes = 2048L,
            mimeType = "video/mp4",
            dateAddedSec = 1000L,
            folderPath = "Movies"
        )
        fakeMediaDao.insertOrUpdate(item)

        // 1. Save per-video preferences (FR-CTRL-012)
        repo.savePlaybackPreferences(
            uri = "content://media/sample_vid",
            resizeMode = "ZOOM",
            playbackSpeed = 1.5f,
            decoderStrategy = 2,
            audioDelayMs = 150L,
            subtitleDelayMs = -200L
        )

        val updated = repo.getVideoByUri("content://media/sample_vid")
        assertNotNull(updated)
        assertEquals("ZOOM", updated?.resizeMode)
        assertEquals(1.5f, updated?.playbackSpeed)
        assertEquals(2, updated?.decoderStrategy)
        assertEquals(150L, updated?.audioDelayMs)
        assertTrue("overridden audio delay must persist", updated?.audioDelayOverridden == true)
        assertEquals(-200L, updated?.subtitleDelayMs)

        // 2. Clear all audio delay overrides globally (ISSUE-012)
        repo.clearAllAudioDelayOverrides()
        val afterClear = repo.getVideoByUri("content://media/sample_vid")
        assertFalse(afterClear?.audioDelayOverridden == true)
        assertEquals(0L, afterClear?.audioDelayMs)

        // 3. Reset preferences restores defaults
        repo.resetPlaybackPreferences("content://media/sample_vid")

        val resetItem = repo.getVideoByUri("content://media/sample_vid")
        assertNotNull(resetItem)
        assertEquals("FIT", resetItem?.resizeMode)
        assertEquals(1.0f, resetItem?.playbackSpeed)
        assertNull("reset must go back to following the default", resetItem?.decoderStrategy)
        assertEquals(0L, resetItem?.audioDelayMs)
        assertFalse(resetItem?.audioDelayOverridden == true)
        assertEquals(0L, resetItem?.subtitleDelayMs)
    }

    @Test
    fun savePlaybackPosition_forExternalVideo_withNumericMediaStoreUri_avoidsRawNumericIdTitle() = runTest(testDispatcher) {
        val fakeMediaDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeMediaDao, testDispatcher)

        val numericUri = "content://media/external/video/media/1000000475"
        repo.savePlaybackPosition(numericUri, positionMs = 5000L, isCompleted = false)

        val inserted = repo.getVideoByUri(numericUri)
        assertNotNull(inserted)
        assertFalse("Title must not be raw numeric ID (UX-04)", inserted?.title == "1000000475")
        assertEquals("External Video", inserted?.title)
    }

    @Test
    fun savePlaybackPosition_forExternalVideo_withNamedFileUri_extractsFileName() = runTest(testDispatcher) {
        val fakeMediaDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeMediaDao, testDispatcher)

        val fileUri = "file:///storage/emulated/0/Movies/vacation_trip.mp4"
        repo.savePlaybackPosition(fileUri, positionMs = 5000L, isCompleted = false)

        val inserted = repo.getVideoByUri(fileUri)
        assertNotNull(inserted)
        assertEquals("vacation_trip.mp4", inserted?.title)
    }

    @Test
    fun externalVideoOpen_isIsolatedFromLibraryVideosFoldersSearchMissingAndStats_whilePreservingDirectLookup() = runTest(testDispatcher) {
        val fakeMediaDao = FakeMediaItemDao()
        val repo = MediaRepositoryImpl(fakeMediaDao, testDispatcher)

        val libraryVideo = MediaItemEntity(
            id = 1L,
            mediaStoreId = 100L,
            uri = "content://media/external/video/media/100",
            title = "Library Movie",
            displayName = "library.mp4",
            durationMs = 60_000L,
            sizeBytes = 10_000L,
            mimeType = "video/mp4",
            folderPath = "Movies"
        )
        fakeMediaDao.insertOrUpdate(libraryVideo)

        val externalUri = "content://com.otherapp.provider/files/external_clip.mp4"
        repo.savePlaybackPosition(externalUri, positionMs = 15_000L, isCompleted = false)
        repo.savePlaybackPreferences(
            uri = externalUri,
            resizeMode = "ZOOM",
            playbackSpeed = 1.25f,
            decoderStrategy = 2,
            audioDelayMs = 100L,
            subtitleDelayMs = -50L
        )

        // Direct lookup by URI retains saved playback state and preferences for external re-opens
        val direct = repo.getVideoByUri(externalUri)
        assertNotNull(direct)
        assertEquals("external_clip.mp4", direct?.title)
        assertEquals(15_000L, direct?.playbackPositionMs)
        assertEquals("ZOOM", direct?.resizeMode)
        assertEquals(1.25f, direct?.playbackSpeed)

        // Library videos list excludes external single-open rows (UX-02)
        val allVideos = repo.getAllVideos().first()
        assertEquals(1, allVideos.size)
        assertEquals("Library Movie", allVideos.single().title)

        // Folders list excludes "External"
        val folders = repo.getAllFolders().first()
        assertEquals(listOf("Movies"), folders)

        // Search excludes external single-open rows
        assertTrue(repo.searchVideos("external_clip").first().isEmpty())

        // Missing videos list excludes external single-open rows even if flagged in DAO
        fakeMediaDao.updateMissingStatusByUri(externalUri, true)
        assertTrue(repo.getMissingVideos().first().isEmpty())

        // Library statistics count only actual library items
        val stats = repo.getLibraryStatistics()
        assertEquals(1, stats.totalVideos)
        assertEquals(60_000L, stats.totalDurationMs)
        assertEquals(10_000L, stats.totalSizeBytes)
    }
}
