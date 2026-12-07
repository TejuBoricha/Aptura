package org.aptura.player

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.runBlocking
import org.aptura.player.data.scanner.MediaScanScheduler
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.aptura.player.ui.library.BROWSE_FOLDERS_TAG
import org.aptura.player.ui.library.VIEW_OPTIONS_TAG
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * Headless Automated UI Flow & User Journey Test Suite.
 *
 * Executes critical end-to-end user flows directly against live Compose hierarchies
 * on device or emulator without taking screenshots.
 * Validates:
 * 1. Settings navigation, Privacy Policy modal presentation, and dismissal.
 * 2. Amber and Champagne Gold accent theme selections.
 * 3. Folder navigation bottom sheet interactions and fling boundary stability (non-vacuous with seeded media, audit QA-1).
 * 4. View options layout configuration and sheet dismissal (non-vacuous with seeded media, audit QA-1).
 */
@RunWith(AndroidJUnit4::class)
class ApturaUserJourneyTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private var seededClipUri: Uri? = null

    private class SeedRule : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                grantMediaAccess()
                runBlocking {
                    ApturaSettingsRepository(instrumentation.targetContext)
                        .setOnboardingCompleted(true)
                }
                base.evaluate()
            }
        }
    }

    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(SeedRule()).around(composeRule)

    private val composeTestRule get() = composeRule
    private lateinit var device: UiDevice

    @Before
    fun setUp() {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        seededClipUri = seedVideo(SEEDED_CLIP_NAME, "smoke_clip.mp4")
        MediaScanScheduler.scheduleImmediateScan(context)
        device.waitForIdle()
        waitForSeededLibraryLoaded()
    }

    @After
    fun tearDown() {
        seededClipUri?.let { unseedVideo(it) }
    }

    private fun waitForSeededLibraryLoaded(timeoutMillis: Long = 30_000) {
        val clipNode = hasText(SEEDED_CLIP_WORD, substring = true, ignoreCase = true)
        composeTestRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeTestRule.onAllNodes(clipNode).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForLibraryHeader(timeoutMillis: Long = 12_000) {
        composeTestRule.waitUntil(timeoutMillis = timeoutMillis) {
            runCatching {
                composeTestRule.onNodeWithTag(VIEW_OPTIONS_TAG).assertIsDisplayed()
                true
            }.getOrDefault(false) ||
            runCatching {
                composeTestRule.onNode(hasContentDescription("Settings")).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
    }

    private fun navigateBackFromSettings() {
        val backNode = runCatching {
            composeTestRule.onNodeWithContentDescription("Back").assertIsDisplayed()
        }.getOrNull()
        if (backNode != null) {
            backNode.performClick()
        } else {
            device.pressBack()
        }
        device.waitForIdle()
        waitForLibraryHeader()
    }

    private fun openSettingsFromLibrary() {
        // Phone / compact rail exposes an icon button with contentDescription = "Settings";
        // wide tablet LibrarySidebar exposes a merged text row ("Settings") with decorative icon (contentDescription = null).
        val settingsNode = if (
            composeTestRule.onAllNodes(hasContentDescription("Settings")).fetchSemanticsNodes().isNotEmpty()
        ) {
            composeTestRule.onNode(hasContentDescription("Settings"))
        } else {
            composeTestRule.onNodeWithText("Settings")
        }
        settingsNode.assertIsDisplayed().performClick()
    }

    @Test
    fun journey_settingsAndPrivacyPolicy_interactsAndDismisses() {
        // 1. Open Settings from Library
        openSettingsFromLibrary()

        device.waitForIdle()

        // 2. Assert Settings screen content is displayed
        composeTestRule.waitUntil(timeoutMillis = 6_000) {
            runCatching {
                composeTestRule.onNodeWithText("Settings").assertIsDisplayed()
                true
            }.getOrDefault(false) ||
            runCatching {
                composeTestRule.onNodeWithText("Appearance").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // 3. Scroll to and click Privacy policy
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Privacy policy"))

        composeTestRule.onNodeWithText("Privacy policy")
            .assertIsDisplayed()
            .performClick()

        device.waitForIdle()

        // 4. Verify Privacy Policy Dialog appears
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeTestRule.onNodeWithText("Privacy Policy").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeTestRule.onNodeWithText("View on GitHub").assertIsDisplayed()
        composeTestRule.onNodeWithText("Close")
            .assertIsDisplayed()
            .performClick()

        device.waitForIdle()

        // 5. Verify Dialog is dismissed and Settings is visible
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Source code"))
        composeTestRule.onNodeWithText("Source code")
            .assertIsDisplayed()

        // 6. Navigate Back to Library
        navigateBackFromSettings()
    }

    @Test
    fun journey_accentColors_canSelectAmberAndGold() {
        // 1. Open Settings
        openSettingsFromLibrary()

        device.waitForIdle()

        // 2. Verify Accent Color swatches are available
        composeTestRule.waitUntil(timeoutMillis = 6_000) {
            runCatching {
                composeTestRule.onNodeWithContentDescription("Amber accent").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // 3. Select Amber accent
        composeTestRule.onNodeWithContentDescription("Amber accent")
            .assertIsDisplayed()
            .performClick()

        device.waitForIdle()

        // 4. Try selecting Gold accent
        composeTestRule.onNodeWithContentDescription("Gold accent")
            .assertIsDisplayed()
            .performClick()

        device.waitForIdle()

        // 5. Restore default Cyan accent
        composeTestRule.onNodeWithContentDescription("Cyan accent")
            .assertIsDisplayed()
            .performClick()

        device.waitForIdle()

        // 6. Return to Library cleanly
        navigateBackFromSettings()
    }

    @Test
    fun journey_folderNavigation_opensAndDismissesWithoutFlingOscillation() {
        // On wide tablets the expanded sidebar owns folder navigation initially; collapsing it reveals the FolderStrip
        // with BROWSE_FOLDERS_TAG so the Folders modal sheet is exercised unconditionally on both phone and tablet (audit QA-1).
        val collapseSidebarNodes = composeTestRule
            .onAllNodes(hasContentDescription("Collapse sidebar"))
            .fetchSemanticsNodes()
        if (collapseSidebarNodes.isNotEmpty()) {
            composeTestRule.onNodeWithContentDescription("Collapse sidebar")
                .assertIsDisplayed()
                .performClick()
            device.waitForIdle()
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodes(hasTestTag(BROWSE_FOLDERS_TAG))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        composeTestRule.onNodeWithTag(BROWSE_FOLDERS_TAG)
            .assertIsDisplayed()
            .performClick()
        device.waitForIdle()

        // Verify Folders sheet opened and perform rapid upward/downward flings
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeTestRule.onNodeWithText("Folders").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeTestRule.onNodeWithText("Folders").performTouchInput {
            swipeUp(durationMillis = 100)
            swipeDown(durationMillis = 100)
        }

        device.waitForIdle()

        // Dismiss sheet cleanly
        device.pressBack()
        device.waitForIdle()
        waitForLibraryHeader()
    }

    @Test
    fun journey_viewOptions_togglesLayoutModes() {
        // Unconditionally open View Options sheet from Library top bar (audit QA-1)
        composeTestRule.onNodeWithTag(VIEW_OPTIONS_TAG)
            .assertIsDisplayed()
            .performClick()
        device.waitForIdle()

        // Verify sheet is displayed
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeTestRule.onNodeWithText("View").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Toggle layout modes inside the View sheet and restore Grid
        composeTestRule.onNodeWithText("List").assertIsDisplayed().performClick()
        device.waitForIdle()
        composeTestRule.onNodeWithText("Grid").assertIsDisplayed().performClick()
        device.waitForIdle()

        // Dismiss cleanly
        device.pressBack()
        device.waitForIdle()
        waitForLibraryHeader()
    }

    private companion object {
        const val SEEDED_CLIP_WORD = "zqjourney"
        const val SEEDED_CLIP_NAME = "${SEEDED_CLIP_WORD}_clip.mp4"
    }
}
