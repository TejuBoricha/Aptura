package org.aptura.player

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Direct Robolectric tests for [MainActivity] intent handling and instance-state persistence (audit QA-1, APP-7, SEC-7).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityIntentStateTest {

    @Test
    fun onSaveInstanceState_marksLaunchNotConsumedWhileActionViewIsStillPending() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            data = Uri.parse("content://media/external/video/media/77")
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent)
        controller.create()

        val savedState = Bundle()
        controller.saveInstanceState(savedState)

        // Launch URI was not consumed by Compose navigation yet, so recreation must preserve it.
        assertFalse(savedState.getBoolean("aptura.launch_consumed", true))
        controller.destroy()
    }

    @Test
    fun onSaveInstanceState_marksLaunchConsumedWhenStartedWithoutPendingIntent() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        controller.create()

        val savedState = Bundle()
        controller.saveInstanceState(savedState)

        assertTrue(savedState.getBoolean("aptura.launch_consumed", false))
        controller.destroy()
    }

    @Test
    fun onNewIntent_withShowPlayerAction_setsPendingShowPlayerUnconsumed() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        controller.create()

        val showIntent = MainActivity.showPlayerIntent(ApplicationProvider.getApplicationContext())
        controller.newIntent(showIntent)

        val savedState = Bundle()
        controller.saveInstanceState(savedState)
        assertFalse(savedState.getBoolean("aptura.launch_consumed", true))
        controller.destroy()
    }

    @Test
    fun acceptedViewUri_rejectsProcSysAndDevFilePaths() {
        val privateDirs = listOf(File("/data/user/0/org.aptura.player"))
        for (path in listOf("/proc/self/environ", "/sys/kernel/notes", "/dev/null")) {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                data = Uri.parse("file://$path")
            }
            assertNull("Expected $path to be rejected", MainActivity.acceptedViewUri(intent, privateDirs))
        }
    }
}
