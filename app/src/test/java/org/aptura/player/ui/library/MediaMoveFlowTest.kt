package org.aptura.player.ui.library

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Bundle
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import org.aptura.player.core.media.MoveOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Audit DATA-08: a batch move asks Android once for permission to change all the files, then moves them. The real
 * composable runs here with a fake mover and a fake permission dialog, so what the person would see is checked:
 * every video is moved once, and the result is reported once, after the last one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaMoveFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** A mover whose platform call takes real time, so work that overlaps would show. */
    private class FakeMover(
        private val sender: IntentSender?,
        private val millisPerMove: Long = 60
    ) : InPlaceMoveEngine {
        val calls = CopyOnWriteArrayList<String>()

        override fun moveInPlace(uriString: String, destinationPath: String): MoveOutcome {
            calls += uriString
            Thread.sleep(millisPerMove)
            return MoveOutcome.Moved
        }

        override fun requestBatchWriteConsent(uris: List<String>): IntentSender? = sender
    }

    /**
     * The system's permission dialog. It stays on screen until the test answers it, as it does until the person taps:
     * by then the screen has been redrawn with the move under way. Answering at once, inside `launch`, would hide the
     * very state the bug lives in.
     */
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

    private fun uris(vararg n: Int) = n.map { "content://media/external/video/media/$it" }

    private fun show(
        mover: InPlaceMoveEngine,
        dialog: FakeConsentDialog,
        onMoved: (String) -> Unit = {}
    ): MediaMoveFlow {
        lateinit var flow: MediaMoveFlow
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = dialog
        }
        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                flow = rememberMediaMoveFlow(onMoved, mover)
            }
        }
        composeRule.waitForIdle()
        return flow
    }

    /**
     * Lets the screen run until the first report arrives, then a while longer, so work that should not be happening has
     * time to show. Robolectric's main looper is paused: what the dialog and the mover's threads post back to the main
     * thread runs only when the test idles it, so this loop does that itself instead of leaning on `waitUntil`.
     */
    private fun waitForReport(results: List<MoveBatchResult>) {
        fun settle() {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
        }
        val deadline = System.currentTimeMillis() + 15_000
        while (results.isEmpty() && System.currentTimeMillis() < deadline) {
            settle()
            Thread.sleep(20)
        }
        assertTrue("a result was reported within 15 seconds", results.isNotEmpty())
        repeat(15) {
            Thread.sleep(100)
            settle()
        }
    }

    @Test
    fun aBatchMove_movesEachVideoOnce_andReportsOnceAfterTheLastOne() {
        val batch = uris(1, 2, 3)
        val mover = FakeMover(anIntentSender())
        val movedCallbacks = CopyOnWriteArrayList<String>()
        val dialog = FakeConsentDialog()
        val flow = show(mover, dialog) { movedCallbacks += it }
        val results = CopyOnWriteArrayList<MoveBatchResult>()

        composeRule.runOnUiThread { flow.moveAll(batch, "Movies/Trips") { results += it } }
        composeRule.waitForIdle()
        assertTrue("Android asked once for permission to change all three", dialog.isShowing)
        composeRule.runOnUiThread { dialog.tap(Activity.RESULT_OK) }
        waitForReport(results)

        assertEquals("each video is moved once, not again by a second run over the queue", batch, mover.calls.sorted())
        assertEquals("the result is reported once", 1, results.size)
        assertEquals("all three are reported moved, each once", batch, results.single().movedUris.sorted())
        assertTrue("none failed", results.single().failedUris.isEmpty())
        assertEquals("the library is told about each move once", batch, movedCallbacks.sorted())
    }

    /**
     * The registry's request codes, read through its public save-state hook. A launcher that is registered again is
     * unmapped and then mapped to a new random code, so a changed code means "registered again".
     */
    private fun registeredRequestCodes(registry: ActivityResultRegistry): List<Int> {
        val state = Bundle()
        registry.onSaveInstanceState(state)
        return state.getIntegerArrayList("KEY_COMPONENT_ACTIVITY_REGISTERED_RCS").orEmpty().sorted()
    }

    /**
     * The flow launches the permission dialog right after `withContext(Dispatchers.IO)`, and in the Compose test
     * environment that effect resumes on the IO worker thread. While the launcher was registered again on every
     * recomposition (a new contract object each time is a key of the registration), that launch could land between
     * the unregister and the register on the main thread and fail as an unregistered launcher; the same intermittent
     * failure as in `MediaDeleteFlowTest`. The window is too narrow to hit on demand, so this asserts the cause: a
     * recomposition must leave the launcher registered exactly as it was.
     */
    @Test
    fun recomposing_keepsThePermissionLauncherRegisteredAsItWas() {
        val mover = FakeMover(sender = null)
        val dialog = FakeConsentDialog()
        val flow = show(mover, dialog)
        val registeredBefore = registeredRequestCodes(dialog)
        assertEquals("the flow registers one permission launcher", 1, registeredBefore.size)

        // A move rewrites the queue the flow's effect is keyed on, which recomposes it.
        val results = CopyOnWriteArrayList<MoveBatchResult>()
        composeRule.runOnUiThread { flow.moveAll(uris(1), "Movies/Trips") { results += it } }
        waitForReport(results)

        assertEquals(
            "a recomposition must not register the permission launcher again",
            registeredBefore,
            registeredRequestCodes(dialog)
        )
    }

    // --- Guards: the paths that were right must stay right ---

    @Test
    fun aSingleVideoMove_stillMovesOnce_andReportsOnce() {
        val batch = uris(1)
        val mover = FakeMover(anIntentSender())
        val dialog = FakeConsentDialog()
        val flow = show(mover, dialog)
        val results = CopyOnWriteArrayList<MoveBatchResult>()

        composeRule.runOnUiThread { flow.moveAll(batch, "Movies/Trips") { results += it } }
        waitForReport(results)

        assertTrue("one video needs no batch dialog", !dialog.isShowing)
        assertEquals(batch, mover.calls.toList())
        assertEquals(1, results.size)
        assertEquals(batch, results.single().movedUris)
    }

    @Test
    fun declining_theBatchPermission_movesNothing_andReportsEveryVideoFailed() {
        val batch = uris(1, 2, 3)
        val mover = FakeMover(anIntentSender())
        val dialog = FakeConsentDialog()
        val flow = show(mover, dialog)
        val results = CopyOnWriteArrayList<MoveBatchResult>()

        composeRule.runOnUiThread { flow.moveAll(batch, "Movies/Trips") { results += it } }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { dialog.tap(Activity.RESULT_CANCELED) }
        waitForReport(results)

        assertTrue("nothing was touched", mover.calls.isEmpty())
        assertEquals(1, results.size)
        assertTrue(results.single().movedUris.isEmpty())
        assertEquals(batch, results.single().failedUris.sorted())
    }

    @Test
    fun aSecondMove_whileABatchIsRunning_isRefused_andTheBatchIsUnaffected() {
        val batch = uris(1, 2, 3)
        val mover = FakeMover(anIntentSender(), millisPerMove = 200)
        val dialog = FakeConsentDialog()
        val flow = show(mover, dialog)
        val first = CopyOnWriteArrayList<MoveBatchResult>()
        val second = CopyOnWriteArrayList<MoveBatchResult>()

        composeRule.runOnUiThread { flow.moveAll(batch, "Movies/Trips") { first += it } }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { dialog.tap(Activity.RESULT_OK) }
        // The batch is now moving (200 ms per video). A second request arrives while it runs.
        composeRule.runOnUiThread { flow.moveAll(uris(9), "Movies/Other") { second += it } }
        waitForReport(first)

        assertEquals("the second move was refused at once", 1, second.size)
        assertTrue(second.single().movedUris.isEmpty())
        assertEquals(uris(9), second.single().failedUris)
        assertTrue("the refused video was never touched", "content://media/external/video/media/9" !in mover.calls)
    }

    private fun waitForDialog(dialog: FakeConsentDialog) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!dialog.isShowing && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
            Thread.sleep(20)
        }
        assertTrue("system consent dialog shown", dialog.isShowing)
    }

    @Test
    fun singleVideoMove_needsConsent_whenApproved_retriesOnce_andReportsMoved() {
        val target = uris(1)
        val sender = anIntentSender()
        var attempts = 0
        val mover = object : InPlaceMoveEngine {
            override fun moveInPlace(uriString: String, destinationPath: String): MoveOutcome {
                attempts++
                return if (attempts == 1) MoveOutcome.NeedsConsent(sender) else MoveOutcome.Moved
            }
            override fun requestBatchWriteConsent(uris: List<String>): IntentSender? = null
        }
        val movedCallbacks = CopyOnWriteArrayList<String>()
        val dialog = FakeConsentDialog()
        val flow = show(mover, dialog) { movedCallbacks += it }
        val results = CopyOnWriteArrayList<MoveBatchResult>()

        composeRule.runOnUiThread { flow.moveAll(target, "Movies/Trips") { results += it } }
        waitForDialog(dialog)
        composeRule.runOnUiThread { dialog.tap(Activity.RESULT_OK) }
        waitForReport(results)

        assertEquals("first call asked consent, retry moved it", 2, attempts)
        assertEquals(target, movedCallbacks.toList())
        assertEquals(1, results.size)
        assertEquals(target, results.single().movedUris)
        assertTrue(results.single().failedUris.isEmpty())
    }

    @Test
    fun singleVideoMove_needsConsent_whenDeclined_doesNotRetry_andReportsFailure() {
        val target = uris(1)
        val sender = anIntentSender()
        var attempts = 0
        val mover = object : InPlaceMoveEngine {
            override fun moveInPlace(uriString: String, destinationPath: String): MoveOutcome {
                attempts++
                return MoveOutcome.NeedsConsent(sender)
            }
            override fun requestBatchWriteConsent(uris: List<String>): IntentSender? = null
        }
        val movedCallbacks = CopyOnWriteArrayList<String>()
        val dialog = FakeConsentDialog()
        val flow = show(mover, dialog) { movedCallbacks += it }
        val results = CopyOnWriteArrayList<MoveBatchResult>()

        composeRule.runOnUiThread { flow.moveAll(target, "Movies/Trips") { results += it } }
        waitForDialog(dialog)
        composeRule.runOnUiThread { dialog.tap(Activity.RESULT_CANCELED) }
        waitForReport(results)

        assertEquals(1, attempts)
        assertTrue(movedCallbacks.isEmpty())
        assertEquals(1, results.size)
        assertTrue(results.single().movedUris.isEmpty())
        assertEquals(target, results.single().failedUris)
    }

    @Test
    fun singleVideoMove_whenFailedDirectlyOrAfterConsent_marshalsToastAndReportsFailure() {
        val target = uris(1)
        val sender = anIntentSender()
        var attempts = 0
        val mover = object : InPlaceMoveEngine {
            override fun moveInPlace(uriString: String, destinationPath: String): MoveOutcome {
                attempts++
                return when (attempts) {
                    1 -> MoveOutcome.Failed("Read-only volume")
                    2 -> MoveOutcome.NeedsConsent(sender)
                    else -> MoveOutcome.Failed("Still denied after consent")
                }
            }
            override fun requestBatchWriteConsent(uris: List<String>): IntentSender? = null
        }
        val dialog = FakeConsentDialog()
        val flow = show(mover, dialog)

        val directResults = CopyOnWriteArrayList<MoveBatchResult>()
        composeRule.runOnUiThread { flow.moveAll(target, "Movies/Trips") { directResults += it } }
        waitForReport(directResults)
        assertEquals(target, directResults.single().failedUris)

        val retryResults = CopyOnWriteArrayList<MoveBatchResult>()
        composeRule.runOnUiThread { flow.moveAll(target, "Movies/Trips") { retryResults += it } }
        waitForDialog(dialog)
        composeRule.runOnUiThread { dialog.tap(Activity.RESULT_OK) }
        waitForReport(retryResults)
        assertEquals(target, retryResults.single().failedUris)
    }

    @Test
    fun batchMove_whenMoverThrows_recordsFailureClearsBatchState_andAllowsNextMove() {
        val batch = uris(1, 2)
        val badUri = batch.first()
        var throwOnFirst = true
        val mover = object : InPlaceMoveEngine {
            override fun moveInPlace(uriString: String, destinationPath: String): MoveOutcome {
                if (throwOnFirst && uriString == badUri) {
                    throw IllegalStateException("Simulated provider crash")
                }
                return MoveOutcome.Moved
            }
            override fun requestBatchWriteConsent(uris: List<String>): IntentSender? = anIntentSender()
        }
        val dialog = FakeConsentDialog()
        val flow = show(mover, dialog)

        val firstResults = CopyOnWriteArrayList<MoveBatchResult>()
        composeRule.runOnUiThread { flow.moveAll(batch, "Movies/Trips") { firstResults += it } }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { dialog.tap(Activity.RESULT_OK) }
        waitForReport(firstResults)

        assertEquals(listOf(batch[1]), firstResults.single().movedUris)
        assertEquals(listOf(badUri), firstResults.single().failedUris)

        // Subsequent move must succeed cleanly rather than being stuck as "already in progress".
        throwOnFirst = false
        val followUpTarget = uris(3)
        val secondResults = CopyOnWriteArrayList<MoveBatchResult>()
        composeRule.runOnUiThread { flow.moveAll(followUpTarget, "Movies/Trips") { secondResults += it } }
        waitForReport(secondResults)
        assertEquals(followUpTarget, secondResults.single().movedUris)
        assertTrue(secondResults.single().failedUris.isEmpty())
    }
}
