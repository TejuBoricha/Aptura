package org.aptura.player

import android.graphics.Point
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.runBlocking
import org.aptura.player.core.platform.AppVersion
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Goes through the welcome guide in the real app and out of it. Every other test on a device marks the guide as seen
 * first, so a guide that nobody could leave passed them all.
 *
 * Uses UI Automator, not the Compose rule: the guide's pictures keep moving, and the rule waits for a still screen.
 */
@RunWith(AndroidJUnit4::class)
class WelcomeGuideJourneyTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val settings = ApturaSettingsRepository(context)
    private val thisBuild = AppVersion.versionCode(context)
    private var lastPress: Point? = null

    @Before
    fun setUp() = grantMediaAccess()

    @After
    fun tearDown() = guideSeen(completed = true, version = thisBuild)

    @Test
    fun firstLaunch_startWatching_opensTheLibrary() {
        guideSeen(completed = false, version = 0)
        goThroughTheGuide()
    }

    @Test
    fun firstLaunchAfterAnUpdate_startWatching_opensTheLibrary() {
        guideSeen(completed = true, version = thisBuild - 1)
        goThroughTheGuide()
    }

    private fun guideSeen(completed: Boolean, version: Int) = runBlocking {
        settings.setOnboardingCompleted(completed)
        settings.setLastSeenGuideVersion(version)
    }

    private fun goThroughTheGuide() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Android drops a press that arrives before the window takes touches, and nobody can press that early.
            waitFor("the app's window to take touches") { scenario.windowHasFocus() }
            tap("Skip")
            // One press must be enough. Looking for the last page here, and not only for its button in the next step,
            // makes a failure say that Skip was pressed and where, in place of "Start watching" not being there.
            waitFor("the last page after one press on Skip at $lastPress") { device.hasObject(By.text("Start watching")) }
            tap("Start watching")
            waitFor("the guide to close") { !device.hasObject(By.text("Start watching")) }
            waitFor("the library") {
                // An icon on a phone, a row with text in the sidebar of a wide window.
                device.hasObject(By.desc("Settings")) || device.hasObject(By.text("Settings"))
            }
        }
    }

    /**
     * The guide's pictures keep moving, so the screen can be drawn again between finding a button and pressing it. The
     * button found is then out of date and was not pressed: look for it again.
     */
    private fun tap(text: String) = waitFor("the button \"$text\"") {
        try {
            device.findObject(By.text(text))?.also { lastPress = it.visibleCenter }?.click() != null
        } catch (_: StaleObjectException) {
            false
        }
    }

    private fun ActivityScenario<MainActivity>.windowHasFocus(): Boolean {
        var focused = false
        onActivity { focused = it.hasWindowFocus() }
        return focused
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (!condition()) {
            device.dismissNotRespondingDialogOfOtherApps()
            if (System.currentTimeMillis() > deadline) {
                // Twice on CI the guide was showing and still took no press for the whole test, in both tests of this
                // class. The words on screen did not say why, so the message also names the window that has focus.
                throw AssertionError("Waited in vain for $what. ${device.whatIsOnScreen()} ${device.whoHasFocus()}")
            }
            Thread.sleep(200)
        }
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
    }
}
