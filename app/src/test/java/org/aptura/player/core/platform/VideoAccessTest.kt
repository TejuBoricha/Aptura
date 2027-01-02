package org.aptura.player.core.platform

import android.Manifest
import android.app.Application
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import org.aptura.player.ObserveVideoAccessTransitions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Access to the videos, as the system says it is now. Reported on a phone where access was granted and the library
 * stayed empty, and where the app then asked for it again on the next start: the answer was read once, when the app
 * opened, and from the reply to the app's own dialog, so access changed anywhere else was not seen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoAccessTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun grant() = shadowOf(ApplicationProvider.getApplicationContext<Application>())
        .grantPermissions(Manifest.permission.READ_MEDIA_VIDEO)

    private fun show() {
        composeRule.setContent {
            val access by rememberVideoAccessLevel()
            Text(if (access != MediaAccessLevel.NONE) "access: allowed" else "access: not allowed")
        }
        composeRule.waitForIdle()
    }

    private fun comeBackToTheFront() {
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()
    }

    @Test
    fun withoutAccess_itSaysNotAllowed() {
        show()
        composeRule.onNodeWithText("access: not allowed").assertExists()
    }

    @Test
    fun accessGivenInTheSystemSettings_isSeenWhenTheAppComesBack() {
        show()
        composeRule.onNodeWithText("access: not allowed").assertExists()

        grant()
        comeBackToTheFront()

        composeRule.onNodeWithText("access: allowed").assertExists()
    }

    @Test
    fun accessTakenAwayWhileTheAppWasAway_isSeenToo() {
        grant()
        show()
        composeRule.onNodeWithText("access: allowed").assertExists()

        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .denyPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        comeBackToTheFront()

        composeRule.onNodeWithText("access: not allowed").assertExists()
    }

    @Test
    fun partialAccessOnAndroid14Plus_transitionsAcrossResumeLifecycle() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        composeRule.setContent {
            val level by rememberVideoAccessLevel()
            Text("level: ${level.name}")
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("level: NONE").assertExists()

        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        comeBackToTheFront()
        composeRule.onNodeWithText("level: LIMITED").assertExists()

        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        comeBackToTheFront()
        composeRule.onNodeWithText("level: FULL").assertExists()
    }

    @Test
    fun aGrantIsAnswered_aRefusalCanBeAskedAgain_aFinalRefusalGoesToTheSettingsPage() {
        assertEquals(AccessReply.GRANTED, replyToVideoAccessRequest(granted = true, canAskAgain = false))
        assertEquals(AccessReply.GRANTED, replyToVideoAccessRequest(granted = true, canAskAgain = true))
        assertEquals(AccessReply.DENIED, replyToVideoAccessRequest(granted = false, canAskAgain = true))
        assertEquals(AccessReply.OPEN_SETTINGS, replyToVideoAccessRequest(granted = false, canAskAgain = false))
    }

    @Test
    fun theSettingsPageIsTheAppsOwn() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val intent = appDetailsSettingsIntent(context)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("package:${context.packageName}", intent.data.toString())
    }

    @Test
    fun accessTransitions_skipInitialScan_triggerOnGrantAndUpgradeToFull_andResetAfterRevocation() {
        var currentLevel by mutableStateOf(MediaAccessLevel.LIMITED)
        val observedLevels = mutableListOf<MediaAccessLevel>()
        var expandedScanCount = 0

        composeRule.setContent {
            ObserveVideoAccessTransitions(
                videoAccessLevel = currentLevel,
                onAccessLevelChanged = { observedLevels += it },
                onAccessExpanded = { expandedScanCount++ }
            )
            Text("scans: $expandedScanCount")
        }
        composeRule.waitForIdle()

        // First look: process-start scan already ran, so existing LIMITED access does not schedule another scan.
        assertEquals(listOf(MediaAccessLevel.LIMITED), observedLevels)
        assertEquals(0, expandedScanCount)

        // Android 14+ upgrade in system settings: LIMITED -> FULL must schedule a scan so unselected videos appear.
        composeRule.runOnIdle { currentLevel = MediaAccessLevel.FULL }
        composeRule.waitForIdle()
        assertEquals(listOf(MediaAccessLevel.LIMITED, MediaAccessLevel.FULL), observedLevels)
        assertEquals(1, expandedScanCount)

        // Revocation in system settings: FULL -> NONE updates the library level without triggering a grant scan.
        composeRule.runOnIdle { currentLevel = MediaAccessLevel.NONE }
        composeRule.waitForIdle()
        assertEquals(
            listOf(MediaAccessLevel.LIMITED, MediaAccessLevel.FULL, MediaAccessLevel.NONE),
            observedLevels
        )
        assertEquals(1, expandedScanCount)

        // Re-granting partial access: NONE -> LIMITED schedules a fresh scan.
        composeRule.runOnIdle { currentLevel = MediaAccessLevel.LIMITED }
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                MediaAccessLevel.LIMITED,
                MediaAccessLevel.FULL,
                MediaAccessLevel.NONE,
                MediaAccessLevel.LIMITED
            ),
            observedLevels
        )
        assertEquals(2, expandedScanCount)
    }
}
