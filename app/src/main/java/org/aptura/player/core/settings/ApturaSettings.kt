package org.aptura.player.core.settings

import androidx.compose.runtime.Immutable
import org.aptura.player.domain.model.AudioEffectsSettings
import org.aptura.player.domain.model.DecoderStrategy
import org.aptura.player.domain.model.FolderLayout
import org.aptura.player.domain.model.LibraryDensity
import org.aptura.player.domain.model.LibraryDetail
import org.aptura.player.domain.model.LibraryLayout
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.theme.AccentColor
import org.aptura.player.theme.ThemeMode

/** Everything a person can choose in Settings, plus what the app remembers for them. */
@Immutable
data class ApturaSettings(
    val defaultPlaybackSpeed: Float = 1.0f,
    val defaultResizeMode: Int = 0,
    val seekDeltaSeconds: Int = DEFAULT_SEEK_DELTA_SECONDS,
    val backgroundAudioEnabled: Boolean = false,
    val onboardingCompleted: Boolean = false,
    /** The app version whose welcome guide was last completed. A mismatch means the guide is shown again. */
    val lastSeenGuideVersion: Int = 0,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentColor: AccentColor = AccentColor.CYAN,
    /** A pure black page behind the library and settings while the theme is dark (launch audit ADD-08). */
    val trueBlack: Boolean = false,
    val autoAdvanceCountdownSeconds: Int = 10,
    val subtitleFontSizeSp: Int = 18,
    val subtitleTextColorHex: String = "#FFFFFF",
    val subtitleBackgroundEnabled: Boolean = false,
    /** Opacity of the subtitle backdrop box when [subtitleBackgroundEnabled] is true (25..100%) (FEAT-08). */
    val subtitleBackgroundOpacityPercent: Int = DEFAULT_SUBTITLE_BACKGROUND_OPACITY_PERCENT,
    /** Vertical offset of subtitles from the bottom edge of the video frame (2..25%) (FEAT-08). */
    val subtitleBottomOffsetPercent: Int = DEFAULT_SUBTITLE_BOTTOM_OFFSET_PERCENT,
    /** When enabled, follows system caption styles and font scale set in Android accessibility settings (audit A11Y-05). */
    val subtitleUseSystemStyle: Boolean = true,
    /** Override character encoding for subtitle files, or null for auto-detect (PROD-G12). */
    val subtitleEncoding: String? = null,
    val defaultDecoderStrategy: Int = DecoderStrategy.AUTO,
    /** Global audio sync offset applied to videos without a per-video override (ISSUE-012). */
    val defaultAudioDelayMs: Long = 0L,
    val persistedSafFolders: Set<String> = emptySet(),
    /** Set to true when settings were recovered to defaults from a corrupted file (DATA-07). */
    val wasResetByCorruption: Boolean = false,
    val audioEffects: AudioEffectsSettings = AudioEffectsSettings(),
    val isSupporter: Boolean = false,
    val libraryLayout: LibraryLayout = LibraryLayout.GRID,
    val libraryDensity: LibraryDensity = LibraryDensity.COMFORTABLE,
    val libraryDetail: LibraryDetail = LibraryDetail.STANDARD,
    val folderLayout: FolderLayout = FolderLayout.LIST,
    /** The name of the sort the user picked in the library, or null to let the library choose by folder. */
    val librarySortName: String? = null,
    /** When enabled, sets FLAG_SECURE on the window to block screenshots and mask recents previews (audit SEC-11). */
    val isPrivateMode: Boolean = false,
    /** Swaps the vertical edge drag controls: volume on left and brightness on right (FEAT-06, FR-CTRL-005). */
    val swapSwipeGestures: Boolean = false,
    /** Enables vertical edge swipe on the volume side to adjust media stream volume (FR-CTRL-005). */
    val volumeGestureEnabled: Boolean = true,
    /** Enables vertical edge swipe on the brightness side to adjust screen brightness (FR-CTRL-005). */
    val brightnessGestureEnabled: Boolean = true,
    /** Enables full-screen horizontal drag to scrub through media position (FR-CTRL-005). */
    val swipeToSeekEnabled: Boolean = true,
    /** Enables double-tap on screen edges to skip backward or forward (FR-CTRL-005, FR-CTRL-002). */
    val doubleTapToSeekEnabled: Boolean = true,
    /** Enables press-and-hold during playback to temporarily accelerate to 2x speed (FR-CTRL-005). */
    val holdFor2xSpeedEnabled: Boolean = true,
    /** Requires pressing and holding the Unlock pill to exit Lock Mode, preventing accidental toddler/palm unlocks (FEAT-11). */
    val holdToUnlockEnabled: Boolean = true,
    /** When true, automatically orients the player window to match the video aspect ratio (FEAT-06, FR-CTRL-008). */
    val matchVideoOrientation: Boolean = true,
    /** When true, trims silent pauses and dead air during playback (FEAT-14). */
    val skipSilenceEnabled: Boolean = false,
    /** The order the player starts with: the last one chosen, except "repeat this video" (launch audit ADD-05). */
    val playMode: PlayMode = PlayMode.NORMAL
) {
    companion object {
        const val DEFAULT_SEEK_DELTA_SECONDS = 10
        const val DEFAULT_SUBTITLE_BOTTOM_OFFSET_PERCENT = 9
        const val DEFAULT_SUBTITLE_BACKGROUND_OPACITY_PERCENT = 70
    }
}
