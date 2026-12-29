package org.aptura.player.ui.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.aptura.player.core.backup.ApturaBackupCoordinator.RestoreSummary
import org.aptura.player.core.backup.InvalidBackupException
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** Launch audit LB-03: a restore replaces data, so it asks first and says afterwards what it did. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestoreBackupDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var confirmed = 0
    private var dismissed = 0

    private fun show() = composeRule.setContent {
        RestoreBackupDialog(
            videoCount = 12,
            bookmarkCount = 1,
            hasSettings = true,
            exportedAtMs = 0L,
            onConfirm = { confirmed++ },
            onDismiss = { dismissed++ }
        )
    }

    @Test
    fun saysWhatWillBeReplaced_andRestoresOnlyWhenConfirmed() {
        show()
        composeRule.onNodeWithText(
            "The backup has 12 videos and 1 bookmark. It replaces the saved progress and options of those videos and " +
                "your app settings. Other videos stay as they are."
        ).assertExists()

        composeRule.onNodeWithText("Restore").performClick()

        assertEquals(1, confirmed)
        assertEquals(0, dismissed)
    }

    @Test
    fun cancelRestoresNothing() {
        show()

        composeRule.onNodeWithText("Cancel").performClick()

        assertEquals(0, confirmed)
        assertEquals(1, dismissed)
    }

    @Test
    fun theResultSaysWhatIsStillMissing() {
        assertEquals("Restored: 1 video, 0 bookmarks", restoreSummaryText(RestoreSummary(1, 0, true)))
        assertEquals(
            "Restored: 5 videos, 2 bookmarks. 3 videos not found on this phone yet. " +
                "1 bookmark could not be matched to a video",
            restoreSummaryText(RestoreSummary(5, 2, true, videosWaiting = 3, bookmarksSkipped = 1))
        )
    }

    @Test
    fun aFailureSaysNothingWasChanged() {
        assertEquals("Too large. Nothing was changed.", restoreFailureText(InvalidBackupException("Too large")))
        assertEquals("Restore failed. Nothing was changed.", restoreFailureText(IOException("secret/path")))
    }
}
