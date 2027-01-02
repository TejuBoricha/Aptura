package org.aptura.player.ui.settings

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import org.aptura.player.R
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.domain.repository.LibraryStatistics
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The large Settings title is one word in every language of the app, so it has to stay on one line. In Arabic and Hindi
 * it broke inside the word, with most of the screen's width still free: Android measured the word a little narrower than
 * it draws it, and the title was given just that width.
 *
 * The text engine of these tests measures both scripts right, so the break itself shows only on a phone. What is checked
 * here as well is what prevents it: the title has the whole width, not the width measured for its word.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class SettingsTitleLanguagesTest(private val language: String, private val fontScale: Float) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} at {1}")
        fun cases(): List<Array<Any>> = listOf("en", "ar", "de", "es", "fr", "hi", "pt-rBR").flatMap { language ->
            listOf(arrayOf<Any>(language, 1f), arrayOf<Any>(language, 2f))
        }
    }

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun theTitleStaysOnOneLine_withTheWholeWidthToItself() {
        RuntimeEnvironment.setQualifiers("+$language")
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                ApturaTheme {
                    SettingsScreen(
                        settings = ApturaSettings(),
                        libraryStats = LibraryStatistics(totalVideos = 8, totalDurationMs = 33_802_000, totalSizeBytes = 14_400_000_000),
                        onBackClick = {}, onUpdateSpeed = {}, onUpdateResizeMode = {}, onUpdateSeekDelta = {},
                        onUpdateBackgroundAudio = {}, onUpdateAutoAdvanceCountdown = {}, onRescanClick = {},
                        onReplayOnboardingClick = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val title = ApplicationProvider.getApplicationContext<Context>().getString(R.string.common_settings)
        val layouts = mutableListOf<TextLayoutResult>()
        val node = composeRule.onNode(hasText(title).and(isHeading()), useUnmergedTree = true).fetchSemanticsNode()
        val read = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) ?: false
        assertTrue("the title's text layout could not be read", read && layouts.isNotEmpty())
        val layout = layouts.single()
        assertEquals("\"$title\" is broken over several lines", 1, layout.lineCount)
        val available = layout.layoutInput.constraints.maxWidth
        assertEquals("\"$title\" has only the width measured for it", available, layout.size.width)
    }
}
