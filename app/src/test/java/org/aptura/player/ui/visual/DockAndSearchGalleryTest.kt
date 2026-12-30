package org.aptura.player.ui.visual

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.aptura.player.R
import org.aptura.player.core.media.MediaTransferProgress
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.domain.repository.LibraryStatistics
import org.aptura.player.theme.ThemeMode
import org.aptura.player.ui.library.LibraryDock
import org.aptura.player.ui.library.MediaLibraryScreen
import org.aptura.player.ui.library.NowPlaying
import org.aptura.player.ui.library.NowPlayingActions
import org.aptura.player.ui.library.TransferStatus
import org.aptura.player.ui.settings.SettingsScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The bars at the bottom of the library and the search in Settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class DockAndSearchGalleryTest : GalleryBase() {

    private val actions = NowPlayingActions(onOpen = {}, onTogglePlay = {}, onClose = {})
    private val paused = NowPlaying("content://media/1", "Harbour Lights", isPlaying = false, isAudioOnly = false)

    private fun library(mode: ThemeMode, nowPlaying: NowPlaying = paused) = themed(mode) {
        MediaLibraryScreen(
            uiState = librarySuccess(),
            onVideoClick = { _, _ -> },
            onSearchQueryChanged = {},
            onFolderSelected = {},
            onSortOrderChanged = {},
            onRefresh = {},
            nowPlaying = nowPlaying,
            nowPlayingProgress = { 0.4f },
            nowPlayingActions = actions
        )
    }

    @Test fun nowPlayingLight() { library(ThemeMode.LIGHT); shoot("dock_now_playing_light") }
    @Test fun nowPlayingDark() {
        library(ThemeMode.DARK, paused.copy(isPlaying = true, isAudioOnly = true))
        shoot("dock_sound_only_dark")
    }

    @Config(fontScale = 2.0f)
    @Test fun nowPlayingFont200() { library(ThemeMode.LIGHT); shoot("dock_now_playing_font200") }

    @Config(qualifiers = "w891dp-h411dp-xhdpi")
    @Test fun nowPlayingLandscape() { library(ThemeMode.LIGHT); shoot("dock_now_playing_landscape") }

    @Config(qualifiers = "w740dp-h360dp-xhdpi")
    @Test fun nowPlayingSmallLandscape() { library(ThemeMode.DARK); shoot("dock_now_playing_small_landscape") }

    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    @Test fun nowPlayingTablet() { library(ThemeMode.DARK); shoot("dock_now_playing_tablet") }

    private fun bothBars(mode: ThemeMode) = themed(mode) {
        LibraryDock(
            transfer = TransferStatus(
                progress = MediaTransferProgress(1, 3, 250L, 1_000L, "A rather long file name of a holiday video 2026-08-14.mkv"),
                isMove = false,
                isCancelling = false
            ),
            onOpenTransfer = {},
            nowPlaying = paused,
            nowPlayingProgress = { 0.4f },
            nowPlayingActions = actions
        )
    }

    @Test fun bothBarsLight() { bothBars(ThemeMode.LIGHT); shoot("dock_both_light") }
    @Test fun bothBarsDark() { bothBars(ThemeMode.DARK); shoot("dock_both_dark") }

    @Config(fontScale = 2.0f)
    @Test fun bothBarsFont200() { bothBars(ThemeMode.LIGHT); shoot("dock_both_font200") }

    private fun search(mode: ThemeMode, query: String) {
        themed(mode) {
            SettingsScreen(
                settings = ApturaSettings(themeMode = mode),
                libraryStats = LibraryStatistics(),
                onBackClick = {}, onUpdateSpeed = {}, onUpdateResizeMode = {}, onUpdateSeekDelta = {},
                onUpdateBackgroundAudio = {}, onUpdateAutoAdvanceCountdown = {}, onRescanClick = {},
                onReplayOnboardingClick = {}
            )
        }
        composeRule.onNodeWithContentDescription(text(R.string.settings_search_settings)).performClick()
        settle()
        if (query.isNotEmpty()) composeRule.onNodeWithContentDescription(text(R.string.settings_search_settings)).performTextInput(query)
        settle()
    }

    @Test fun searchOpen() { search(ThemeMode.LIGHT, ""); shoot("settings_search_open") }
    @Test fun searchResultsLight() { search(ThemeMode.LIGHT, inEnglish("gesture") ?: text(R.string.common_playback)); shoot("settings_search_results_light") }
    @Test fun searchResultsDark() { search(ThemeMode.DARK, inEnglish("sound") ?: text(R.string.common_playback)); shoot("settings_search_results_dark") }
    @Test fun searchNothing() { search(ThemeMode.LIGHT, "subtitle"); shoot("settings_search_nothing") }

    @Config(fontScale = 2.0f)
    @Test fun searchResultsFont200() { search(ThemeMode.LIGHT, inEnglish("gesture") ?: text(R.string.common_playback)); shoot("settings_search_results_font200") }

    @Test fun searchLeadsToItsRow() {
        search(ThemeMode.LIGHT, inEnglish("github") ?: text(R.string.settings_source_code).take(4))
        composeRule.onNodeWithText(text(R.string.settings_source_code)).performClick()
        composeRule.waitForIdle()
        shoot("settings_search_row_found")
    }
}
