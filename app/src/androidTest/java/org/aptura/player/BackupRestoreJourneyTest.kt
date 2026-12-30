package org.aptura.player

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.database.BookmarkEntity
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.scanner.MediaScanScheduler
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * Backs up and restores the way a person does: the buttons in Settings, Android's own file picker, and the question
 * before anything is replaced (launch audit LB-01 to LB-03).
 *
 * The two videos have the same content, and between the backup and the restore they are deleted and added again in the
 * opposite order, so MediaStore gives them other URIs. That is what a new phone looks like to the app.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 35) // The file picker looks different on older versions, and this was only run on API 35.
class BackupRestoreJourneyTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val database by lazy { ApturaDatabase.getInstance(context) }

    private val composeRule = createAndroidComposeRule<MainActivity>()

    private val readyApp = object : ExternalResource() {
        override fun before() {
            grantMediaAccess()
            runBlocking { ApturaSettingsRepository(context).setOnboardingCompleted(true) }
        }
    }

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(readyApp).around(composeRule)

    private val backupName = "zqbackup_${System.currentTimeMillis()}.json"
    private val seeded = mutableListOf<Uri>()

    @Before
    fun setUp() {
        addVideos(WATCHED, STARRED)
    }

    @After
    fun tearDown() {
        seeded.forEach { unseedVideo(it) }
        runBlocking { clearLibrary() }
        runShell("rm -f $DOWNLOADS/$backupName")
    }

    @Test
    fun backupAndRestore_throughTheFilePicker_givesEachVideoItsOwnData() {
        val oldUri = row(WATCHED).uri
        runBlocking {
            database.mediaItemDao().updatePlaybackPosition(oldUri, POSITION_MS, false, 1_000L)
            database.mediaItemDao().setFavoriteByUri(row(STARRED).uri, true)
            database.bookmarkDao().insertBookmark(BookmarkEntity(mediaUri = oldUri, timestampMs = 500L, note = "here"))
        }

        openBackupRows()
        composeRule.onNodeWithText("Export").performClick()
        saveInPicker()

        seeded.forEach { unseedVideo(it) }
        seeded.clear()
        runBlocking { clearLibrary() }
        addVideos(STARRED, WATCHED)
        assertNotEquals("the videos have new URIs", oldUri, row(WATCHED).uri)
        assertEquals("nothing is saved for them", 0L, row(WATCHED).playbackPositionMs)

        openBackupRows()
        composeRule.onNodeWithText("Restore").performClick()
        chooseInPicker()

        composeRule.waitUntil("the restore question", TIMEOUT_MS) {
            composeRule.onAllNodes(hasText("Restore this backup?")).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("nothing changes before the answer", 0L, row(WATCHED).playbackPositionMs)
        composeRule.onNode(hasAnyAncestor(isDialog()) and hasText("Restore")).performClick()

        waitFor("the progress to come back") { row(WATCHED).playbackPositionMs == POSITION_MS }
        assertFalse(row(WATCHED).isFavorite)
        assertEquals(0L, row(STARRED).playbackPositionMs)
        assertTrue(row(STARRED).isFavorite)
        val bookmarks = runBlocking { database.bookmarkDao().getAllBookmarksRaw() }
        assertEquals(listOf("here" to row(WATCHED).uri), bookmarks.map { it.note to it.mediaUri })
    }

    private suspend fun clearLibrary() {
        database.mediaItemDao().clearAll()
        database.bookmarkDao().getAllBookmarksRaw().forEach { database.bookmarkDao().deleteBookmark(it) }
    }

    private fun rows(): List<MediaItemEntity> = runBlocking { database.mediaItemDao().getAllVideosRaw() }

    private fun row(name: String): MediaItemEntity = rows().single { it.displayName == name }

    /** Adds the videos to the phone and waits until the app's own scan has found exactly these files. */
    private fun addVideos(vararg names: String) {
        names.forEach { seeded += seedVideo(it, "smoke_clip.mp4") }
        MediaScanScheduler.scheduleImmediateScan(context)
        val uris = seeded.map { it.lastPathSegment }.toSet()
        waitFor("a scan to find ${names.toList()}") {
            rows().filter { it.displayName in names }.map { Uri.parse(it.uri).lastPathSegment }.let {
                it.size == names.size && it.toSet() == uris
            }
        }
    }

    private fun openBackupRows() {
        val scrollable = hasScrollAction()
        val isOpen = composeRule.onAllNodes(hasText("Appearance")).fetchSemanticsNodes().isNotEmpty() ||
            composeRule.onAllNodes(hasText("Restore data")).fetchSemanticsNodes().isNotEmpty()
        if (!isOpen) {
            // A button with a description on phones, a text row in the tablet's sidebar.
            val button = hasContentDescription("Settings")
            val hasButton = composeRule.onAllNodes(button).fetchSemanticsNodes().isNotEmpty()
            (if (hasButton) composeRule.onNode(button) else composeRule.onNodeWithText("Settings")).performClick()
            composeRule.waitForIdle()
        }
        composeRule.onNode(scrollable).performScrollToNode(hasText("Restore data"))
        composeRule.onNodeWithText("Restore data").assertIsDisplayed()
    }

    private fun saveInPicker() {
        onFresh(By.clazz("android.widget.EditText"), "the file name field") { it.text = backupName }
        onFresh(By.text(Pattern.compile("save", Pattern.CASE_INSENSITIVE)).enabled(true), "the save button") { it.click() }
        waitFor("the backup in $DOWNLOADS") { runShell("cat $DOWNLOADS/$backupName").trimEnd().endsWith("}") }
        waitForApp()
    }

    private fun chooseInPicker() {
        val file = By.text(backupName)
        if (device.wait(Until.hasObject(file), PICKER_MS) != true) {
            // The picker opened somewhere else than the folder last used.
            find(By.desc("Show roots"), "the picker's menu").click()
            find(By.text("Downloads"), "the Downloads folder").click()
        }
        find(file, "the backup file").click()
        // A slow emulator can take the tap for a long press. The picker then selects the file and waits for "Select".
        val select = By.text("Select")
        waitFor("the app to come back") {
            try {
                device.findObject(select)?.click()
            } catch (_: StaleObjectException) {
                // The picker closed in between, which is what this waits for.
            }
            device.currentPackageName == context.packageName
        }
    }

    private fun waitForApp() {
        waitFor("the app to come back") { device.currentPackageName == context.packageName }
    }

    /**
     * Acts on what [selector] finds. The picker redraws while it opens, so an object found a moment ago can be gone
     * when it is used (StaleObjectException, seen on CI on 2026-12-30). Then this looks again.
     */
    private fun onFresh(selector: BySelector, what: String, action: (UiObject2) -> Unit) {
        waitFor(what) {
            try {
                device.findObject(selector)?.also(action) != null
            } catch (_: StaleObjectException) {
                false
            }
        }
    }

    private fun find(selector: BySelector, what: String): UiObject2 {
        var found: UiObject2? = null
        waitFor(what) { device.findObject(selector).also { found = it } != null }
        return found!!
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (!condition()) {
            device.dismissNotRespondingDialogOfOtherApps()
            if (System.currentTimeMillis() > deadline) throw AssertionError("Waited in vain for $what. ${device.whatIsOnScreen()}")
            Thread.sleep(200)
        }
    }

    private companion object {
        const val WATCHED = "zqrestore_watched.mp4"
        const val STARRED = "zqrestore_starred.mp4"
        const val POSITION_MS = 700L
        const val DOWNLOADS = "/sdcard/Download"
        const val TIMEOUT_MS = 30_000L
        const val PICKER_MS = 8_000L
    }
}
