package org.aptura.player.ui.settings

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.data.settings.ApturaSettings
import org.aptura.player.domain.repository.LibraryStatistics
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Launch audit BUG-09: the privacy policy says every line of the report can be read before it is shared. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiagnosticReportDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        ApturaDiagnostics.clearAll()
    }

    private val report = hasText("EV_006", substring = true)

    private fun waitForReport() = composeRule.waitUntil(timeoutMillis = 10_000) {
        composeRule.onAllNodes(report).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun theWholeReportIsLaidOut_alsoAfterTheScreenIsRecreated() {
        repeat(60) { ApturaDiagnostics.logEvent(code = EventCode.EV_006, payload = mapOf("line" to "$it")) }
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            SettingsScreen(
                settings = ApturaSettings(),
                libraryStats = LibraryStatistics(0, 0L, 0L),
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
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Share diagnostic report"))
        composeRule.onNodeWithText("Share diagnostic report").performClick()

        waitForReport()
        val height = composeRule.onNode(report).getUnclippedBoundsInRoot().height
        assertTrue("60 events need more than the old 240 dp box, got $height", height > 240.dp)

        restoration.emulateSavedInstanceStateRestore()
        waitForReport()
    }
}
