package org.aptura.player.ui.library

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import org.aptura.player.core.media.MediaRenameResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests for [MediaRenameFlow] and shared external-open / share helpers.
 * Covers direct rename, Android 10+ consent retry, declined consent, hard failure,
 * concurrency guard while awaiting consent, and launcher registration stability across recompositions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaRenameFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

    private data class RenameCallbackRecord(
        val oldUri: String,
        val newName: String,
        val newUri: String,
        val newDisplayName: String
    )

    private class FakeRenameEngine(
        private val responses: (attempt: Int, uri: String, newName: String) -> MediaRenameResult
    ) : MediaRenameEngine {
        private val attempts = AtomicInteger(0)
        val calls = CopyOnWriteArrayList<Pair<String, String>>()

        override fun rename(uri: String, newNameWithExt: String): MediaRenameResult {
            calls += uri to newNameWithExt
            return responses(attempts.incrementAndGet(), uri, newNameWithExt)
        }
    }

    private class FakeConsentDialog : ActivityResultRegistry() {
        private var shownFor: Int? = null

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?
        ) {
            shownFor = requestCode
        }

        val isShowing: Boolean get() = shownFor != null

        fun tap(resultCode: Int) {
            val code = checkNotNull(shownFor) { "no permission dialog is showing" }
            shownFor = null
            dispatchResult(code, resultCode, Intent())
        }
    }

    private fun anIntentSender(): IntentSender {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return PendingIntent.getActivity(context, 0, Intent(), PendingIntent.FLAG_IMMUTABLE).intentSender
    }

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
    }

    private fun waitForDialog(dialog: FakeConsentDialog) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!dialog.isShowing && System.currentTimeMillis() < deadline) {
            settle()
            Thread.sleep(20)
        }
        assertTrue("system rename consent dialog should be shown", dialog.isShowing)
    }

    private fun waitForCallbacks(records: List<RenameCallbackRecord>, expectedCount: Int = 1) {
        val deadline = System.currentTimeMillis() + 5_000
        while (records.size < expectedCount && System.currentTimeMillis() < deadline) {
            settle()
            Thread.sleep(20)
        }
        assertEquals(expectedCount, records.size)
    }

    private fun waitForEngineCalls(engine: FakeRenameEngine, expectedCount: Int) {
        val deadline = System.currentTimeMillis() + 5_000
        while (engine.calls.size < expectedCount && System.currentTimeMillis() < deadline) {
            settle()
            Thread.sleep(20)
        }
        assertEquals(expectedCount, engine.calls.size)
        repeat(4) {
            Thread.sleep(25)
            settle()
        }
    }

    @Test
    fun directRename_withoutConsent_invokesOnRenamedImmediately() {
        val oldUri = "content://media/external/video/media/42"
        val remappedUri = "content://com.android.externalstorage.documents/document/primary%3AMovies%2FClip_Final.mp4"
        val engine = FakeRenameEngine { _, _, newName ->
            MediaRenameResult.Renamed(Uri.parse(remappedUri), newName)
        }
        val dialog = FakeConsentDialog()
        val callbacks = CopyOnWriteArrayList<RenameCallbackRecord>()
        lateinit var flow: MediaRenameFlow
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = dialog
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                flow = rememberMediaRenameFlow(
                    onRenamed = { old, name, newU, display ->
                        callbacks += RenameCallbackRecord(old, name, newU, display)
                    },
                    engine = engine
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread { flow.rename(oldUri, "Clip_Final.mp4") }
        waitForCallbacks(callbacks, expectedCount = 1)

        assertFalse("direct rename should not launch consent dialog", dialog.isShowing)
        assertEquals(
            listOf(RenameCallbackRecord(oldUri, "Clip_Final.mp4", remappedUri, "Clip_Final.mp4")),
            callbacks.toList()
        )
    }

    @Test
    fun renameRequiringConsent_whenApproved_retriesAndInvokesOnRenamedWithRemappedUri() {
        val oldUri = "content://media/external/video/media/77"
        val sender = anIntentSender()
        val engine = FakeRenameEngine { attempt, uri, newName ->
            if (attempt == 1) {
                MediaRenameResult.PermissionRequired(sender)
            } else {
                MediaRenameResult.Renamed(Uri.parse(uri), newName)
            }
        }
        val dialog = FakeConsentDialog()
        val callbacks = CopyOnWriteArrayList<RenameCallbackRecord>()
        lateinit var flow: MediaRenameFlow
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = dialog
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                flow = rememberMediaRenameFlow(
                    onRenamed = { old, name, newU, display ->
                        callbacks += RenameCallbackRecord(old, name, newU, display)
                    },
                    engine = engine
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread { flow.rename(oldUri, "Director_Cut.mkv") }
        waitForDialog(dialog)
        assertTrue("onRenamed must not fire before user approves consent", callbacks.isEmpty())

        // While consent is pending, a concurrent rename request must be rejected without invoking the engine.
        composeRule.runOnUiThread { flow.rename("content://media/external/video/media/99", "Other.mkv") }
        settle()
        assertEquals(1, engine.calls.size)

        composeRule.runOnUiThread { dialog.tap(Activity.RESULT_OK) }
        waitForCallbacks(callbacks, expectedCount = 1)

        assertEquals(
            listOf(
                oldUri to "Director_Cut.mkv",
                oldUri to "Director_Cut.mkv"
            ),
            engine.calls.toList()
        )
        assertEquals(
            listOf(RenameCallbackRecord(oldUri, "Director_Cut.mkv", oldUri, "Director_Cut.mkv")),
            callbacks.toList()
        )
    }

    @Test
    fun renameRequiringConsent_whenDeclined_doesNotInvokeOnRenamed() {
        val oldUri = "content://media/external/video/media/88"
        val sender = anIntentSender()
        val engine = FakeRenameEngine { _, _, _ ->
            MediaRenameResult.PermissionRequired(sender)
        }
        val dialog = FakeConsentDialog()
        val callbacks = CopyOnWriteArrayList<RenameCallbackRecord>()
        lateinit var flow: MediaRenameFlow
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = dialog
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                flow = rememberMediaRenameFlow(
                    onRenamed = { old, name, newU, display ->
                        callbacks += RenameCallbackRecord(old, name, newU, display)
                    },
                    engine = engine
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread { flow.rename(oldUri, "Declined.mp4") }
        waitForDialog(dialog)

        composeRule.runOnUiThread { dialog.tap(Activity.RESULT_CANCELED) }
        repeat(4) {
            Thread.sleep(25)
            settle()
        }

        assertEquals("declining consent must not retry rename", 1, engine.calls.size)
        assertTrue("declining consent must not notify onRenamed", callbacks.isEmpty())
    }

    @Test
    fun renameFailure_doesNotInvokeOnRenamed() {
        val oldUri = "content://media/external/video/media/101"
        val engine = FakeRenameEngine { _, _, _ -> MediaRenameResult.Failed }
        val dialog = FakeConsentDialog()
        val callbacks = CopyOnWriteArrayList<RenameCallbackRecord>()
        lateinit var flow: MediaRenameFlow
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = dialog
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                flow = rememberMediaRenameFlow(
                    onRenamed = { old, name, newU, display ->
                        callbacks += RenameCallbackRecord(old, name, newU, display)
                    },
                    engine = engine
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread { flow.rename(oldUri, "Broken.mp4") }
        waitForEngineCalls(engine, expectedCount = 1)

        assertFalse(dialog.isShowing)
        assertTrue("failed rename must not invoke onRenamed", callbacks.isEmpty())
    }

    @Test
    fun recomposing_keepsTheRenameLauncherRegisteredAsItWas() {
        val engine = FakeRenameEngine { _, uri, newName ->
            MediaRenameResult.Renamed(Uri.parse(uri), newName)
        }
        val dialog = FakeConsentDialog()
        var recomposeTick by mutableIntStateOf(0)
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = dialog
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                // Read recomposeTick in the same scope so incrementing it forces rememberMediaRenameFlow to recompose.
                val tick = recomposeTick
                rememberMediaRenameFlow(
                    onRenamed = { _, _, _, _ -> if (tick < 0) error("unreachable") },
                    engine = engine
                )
            }
        }
        composeRule.waitForIdle()

        fun registeredCodes(): List<Int> {
            val state = Bundle()
            dialog.onSaveInstanceState(state)
            return state.getIntegerArrayList("KEY_COMPONENT_ACTIVITY_REGISTERED_RCS").orEmpty().sorted()
        }

        val registeredBefore = registeredCodes()
        assertEquals(1, registeredBefore.size)

        composeRule.runOnUiThread { recomposeTick++ }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { recomposeTick++ }
        composeRule.waitForIdle()

        assertEquals(
            "recomposition must not unregister and re-register the rename consent launcher",
            registeredBefore,
            registeredCodes()
        )
    }

    @Test
    fun openVideoInExternalApp_blocksFileSchemeWithoutLaunchingActivity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shadowApp = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
        while (shadowApp.nextStartedActivity != null) {
            // Drain any prior started intents
        }

        openVideoInExternalApp(context, "file:///sdcard/Movies/private.mp4", "video/mp4")

        assertEquals(null, shadowApp.nextStartedActivity)
    }
}
