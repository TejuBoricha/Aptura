package org.aptura.player.data.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.aptura.player.domain.model.TrackLanguages
import org.aptura.player.domain.model.PictureAdjustmentState
import org.aptura.player.domain.model.PlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.aptura.player.domain.model.FolderLayout
import org.aptura.player.domain.model.LibraryDensity
import org.aptura.player.domain.model.LibraryDetail
import org.aptura.player.domain.model.LibraryLayout
import org.aptura.player.theme.AccentColor
import org.aptura.player.theme.ThemeMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApturaSettingsRepositoryTest {

    private lateinit var context: Context
    private lateinit var repository: ApturaSettingsRepository

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        repository = ApturaSettingsRepository(context)
        repository.resetForTesting()
    }

    @Test
    fun defaultSettings_haveExpectedValues() = runTest {
        repository.settingsFlow.test {
            val initial = awaitItem()
            assertEquals(1.0f, initial.defaultPlaybackSpeed)
            assertEquals(0, initial.defaultResizeMode)
            assertEquals(10, initial.seekDeltaSeconds)
            assertFalse(initial.backgroundAudioEnabled)
            assertFalse(initial.onboardingCompleted)
            assertEquals(0, initial.lastSeenGuideVersion)
            assertEquals(ThemeMode.SYSTEM, initial.themeMode)
            assertEquals(AccentColor.CYAN, initial.accentColor)
            assertEquals(10, initial.autoAdvanceCountdownSeconds)
            assertEquals(18, initial.subtitleFontSizeSp)
            assertEquals("#FFFFFF", initial.subtitleTextColorHex)
            assertFalse(initial.subtitleBackgroundEnabled)
            assertEquals(0, initial.defaultDecoderStrategy)
            assertFalse(initial.isSupporter)
            assertFalse(initial.isPrivateMode)
            assertFalse(initial.swapSwipeGestures)
            assertTrue(initial.volumeGestureEnabled)
            assertTrue(initial.brightnessGestureEnabled)
            assertTrue(initial.swipeToSeekEnabled)
            assertTrue(initial.doubleTapToSeekEnabled)
            assertTrue(initial.holdFor2xSpeedEnabled)
            assertTrue(initial.matchVideoOrientation)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun updateSettings_persistsAndEmitsUpdatedValues() = runTest {
        repository.settingsFlow.test {
            // Initial defaults
            val initial = awaitItem()
            assertEquals(1.0f, initial.defaultPlaybackSpeed)

            // Update playback speed
            repository.updateDefaultPlaybackSpeed(1.5f)
            assertEquals(1.5f, awaitItem().defaultPlaybackSpeed)

            // Update resize mode
            repository.updateDefaultResizeMode(2)
            assertEquals(2, awaitItem().defaultResizeMode)

            // Update seek delta
            repository.updateSeekDeltaSeconds(15)
            assertEquals(15, awaitItem().seekDeltaSeconds)

            // Update background audio
            repository.updateBackgroundAudioEnabled(true)
            assertTrue(awaitItem().backgroundAudioEnabled)
            repository.updateBackgroundAudioEnabled(false)
            assertFalse(awaitItem().backgroundAudioEnabled)

            // Update onboarding completed
            repository.setOnboardingCompleted(true)
            assertTrue(awaitItem().onboardingCompleted)

            // Record the guide version and appearance
            repository.setLastSeenGuideVersion(7)
            assertEquals(7, awaitItem().lastSeenGuideVersion)

            repository.updateThemeMode(ThemeMode.LIGHT)
            assertEquals(ThemeMode.LIGHT, awaitItem().themeMode)

            repository.updateAccentColor(AccentColor.VIOLET)
            assertEquals(AccentColor.VIOLET, awaitItem().accentColor)

            // Update auto-advance countdown
            repository.updateAutoAdvanceCountdown(5)
            assertEquals(5, awaitItem().autoAdvanceCountdownSeconds)

            // Update subtitle preferences
            repository.updateSubtitleFontSize(22)
            assertEquals(22, awaitItem().subtitleFontSizeSp)

            repository.updateSubtitleTextColor("#FFEB3B")
            assertEquals("#FFEB3B", awaitItem().subtitleTextColorHex)

            repository.updateSubtitleBackground(true)
            assertTrue(awaitItem().subtitleBackgroundEnabled)

            repository.updateSubtitleUseSystemStyle(false)
            assertFalse(awaitItem().subtitleUseSystemStyle)

            repository.updateSubtitleUseSystemStyle(true)
            assertTrue(awaitItem().subtitleUseSystemStyle)

            repository.updateSubtitleEncoding("windows-1256")
            assertEquals("windows-1256", awaitItem().subtitleEncoding)

            repository.updateSubtitleEncoding(null)
            assertNull(awaitItem().subtitleEncoding)

            // Update decoder strategy
            repository.updateDefaultDecoderStrategy(1)
            assertEquals(1, awaitItem().defaultDecoderStrategy)

            // Update default audio delay
            repository.updateDefaultAudioDelayMs(-200L)
            assertEquals(-200L, awaitItem().defaultAudioDelayMs)

            // Add and remove SAF folders
            val sampleFolder = "content://com.android.externalstorage.documents/tree/primary%3AMovies"
            repository.addSafFolder(sampleFolder)
            val withFolder = awaitItem()
            assertTrue(withFolder.persistedSafFolders.contains(sampleFolder))

            repository.removeSafFolder(sampleFolder)
            val withoutFolder = awaitItem()
            assertFalse(withoutFolder.persistedSafFolders.contains(sampleFolder))

            repository.updateSupporter(true)
            assertTrue(awaitItem().isSupporter)

            repository.updateSwapSwipeGestures(true)
            assertTrue(awaitItem().swapSwipeGestures)

            repository.updateVolumeGestureEnabled(false)
            assertFalse(awaitItem().volumeGestureEnabled)

            repository.updateBrightnessGestureEnabled(false)
            assertFalse(awaitItem().brightnessGestureEnabled)

            repository.updateSwipeToSeekEnabled(false)
            assertFalse(awaitItem().swipeToSeekEnabled)

            repository.updateDoubleTapToSeekEnabled(false)
            assertFalse(awaitItem().doubleTapToSeekEnabled)

            repository.updateHoldFor2xSpeedEnabled(false)
            assertFalse(awaitItem().holdFor2xSpeedEnabled)

            repository.updateMatchVideoOrientation(false)
            assertFalse(awaitItem().matchVideoOrientation)

            repository.updateTrueBlack(true)
            assertTrue(awaitItem().trueBlack)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun resetPlaybackDefaults_restoresFactoryProfile() = runTest {
        repository.updateDefaultPlaybackSpeed(1.75f)
        repository.updateDefaultResizeMode(3)
        repository.updateSeekDeltaSeconds(30)
        repository.updateBackgroundAudioEnabled(true)
        repository.updateAutoAdvanceCountdown(0)
        repository.updateDefaultDecoderStrategy(2)
        repository.updateDefaultAudioDelayMs(150L)
        repository.updateSwapSwipeGestures(true)
        repository.updateVolumeGestureEnabled(false)
        repository.updateBrightnessGestureEnabled(false)
        repository.updateSwipeToSeekEnabled(false)
        repository.updateDoubleTapToSeekEnabled(false)
        repository.updateHoldFor2xSpeedEnabled(false)
        repository.updateMatchVideoOrientation(false)

        repository.resetPlaybackDefaults()

        val reset = repository.settingsFlow.first()
        assertEquals(1.0f, reset.defaultPlaybackSpeed)
        assertEquals(0, reset.defaultResizeMode)
        assertEquals(10, reset.seekDeltaSeconds)
        assertFalse(reset.backgroundAudioEnabled)
        assertEquals(10, reset.autoAdvanceCountdownSeconds)
        assertEquals(0, reset.defaultDecoderStrategy)
        assertEquals(0L, reset.defaultAudioDelayMs)
        assertFalse(reset.swapSwipeGestures)
        assertTrue(reset.volumeGestureEnabled)
        assertTrue(reset.brightnessGestureEnabled)
        assertTrue(reset.swipeToSeekEnabled)
        assertTrue(reset.doubleTapToSeekEnabled)
        assertTrue(reset.holdFor2xSpeedEnabled)
        assertTrue(reset.matchVideoOrientation)
    }

    @Test
    fun chosenLanguages_belongToTheirFolder_andTheOldestAreForgotten() = runTest {
        val anime = TrackLanguages(audio = "ja", subtitles = "en")
        repository.rememberTrackLanguages("/Anime", anime)
        assertEquals(anime, ApturaSettingsRepository(context).trackLanguages("/Anime"))
        assertEquals(TrackLanguages(), repository.trackLanguages("/Movies"))

        repeat(MAX_FOLDER_LANGUAGES) { repository.rememberTrackLanguages("/Folder $it", TrackLanguages(audio = "hi")) }
        assertEquals("the oldest makes room", TrackLanguages(), repository.trackLanguages("/Anime"))
        assertEquals("hi", repository.trackLanguages("/Folder 0").audio)

        repository.rememberTrackLanguages("/Folder 0", TrackLanguages())
        assertEquals(TrackLanguages(), repository.trackLanguages("/Folder 0"))
    }

    /** Launch audit ADD-05. */
    @Test
    fun pictureAdjustments_belongToTheirVideo_withoutNightMode_andTheOldestAreForgotten() = runTest {
        val sideways = PictureAdjustmentState(contrast = 1.1f, saturation = 0.85f, rotationDegrees = 90, isMirrored = true)
        repository.rememberPictureAdjustment("content://media/1", sideways.copy(isNightModeEnabled = true))
        assertEquals(sideways, ApturaSettingsRepository(context).pictureAdjustment("content://media/1"))
        assertEquals(PictureAdjustmentState(), repository.pictureAdjustment("content://media/2"))

        val brighter = PictureAdjustmentState(contrast = 1.2f)
        repeat(MAX_VIDEO_PICTURES) { repository.rememberPictureAdjustment("content://other/$it", brighter) }
        assertEquals("the oldest makes room", PictureAdjustmentState(), repository.pictureAdjustment("content://media/1"))
        assertEquals(brighter, repository.pictureAdjustment("content://other/0"))

        repository.rememberPictureAdjustment("content://other/0", PictureAdjustmentState())
        assertEquals("Reset forgets it", PictureAdjustmentState(), repository.pictureAdjustment("content://other/0"))
    }

    @Test
    fun playMode_isRemembered_exceptRepeatThisVideo() = runTest {
        repository.updatePlayMode(PlayMode.REPEAT_ALL)
        assertEquals(PlayMode.REPEAT_ALL, repository.settingsFlow.first().playMode)

        repository.updatePlayMode(PlayMode.REPEAT_ONE)
        assertEquals("a loop is about one video", PlayMode.REPEAT_ALL, repository.settingsFlow.first().playMode)
    }

    @Test
    fun audioEffects_surviveARestart() = runTest {
        val saved = org.aptura.player.domain.model.AudioEffectsSettings(
            enabled = true,
            preset = org.aptura.player.domain.model.EqualizerPreset.CUSTOM,
            bandLevelsMb = listOf(100, -200, 300, 0, 50),
            bassBoostPercent = 40,
            virtualizerPercent = 25,
            loudnessBoostPercent = 60
        )
        repository.updateAudioEffects(saved)

        // a brand-new repository instance reads the same file, like a new process would
        val reloaded = ApturaSettingsRepository(context).load()

        assertEquals(saved, reloaded)
    }

    @Test
    fun audioEffects_defaultToOff() = runTest {
        val loaded = repository.load()

        assertFalse(loaded.enabled)
        assertTrue(loaded.bandLevelsMb.isEmpty())
        assertEquals(0, loaded.bassBoostPercent)
    }

    @Test
    fun libraryLayout_defaultsToAComfortableGridWithStandardDetails() = runTest {
        val initial = repository.settingsFlow.first()

        assertEquals(LibraryLayout.GRID, initial.libraryLayout)
        assertEquals(LibraryDensity.COMFORTABLE, initial.libraryDensity)
        assertEquals(LibraryDetail.STANDARD, initial.libraryDetail)
        assertEquals(FolderLayout.LIST, initial.folderLayout)
        assertEquals("the library chooses its own sort until the user picks one", null, initial.librarySortName)
    }

    @Test
    fun libraryLayout_survivesANewProcess() = runTest {
        repository.updateLibraryLayout(LibraryLayout.LIST)
        repository.updateLibraryDensity(LibraryDensity.LARGE)
        repository.updateLibraryDetail(LibraryDetail.DETAILED)
        repository.updateFolderLayout(FolderLayout.GRID)
        repository.updateLibrarySortName("TITLE_ASC")

        // a brand-new repository instance reads the same file, like a new process would
        val reloaded = ApturaSettingsRepository(context).settingsFlow.first()

        assertEquals(LibraryLayout.LIST, reloaded.libraryLayout)
        assertEquals(LibraryDensity.LARGE, reloaded.libraryDensity)
        assertEquals(LibraryDetail.DETAILED, reloaded.libraryDetail)
        assertEquals(FolderLayout.GRID, reloaded.folderLayout)
        assertEquals("TITLE_ASC", reloaded.librarySortName)
    }

    @Test
    fun clearingTheSort_returnsToTheLibrarysOwnChoice() = runTest {
        repository.updateLibrarySortName("SIZE_DESC")
        repository.updateLibrarySortName(null)

        assertEquals(null, repository.settingsFlow.first().librarySortName)
    }

    @Test
    fun anUnknownStoredLayout_fallsBackToTheDefault_insteadOfCrashing() = runTest {
        // A name from a newer build, or a damaged file, must not take the library down.
        repository.writeRawForTesting("library_layout", "MOSAIC")

        assertEquals(LibraryLayout.GRID, repository.settingsFlow.first().libraryLayout)
    }

    @Test
    fun corruptionReset_surfacesFlagAndAcknowledgePersistsRecoveredFolders() = runTest {
        assertFalse(repository.settingsFlow.first().wasResetByCorruption)

        repository.setResetByCorruptionForTesting(true)
        val resetSettings = repository.settingsFlow.first()
        assertTrue(resetSettings.wasResetByCorruption)

        val recovered = setOf("content://com.android.externalstorage.documents/tree/primary%3ARecovered")
        repository.acknowledgeSettingsReset(recoveredFolders = recovered)

        val acknowledged = repository.settingsFlow.first()
        assertFalse(acknowledged.wasResetByCorruption)
        assertEquals(recovered, acknowledged.persistedSafFolders)
    }

    @Test
    fun recoverPersistedSafFolders_handlesEmptyOrPermissionQueriesGracefully() {
        val recovered = recoverPersistedSafFolders(context)
        assertTrue(recovered.isEmpty())
        val fallback = fallbackPreferencesOnIoError(context)
        assertTrue(fallback.asMap().isEmpty())
    }

    @Test
    fun updatePrivateMode_persistsCorrectly() = runTest {
        assertFalse(repository.settingsFlow.first().isPrivateMode)
        repository.updatePrivateMode(true)
        assertTrue(repository.settingsFlow.first().isPrivateMode)
        repository.updatePrivateMode(false)
        assertFalse(repository.settingsFlow.first().isPrivateMode)
    }
}
