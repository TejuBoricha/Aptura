package org.aptura.player.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import java.io.File
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.domain.repository.LibraryStatistics
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Settings has about 40 rows: a person can type what they want instead of scrolling (launch audit IMP-10). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class SettingsSearchTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun show() {
        composeRule.setContent {
            ApturaTheme {
                SettingsScreen(
                    settings = ApturaSettings(),
                    libraryStats = LibraryStatistics(),
                    onBackClick = {},
                    onUpdateSpeed = {},
                    onUpdateResizeMode = {},
                    onUpdateSeekDelta = {},
                    onUpdateBackgroundAudio = {},
                    onUpdateAutoAdvanceCountdown = {},
                    onRescanClick = {},
                    onReplayOnboardingClick = {}
                )
            }
        }
    }

    private fun titles(query: String) = searchSettings(query, SettingsEntries).map { it.title }

    @Test
    fun aRowIsFoundByItsTitle_andByWhatPeopleCallIt() {
        assertEquals("Default speed", titles("speed").first())
        assertTrue("Default audio sync" in titles("bluetooth"))
        assertTrue("Extra folders" in titles("SD card"))
        assertTrue("Help & feedback" in titles("support"))
        assertEquals("Network drives, casting and TV", titles("chromecast").first())
        assertEquals(emptyList<String>(), titles("zebra"))
        assertEquals(emptyList<String>(), titles("  "))
    }

    /** The search reads the words of the language on the screen (launch audit IMP-01). */
    @Test
    @Config(qualifiers = "de-w411dp-h891dp-xhdpi")
    fun aRowIsFoundInTheLanguageOfTheScreen() {
        assertEquals("Standardgeschwindigkeit", titles("geschwindigkeit").first())
        assertEquals(emptyList<String>(), titles("zebra"))
    }

    /** A row added to the screen without a line in the index could never be found. */
    @Test
    fun everyRowOnTheScreenIsInTheIndex() {
        val sections = listOf("Playback", "Library", "About").joinToString("\n") {
            val path = "src/main/java/org/aptura/player/ui/settings/Settings${it}Sections.kt"
            listOf(path, "app/$path").map(::File).first { file -> file.isFile }.readText()
        }
        val onScreen = Regex("""\btitle = stringResource\(R\.string\.(\w+)\)""").findAll(sections)
            .map { text(it.groupValues[1]) }.toSet() + "Default speed"
        assertTrue("the source was not read", onScreen.size > 30)
        assertEquals(onScreen, SettingsEntries.map { it.title }.toSet())
    }

    private fun text(name: String): String {
        val resources = RuntimeEnvironment.getApplication().resources
        return resources.getString(resources.getIdentifier(name, "string", "org.aptura.player"))
    }

    @Test
    fun aResultLeadsToItsRow_belowTheTitleBar() {
        show()
        composeRule.onNodeWithContentDescription("Search settings").performClick()
        composeRule.onNodeWithContentDescription("Search settings").performTextInput("github")
        composeRule.onNodeWithText("Source code").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Source code").assertIsDisplayed()
        assertTrue(composeRule.onNodeWithText("Source code").getUnclippedBoundsInRoot().top >= SETTINGS_TOP_BAR_HEIGHT_DP.dp)
    }

    /** Launch audit ADD-07: the answer to "can it play from my NAS" is in the app, with the way around it. */
    @Test
    fun whatIsLeftOut_isExplained() {
        show()
        composeRule.onNodeWithContentDescription("Search settings").performClick()
        composeRule.onNodeWithContentDescription("Search settings").performTextInput("nas")
        composeRule.onNodeWithText("Network drives, casting and TV").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Network drives, casting and TV").performClick()

        composeRule.onNodeWithText(NOT_INCLUDED_TEXT).assertIsDisplayed()
    }

    @Test
    fun aSearchWithoutAMatchSaysSo() {
        show()
        composeRule.onNodeWithContentDescription("Search settings").performClick()
        composeRule.onNodeWithContentDescription("Search settings").performTextInput("zebra")
        composeRule.onNodeWithText("No setting matches \"zebra\"").assertIsDisplayed()
        // Someone who looks for subtitles here is told where they are.
        composeRule.onNodeWithText("sleep timer are in the player", substring = true).assertIsDisplayed()
    }
}
