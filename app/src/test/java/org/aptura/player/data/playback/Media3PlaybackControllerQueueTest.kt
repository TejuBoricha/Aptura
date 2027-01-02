@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import android.content.ContentResolver
import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.aptura.player.domain.model.TrackLanguages
import org.aptura.player.domain.model.DomainExternalSubtitle
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.domain.repository.SidecarSubtitleResolver
import org.aptura.player.domain.usecase.ItemStartSettings
import org.aptura.player.domain.usecase.PlaybackDefaults
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch

/**
 * The queue lives inside a REAL [ExoPlayer] playlist (audit P0-07: Repeat All used to loop one file, Shuffle did
 * nothing, and next/previous were dead in the notification). These tests drive the production controller against the
 * production player class — the only thing missing is media to decode, which queue navigation does not need.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Media3PlaybackControllerQueueTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var player: ExoPlayer

    private fun item(n: Int) = DomainMediaItem(
        uri = "content://media/$n",
        title = "Track $n",
        durationMs = 60_000L * n,
        sizeBytes = 1_048_576L * n,
        mimeType = "video/mp4"
    )

    private val items = (1..4).map(::item)

    /** Files that do not exist: the real ExoPlayer fails to open them with a real IO_FILE_NOT_FOUND error. */
    private val missingFiles = (1..3).map { item(it).copy(uri = "file:///definitely/missing/video$it.mp4") }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val files = DefaultDataSource.Factory(context)
        player = ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DataSource.Factory { NeverOpening(files.createDataSource()) }))
            .build()
    }

    /**
     * The videos of these tests (`content://media/1`) do not exist. Left alone, the player finds that out on its own
     * thread some time later, and the controller then rightly skips to the next video: in the middle of a test that
     * is looking at the queue. So their opening never finishes, as with a very slow disk, until the player cancels it.
     * Everything else, such as [missingFiles], is opened for real.
     */
    private class NeverOpening(private val real: DataSource) : DataSource by real {
        override fun open(dataSpec: DataSpec): Long {
            if (dataSpec.uri.scheme != ContentResolver.SCHEME_CONTENT) return real.open(dataSpec)
            try {
                CountDownLatch(1).await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            throw InterruptedIOException("cancelled by the player")
        }
    }

    @After
    fun tearDown() {
        player.release()
        Dispatchers.resetMain()
    }

    private fun controller(resolver: SidecarSubtitleResolver? = null) = Media3PlaybackController(
        player = player,
        scope = TestScope(testDispatcher),
        mainDispatcher = testDispatcher,
        enablePositionTicker = false,
        sidecarResolver = resolver,
        ioDispatcher = testDispatcher
    )

    /** Lets ExoPlayer's queued listener callbacks reach the controller, like the main looper does in production. */
    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    private fun playerUris() = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }

    @Test
    fun playQueue_loadsTheWholeQueueIntoThePlayer_andStartsTheChosenItem() = runTest(testDispatcher) {
        val controller = controller()

        controller.playQueue(items.take(3), startIndex = 1)
        settle()

        assertEquals(items.take(3).map { it.uri }, playerUris())
        assertEquals(1, player.currentMediaItemIndex)
        assertTrue("playback must be requested", player.playWhenReady)

        val queue = controller.playbackQueue.value
        assertEquals(1, queue.currentIndex)
        assertEquals(items[1], queue.currentItem)
        assertEquals(true, queue.nextAvailable)
        assertEquals(true, queue.previousAvailable)
    }

    @Test
    fun loadQueue_bringsTheVideoUp_withoutEverAskingToPlay() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue(items.take(1)) // a video that plays must not hand its "playing" on
        settle()
        val playRequests = mutableListOf<Boolean>()
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playRequests += playWhenReady
            }
        })

        controller.loadQueue(items.take(3), startIndex = 1)
        settle()

        assertEquals(items.take(3).map { it.uri }, playerUris())
        assertEquals(items[1], controller.playbackQueue.value.currentItem)
        assertFalse("it must wait for Play", player.playWhenReady)
        assertFalse("playing was asked for on the way", true in playRequests)
        assertTrue("the picture needs a prepared player", player.playbackState != Player.STATE_IDLE)

        controller.play()
        assertTrue(player.playWhenReady)
    }

    @Test
    fun seekRightAfterLoadingTheQueue_isNotClampedToZero_soResumeWorks() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue(items.take(2), startIndex = 1)
        // The player has only just been given the media: it does not know the duration yet.
        assertEquals(C.TIME_UNSET, player.duration)

        controller.seekTo(25_000L) // what "resume where you left off" does

        assertEquals("resume was lost: seek was clamped to the unknown duration", 25_000L, player.currentPosition)
        assertEquals(1, player.currentMediaItemIndex)
    }

    /**
     * ExoPlayer schedules its work with delayed messages on its own thread. Robolectric's clock only moves when told
     * to, so move it a little on every turn, drain the main looper, and give the real threads a moment to run.
     */
    private fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        val mainLooper = shadowOf(Looper.getMainLooper())
        while (System.currentTimeMillis() < deadline) {
            mainLooper.idleFor(java.time.Duration.ofMillis(50))
            if (condition()) return true
            Thread.sleep(10)
        }
        mainLooper.idle()
        return condition()
    }

    @Test
    fun anItemThatCannotBeOpened_isSkipped_andTheRestOfTheQueueIsNotStranded() = runTest(testDispatcher) {
        val controller = controller()
        val skipped = mutableListOf<String>()
        val collector = launch(testDispatcher) { controller.skippedItems.collect { skipped += it } }
        runCurrent()

        controller.playQueue(missingFiles, startIndex = 0)
        waitUntil { runCurrent(); skipped.size >= 2 } // the collector only runs when the test scheduler is advanced
        runCurrent()

        assertEquals("Track 1 and Track 2 are skipped; Track 3 has nowhere further to go", listOf("Track 1", "Track 2"), skipped)
        assertEquals(2, player.currentMediaItemIndex)
        collector.cancel()
    }

    @Test
    fun aBrokenQueueInRepeatAll_doesNotSkipForever() = runTest(testDispatcher) {
        val controller = controller()
        val skipped = mutableListOf<String>()
        val collector = launch(testDispatcher) { controller.skippedItems.collect { skipped += it } }
        runCurrent()

        controller.setPlayMode(PlayMode.REPEAT_ALL)
        controller.playQueue(missingFiles, startIndex = 0)
        waitUntil { runCurrent(); skipped.size >= 2 } // the collector only runs when the test scheduler is advanced
        Thread.sleep(400) // give a runaway loop the chance to show itself
        settle()
        runCurrent()

        assertEquals("at most queue-size minus one skips, then the error is shown", 2, skipped.size)
        collector.cancel()
    }

    @Test
    fun aSingleBrokenVideo_isNotSkipped_theUserSeesTheError() = runTest(testDispatcher) {
        val controller = controller()
        val skipped = mutableListOf<String>()
        val collector = launch(testDispatcher) { controller.skippedItems.collect { skipped += it } }
        runCurrent()

        controller.playQueue(missingFiles.take(1), startIndex = 0)
        waitUntil { controller.playbackState.value is org.aptura.player.domain.model.DomainPlaybackState.Error }

        assertEquals(emptyList<String>(), skipped)
        assertTrue(controller.playbackState.value is org.aptura.player.domain.model.DomainPlaybackState.Error)
        collector.cancel()
    }

    @Test
    fun skipToNext_movesThePlayerToTheNextItem_andStopsAtTheEndOfTheQueue() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue(items.take(2), startIndex = 0)
        settle()

        controller.skipToNext()
        settle()

        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(items[1], controller.playbackQueue.value.currentItem)
        assertEquals("last item of a normal queue has no next", false, controller.playbackQueue.value.nextAvailable)

        controller.skipToNext() // must be a no-op, not a crash or a wrap-around
        settle()
        assertEquals(1, player.currentMediaItemIndex)
    }

    @Test
    fun skipToPrevious_goesToThePreviousItem_whenLessThanThreeSecondsIn() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue(items.take(2), startIndex = 1)
        settle()

        controller.skipToPrevious()
        settle()

        assertEquals(0, player.currentMediaItemIndex)
        assertEquals(items[0], controller.playbackQueue.value.currentItem)
    }

    @Test
    fun repeatAll_wrapsToTheFirstItem_insteadOfLoopingTheCurrentOne() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue(items.take(3), startIndex = 2) // the LAST item
        controller.setPlayMode(PlayMode.REPEAT_ALL)
        settle()

        val queue = controller.playbackQueue.value
        assertEquals(Player_REPEAT_ALL, player.repeatMode)
        assertEquals("Repeat All must offer a next item after the last one", true, queue.nextAvailable)
        assertEquals("…and it must be the FIRST item, not the same one again", 0, queue.nextIndex)

        controller.skipToNext()
        settle()
        assertEquals(0, player.currentMediaItemIndex)
    }

    @Test
    fun shuffle_visitsEveryItemExactlyOnce() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue(items, startIndex = 0)
        controller.setPlayMode(PlayMode.SHUFFLE)
        settle()
        assertTrue(player.shuffleModeEnabled)

        val visited = mutableListOf(player.currentMediaItemIndex)
        repeat(items.size - 1) {
            controller.skipToNext()
            visited += player.currentMediaItemIndex
        }

        assertEquals("every item once, none repeated: $visited", items.indices.toSet(), visited.toSet())
        assertEquals(items.size, visited.size)
        assertFalse("after the whole shuffled queue there is nothing further", player.hasNextMediaItem())
    }

    // --- Audit FUNC-10: "Play next" under shuffle is the next video, not a random one ---

    @Test
    fun playNext_underShuffle_isTheVeryNextVideo_everyTime() = runTest(testDispatcher) {
        val controller = controller()
        val queue = (1..6).map(::item)
        repeat(25) { round ->
            controller.playQueue(queue, startIndex = round % queue.size)
            controller.setPlayMode(PlayMode.SHUFFLE)
            settle()
            val chosen = item(100 + round)

            controller.playNext(chosen)
            settle()

            assertTrue(player.shuffleModeEnabled)
            assertEquals(
                "round $round: the video chosen for next must be next, not wherever the shuffle put it",
                chosen.uri,
                playerUris()[player.nextMediaItemIndex]
            )
        }
    }

    @Test
    fun playNext_underShuffle_doesNotBringBackVideosAlreadyPlayedInThisPass() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue((1..6).map(::item), startIndex = 0)
        controller.setPlayMode(PlayMode.SHUFFLE)
        settle()
        val played = mutableListOf(player.currentMediaItemIndex)
        repeat(2) { controller.skipToNext(); played += player.currentMediaItemIndex }
        val playedUris = played.map { playerUris()[it] }

        val chosen = item(200)
        controller.playNext(chosen)
        settle()

        // Walk the rest of the pass: the chosen video first, then every unplayed one exactly once, no repeats.
        val rest = mutableListOf<String>()
        while (player.hasNextMediaItem()) { controller.skipToNext(); rest += playerUris()[player.currentMediaItemIndex] }
        assertEquals(chosen.uri, rest.first())
        assertEquals("nothing from earlier in the pass comes back: $rest", emptySet<String>(), rest.toSet().intersect(playedUris.toSet()))
        assertEquals("every video of the pass is visited once", rest.size, rest.toSet().size)
        assertEquals(7 - playedUris.size, rest.size)
    }

    @Test
    fun playNext_whenNotShuffling_stillGoesRightAfterTheCurrentVideo() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue((1..4).map(::item), startIndex = 1)
        settle()

        controller.playNext(item(300))
        settle()

        assertEquals(item(300).uri, playerUris()[player.nextMediaItemIndex])
        assertEquals(2, player.nextMediaItemIndex)
    }

    @Test
    fun queueEdits_areAppliedToThePlayersPlaylist() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue(items.take(3), startIndex = 0)
        settle()

        controller.addToQueue(items[3])
        assertEquals(items.map { it.uri }, playerUris())

        controller.removeFromQueue(3)
        controller.playNext(items[3]) // plays right after the current item
        settle()
        assertEquals(listOf(items[0], items[3], items[1], items[2]).map { it.uri }, playerUris())
        assertEquals(
            "the controller's queue is the player's playlist",
            playerUris(),
            controller.playbackQueue.value.items.map { it.uri }
        )

        controller.moveQueueItem(fromIndex = 3, toIndex = 1)
        settle()
        assertEquals(listOf(items[0], items[2], items[3], items[1]).map { it.uri }, playerUris())

        controller.clearQueue() // keeps what is playing
        settle()
        assertEquals(listOf(items[0].uri), playerUris())
        assertEquals(1, controller.playbackQueue.value.items.size)

        controller.closeQueue() // lets go of that one too
        settle()
        assertEquals(emptyList<String>(), playerUris())
        assertEquals(0, controller.playbackQueue.value.items.size)
    }

    /** Launch audit BUG-12: Screen security turned on during playback also cleans what is already queued. */
    @Test
    fun screenSecurity_turnedOnMidVideo_removesTheTitlesFromTheQueue() = runTest(testDispatcher) {
        var private = false
        val controller = Media3PlaybackController(
            player = player,
            scope = TestScope(testDispatcher),
            mainDispatcher = testDispatcher,
            enablePositionTicker = false,
            ioDispatcher = testDispatcher,
            isPrivateMode = { private }
        )
        controller.playQueue(items.take(3), startIndex = 1)
        settle()
        assertEquals("Track 2", player.mediaMetadata.title.toString())

        private = true
        controller.refreshPrivacy()
        settle()

        assertEquals("Aptura", player.mediaMetadata.title.toString())
        assertEquals(listOf("Aptura"), titles().distinct())
        assertEquals("the same video goes on", 1, player.currentMediaItemIndex)
        assertEquals("the app itself still knows the titles", items[1], controller.playbackQueue.value.currentItem)

        private = false
        controller.refreshPrivacy()
        settle()
        assertEquals(listOf("Track 1", "Track 2", "Track 3"), titles())
    }

    private fun titles() = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaMetadata.title.toString() }

    @Test
    fun pauseAtEndOfItems_isSwitchedOffForRepeatOne_andOnOtherwise() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue(items.take(2), startIndex = 0)

        controller.setPauseAtEndOfItems(true)
        assertTrue("Up Next countdown needs the player to park at the end", player.pauseAtEndOfMediaItems)

        controller.setPlayMode(PlayMode.REPEAT_ONE)
        assertFalse("repeat-one must loop, never park", player.pauseAtEndOfMediaItems)

        controller.setPlayMode(PlayMode.NORMAL)
        assertTrue(player.pauseAtEndOfMediaItems)
    }

    @Test
    fun theSleepTimersStop_staysInForce_whenParkingForTheCountdownIsSwitchedOff() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue(items.take(2), startIndex = 0)

        // The screen's countdown is on and the sleep timer's "end of this video" is armed.
        controller.setPauseAtEndOfItems(true)
        controller.setStopAfterCurrentItem(true)
        // The screen goes away for good and switches the countdown's parking off (audit FUNC-05).
        controller.setPauseAtEndOfItems(false)
        assertTrue("the sleep timer must still stop the player at the end of the video", player.pauseAtEndOfMediaItems)

        controller.setStopAfterCurrentItem(false)
        assertFalse("with neither armed the player carries on to the next video", player.pauseAtEndOfMediaItems)
    }

    @Test
    fun audioOnly_disablesTheVideoTrackType_andShowVideoRestoresIt() = runTest(testDispatcher) {
        val controller = controller()

        controller.setVideoEnabled(false)
        assertTrue(C.TRACK_TYPE_VIDEO in player.trackSelectionParameters.disabledTrackTypes)

        controller.setVideoEnabled(true)
        assertFalse(C.TRACK_TYPE_VIDEO in player.trackSelectionParameters.disabledTrackTypes)
    }

    @Test
    fun mediaItems_carryTheTitle_soTheNotificationAndLockScreenCanShowIt() = runTest(testDispatcher) {
        val controller = controller()
        controller.playQueue(
            listOf(item(1).copy(title = "My_Holiday_Clip.mp4")),
            startIndex = 0
        )

        val metadata = player.getMediaItemAt(0).mediaMetadata
        assertEquals("My Holiday Clip", metadata.title.toString())
        assertEquals("My Holiday Clip", metadata.displayTitle.toString())
    }

    @Test
    fun sidecarSubtitle_isInTheMediaItemBeforePlaybackStarts_andAnnounced() = runTest(testDispatcher) {
        val sidecar = DomainExternalSubtitle(
            uri = "content://subs/track1.en.srt",
            label = "English (track1.en.srt)",
            language = "en",
            isDefault = true
        )
        val controller = controller(object : SidecarSubtitleResolver {
            override suspend fun resolve(mediaUri: String) =
                if (mediaUri == items[0].uri) listOf(sidecar) else emptyList()
        })
        val announced = mutableListOf<String>()
        val collector = launch(testDispatcher) { controller.autoPairedSubtitles.collect { announced += it } }
        runCurrent()

        controller.playQueue(items.take(2), startIndex = 0)
        runCurrent()

        // The very first MediaItem handed to the player already contains the subtitle: playback never starts
        // without it and then restarts when the lookup finishes (audit P0-10).
        val subs = player.getMediaItemAt(0).localConfiguration?.subtitleConfigurations.orEmpty()
        assertEquals(1, subs.size)
        assertEquals("English (track1.en.srt)", subs[0].label.toString())
        assertEquals(setOf("English"), announced.toSet())
        collector.cancel()
    }

    @Test
    fun neighbouringItems_getTheirSidecarsResolvedInTheBackground_withoutRestartingPlayback() = runTest(testDispatcher) {
        val nextSidecar = DomainExternalSubtitle(
            uri = "content://subs/track2.srt",
            label = "Subtitles (track2.srt)",
            isDefault = true
        )
        val controller = controller(object : SidecarSubtitleResolver {
            override suspend fun resolve(mediaUri: String) =
                if (mediaUri == items[1].uri) listOf(nextSidecar) else emptyList()
        })

        controller.playQueue(items.take(3), startIndex = 0)
        runCurrent() // runs the background prefetch for the next item
        settle()

        assertEquals("prefetch must not move the player", 0, player.currentMediaItemIndex)
        val next = player.getMediaItemAt(1)
        assertEquals(items[1].uri, next.mediaId)
        assertNotNull(next.localConfiguration?.subtitleConfigurations?.singleOrNull())
    }

    /**
     * The lookup is capped so a slow folder cannot hold the picture back. The real scan is blocking file I/O that
     * does not react to cancellation, so this test blocks a real thread on a latch: if the start waited on it, the
     * test would hang until its timeout instead of finishing.
     */
    @Test(timeout = 20_000)
    fun aLookupThatNeverReturns_cannotHoldBackTheStart() {
        val release = java.util.concurrent.CountDownLatch(1)
        val blocked = DomainExternalSubtitle(uri = "content://subs/late.srt", label = "Late", isDefault = true)
        val controller = Media3PlaybackController(
            player = player,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + testDispatcher),
            mainDispatcher = testDispatcher,
            enablePositionTicker = false,
            sidecarResolver = object : SidecarSubtitleResolver {
                override suspend fun resolve(mediaUri: String): List<DomainExternalSubtitle> {
                    release.await() // blocks the thread, like a directory listing on a slow card
                    return listOf(blocked)
                }
            },
            ioDispatcher = Dispatchers.IO
        )
        val startedAt = System.nanoTime()

        try {
            kotlinx.coroutines.runBlocking { controller.playQueue(items.take(1), startIndex = 0) }
            val waitedMs = (System.nanoTime() - startedAt) / 1_000_000L

            assertEquals("the video is handed to the player anyway", 1, player.mediaItemCount)
            assertTrue("playback must be requested", player.playWhenReady)
            assertTrue(
                "no subtitle is baked into the item when the lookup overran",
                player.getMediaItemAt(0).localConfiguration?.subtitleConfigurations.orEmpty().isEmpty()
            )
            assertTrue("it waited the budget, not forever (${waitedMs}ms)", waitedMs >= START_LOOKUP_BUDGET_MS - 50)
            val requested = org.aptura.player.core.diagnostics.ApturaDiagnostics.ringBuffer.getAllEvents()
                .last { it.payload["stage"] == "requested" }
            assertEquals("overran", requested.payload["lookup"])
        } finally {
            release.countDown()
        }
    }

    @Test
    fun aQuickLookup_isStillWaitedFor_andReportsHowLongItTook() = runTest(testDispatcher) {
        val sidecar = DomainExternalSubtitle(uri = "content://subs/a.srt", label = "A", isDefault = true)
        val controller = controller(object : SidecarSubtitleResolver {
            override suspend fun resolve(mediaUri: String) = listOf(sidecar)
        })

        controller.playQueue(items.take(1), startIndex = 0)

        assertEquals(1, player.getMediaItemAt(0).localConfiguration?.subtitleConfigurations?.size)
        val requested = org.aptura.player.core.diagnostics.ApturaDiagnostics.ringBuffer.getAllEvents()
            .last { it.payload["stage"] == "requested" }
        assertNotNull("the report says how long the lookup held the start back", requested.payload["prepMs"]?.toLongOrNull())
        assertEquals("a lookup that finished in time is not marked as overrun", null, requested.payload["lookup"])
    }

    // --- Launch audit BUG-04 and BUG-08: the player itself starts each video where and how it was left ---

    /** A controller that reads the saved rows itself, as the app's does; no screen or view model is involved. */
    private fun controllerWithSavedRows(vararg saved: DomainMediaItem, delayMs: Long = 0L) = Media3PlaybackController(
        player = player,
        scope = TestScope(testDispatcher),
        mainDispatcher = testDispatcher,
        enablePositionTicker = false,
        ioDispatcher = testDispatcher,
        itemSettings = { item ->
            kotlinx.coroutines.delay(delayMs)
            ItemStartSettings.of(saved.firstOrNull { it.uri == item.uri } ?: item, PlaybackDefaults(speed = 1.25f))
        }
    )

    private val twelveMinutes = 12 * 60_000L
    private val halfWatched = item(2).copy(
        durationMs = 60 * 60_000L,
        playbackPositionMs = twelveMinutes,
        playbackSpeed = 1.5f,
        speedOverridden = true,
        audioDelayMs = 200L,
        subtitleDelayMs = -300L
    )

    @Test
    fun theFirstVideo_isHandedToThePlayerAtItsSavedPlaceAndSpeed() = runTest(testDispatcher) {
        val controller = controllerWithSavedRows(halfWatched)

        controller.playQueue(items, startIndex = 1)

        // Read straight after the call, before any later seek could have run.
        assertEquals("two seconds before the saved place", twelveMinutes - 2_000L, player.currentPosition)
        assertEquals(1.5f, player.playbackParameters.speed, 0.001f)
        assertEquals(200L, controller.trackSelection.value.audioDelayMs)
        assertEquals(-300L, controller.trackSelection.value.subtitleDelayMs)
    }

    @Test
    fun movingToTheNextVideo_withoutAScreen_startsItAtItsSavedPlaceAndSpeed() = runTest(testDispatcher) {
        val controller = controllerWithSavedRows(halfWatched)
        controller.playQueue(items, startIndex = 0)
        settle()
        assertEquals("a video with no speed of its own uses the default", 1.25f, player.playbackParameters.speed, 0.001f)

        controller.skipToNext()
        settle()
        runCurrent()
        settle()

        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(twelveMinutes - 2_000L, player.currentPosition)
        assertEquals(1.5f, player.playbackParameters.speed, 0.001f)
        assertEquals(200L, controller.trackSelection.value.audioDelayMs)
        assertEquals(-300L, controller.trackSelection.value.subtitleDelayMs)
    }

    /** Launch audit ADD-01. */
    @Test
    fun theFoldersLanguages_areAskedForAtTheStart_andDoNotReachAnotherFolder() = runTest(testDispatcher) {
        val controller = Media3PlaybackController(
            player = player,
            scope = TestScope(testDispatcher),
            mainDispatcher = testDispatcher,
            enablePositionTicker = false,
            ioDispatcher = testDispatcher,
            itemSettings = { item ->
                val languages = if (item.uri == items[0].uri) TrackLanguages("ja", "en") else TrackLanguages()
                ItemStartSettings.of(item, PlaybackDefaults(), languages)
            }
        )

        controller.playQueue(items, startIndex = 0)
        assertEquals(listOf("ja"), player.trackSelectionParameters.preferredAudioLanguages.toList())
        assertEquals(listOf("en"), player.trackSelectionParameters.preferredTextLanguages.toList())

        controller.skipToNext()
        settle()
        runCurrent()
        settle()
        assertTrue(player.trackSelectionParameters.preferredAudioLanguages.isEmpty())
        assertTrue(player.trackSelectionParameters.preferredTextLanguages.isEmpty())
    }

    @Test
    fun settingsThatLoadLate_doNotUndoASeek_orReachAnotherVideo() = runTest(testDispatcher) {
        val controller = controllerWithSavedRows(halfWatched, delayMs = 2_000L)
        controller.playQueue(items, startIndex = 1) // starts without waiting for the slow database
        settle()
        assertEquals(0L, player.currentPosition)

        controller.seekTo(5_000L)
        testDispatcher.scheduler.advanceTimeBy(3_000L)
        runCurrent()
        assertEquals("the person's own seek stands", 5_000L, player.currentPosition)
        assertEquals("the speed still arrives", 1.5f, player.playbackParameters.speed, 0.001f)

        controller.playQueueItem(0)
        settle()
        controller.playQueueItem(1)
        settle()
        controller.playQueueItem(2)
        settle()
        testDispatcher.scheduler.advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(2, player.currentMediaItemIndex)
        assertEquals("the second video's place is not used for the third", 0L, player.currentPosition)
        assertEquals(1.25f, player.playbackParameters.speed, 0.001f)
    }

    private companion object {
        const val Player_REPEAT_ALL = androidx.media3.common.Player.REPEAT_MODE_ALL
    }
}
