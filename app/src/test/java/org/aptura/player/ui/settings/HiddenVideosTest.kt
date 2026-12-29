package org.aptura.player.ui.settings

import android.app.KeyguardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import org.aptura.player.data.settings.ApturaSettings
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.repository.LibraryStatistics
import org.aptura.player.theme.ApturaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Launch audit ADD-03: hidden videos can be seen and brought back one by one, behind the phone's own lock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HiddenVideosTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val unhidden = mutableListOf<String>()

    private fun video(number: Int) = DomainMediaItem(
        uri = "content://hidden/$number",
        title = "Holiday $number",
        folderPath = "/Movies",
        durationMs = 1_000L,
        sizeBytes = 10L,
        mimeType = "video/mp4"
    )

    private fun tapShow() {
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
                    onReplayOnboardingClick = {},
                    hiddenVideoCount = 3,
                    hiddenVideos = listOf(video(1), video(2), video(3)),
                    onUnhideVideo = { unhidden += it }
                )
            }
        }
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Hidden videos"))
        composeRule.onNodeWithText("Show").performClick()
        composeRule.waitForIdle()
    }

    private fun keyguard() = composeRule.activity.getSystemService(KeyguardManager::class.java)

    @Test
    fun withoutAScreenLock_theListOpens_andOneVideoComesBack() {
        shadowOf(keyguard()).setIsDeviceSecure(false)
        tapShow()

        composeRule.onNodeWithText("Holiday 3").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Unhide Holiday 2").performClick()

        assertEquals(listOf(video(2).uri), unhidden)
    }

    @Test
    fun withAScreenLock_thePhoneAsksFirst() {
        shadowOf(keyguard()).setIsDeviceSecure(true)
        tapShow()

        composeRule.onNodeWithText("Holiday 1").assertDoesNotExist()
        assertEquals(
            "android.app.action.CONFIRM_DEVICE_CREDENTIAL",
            shadowOf(composeRule.activity).nextStartedActivityForResult?.intent?.action
        )
    }
}
