package org.aptura.player.ui.visual

import androidx.compose.ui.test.onAllNodesWithText
import org.aptura.player.R
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.domain.repository.LibraryStatistics
import org.aptura.player.theme.ThemeMode
import org.aptura.player.ui.onboarding.OnboardingScreen
import org.aptura.player.ui.settings.SettingsScreen
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings (the screen with the most text) and the welcome guide in each language, to look for labels that don't fit. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LanguageGalleryTest : GalleryBase() {

    private fun settings(language: String) {
        themed(ThemeMode.LIGHT) {
            SettingsScreen(
                settings = ApturaSettings(themeMode = ThemeMode.LIGHT),
                libraryStats = LibraryStatistics(totalVideos = 8, totalDurationMs = 33_802_000, totalSizeBytes = 14_400_000_000),
                onBackClick = {}, onUpdateSpeed = {}, onUpdateResizeMode = {}, onUpdateSeekDelta = {},
                onUpdateBackgroundAudio = {}, onUpdateAutoAdvanceCountdown = {}, onRescanClick = {},
                onReplayOnboardingClick = {}, hiddenVideoCount = 2, missingVideoCount = 1
            )
        }
        val title = RuntimeEnvironment.getApplication().getString(R.string.settings_default_aspect_ratio)
        assertTrue(title, composeRule.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty())
        shoot("language_settings_$language")
    }

    private fun guide(language: String) {
        themed(ThemeMode.DARK) {
            OnboardingScreen(
                onRequestPermissionClick = {}, onContinueWithoutPermissionClick = {}, hasStorageAccess = false, animateDemos = false
            )
        }
        shoot("language_guide_$language")
    }

    @Config(sdk = [34], qualifiers = "ar-w411dp-h5600dp-xhdpi") @Test fun settingsArabic() = settings("ar")
    @Config(sdk = [34], qualifiers = "de-w411dp-h5600dp-xhdpi") @Test fun settingsGerman() = settings("de")
    @Config(sdk = [34], qualifiers = "es-w411dp-h5600dp-xhdpi") @Test fun settingsSpanish() = settings("es")
    @Config(sdk = [34], qualifiers = "fr-w411dp-h5600dp-xhdpi") @Test fun settingsFrench() = settings("fr")
    @Config(sdk = [34], qualifiers = "hi-w411dp-h5600dp-xhdpi") @Test fun settingsHindi() = settings("hi")
    @Config(sdk = [34], qualifiers = "pt-rBR-w411dp-h5600dp-xhdpi") @Test fun settingsPortuguese() = settings("pt")

    @Config(sdk = [34], qualifiers = "ar-w360dp-h740dp-xhdpi") @Test fun guideArabic() = guide("ar")
    @Config(sdk = [34], qualifiers = "de-w360dp-h740dp-xhdpi") @Test fun guideGerman() = guide("de")
    @Config(sdk = [34], qualifiers = "hi-w360dp-h740dp-xhdpi") @Test fun guideHindi() = guide("hi")
}
