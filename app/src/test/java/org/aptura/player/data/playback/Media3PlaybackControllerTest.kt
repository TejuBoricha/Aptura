@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.aptura.player.domain.model.TrackLanguages
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.DomainPlaybackState
import org.aptura.player.domain.model.PlayMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests for Media3PlaybackController.
 * Verifies Media3 event mapping into domain states, seek navigation rules, and track selections.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Media3PlaybackControllerTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class MockPlayerState : InvocationHandler {
        val listeners = mutableListOf<Player.Listener>()
        var currentPosition: Long = 0L
        var bufferedPosition: Long = 0L
        var duration: Long = 60000L
        var playbackState: Int = Player.STATE_IDLE
        var isPlaying: Boolean = false
        var playbackParameters = PlaybackParameters(1.0f)
        var repeatMode: Int = Player.REPEAT_MODE_OFF
        var shuffleModeEnabled: Boolean = false
        var lastSeekPosition: Long? = null
        var currentMediaItem: MediaItem? = null
        var currentMediaItemIndex: Int = 0
        var playerError: PlaybackException? = null
        var trackSelectionParameters: TrackSelectionParameters = TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT
        var currentTracks: Tracks = Tracks.EMPTY
        var released: Boolean = false
        var prepareCount: Int = 0

        fun fireStateChange(newState: Int) {
            playbackState = newState
            listeners.forEach { it.onPlaybackStateChanged(newState) }
        }

        fun fireIsPlayingChange(playing: Boolean) {
            isPlaying = playing
            listeners.forEach { it.onIsPlayingChanged(playing) }
        }

        fun fireError(exception: PlaybackException) {
            playerError = exception
            listeners.forEach { it.onPlayerError(exception) }
        }

        override fun invoke(proxy: Any?, method: Method, args: Array<out Any>?): Any? {
            return when (method.name) {
                "addListener" -> {
                    (args?.get(0) as? Player.Listener)?.let { listeners.add(it) }
                    null
                }
                "removeListener" -> {
                    listeners.remove(args?.get(0))
                    null
                }
                "getCurrentPosition" -> currentPosition
                "getBufferedPosition" -> bufferedPosition
                "getDuration" -> duration
                "getPlaybackState" -> playbackState
                "getPlayerError" -> playerError
                "isPlaying" -> isPlaying
                "getCurrentTracks" -> currentTracks
                "getTrackSelectionParameters" -> trackSelectionParameters
                "setTrackSelectionParameters" -> {
                    trackSelectionParameters = args?.get(0) as TrackSelectionParameters
                    null
                }
                "getPlaybackParameters" -> playbackParameters
                "setPlaybackParameters" -> {
                    playbackParameters = args?.get(0) as PlaybackParameters
                    listeners.forEach { it.onPlaybackParametersChanged(playbackParameters) }
                    null
                }
                "setPlaybackSpeed" -> {
                    val speed = args?.get(0) as Float
                    playbackParameters = PlaybackParameters(speed)
                    listeners.forEach { it.onPlaybackParametersChanged(playbackParameters) }
                    null
                }
                "seekTo" -> {
                    lastSeekPosition = args?.get(0) as Long
                    currentPosition = lastSeekPosition ?: 0L
                    null
                }
                "getCurrentMediaItem" -> currentMediaItem
                "getCurrentMediaItemIndex" -> currentMediaItemIndex
                "setMediaItem" -> {
                    currentMediaItem = args?.get(0) as MediaItem
                    null
                }
                "setMediaItems" -> {
                    val list = args?.get(0) as? List<*>
                    currentMediaItem = list?.firstOrNull() as? MediaItem
                    null
                }
                "prepare" -> {
                    prepareCount++
                    null
                }
                "play" -> {
                    isPlaying = true
                    fireIsPlayingChange(true)
                    null
                }
                "pause" -> {
                    isPlaying = false
                    fireIsPlayingChange(false)
                    null
                }
                "setRepeatMode" -> {
                    repeatMode = args?.get(0) as Int
                    null
                }
                "setShuffleModeEnabled" -> {
                    shuffleModeEnabled = args?.get(0) as Boolean
                    null
                }
                "release" -> {
                    released = true
                    null
                }
                // The controller now also asks queue questions (index, next/previous availability, ...). A Java
                // proxy must answer with a real primitive default, never null.
                else -> when (method.returnType) {
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Boolean.TYPE -> false
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        }
    }

    private fun createMockPlayer(): Pair<Player, MockPlayerState> {
        val state = MockPlayerState()
        val player = Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java),
            state
        ) as Player
        return Pair(player, state)
    }

    private fun createController(
        player: Player,
        enablePositionTicker: Boolean = false,
        textRenderer: ApturaTextRenderer? = null
    ): Media3PlaybackController {
        return Media3PlaybackController(
            player = player,
            scope = testScope,
            mainDispatcher = testDispatcher,
            enablePositionTicker = enablePositionTicker,
            apturaTextRenderer = textRenderer
        )
    }

    private val sampleItem1 = DomainMediaItem(
        uri = "content://media/1",
        title = "Track 1",
        durationMs = 60000L,
        sizeBytes = 1048576L,
        mimeType = "video/mp4"
    )

    private val sampleItem2 = DomainMediaItem(
        uri = "content://media/2",
        title = "Track 2",
        durationMs = 120000L,
        sizeBytes = 2097152L,
        mimeType = "video/mp4"
    )

    /** Launch audit BUG-06: the playing video moved up one place, and its next repeat looked like a new video. */
    @Test
    fun repeatingAVideo_afterAnEarlierOneWasRemoved_keepsItsSpeed() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)
        controller.playQueue(listOf(sampleItem1, sampleItem2), startIndex = 1)
        val playing = MediaItem.Builder().setMediaId(sampleItem2.uri).build()
        state.currentMediaItem = playing
        state.currentMediaItemIndex = 1
        controller.setPlaybackSpeed(1.5f)

        state.currentMediaItemIndex = 0 // where the player puts it once the first video is gone
        controller.removeFromQueue(0)
        state.listeners.toList().forEach {
            it.onMediaItemTransition(playing, Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
        }

        assertEquals(1.5f, state.playbackParameters.speed, 0.001f)
    }

    @Test
    fun playbackState_mapsMedia3StatesAccurately() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)

        controller.playbackState.test {
            // Initial state is Idle
            assertEquals(DomainPlaybackState.Idle, awaitItem())

            // Transition to Buffering
            state.fireStateChange(Player.STATE_BUFFERING)
            val buffering = awaitItem()
            assertTrue(buffering is DomainPlaybackState.Buffering)

            // Transition to Ready + Playing
            state.playbackState = Player.STATE_READY
            state.currentPosition = 15000L
            state.duration = 60000L
            state.fireIsPlayingChange(true)
            val ready = awaitItem()
            assertTrue(ready is DomainPlaybackState.Ready)
            val readyState = ready as DomainPlaybackState.Ready
            assertEquals(15000L, readyState.positionMs)
            assertEquals(60000L, readyState.durationMs)
            assertTrue(readyState.isPlaying)

            // Transition to Ended
            state.fireStateChange(Player.STATE_ENDED)
            val ended = awaitItem()
            assertTrue(ended is DomainPlaybackState.Ended)
            assertEquals(60000L, (ended as DomainPlaybackState.Ended).durationMs)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun skipToPrevious_restartsCurrentItem_whenPastThreeSeconds() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)

        controller.playMediaItem(sampleItem1)
        runCurrent()
        state.currentMediaItem = MediaItem.fromUri(sampleItem1.uri)
        state.currentPosition = 5000L // Past 3000ms threshold

        controller.skipToPrevious()
        assertEquals(0L, state.lastSeekPosition)
    }

    @Test
    fun trackSelection_updatesSubtitleState() = runTest(testDispatcher) {
        val (player, _) = createMockPlayer()
        val controller = createController(player)

        controller.trackSelection.test {
            val initial = awaitItem()
            assertFalse(initial.subtitlesEnabled)

            // Enable subtitle track 2
            controller.selectSubtitleTrack(2)
            val enabled = awaitItem()
            assertTrue(enabled.subtitlesEnabled)
            assertEquals(2, enabled.selectedSubtitleTrackIndex)

            // Disable subtitles
            controller.selectSubtitleTrack(null)
            val disabled = awaitItem()
            assertFalse(disabled.subtitlesEnabled)
            assertEquals(null, disabled.selectedSubtitleTrackIndex)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun setPlaybackSpeed_clampsWithinBounds() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)

        // Normal speed
        controller.setPlaybackSpeed(1.5f)
        assertEquals(1.5f, state.playbackParameters.speed, 0.01f)

        // Below minimum clamp 0.1f
        controller.setPlaybackSpeed(0.01f)
        assertEquals(0.1f, state.playbackParameters.speed, 0.01f)

        // Above maximum clamp 4.0f
        controller.setPlaybackSpeed(10.0f)
        assertEquals(4.0f, state.playbackParameters.speed, 0.01f)
    }

    @Test
    fun setPlayMode_updatesRepeatAndShuffleOnPlayer() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)

        controller.setPlayMode(PlayMode.REPEAT_ONE)
        assertEquals(Player.REPEAT_MODE_ONE, state.repeatMode)
        assertFalse(state.shuffleModeEnabled)

        controller.setPlayMode(PlayMode.SHUFFLE)
        assertEquals(Player.REPEAT_MODE_OFF, state.repeatMode)
        assertTrue(state.shuffleModeEnabled)
    }

    @Test
    fun onPlayerError_mapsErrorState_andPreservesErrorOnIdleTransition() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)

        controller.playbackState.test {
            assertEquals(DomainPlaybackState.Idle, awaitItem())

            // Trigger player error
            val exception = PlaybackException("Decoder initialization failed", null, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)
            state.fireError(exception)

            val errorState = awaitItem()
            assertTrue("Expected DomainPlaybackState.Error", errorState is DomainPlaybackState.Error)
            val domainError = errorState as DomainPlaybackState.Error
            assertEquals("DECODER_FAILURE", domainError.errorCode)
            assertFalse("Init failure should not be recoverable", domainError.isRecoverable)

            // Media3 fires STATE_IDLE following an error; verify it does NOT clobber the error state
            state.fireStateChange(Player.STATE_IDLE)
            expectNoEvents()

            cancelAndIgnoreRemainingEvents()
        }
    }

    // Queue navigation (playQueue / skipToNext / skipToPrevious / repeat / shuffle) now lives in the player's own
    // playlist and is covered against a real ExoPlayer in Media3PlaybackControllerQueueTest.

    @Test
    fun stepFrame_pausesAndMovesOneFrameAtATime_withoutDriftingOverManySteps() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)
        state.isPlaying = true
        state.currentPosition = 5000L
        state.duration = 60000L

        controller.stepFrame(forward = true)
        assertFalse("stepping frames pauses playback", state.isPlaying)
        assertEquals(5033L, state.lastSeekPosition) // 1000 ms / 30 fps = 33.33 ms

        controller.stepFrame(forward = true)
        assertEquals(5067L, state.lastSeekPosition)
        controller.stepFrame(forward = true)
        assertEquals("three frames forward from 5000 ms at 30 fps", 5100L, state.lastSeekPosition)

        controller.stepFrame(forward = false)
        controller.stepFrame(forward = false)
        controller.stepFrame(forward = false)
        assertEquals("and three back again lands exactly where it started", 5000L, state.lastSeekPosition)
    }

    @Test
    fun stepFrame_neverSeeksOutsideTheVideo() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)
        state.duration = 60000L

        state.currentPosition = 0L
        controller.stepFrame(forward = false)
        assertEquals(0L, state.lastSeekPosition)

        state.currentPosition = 60000L
        controller.stepFrame(forward = true)
        assertEquals(60000L, state.lastSeekPosition)
    }

    @Test
    fun release_cleansUpListenerAndReleasesPlayer() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)

        assertEquals(1, state.listeners.size)
        assertFalse(state.released)

        controller.release()

        assertEquals(0, state.listeners.size)
        assertTrue(state.released)
    }

    @Test
    fun positionTicker_updatesStatePeriodically_whenPlaying() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player, enablePositionTicker = true)

        controller.playbackState.test {
            assertEquals(DomainPlaybackState.Idle, awaitItem())

            state.playbackState = Player.STATE_READY
            state.currentPosition = 1000L
            state.duration = 60000L
            state.fireIsPlayingChange(true)

            val ready1 = awaitItem()
            assertTrue(ready1 is DomainPlaybackState.Ready)
            assertEquals(1000L, (ready1 as DomainPlaybackState.Ready).positionMs)

            // Advance time past 250ms interval and update position
            state.currentPosition = 1500L
            advanceTimeBy(300L)
            runCurrent()

            val ready2 = awaitItem()
            assertTrue(ready2 is DomainPlaybackState.Ready)
            assertEquals(1500L, (ready2 as DomainPlaybackState.Ready).positionMs)

            // Pause playback to stop the ticker job
            state.fireIsPlayingChange(false)
            val ready3 = awaitItem()
            assertFalse((ready3 as DomainPlaybackState.Ready).isPlaying)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun setSubtitleDelay_updatesStateAndTextRenderer() = runTest(testDispatcher) {
        val (player, _) = createMockPlayer()
        val textRenderer = ApturaTextRenderer(
            output = androidx.media3.exoplayer.text.TextOutput { },
            outputLooper = null
        )
        val controller = createController(player, textRenderer = textRenderer)

        assertEquals(0L, textRenderer.subtitleDelayMs)
        assertEquals(0L, controller.trackSelection.value.subtitleDelayMs)

        controller.setSubtitleDelay(750L)
        assertEquals(750L, textRenderer.subtitleDelayMs)
        assertEquals(750L, controller.trackSelection.value.subtitleDelayMs)

        controller.setSubtitleDelay(-300L)
        assertEquals(-300L, textRenderer.subtitleDelayMs)
        assertEquals(-300L, controller.trackSelection.value.subtitleDelayMs)
    }

    @Test
    fun playMediaItem_resetsSubtitleDelay() = runTest(testDispatcher) {
        val (player, _) = createMockPlayer()
        val textRenderer = ApturaTextRenderer(
            output = androidx.media3.exoplayer.text.TextOutput { },
            outputLooper = null
        )
        val controller = createController(player, textRenderer = textRenderer)

        controller.setSubtitleDelay(1200L)
        assertEquals(1200L, textRenderer.subtitleDelayMs)
        assertEquals(1200L, controller.trackSelection.value.subtitleDelayMs)

        controller.playMediaItem(sampleItem1)
        assertEquals(0L, textRenderer.subtitleDelayMs)
        assertEquals(0L, controller.trackSelection.value.subtitleDelayMs)
    }

    /** Launch audit BUG-07: the fallback used to replace the choice, so the rest of the queue started in software. */
    @Test
    fun aVideoThatFellBackToSoftware_leavesTheNextOneOnTheChosenDecoder_withOneRestart() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)
        controller.playQueue(listOf(sampleItem1, sampleItem2), startIndex = 0)
        runCurrent()
        state.currentMediaItem = MediaItem.Builder().setMediaId(sampleItem1.uri).build()
        state.fireError(
            PlaybackException("Hardware decode failed", null, PlaybackException.ERROR_CODE_DECODING_FAILED)
        )
        assertEquals("the failed video uses software", 2, controller.currentDecoderStrategy)

        state.playerError = null
        state.playbackState = Player.STATE_READY
        state.prepareCount = 0
        val next = MediaItem.Builder().setMediaId(sampleItem2.uri).build()
        state.currentMediaItem = next
        state.currentMediaItemIndex = 1
        state.listeners.toList().forEach {
            it.onMediaItemTransition(next, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        }
        runCurrent()

        assertEquals(0, controller.currentDecoderStrategy)
        assertEquals(0, controller.decoderStrategy.value)
        assertFalse(controller.isCompatibilityMode.value)
        assertNull(controller.compatibilityNotice.value)
        assertEquals("the codecs are chosen again exactly once", 1, state.prepareCount)
    }

    @Test
    fun onPlayerError_whenSoftwareFallbackAlsoFails_clearsCompatibilityNotice() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)

        controller.playMediaItem(sampleItem1)
        runCurrent()
        state.currentMediaItem = MediaItem.fromUri(sampleItem1.uri)

        // First decoding failure triggers automatic software fallback and sets compatibility notice
        val decodeError = PlaybackException("Hardware decode failed", null, PlaybackException.ERROR_CODE_DECODING_FAILED)
        state.fireError(decodeError)

        assertTrue(controller.isCompatibilityMode.value)
        assertEquals("Playing in compatibility mode (Software Decoder)", controller.compatibilityNotice.value)

        // Second decoding failure (software decoder also failed) enters terminal Error state and clears notice
        val swDecodeError = PlaybackException("Software decode failed (HEVC Main10)", null, PlaybackException.ERROR_CODE_DECODING_FAILED)
        state.fireError(swDecodeError)

        assertFalse("Compatibility mode flag must be cleared on terminal error", controller.isCompatibilityMode.value)
        assertNull("Compatibility notice must not remain over terminal error dialog", controller.compatibilityNotice.value)
        val finalState = controller.playbackState.value
        assertTrue(finalState is DomainPlaybackState.Error)
        val errorState = finalState as DomainPlaybackState.Error
        assertEquals("UNSUPPORTED_PROFILE", errorState.errorCode)
        assertEquals("Open video in an external player app", errorState.suggestedAction)
    }

    @Test
    fun onPlayerError_whenAudioDecodeFailsWithSingleAudioTrack_mapsToAudioInitFailedWithoutVideoSoftwareFallback() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)

        controller.playMediaItem(sampleItem1)
        runCurrent()
        state.currentMediaItem = MediaItem.fromUri(sampleItem1.uri)

        val dtsError = PlaybackException(
            "MediaCodecAudioRenderer error, format=Format(2, null, null, audio/vnd.dts, null, -1, en)",
            null,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        )
        state.fireError(dtsError)

        assertFalse("Audio error must not engage video software fallback", controller.isCompatibilityMode.value)
        assertEquals(0, controller.currentDecoderStrategy)
        val finalState = controller.playbackState.value
        assertTrue(finalState is DomainPlaybackState.Error)
        assertEquals("AUDIO_INIT_FAILED", (finalState as DomainPlaybackState.Error).errorCode)
    }
    // --- Audit FUNC-10: an audio track the device cannot decode is listed, but cannot be chosen or fallen back to ---

    private fun audioGroup(id: String, mime: String, support: Int, selected: Boolean): Tracks.Group {
        val format = Format.Builder().setId(id).setSampleMimeType(mime).setChannelCount(2).setLanguage("en").build()
        return Tracks.Group(TrackGroup(id, format), false, intArrayOf(support), booleanArrayOf(selected))
    }

    private fun aacSelected() = audioGroup("aac", "audio/mp4a-latm", C.FORMAT_HANDLED, selected = true)
    private fun trueHdUnsupported() = audioGroup("truehd", "audio/true-hd", C.FORMAT_UNSUPPORTED_TYPE, selected = false)
    private fun ac3Supported() = audioGroup("ac3", "audio/ac3", C.FORMAT_HANDLED, selected = false)

    private fun publishTracks(state: MockPlayerState, vararg groups: Tracks.Group) {
        val tracks = Tracks(groups.toList())
        state.currentTracks = tracks
        state.listeners.forEach { it.onTracksChanged(tracks) }
    }

    @Test
    fun anAudioTrackTheDeviceCannotDecode_isListedButMarkedUnsupported() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)

        publishTracks(state, aacSelected(), trueHdUnsupported(), ac3Supported())

        val tracks = controller.trackSelection.value.availableAudioTracks
        assertEquals("all three are listed", 3, tracks.size)
        assertEquals(listOf(true, false, true), tracks.map { it.isSupported })
    }

    @Test
    fun anUnsupportedAudioTrack_cannotBeSelected() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)
        publishTracks(state, aacSelected(), trueHdUnsupported())

        controller.selectAudioTrack(1)

        assertEquals("the choice stays on the track that plays", 0, controller.trackSelection.value.selectedAudioTrackIndex)
        assertTrue("no override was sent to the player", state.trackSelectionParameters.overrides.isEmpty())
    }

    @Test
    fun aSupportedAudioTrack_canStillBeSelected() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)
        publishTracks(state, aacSelected(), trueHdUnsupported(), ac3Supported())

        controller.selectAudioTrack(2)

        assertEquals(2, controller.trackSelection.value.selectedAudioTrackIndex)
        assertEquals(1, state.trackSelectionParameters.overrides.size)
    }

    /** Launch audit ADD-01: a choice by hand is kept for the folder; one the player makes after a failure is not. */
    @Test
    fun choosingTracks_savesTheirLanguages_andSubtitlesOffForgetsThem() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val saved = mutableListOf<TrackLanguages>()
        val controller = Media3PlaybackController(
            player = player,
            scope = testScope,
            mainDispatcher = testDispatcher,
            enablePositionTicker = false,
            ioDispatcher = testDispatcher,
            saveLanguages = { _, languages -> saved += languages }
        )
        controller.playMediaItem(sampleItem1)
        runCurrent()
        val japanese = Format.Builder().setId("ja").setSampleMimeType("audio/ac3").setLanguage("ja").build()
        val english = Format.Builder().setId("sub").setSampleMimeType("application/x-subrip").setLanguage("en").build()
        publishTracks(
            state,
            aacSelected(),
            Tracks.Group(TrackGroup("ja", japanese), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false)),
            Tracks.Group(TrackGroup("sub", english), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false))
        )

        controller.selectAudioTrack(1)
        controller.selectSubtitleTrack(0)
        runCurrent()
        assertEquals(TrackLanguages("ja", "en"), saved.last())
        assertEquals(listOf("ja"), state.trackSelectionParameters.preferredAudioLanguages.toList())
        assertEquals(listOf("en"), state.trackSelectionParameters.preferredTextLanguages.toList())

        controller.selectSubtitleTrack(null)
        runCurrent()
        assertEquals(TrackLanguages("ja", null), saved.last())
        assertTrue("subtitles stay off", C.TRACK_TYPE_TEXT in state.trackSelectionParameters.disabledTrackTypes)
    }

    @Test
    fun whenTheAudioFails_theFallbackSkipsATrackTheDeviceCannotDecode() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)
        controller.playMediaItem(sampleItem1)
        runCurrent()
        state.currentMediaItem = MediaItem.fromUri(sampleItem1.uri)
        publishTracks(state, aacSelected(), trueHdUnsupported(), ac3Supported())

        state.fireError(PlaybackException("audio track init failed", null, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        runCurrent()

        assertEquals("it moves to the AC-3 track, not the one with no decoder", 2, controller.trackSelection.value.selectedAudioTrackIndex)
    }

    @Test
    fun whenTheAudioFails_andEveryOtherTrackIsUnsupported_thereIsNoFallback_andTheErrorIsShown() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val controller = createController(player)
        controller.playMediaItem(sampleItem1)
        runCurrent()
        state.currentMediaItem = MediaItem.fromUri(sampleItem1.uri)
        publishTracks(state, aacSelected(), trueHdUnsupported())

        state.fireError(PlaybackException("audio track init failed", null, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        runCurrent()

        assertEquals(0, controller.trackSelection.value.selectedAudioTrackIndex)
        assertTrue(controller.playbackState.value is DomainPlaybackState.Error)
    }

    @Test
    fun privateMode_omitsArtworkDataFromMediaItem() = runTest(testDispatcher) {
        val (player, state) = createMockPlayer()
        val dummyArtwork = ByteArray(10) { 1 }
        val controller = Media3PlaybackController(
            player = player,
            scope = testScope,
            mainDispatcher = testDispatcher,
            enablePositionTicker = false,
            artworkProvider = { dummyArtwork },
            isPrivateMode = { true }
        )

        controller.playMediaItem(sampleItem1)
        runCurrent()

        val item = state.currentMediaItem
        assertTrue(item != null)
        assertNull(item?.mediaMetadata?.artworkData)
        assertEquals("Aptura", item?.mediaMetadata?.title?.toString())
        assertEquals("Aptura", item?.mediaMetadata?.displayTitle?.toString())
    }
}
