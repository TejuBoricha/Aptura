package org.aptura.player.core.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.database.BookmarkEntity
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.scanner.MediaScanWorker
import org.aptura.player.data.settings.ApturaSettings
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.aptura.player.domain.model.AudioEffectsSettings
import org.aptura.player.domain.model.EqualizerPreset
import org.aptura.player.domain.model.FolderLayout
import org.aptura.player.domain.model.LibraryDensity
import org.aptura.player.domain.model.LibraryDetail
import org.aptura.player.domain.model.LibraryLayout
import org.aptura.player.theme.AccentColor
import org.aptura.player.theme.ThemeMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.lang.reflect.Modifier

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApturaBackupCoordinatorTest {

    private lateinit var context: Context
    private lateinit var db: ApturaDatabase
    private lateinit var settingsRepo: ApturaSettingsRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ApturaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settingsRepo = ApturaSettingsRepository(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** A scan that finds these files as they are on the storage: without anything the person saved. */
    private suspend fun scanFinds(files: List<MediaItemEntity>) {
        val found = files.map {
            MediaItemEntity(
                mediaStoreId = it.mediaStoreId,
                uri = it.uri,
                title = it.title,
                displayName = it.displayName,
                durationMs = it.durationMs,
                sizeBytes = it.sizeBytes,
                mimeType = it.mimeType
            )
        }
        MediaScanWorker.persistScan(db, found, db.mediaItemDao().getAllVideosRaw(), hasStorage = true)
    }

    @Test
    fun defaultBackupFileName_followsExpectedPattern() {
        val fileName = ApturaBackupCoordinator.defaultBackupFileName()
        assertTrue(fileName.startsWith("aptura-backup-"))
        assertTrue(fileName.endsWith(".json"))
    }

    @Test
    fun createBackupJson_serializesSettingsMediaAndBookmarks() = runBlocking {
        val settings = ApturaSettings(
            themeMode = ThemeMode.DARK,
            accentColor = AccentColor.BLUE,
            defaultPlaybackSpeed = 1.5f,
            seekDeltaSeconds = 15
        )
        val mediaItems = listOf(
            MediaItemEntity(
                mediaStoreId = 1L,
                uri = "content://media/external/video/media/1",
                displayName = "Episode1.mp4",
                title = "Episode 1",
                durationMs = 60000L,
                sizeBytes = 1000L,
                mimeType = "video/mp4",
                playbackPositionMs = 45000L,
                isCompleted = false,
                lastPlayedTimestamp = 1000L
            ),
            MediaItemEntity(
                mediaStoreId = 2L,
                uri = "content://media/external/video/media/2",
                displayName = "Untouched.mp4",
                title = "Untouched",
                durationMs = 60000L,
                sizeBytes = 1000L,
                mimeType = "video/mp4",
                playbackPositionMs = 0L,
                isCompleted = false
            )
        )
        val bookmarks = listOf(
            BookmarkEntity(
                mediaUri = "content://media/external/video/media/1",
                timestampMs = 30000L,
                note = "Important scene",
                createdAtSec = 500L
            )
        )

        val jsonString = ApturaBackupCoordinator.createBackupJson(settings, mediaItems, bookmarks)
        val json = JSONObject(jsonString)

        assertEquals("aptura_backup", json.getString("format"))
        assertEquals(2, json.getInt("version"))

        val settingsObj = json.getJSONObject("settings")
        assertEquals("DARK", settingsObj.getString("themeMode"))
        assertEquals("BLUE", settingsObj.getString("accentColor"))
        assertEquals(1.5, settingsObj.getDouble("defaultPlaybackSpeed"), 0.01)

        val itemsArray = json.getJSONArray("mediaItems")
        assertEquals(1, itemsArray.length()) // Untouched item without user state is filtered out
        val item0 = itemsArray.getJSONObject(0)
        assertEquals("content://media/external/video/media/1", item0.getString("uri"))
        assertEquals(45000L, item0.getLong("playbackPositionMs"))
        assertEquals(1000L, item0.getLong("sizeBytes"))
        assertEquals(60000L, item0.getLong("durationMs"))

        val bookmarksArray = json.getJSONArray("bookmarks")
        assertEquals(1, bookmarksArray.length())
        val bm0 = bookmarksArray.getJSONObject(0)
        assertEquals("Important scene", bm0.getString("note"))
    }

    @Test
    fun exportAndRestore_restoresSettingsAndDatabaseState() = runBlocking {
        val settings = ApturaSettings(
            themeMode = ThemeMode.LIGHT,
            accentColor = AccentColor.CYAN,
            defaultPlaybackSpeed = 1.25f,
            seekDeltaSeconds = 20,
            swapSwipeGestures = true,
            volumeGestureEnabled = false,
            brightnessGestureEnabled = false,
            swipeToSeekEnabled = false,
            doubleTapToSeekEnabled = false,
            holdFor2xSpeedEnabled = false,
            holdToUnlockEnabled = false,
            matchVideoOrientation = false,
            skipSilenceEnabled = true,
            subtitleBottomOffsetPercent = 18,
            subtitleBackgroundOpacityPercent = 85
        )
        val media = listOf(
            MediaItemEntity(
                mediaStoreId = 1L,
                uri = "content://media/test/1",
                displayName = "Video1.mp4",
                title = "Video 1",
                durationMs = 120000L,
                sizeBytes = 2000L,
                mimeType = "video/mp4",
                playbackPositionMs = 99000L,
                isCompleted = true,
                playbackSpeed = 1.25f,
                customTitle = "My Custom Title",
                isFavorite = true
            )
        )
        val bookmarks = listOf(
            BookmarkEntity(
                mediaUri = "content://media/test/1",
                timestampMs = 15000L,
                note = "Test Bookmark",
                createdAtSec = 1234L
            )
        )

        val out = ByteArrayOutputStream()
        ApturaBackupCoordinator.exportToStream(out, settings, media, bookmarks)

        val input = ByteArrayInputStream(out.toByteArray())
        val summary = ApturaBackupCoordinator.restoreFromStream(input, settingsRepo, db)

        assertEquals(1, summary.videosRestored)
        assertEquals(1, summary.bookmarksRestored)
        assertTrue(summary.settingsRestored)

        assertEquals("the library is empty, so its file is still to be found", 1, summary.videosWaiting)

        // Verify DB media item restored once a scan finds the file
        scanFinds(media)
        val restoredVideo = db.mediaItemDao().getVideoByUri("content://media/test/1")
        assertNotNull(restoredVideo)
        assertEquals(99000L, restoredVideo!!.playbackPositionMs)
        assertTrue(restoredVideo.isCompleted)
        assertEquals("My Custom Title", restoredVideo.customTitle)
        assertTrue(restoredVideo.isFavorite)

        // Verify DB bookmark restored
        val restoredBookmarks = db.bookmarkDao().getAllBookmarksRaw()
        assertEquals(1, restoredBookmarks.size)
        assertEquals("Test Bookmark", restoredBookmarks[0].note)
        assertEquals(15000L, restoredBookmarks[0].timestampMs)
        assertEquals("content://media/test/1", restoredBookmarks[0].mediaUri)

        // Verify settings restored
        val restoredSettings = settingsRepo.settingsFlow.first()
        assertTrue(restoredSettings.swapSwipeGestures)
        assertFalse(restoredSettings.volumeGestureEnabled)
        assertFalse(restoredSettings.brightnessGestureEnabled)
        assertFalse(restoredSettings.swipeToSeekEnabled)
        assertFalse(restoredSettings.doubleTapToSeekEnabled)
        assertFalse(restoredSettings.holdFor2xSpeedEnabled)
        assertFalse(restoredSettings.holdToUnlockEnabled)
        assertFalse(restoredSettings.matchVideoOrientation)
        assertTrue(restoredSettings.skipSilenceEnabled)
        assertEquals(18, restoredSettings.subtitleBottomOffsetPercent)
        assertEquals(85, restoredSettings.subtitleBackgroundOpacityPercent)
    }

    @Test
    fun exportAndRestore_preservesExplicitOnePointZeroSpeedAndFitResizeOverrides() = runBlocking {
        val settings = ApturaSettings(defaultPlaybackSpeed = 1.5f, defaultResizeMode = 2)
        val media = listOf(
            MediaItemEntity(
                mediaStoreId = 10L,
                uri = "content://media/test/explicit_defaults",
                displayName = "MusicVideo.mp4",
                title = "Music Video",
                durationMs = 180000L,
                sizeBytes = 5000L,
                mimeType = "video/mp4",
                resizeMode = "FIT",
                resizeModeOverridden = true,
                playbackSpeed = 1.0f,
                speedOverridden = true,
                decoderStrategy = 0,
                decoderOverridden = true
            )
        )

        val out = ByteArrayOutputStream()
        ApturaBackupCoordinator.exportToStream(out, settings, media, emptyList())

        val summary = ApturaBackupCoordinator.restoreFromStream(
            ByteArrayInputStream(out.toByteArray()),
            settingsRepo,
            db
        )
        assertEquals(1, summary.videosRestored)

        scanFinds(media)
        val restored = db.mediaItemDao().getVideoByUri("content://media/test/explicit_defaults")
        assertNotNull(restored)
        assertEquals("FIT", restored!!.resizeMode)
        assertTrue(restored.resizeModeOverridden)
        assertEquals(1.0f, restored.playbackSpeed, 0.001f)
        assertTrue(restored.speedOverridden)
        assertEquals(0, restored.decoderStrategy)
        assertTrue(restored.decoderOverridden)
    }

    @Test(expected = IllegalArgumentException::class)
    fun restoreFromStream_rejectsInvalidFormat() = runBlocking {
        val invalidJson = JSONObject().apply {
            put("format", "unknown_format")
            put("version", 1)
        }.toString()

        val input = ByteArrayInputStream(invalidJson.toByteArray())
        ApturaBackupCoordinator.restoreFromStream(input, settingsRepo, db)
        Unit
    }

    /**
     * Launch audit BUG-11. Every setting here differs from its default, and the check on the fields fails when a new
     * setting is added: put it in the backup, or name it as one that stays on the phone.
     */
    @Test
    fun everySetting_comesBack_exceptThoseThatBelongToThePhone() = runBlocking {
        val defaults = ApturaSettings()
        val saved = ApturaSettings(
            defaultPlaybackSpeed = 1.25f,
            defaultResizeMode = 2,
            seekDeltaSeconds = 20,
            backgroundAudioEnabled = true,
            themeMode = ThemeMode.LIGHT,
            accentColor = AccentColor.BLUE,
            autoAdvanceCountdownSeconds = 5,
            subtitleFontSizeSp = 24,
            subtitleTextColorHex = "#FFFF00",
            subtitleBackgroundEnabled = true,
            subtitleBackgroundOpacityPercent = 85,
            subtitleBottomOffsetPercent = 18,
            subtitleUseSystemStyle = false,
            subtitleEncoding = "windows-1251",
            defaultDecoderStrategy = 1,
            defaultAudioDelayMs = 150L,
            audioEffects = AudioEffectsSettings(
                enabled = true,
                preset = EqualizerPreset.entries.last(),
                bandLevelsMb = listOf(300, -200, 0, 100, 500),
                bassBoostPercent = 40,
                virtualizerPercent = 30,
                loudnessBoostPercent = 20
            ),
            libraryLayout = LibraryLayout.entries.first { it != defaults.libraryLayout },
            libraryDensity = LibraryDensity.entries.first { it != defaults.libraryDensity },
            libraryDetail = LibraryDetail.entries.first { it != defaults.libraryDetail },
            folderLayout = FolderLayout.entries.first { it != defaults.folderLayout },
            librarySortName = "TITLE_ASC",
            isPrivateMode = true,
            swapSwipeGestures = true,
            volumeGestureEnabled = false,
            brightnessGestureEnabled = false,
            swipeToSeekEnabled = false,
            doubleTapToSeekEnabled = false,
            holdFor2xSpeedEnabled = false,
            holdToUnlockEnabled = false,
            matchVideoOrientation = false,
            skipSilenceEnabled = true,
            trueBlack = true,
            playMode = PlayMode.SHUFFLE
        )
        val staysOnThePhone = setOf(
            "onboardingCompleted", "lastSeenGuideVersion", "persistedSafFolders", "wasResetByCorruption", "isSupporter"
        )
        val sameAsDefault = ApturaSettings::class.java.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
            .onEach { it.isAccessible = true }
            .filter { it.get(saved) == it.get(defaults) }
            .map { it.name }
            .toSet()
        assertEquals("settings this test does not cover", staysOnThePhone, sameAsDefault)

        val before = settingsRepo.settingsFlow.first()
        val out = ByteArrayOutputStream()
        ApturaBackupCoordinator.exportToStream(out, saved, emptyList(), emptyList())
        ApturaBackupCoordinator.restoreFromStream(ByteArrayInputStream(out.toByteArray()), settingsRepo, db)

        val expected = saved.copy(
            onboardingCompleted = before.onboardingCompleted,
            lastSeenGuideVersion = before.lastSeenGuideVersion,
            persistedSafFolders = before.persistedSafFolders,
            wasResetByCorruption = before.wasResetByCorruption,
            isSupporter = before.isSupporter
        )
        assertEquals(expected, settingsRepo.settingsFlow.first())
    }

    private fun backupJson(edit: JSONObject.() -> Unit): ByteArrayInputStream =
        ByteArrayInputStream(
            JSONObject().put("format", "aptura_backup").put("version", 2).apply(edit).toString().toByteArray()
        )

    private fun assertRejected(input: InputStream) {
        val error = runCatching { runBlocking { ApturaBackupCoordinator.readBackup(input) } }.exceptionOrNull()
        assertTrue("expected InvalidBackupException, got $error", error is InvalidBackupException)
    }

    @Test
    fun readBackup_rejectsWhatItCannotUse() {
        fun oneVideo(key: String, value: Any) = backupJson {
            val video = JSONObject().put("uri", "content://media/1").put("displayName", "a.mp4").put(key, value)
            put("mediaItems", JSONArray().put(video))
        }
        assertRejected(ByteArrayInputStream(ByteArray(0)))
        assertRejected(ByteArrayInputStream("not json".toByteArray()))
        assertRejected(ByteArrayInputStream("[".repeat(200_000).toByteArray()))
        assertRejected(backupJson { put("version", 3) })
        assertRejected(backupJson { put("mediaItems", "none") })
        assertRejected(oneVideo("playbackPositionMs", -1))
        assertRejected(oneVideo("playbackPositionMs", "soon"))
        assertRejected(oneVideo("playbackSpeed", 0))
        assertRejected(backupJson { put("bookmarks", JSONArray().put(JSONObject().put("mediaUri", "content://media/1"))) })
        assertRejected(backupJson { put("settings", JSONObject().put("subtitleTextColorHex", "purple-ish")) })
    }

    @Test
    fun readBackup_stopsAtTheSizeLimit() {
        assertRejected(object : InputStream() {
            override fun read(): Int = ' '.code
        })
    }

    @Test
    fun aFileThatCannotBeOpened_isAFailureBothWays() {
        val export = runCatching {
            runBlocking { ApturaBackupCoordinator.exportToStream(null, ApturaSettings(), emptyList(), emptyList()) }
        }
        val restore = runCatching { runBlocking { ApturaBackupCoordinator.readBackup(null) } }

        assertTrue(export.exceptionOrNull() is IOException)
        assertTrue(restore.exceptionOrNull() is IOException)
    }

    @Test
    fun restore_bringsBackTheLibraryLayoutAndLimitsOddValues() = runBlocking {
        val input = backupJson {
            put("settings", JSONObject().put("libraryLayout", "LIST").put("subtitleFontSizeSp", 9_000).put("themeMode", "PLAID"))
        }

        ApturaBackupCoordinator.restoreFromStream(input, settingsRepo, db)

        val restored = settingsRepo.settingsFlow.first()
        assertEquals(LibraryLayout.LIST, restored.libraryLayout)
        assertEquals(96, restored.subtitleFontSizeSp)
    }

    @Test
    fun restore_reportsBookmarksItCannotPlace() = runBlocking {
        val input = backupJson {
            put("bookmarks", JSONArray().put(JSONObject().put("mediaUri", "content://media/1").put("timestampMs", 5)))
        }

        val summary = ApturaBackupCoordinator.restoreFromStream(input, settingsRepo, db)

        assertEquals(0, summary.bookmarksRestored)
        assertEquals(1, summary.bookmarksSkipped)
        assertEquals(0, db.bookmarkDao().getAllBookmarksRaw().size)
    }

    private val fourth = MediaItemEntity(
        mediaStoreId = 4L,
        uri = "content://media/4",
        title = "Four",
        displayName = "four.mp4",
        durationMs = 60000L,
        sizeBytes = 400L,
        mimeType = "video/mp4"
    )

    private suspend fun backUp(items: List<MediaItemEntity>, bookmarks: List<BookmarkEntity> = emptyList()) =
        ByteArrayOutputStream()
            .also { ApturaBackupCoordinator.exportToStream(it, ApturaSettings(), items, bookmarks) }
            .let { ByteArrayInputStream(it.toByteArray()) }

    @Test
    fun aBookmarkOnlyVideo_keepsTheProgressMadeSinceTheBackup() = runBlocking {
        val backup = backUp(listOf(fourth), listOf(BookmarkEntity(mediaUri = fourth.uri, timestampMs = 5L)))
        db.mediaItemDao().insertOrUpdate(fourth.copy(playbackPositionMs = 30000L))

        ApturaBackupCoordinator.restoreFromStream(backup, settingsRepo, db)

        assertEquals(30000L, db.mediaItemDao().getVideoByUri(fourth.uri)!!.playbackPositionMs)
        assertEquals(1, db.bookmarkDao().getAllBookmarksRaw().size)
    }

    @Test
    fun aRestoredVideoStillWaiting_survivesAnotherBackup() = runBlocking {
        val first = backUp(listOf(fourth.copy(playbackPositionMs = 30000L)))
        ApturaBackupCoordinator.restoreFromStream(first, settingsRepo, db)

        val second = backUp(db.mediaItemDao().getAllVideosRaw())
        ApturaBackupCoordinator.restoreFromStream(second, settingsRepo, db)
        assertEquals(1, db.mediaItemDao().getAllVideosRaw().size)

        scanFinds(listOf(fourth))
        assertEquals(30000L, db.mediaItemDao().getAllVideosRaw().single().playbackPositionMs)
    }
}
