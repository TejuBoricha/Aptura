package org.aptura.player.ui.player

import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.aptura.player.domain.model.Bookmark
import org.aptura.player.domain.model.Chapter
import org.aptura.player.data.playback.PlaybackProgressRecorder
import org.aptura.player.data.playback.saveProgressOf
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.DomainPlaybackQueue
import org.aptura.player.domain.model.DomainPlaybackState
import org.aptura.player.domain.model.DomainTrackInfo
import org.aptura.player.domain.model.DomainTrackSelection
import org.aptura.player.domain.model.EqualizerPreset
import org.aptura.player.domain.model.PictureAdjustmentState
import org.aptura.player.domain.model.PlaybackStatsInfo
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.domain.model.SavedQueue
import org.aptura.player.domain.repository.MediaRepository
import org.aptura.player.domain.repository.PlaybackController
import org.aptura.player.domain.usecase.SleepTimer
import kotlinx.coroutines.CoroutineScope
import org.aptura.player.ui.library.MediaLibraryUiState
import org.aptura.player.ui.library.MediaLibraryViewModel
import org.aptura.player.ui.library.buildPlayQueueRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit test suite for PlayerViewModel.
 * Verifies UDF state emissions, 5s auto-hide HUD, multi-tap seek accumulation,
 * scrub timeline precision, aspect ratio cycling, speed ladders, and progress restoration.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    /**
     * `inner` so its sleep timer runs on this test's scheduler: the timer belongs to the controller (it outlives the
     * screen), so the fake owns a real one, wired to the fake player like Media3PlaybackController wires its own.
     */
    private inner class FakePlaybackController(
        override val appliesItemSettings: Boolean = false
    ) : PlaybackController {
        val _playbackState = MutableStateFlow<DomainPlaybackState>(DomainPlaybackState.Idle)
        override val playbackState: StateFlow<DomainPlaybackState> = _playbackState.asStateFlow()

        val _playbackQueue = MutableStateFlow(DomainPlaybackQueue())
        override val playbackQueue: StateFlow<DomainPlaybackQueue> = _playbackQueue.asStateFlow()

        val _trackSelection = MutableStateFlow(DomainTrackSelection())
        override val trackSelection: StateFlow<DomainTrackSelection> = _trackSelection.asStateFlow()

        val _playbackStats = MutableStateFlow(PlaybackStatsInfo())
        override val playbackStats: StateFlow<PlaybackStatsInfo> = _playbackStats.asStateFlow()
        var isStatsObservationEnabled: Boolean = false
        override fun setStatsObservationActive(active: Boolean) {
            isStatsObservationEnabled = active
        }

        val _failedCodecName = MutableStateFlow<String?>(null)
        override val failedCodecName: StateFlow<String?> = _failedCodecName.asStateFlow()

        val _failureReason = MutableStateFlow<String?>(null)
        override val failureReason: StateFlow<String?> = _failureReason.asStateFlow()

        val _audioSessionIds = MutableStateFlow(0)
        override val audioSessionIds: StateFlow<Int> = _audioSessionIds.asStateFlow()

        /** Mirrors Media3PlaybackController's 250 ms position ticker: a *new* Ready state per tick. */
        fun emitPlayingTick(positionMs: Long) {
            val current = _playbackState.value as? DomainPlaybackState.Ready
            _playbackState.value = DomainPlaybackState.Ready(
                positionMs = positionMs,
                durationMs = current?.durationMs ?: 0L,
                isPlaying = true,
                playbackSpeed = current?.playbackSpeed ?: 1.0f,
                bufferedPositionMs = positionMs + 30_000L
            )
        }

        var lastPlayedItem: DomainMediaItem? = null
        var isPlaying = false
        var lastSeekPosition: Long? = null
        var lastSpeed: Float? = null
        var lastAudioTrackIndex: Int? = null
        var lastSubtitleTrackIndex: Int? = null

        override suspend fun playMediaItem(item: DomainMediaItem) {
            lastPlayedItem = item
            isPlaying = true
            _playbackState.value = DomainPlaybackState.Ready(
                positionMs = 0L,
                durationMs = item.durationMs,
                isPlaying = true,
                playbackSpeed = lastSpeed ?: 1.0f
            )
        }

        /** While set, a queue takes until its completion to load, like the real player's subtitle lookup. */
        var loading: CompletableDeferred<Unit>? = null

        override suspend fun playQueue(items: List<DomainMediaItem>, startIndex: Int) {
            loading?.await()
            _playbackQueue.value = DomainPlaybackQueue(items, startIndex)
            if (items.isNotEmpty()) {
                playMediaItem(items[startIndex])
            }
        }

        override suspend fun play() {
            isPlaying = true
            val current = _playbackState.value
            if (current is DomainPlaybackState.Ready) {
                _playbackState.value = current.copy(isPlaying = true)
            }
        }

        override suspend fun pause() {
            isPlaying = false
            val current = _playbackState.value
            if (current is DomainPlaybackState.Ready) {
                _playbackState.value = current.copy(isPlaying = false)
            }
        }

        override suspend fun seekTo(positionMs: Long) {
            lastSeekPosition = positionMs
            val current = _playbackState.value
            if (current is DomainPlaybackState.Ready) {
                _playbackState.value = current.copy(positionMs = positionMs)
            }
        }

        var volume = 1f
        val volumeHistory = mutableListOf<Float>()
        var stopAfterCurrentItem = false

        override suspend fun setVolume(volume: Float) {
            this.volume = volume
            volumeHistory += volume
        }

        override suspend fun setStopAfterCurrentItem(enabled: Boolean) {
            stopAfterCurrentItem = enabled
        }

        override val sleepTimer = SleepTimer(
            scope = CoroutineScope(testDispatcher),
            clock = { testDispatcher.scheduler.currentTime },
            playbackState = playbackState,
            pause = { pause() },
            setVolume = { setVolume(it) },
            setStopAfterCurrentItem = { setStopAfterCurrentItem(it) }
        )

        /** What the view model last told the player about parking at the end of each video (null: never told). */
        var pauseAtEndOfItems: Boolean? = null

        override suspend fun setPauseAtEndOfItems(enabled: Boolean) {
            pauseAtEndOfItems = enabled
        }

        var lastSubtitleDelay: Long? = null
        var lastAudioDelay: Long? = null
        var skipSilenceEnabled: Boolean = false
        val steppedFrames = mutableListOf<Boolean>()

        override suspend fun setSkipSilenceEnabled(enabled: Boolean) {
            skipSilenceEnabled = enabled
        }

        override suspend fun stepFrame(forward: Boolean) {
            steppedFrames += forward
        }

        override suspend fun skipToNext() {
            val queue = _playbackQueue.value
            if (queue.hasNext) {
                val nextIndex = queue.currentIndex + 1
                _playbackQueue.value = queue.copy(currentIndex = nextIndex)
                if (nextIndex in queue.items.indices) {
                    playMediaItem(queue.items[nextIndex])
                }
            }
        }

        override suspend fun skipToPrevious() {
            val queue = _playbackQueue.value
            if (queue.hasPrevious) {
                val prevIndex = queue.currentIndex - 1
                _playbackQueue.value = queue.copy(currentIndex = prevIndex)
                if (prevIndex in queue.items.indices) {
                    playMediaItem(queue.items[prevIndex])
                }
            }
        }

        override suspend fun setPlaybackSpeed(speed: Float) {
            lastSpeed = speed
            _trackSelection.value = _trackSelection.value.copy(playbackSpeed = speed)
            val current = _playbackState.value
            if (current is DomainPlaybackState.Ready) {
                _playbackState.value = current.copy(playbackSpeed = speed)
            }
        }

        override suspend fun setPlayMode(mode: PlayMode) {
            _playbackQueue.value = _playbackQueue.value.copy(playMode = mode)
        }

        override suspend fun selectAudioTrack(index: Int?) {
            lastAudioTrackIndex = index
            _trackSelection.value = _trackSelection.value.copy(selectedAudioTrackIndex = index)
        }

        override suspend fun selectSubtitleTrack(index: Int?) {
            lastSubtitleTrackIndex = index
            _trackSelection.value = _trackSelection.value.copy(selectedSubtitleTrackIndex = index)
        }

        override suspend fun setSubtitleDelay(delayMs: Long) {
            lastSubtitleDelay = delayMs
            _trackSelection.value = _trackSelection.value.copy(subtitleDelayMs = delayMs)
        }

        override suspend fun setAudioDelay(delayMs: Long) {
            lastAudioDelay = delayMs
            _trackSelection.value = _trackSelection.value.copy(audioDelayMs = delayMs)
        }

        var lastExternalSubtitleUri: String? = null
        var lastExternalSubtitleMimeType: String? = null
        var lastExternalSubtitleLabel: String? = null
        var lastDecoderStrategy: Int? = null

        val _isCompatibilityMode = MutableStateFlow(false)
        override val isCompatibilityMode: StateFlow<Boolean> = _isCompatibilityMode.asStateFlow()

        val _compatibilityNotice = MutableStateFlow<String?>(null)
        override val compatibilityNotice: StateFlow<String?> = _compatibilityNotice.asStateFlow()

        var hasRemovedExternalSubtitles = false

        override suspend fun addExternalSubtitle(uri: String, mimeType: String, label: String) {
            lastExternalSubtitleUri = uri
            lastExternalSubtitleMimeType = mimeType
            lastExternalSubtitleLabel = label
        }

        var lastExternalSubtitles: List<org.aptura.player.domain.model.DomainExternalSubtitle>? = null
        override suspend fun addExternalSubtitles(subtitles: List<org.aptura.player.domain.model.DomainExternalSubtitle>) {
            lastExternalSubtitles = subtitles
        }

        var removedExternalSubtitleLabel: String? = null
        override suspend fun removeExternalSubtitle(trackLabel: String) {
            removedExternalSubtitleLabel = trackLabel
        }

        override suspend fun removeExternalSubtitles() {
            hasRemovedExternalSubtitles = true
            lastExternalSubtitleUri = null
            lastExternalSubtitleMimeType = null
            lastExternalSubtitleLabel = null
        }

        val _decoderStrategy = MutableStateFlow(0)
        override val decoderStrategy: StateFlow<Int> = _decoderStrategy.asStateFlow()

        override suspend fun setDecoderStrategy(strategy: Int) {
            lastDecoderStrategy = strategy
            _decoderStrategy.value = strategy
        }

        var retryCalls = 0

        override suspend fun retryPlayback() {
            retryCalls++
        }

        override suspend fun playQueueItem(index: Int) {
            val queue = _playbackQueue.value
            if (index in queue.items.indices) {
                _playbackQueue.value = queue.copy(currentIndex = index)
                playMediaItem(queue.items[index])
            }
        }

        override suspend fun addToQueue(item: DomainMediaItem) {
            val queue = _playbackQueue.value
            _playbackQueue.value = queue.copy(items = queue.items + item)
        }

        override suspend fun playNext(item: DomainMediaItem) {
            val queue = _playbackQueue.value
            val insertIndex = (queue.currentIndex + 1).coerceAtMost(queue.items.size)
            val newItems = queue.items.toMutableList().apply { add(insertIndex, item) }
            _playbackQueue.value = queue.copy(items = newItems)
        }

        override suspend fun removeFromQueue(index: Int) {
            val queue = _playbackQueue.value
            if (index in queue.items.indices) {
                val newItems = queue.items.toMutableList().apply { removeAt(index) }
                val newIndex = when {
                    index < queue.currentIndex -> queue.currentIndex - 1
                    index == queue.currentIndex -> queue.currentIndex.coerceAtMost(newItems.size - 1)
                    else -> queue.currentIndex
                }
                _playbackQueue.value = queue.copy(items = newItems, currentIndex = newIndex)
            }
        }

        override suspend fun moveQueueItem(fromIndex: Int, toIndex: Int) {
            val queue = _playbackQueue.value
            if (fromIndex in queue.items.indices && toIndex in queue.items.indices) {
                val newItems = queue.items.toMutableList()
                val item = newItems.removeAt(fromIndex)
                newItems.add(toIndex, item)
                _playbackQueue.value = queue.copy(items = newItems)
            }
        }

        override suspend fun closeQueue() {
            _playbackQueue.value = DomainPlaybackQueue()
        }

        override suspend fun clearQueue() {
            val queue = _playbackQueue.value
            val current = queue.currentItem
            _playbackQueue.value = if (current != null) queue.copy(items = listOf(current), currentIndex = 0) else DomainPlaybackQueue()
        }

        override suspend fun restoreClearedQueue(
            beforeCurrent: List<DomainMediaItem>,
            afterCurrent: List<DomainMediaItem>
        ) {
            val queue = _playbackQueue.value
            val current = queue.currentItem ?: return
            _playbackQueue.value = queue.copy(
                items = beforeCurrent + current + afterCurrent,
                currentIndex = beforeCurrent.size
            )
        }

        override suspend fun release() {}
    }

    private class FakeMediaRepository : MediaRepository {
        val items = mutableMapOf<String, DomainMediaItem>()
        val savedPositions = mutableMapOf<String, Pair<Long, Boolean>>()

        override fun getAllVideos(): Flow<List<DomainMediaItem>> = MutableStateFlow(items.values.toList())
        override fun getAllFolders(): Flow<List<String>> = MutableStateFlow(emptyList())

        override suspend fun getVideoByUri(uri: String): DomainMediaItem? = items[uri]

        override suspend fun savePlaybackPosition(uri: String, positionMs: Long, isCompleted: Boolean) {
            savedPositions[uri] = positionMs to isCompleted
            // The real repository updates the row, and the next read sees it.
            items[uri]?.let { items[uri] = it.copy(playbackPositionMs = positionMs, isCompleted = isCompleted) }
        }

        override suspend fun removeVideoFromLibrary(uri: String) {
            items.remove(uri)
        }

        override suspend fun removeVideosByUriPrefix(uriPrefix: String) {
            val keys = items.keys.filter { it.startsWith(uriPrefix) }
            keys.forEach { items.remove(it) }
        }

        override suspend fun renameVideo(
            uri: String,
            newName: String,
            newUri: String?,
            newDisplayName: String?
        ) {
            items[uri]?.let {
                items.remove(uri)
                items[newUri ?: uri] = it.copy(title = newName)
            }
        }

        override suspend fun hideVideo(uri: String) {}
        override suspend fun restoreHiddenVideos() {}
        override fun getHiddenVideoCount(): Flow<Int> = MutableStateFlow(0)

        val bookmarksState = MutableStateFlow<List<Bookmark>>(emptyList())
        private var nextBookmarkId = 1L

        override fun getBookmarks(mediaUri: String): Flow<List<Bookmark>> {
            return bookmarksState.map { list -> list.filter { it.mediaUri == mediaUri } }
        }

        override suspend fun addBookmark(mediaUri: String, timestampMs: Long, note: String): Long {
            val id = nextBookmarkId++
            val item = Bookmark(id, mediaUri, timestampMs, note, System.currentTimeMillis() / 1000)
            bookmarksState.value = bookmarksState.value + item
            return id
        }

        override suspend fun deleteBookmark(id: Long) {
            bookmarksState.value = bookmarksState.value.filter { it.id != id }
        }

        override fun getMissingVideoCount(): Flow<Int> = MutableStateFlow(items.values.count { it.isMissing })

        override suspend fun clearMissingVideos() {
            val missingUris = items.values.filter { it.isMissing }.map { it.uri }
            missingUris.forEach { items.remove(it) }
        }

        var lastSavedPreferencesUri: String? = null
        var lastSavedResizeMode: String? = null
        var lastSavedResizeModeOverridden: Boolean? = null
        var lastSavedSpeed: Float? = null
        var lastSavedSpeedOverridden: Boolean? = null
        var lastSavedDecoderStrategy: Int? = null
        var lastSavedAudioDelayOverridden: Boolean? = null
        var savedPreferencesCount = 0

        override suspend fun savePlaybackPreferences(
            uri: String,
            resizeMode: String,
            playbackSpeed: Float,
            decoderStrategy: Int?,
            audioDelayMs: Long,
            subtitleDelayMs: Long,
            audioDelayOverridden: Boolean,
            resizeModeOverridden: Boolean,
            speedOverridden: Boolean
        ) {
            lastSavedPreferencesUri = uri
            lastSavedResizeMode = resizeMode
            lastSavedResizeModeOverridden = resizeModeOverridden
            lastSavedSpeed = playbackSpeed
            lastSavedSpeedOverridden = speedOverridden
            lastSavedDecoderStrategy = decoderStrategy
            lastSavedAudioDelayOverridden = audioDelayOverridden
            savedPreferencesCount++
            items[uri]?.let {
                items[uri] = it.copy(
                    resizeMode = resizeMode,
                    resizeModeOverridden = resizeModeOverridden,
                    playbackSpeed = playbackSpeed,
                    speedOverridden = speedOverridden,
                    decoderStrategy = decoderStrategy,
                    audioDelayMs = audioDelayMs,
                    audioDelayOverridden = audioDelayOverridden,
                    subtitleDelayMs = subtitleDelayMs
                )
            }
        }

        var lastResetPreferencesUri: String? = null
        override suspend fun resetPlaybackPreferences(uri: String) {
            lastResetPreferencesUri = uri
            items[uri]?.let {
                items[uri] = it.copy(
                    resizeMode = "FIT",
                    resizeModeOverridden = false,
                    playbackSpeed = 1.0f,
                    speedOverridden = false,
                    decoderStrategy = null,
                    audioDelayMs = 0L,
                    audioDelayOverridden = false,
                    subtitleDelayMs = 0L
                )
            }
        }

        var clearAudioDelayOverridesCount = 0
        override suspend fun clearAllAudioDelayOverrides() {
            clearAudioDelayOverridesCount++
            items.keys.forEach { uri ->
                items[uri]?.let {
                    items[uri] = it.copy(audioDelayOverridden = false, audioDelayMs = 0L)
                }
            }
        }

        override suspend fun clearAllPlaybackHistory() {
            items.keys.forEach { uri ->
                items[uri]?.let {
                    items[uri] = it.copy(playbackPositionMs = 0L, isCompleted = false)
                }
            }
        }

        val chaptersMap = mutableMapOf<String, List<Chapter>>()
        override suspend fun getChapters(uri: String): List<Chapter> = chaptersMap[uri] ?: emptyList()
    }

    private val sampleVideo = DomainMediaItem(
        uri = "content://media/1",
        title = "Interstellar",
        durationMs = 10140000L, // 2h 49m
        sizeBytes = 4294967296L,
        mimeType = "video/mp4",
        playbackPositionMs = 50000L,
        isCompleted = false
    )

    @Test
    fun loadAndPlay_startsPlayback_andSetsInitialState() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertFalse(viewModel.uiState.value.isPlaying)

        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        val state = viewModel.uiState.value
        assertEquals(sampleVideo.uri, state.videoUri)
        assertEquals("Interstellar", state.videoTitle)
        assertEquals(sampleVideo.durationMs, state.durationMs)
        assertTrue(state.isPlaying)
        assertTrue(state.isControlsVisible)

        viewModel.clearForTesting()
    }

    @Test
    fun loadAndPlay_whenSavedPositionGreaterThan3s_restoresWithComfortPreRoll() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val videoWithProgress = sampleVideo.copy(playbackPositionMs = 45000L) // 45s
        repository.items[videoWithProgress.uri] = videoWithProgress

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(videoWithProgress.uri)
        runCurrent()

        // Expect pre-roll comfort window of 2s: 45000L - 2000L = 43000L (spec/12A §3.3)
        assertEquals(43000L, controller.lastSeekPosition)
        viewModel.clearForTesting()
    }

    @Test
    fun togglePlayPause_whenPlaying_pausesAndPersistsProgress() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        recordProgress(controller, repository)
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        // Set position to 12000ms
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 12000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()

        viewModel.togglePlayPause()
        runCurrent()

        assertFalse(controller.isPlaying)
        assertEquals(12000L, repository.savedPositions[sampleVideo.uri]?.first)
        assertEquals(false, repository.savedPositions[sampleVideo.uri]?.second)
        viewModel.clearForTesting()
    }

    @Test
    fun togglePlayPause_whenEnded_restartsFromZero() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ended(durationMs = sampleVideo.durationMs)
        runCurrent()

        assertTrue(viewModel.uiState.value.isEnded)

        viewModel.togglePlayPause()
        runCurrent()

        assertEquals(0L, controller.lastSeekPosition)
        assertTrue(controller.isPlaying)
        assertFalse(viewModel.uiState.value.isEnded)
        viewModel.clearForTesting()
    }

    @Test
    fun seekRelative_singleStep_seeksAndDisplaysFeedback() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 30000L,
            durationMs = 60000L,
            isPlaying = true
        )
        runCurrent()

        viewModel.seekRelative(10000L) // +10s
        runCurrent()

        assertEquals(40000L, controller.lastSeekPosition)
        assertEquals(10, viewModel.uiState.value.seekDeltaSeconds)

        // Advance past feedback delay (1200ms)
        advanceTimeBy(1300L)
        runCurrent()
        assertNull(viewModel.uiState.value.seekDeltaSeconds)
        viewModel.clearForTesting()
    }

    /** A video that is playing at 1:00 and whose length the player does not know (reported as 0). */
    private fun TestScope.playingWithUnknownLength(
        controller: FakePlaybackController,
        isSeekable: Boolean = true
    ): PlayerViewModel {
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 60000L,
            durationMs = 0L,
            isPlaying = true,
            isSeekable = isSeekable
        )
        runCurrent()
        return viewModel
    }

    @Test
    fun seekRelative_withUnknownLength_movesFromWhereTheVideoIs() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = playingWithUnknownLength(controller)

        viewModel.seekRelative(10000L)
        runCurrent()

        assertEquals(70000L, controller.lastSeekPosition)
        viewModel.clearForTesting()
    }

    @Test
    fun swipeSeek_withUnknownLength_movesFromWhereTheVideoIs() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = playingWithUnknownLength(controller)

        viewModel.onHorizontalSwipeSeekStart()
        viewModel.onHorizontalSwipeSeek(-20000L)
        viewModel.onHorizontalSwipeSeekCommit()
        runCurrent()

        assertEquals(40000L, controller.lastSeekPosition)
        viewModel.clearForTesting()
    }

    @Test
    fun aVideoThatCannotSeek_staysWhereItIsAndSaysSo() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = playingWithUnknownLength(controller, isSeekable = false)
        val before = controller.lastSeekPosition

        viewModel.seekRelative(10000L)
        runCurrent()

        assertEquals(before, controller.lastSeekPosition)
        assertNull(viewModel.uiState.value.seekDeltaSeconds)
        viewModel.clearForTesting()
    }

    @Test
    fun seekRelative_multiTapAccumulation_accumulatesWithinThreshold() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 20000L,
            durationMs = 100000L,
            isPlaying = true
        )
        runCurrent()

        viewModel.seekRelative(10000L) // First tap: +10s
        runCurrent()
        assertEquals(10, viewModel.uiState.value.seekDeltaSeconds)

        advanceTimeBy(200L) // Under 800ms threshold
        viewModel.seekRelative(10000L) // Second tap: accumulates to +20s
        runCurrent()
        assertEquals(20, viewModel.uiState.value.seekDeltaSeconds)

        advanceTimeBy(200L)
        viewModel.seekRelative(10000L) // Third tap: accumulates to +30s
        runCurrent()
        assertEquals(30, viewModel.uiState.value.seekDeltaSeconds)

        advanceTimeBy(1300L)
        runCurrent()
        assertNull(viewModel.uiState.value.seekDeltaSeconds)
        viewModel.clearForTesting()
    }

    @Test
    fun onScrub_updatesScrubPosition_andSeeksOnEnd() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        viewModel.onScrubStart(15000L)
        assertTrue(viewModel.uiState.value.isScrubbing)
        assertEquals(15000L, viewModel.uiState.value.scrubPositionMs)
        assertEquals(15000L, viewModel.uiState.value.effectivePositionMs)

        viewModel.onScrubMove(25000L)
        assertEquals(25000L, viewModel.uiState.value.scrubPositionMs)

        viewModel.onScrubEnd()
        runCurrent()

        assertFalse(viewModel.uiState.value.isScrubbing)
        assertEquals(25000L, controller.lastSeekPosition)
        viewModel.clearForTesting()
    }

    /** Audit A11Y-01: with a screen reader on, hiding the controls leaves nothing to reach, so they stay. */
    @Test
    fun controlsStayOpen_whenAScreenReaderIsOn() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        viewModel.setAccessibilityControlsPolicy(keepVisible = true, autoHideDelayMs = 5_000L)
        runCurrent()

        advanceTimeBy(60_000L)
        runCurrent()
        assertTrue("controls must not auto-hide under a screen reader", viewModel.uiState.value.isControlsVisible)

        // The person can still hide them on purpose, and when the screen reader goes off the timer is back.
        viewModel.setAccessibilityControlsPolicy(keepVisible = false, autoHideDelayMs = 5_000L)
        runCurrent()
        advanceTimeBy(5_100L)
        runCurrent()
        assertFalse(viewModel.uiState.value.isControlsVisible)
        viewModel.clearForTesting()
    }

    /** Audit A11Y-01: the system's "time to take action" setting stretches the delay, never shortens it. */
    @Test
    fun controlsAutoHide_usesTheSystemRecommendedDelay_whenItIsLonger() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        viewModel.setAccessibilityControlsPolicy(keepVisible = false, autoHideDelayMs = 20_000L)
        runCurrent()

        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue("still within the longer delay", viewModel.uiState.value.isControlsVisible)
        advanceTimeBy(10_500L)
        runCurrent()
        assertFalse(viewModel.uiState.value.isControlsVisible)

        viewModel.setAccessibilityControlsPolicy(keepVisible = false, autoHideDelayMs = 1_000L)
        viewModel.showControls()
        runCurrent()
        advanceTimeBy(1_500L)
        runCurrent()
        assertTrue("a shorter value is ignored; the default 5 s applies", viewModel.uiState.value.isControlsVisible)
        viewModel.clearForTesting()
    }

    @Test
    fun controlsAutoHide_whenPlaying_hidesAfter5Seconds() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        assertTrue(viewModel.uiState.value.isControlsVisible)

        // Advance 5000ms
        advanceTimeBy(5100L)
        runCurrent()

        assertFalse(viewModel.uiState.value.isControlsVisible)
        viewModel.clearForTesting()
    }

    /**
     * Regression (audit P0-01): the real Media3PlaybackController emits a *new* Ready state every 250 ms
     * while playing. Every one of those emissions used to restart the 5 s auto-hide timer, so the HUD
     * never hid. The static-state test above cannot see this; this one replays the real stream.
     */
    @Test
    fun controlsAutoHide_whilePositionTicksEvery250ms_hidesAfter5Seconds() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        assertTrue(viewModel.uiState.value.isControlsVisible)

        var positionMs = 0L
        repeat(16) { // t = 4.0 s: still inside the 5 s window
            advanceTimeBy(250L)
            positionMs += 250L
            controller.emitPlayingTick(positionMs)
            runCurrent()
        }
        assertTrue("HUD must still be visible at 4 s", viewModel.uiState.value.isControlsVisible)

        repeat(14) { // t = 7.5 s
            advanceTimeBy(250L)
            positionMs += 250L
            controller.emitPlayingTick(positionMs)
            runCurrent()
        }
        assertFalse("HUD must auto-hide ~5 s after the last interaction", viewModel.uiState.value.isControlsVisible)
        viewModel.clearForTesting()
    }

    @Test
    fun controlsAutoHide_afterTap_reshowsAndRehidesWhileTicking() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        var positionMs = 0L
        repeat(24) { // 6 s of ticking -> hidden
            advanceTimeBy(250L)
            positionMs += 250L
            controller.emitPlayingTick(positionMs)
            runCurrent()
        }
        assertFalse(viewModel.uiState.value.isControlsVisible)

        viewModel.toggleControlsVisibility() // user taps the video
        assertTrue(viewModel.uiState.value.isControlsVisible)

        repeat(16) { // 4 s later: still visible
            advanceTimeBy(250L)
            positionMs += 250L
            controller.emitPlayingTick(positionMs)
            runCurrent()
        }
        assertTrue(viewModel.uiState.value.isControlsVisible)

        repeat(6) { // 5.5 s after the tap: hidden again
            advanceTimeBy(250L)
            positionMs += 250L
            controller.emitPlayingTick(positionMs)
            runCurrent()
        }
        assertFalse(viewModel.uiState.value.isControlsVisible)
        viewModel.clearForTesting()
    }

    @Test
    fun controlsAutoHide_afterResumeFromPause_hidesWhileTicking() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        viewModel.togglePlayPause() // pause: HUD pinned open
        runCurrent()
        viewModel.showControls()
        advanceTimeBy(6000L)
        runCurrent()
        assertTrue(viewModel.uiState.value.isControlsVisible)

        viewModel.togglePlayPause() // resume
        runCurrent()
        var positionMs = 1000L
        repeat(24) {
            advanceTimeBy(250L)
            positionMs += 250L
            controller.emitPlayingTick(positionMs)
            runCurrent()
        }
        assertFalse(viewModel.uiState.value.isControlsVisible)
        viewModel.clearForTesting()
    }

    @Test
    fun controlsAutoHide_whileScrubbing_neverHides() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        viewModel.onScrubStart(30_000L)

        var positionMs = 0L
        repeat(40) { // 10 s of ticks while the thumb is held
            advanceTimeBy(250L)
            positionMs += 250L
            controller.emitPlayingTick(positionMs)
            runCurrent()
        }
        assertTrue(viewModel.uiState.value.isControlsVisible)
        viewModel.clearForTesting()
    }

    /**
     * Regression (audit P0-04): the grid used to rebuild items from title/uri/duration, dropping the saved
     * position and per-video preferences, so nothing was ever restored. This goes through the real library
     * view-model -> the exact item list the grid hands to onVideoClick -> the real play-queue builder -> player.
     */
    @Test
    fun playFromLibraryGrid_resumesSavedPositionAndPerVideoPreferences() = runTest(testDispatcher) {
        val saved = sampleVideo.copy(
            playbackPositionMs = 125_000L,
            playbackSpeed = 1.5f,
            resizeMode = "FILL",
            audioDelayMs = 150L,
            subtitleDelayMs = -200L
        )
        val repository = FakeMediaRepository()
        repository.items[saved.uri] = saved

        val libraryViewModel = MediaLibraryViewModel(repository, testDispatcher, testDispatcher, searchDebounceMs = 0L)
        var visible: List<DomainMediaItem> = emptyList()
        libraryViewModel.uiState.test {
            assertEquals(MediaLibraryUiState.Loading, awaitItem())
            visible = (awaitItem() as MediaLibraryUiState.Success).videos.map { it.rawItem }
            cancelAndIgnoreRemainingEvents()
        }

        val request = buildPlayQueueRequest(clicked = visible.first(), visibleItems = visible)
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.playQueue(request.items, request.startIndex)
        runCurrent()

        assertEquals("resume with 2 s pre-roll", 123_000L, controller.lastSeekPosition)
        assertEquals(1.5f, controller.lastSpeed)
        assertEquals(AspectRatioMode.FILL, viewModel.uiState.value.resizeMode)
        assertEquals(150L, controller.lastAudioDelay)
        assertEquals(-200L, controller.lastSubtitleDelay)
        viewModel.clearForTesting()
    }

    @Test
    fun controlsAutoHide_whenPaused_doesNotHide() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        viewModel.togglePlayPause() // Pauses
        runCurrent()
        viewModel.showControls()

        advanceTimeBy(6000L)
        runCurrent()

        assertTrue(viewModel.uiState.value.isControlsVisible)
        viewModel.clearForTesting()
    }

    @Test
    fun lockMode_hidesControls_andPreventsInteractions() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        viewModel.toggleLock() // Lock
        assertTrue(viewModel.uiState.value.isLocked)
        assertFalse(viewModel.uiState.value.isControlsVisible)

        // Toggling visibility while locked should be ignored
        viewModel.toggleControlsVisibility()
        assertFalse(viewModel.uiState.value.isControlsVisible)

        // Unlock
        viewModel.toggleLock()
        assertFalse(viewModel.uiState.value.isLocked)
        assertTrue(viewModel.uiState.value.isControlsVisible)
        viewModel.clearForTesting()
    }

    @Test
    fun playbackSpeed_updatesSpeedAndClosesSheet() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        viewModel.setSpeedSheetVisible(true)
        assertTrue(viewModel.uiState.value.isSpeedSheetVisible)

        viewModel.setPlaybackSpeed(1.5f)
        runCurrent()

        assertEquals(1.5f, controller.lastSpeed)
        assertEquals(1.5f, viewModel.uiState.value.playbackSpeed)
        assertTrue(viewModel.uiState.value.isSpeedSheetVisible)
        viewModel.setSpeedSheetVisible(false)
        assertFalse(viewModel.uiState.value.isSpeedSheetVisible)
        viewModel.clearForTesting()
    }

    @Test
    fun aspectRatioMode_cyclesCorrectly() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertEquals(AspectRatioMode.FIT, viewModel.uiState.value.resizeMode)

        viewModel.toggleResizeMode()
        assertEquals("Aspect ratio: ${viewModel.uiState.value.resizeMode.label}", viewModel.uiState.value.autoPairedSubtitleToast)
        assertEquals(AspectRatioMode.FILL, viewModel.uiState.value.resizeMode)

        viewModel.toggleResizeMode()
        assertEquals(AspectRatioMode.ZOOM, viewModel.uiState.value.resizeMode)

        viewModel.toggleResizeMode()
        assertEquals(AspectRatioMode.FIXED_16_9, viewModel.uiState.value.resizeMode)

        viewModel.toggleResizeMode()
        assertEquals(AspectRatioMode.FIXED_4_3, viewModel.uiState.value.resizeMode)

        viewModel.toggleResizeMode()
        assertEquals(AspectRatioMode.FIT, viewModel.uiState.value.resizeMode)
        viewModel.clearForTesting()
    }

    @Test
    fun volumeAndBrightnessHUD_clampsAndAutoClears() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.setVolumePercent(120) // Clamps to 100
        assertEquals(100, viewModel.uiState.value.volumePercent)

        advanceTimeBy(1300L)
        runCurrent()
        assertNull(viewModel.uiState.value.volumePercent)

        viewModel.setBrightnessPercent(-20) // Clamps to 0
        assertEquals(0, viewModel.uiState.value.brightnessPercent)

        advanceTimeBy(1300L)
        runCurrent()
        assertNull(viewModel.uiState.value.brightnessPercent)
        viewModel.clearForTesting()
    }

    @Test
    fun errorState_retainsErrorAndLocksControlsVisible() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        controller._playbackState.value = DomainPlaybackState.Error(
            errorCode = "ERROR_CODE_DECODER_INIT_FAILED",
            message = "MediaCodec hardware decoder init failed",
            isRecoverable = false
        )
        runCurrent()

        val state = viewModel.uiState.value
        assertEquals("MediaCodec hardware decoder init failed", state.errorMessage)
        assertEquals("ERROR_CODE_DECODER_INIT_FAILED", state.errorCode)
        assertFalse(state.isRecoverableError)
        assertTrue(state.isControlsVisible) // Controls locked visible on error
        viewModel.clearForTesting()
    }

    @Test
    fun playQueue_initializesQueue_andAdvancesWithSkip() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val item1 = sampleVideo
        val item2 = sampleVideo.copy(uri = "content://media/2", title = "Tenet")
        val queue = listOf(item1, item2)

        viewModel.playQueue(queue, startIndex = 0)
        runCurrent()

        assertEquals("Interstellar", viewModel.uiState.value.videoTitle)
        assertTrue(viewModel.uiState.value.hasNext)
        assertFalse(viewModel.uiState.value.hasPrevious)

        viewModel.skipToNext()
        runCurrent()

        assertEquals("Tenet", viewModel.uiState.value.videoTitle)
        assertFalse(viewModel.uiState.value.hasNext)
        assertTrue(viewModel.uiState.value.hasPrevious)

        viewModel.skipToPrevious()
        runCurrent()

        assertEquals("Interstellar", viewModel.uiState.value.videoTitle)
        viewModel.clearForTesting()
    }

    @Test
    fun advancedSettings_updatesDelays_andSleepTimer() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = repository,
            dispatcher = testDispatcher
        )

        viewModel.setSubtitleDelay(150L)
        runCurrent()
        assertEquals("the label updates at once", 150L, viewModel.uiState.value.subtitleDelayMs)
        assertNull("but the player is not edited mid-drag", controller.lastSubtitleDelay)
        advanceTimeBy(PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS)
        runCurrent()
        assertEquals(150L, controller.lastSubtitleDelay)

        viewModel.setAudioDelay(-50L)
        runCurrent()
        assertEquals(-50L, viewModel.uiState.value.audioDelayMs)
        advanceTimeBy(PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS)
        runCurrent()
        assertEquals(-50L, controller.lastAudioDelay)

        viewModel.startSleepTimer(30)
        assertEquals(
            "deadline, not a running total",
            testScheduler.currentTime + 30 * 60_000L,
            viewModel.uiState.value.sleepTimerEndsAtElapsedRealtime
        )

        viewModel.cancelSleepTimer()
        assertNull(viewModel.uiState.value.sleepTimerEndsAtElapsedRealtime)

        viewModel.clearForTesting()
    }

    @Test
    fun audioSync_isAppliedOnce_afterTheDragStops() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        repository.savedPreferencesCount = 0

        // A drag reports every 50 ms step; none of them should reach the audio pipeline or the database.
        for (step in 1..20) {
            viewModel.setAudioDelay(-step * 50L)
        }
        runCurrent()
        assertEquals("previewed in the UI", -1000L, viewModel.uiState.value.audioDelayMs)
        assertEquals("the player still has the loaded offset", 0L, controller.lastAudioDelay)
        assertEquals("and nothing saved", 0, repository.savedPreferencesCount)

        advanceTimeBy(PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS)
        runCurrent()
        assertEquals(-1000L, controller.lastAudioDelay)
        assertEquals("one write for the whole drag", 1, repository.savedPreferencesCount)
        assertEquals(-1000L, repository.items[sampleVideo.uri]?.audioDelayMs)

        viewModel.clearForTesting()
    }

    @Test
    fun aPendingSyncEdit_isDroppedWhenThePreferencesAreReset() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        viewModel.setAudioDelay(-300L)
        runCurrent()
        viewModel.resetVideoPreferences()
        runCurrent()
        advanceTimeBy(PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS)
        runCurrent()

        assertEquals("the stale drag must not come back", 0L, controller.lastAudioDelay)
        assertEquals(0L, viewModel.uiState.value.audioDelayMs)
        viewModel.clearForTesting()
    }

    @Test
    fun aPendingSyncEdit_isAppliedAndSaved_whenThePlayerClosesInsideTheDebounceWindow() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        repository.savedPreferencesCount = 0

        viewModel.setAudioDelay(-400L)
        runCurrent()
        // Real AndroidX clear() cancels viewModelScope BEFORE calling onCleared().
        viewModel.viewModelScope.cancel()
        viewModel.clearForTesting()
        advanceTimeBy(PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS)
        runCurrent()

        assertEquals("the last drag still reaches the player", -400L, controller.lastAudioDelay)
        assertEquals("and is saved", 1, repository.savedPreferencesCount)
        assertEquals(-400L, repository.items[sampleVideo.uri]?.audioDelayMs)
    }

    @Test
    fun choosingAPlayMode_savesIt() = runTest(testDispatcher) {
        val saved = mutableListOf<PlayMode>()
        val viewModel = PlayerViewModel(
            playbackController = FakePlaybackController(),
            mediaRepository = FakeMediaRepository(),
            dispatcher = testDispatcher,
            savePlayMode = { saved += it }
        )

        viewModel.togglePlayMode()
        viewModel.setPlayMode(PlayMode.SHUFFLE)
        runCurrent()

        assertEquals(listOf(PlayMode.REPEAT_ALL, PlayMode.SHUFFLE), saved)
        viewModel.clearForTesting()
    }

    @Test
    fun togglePlayMode_cyclesAndUpdatesController() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertEquals(PlayMode.NORMAL, viewModel.uiState.value.playMode)

        viewModel.togglePlayMode()
        runCurrent()
        assertEquals(PlayMode.REPEAT_ALL, viewModel.uiState.value.playMode)
        assertEquals(PlayMode.REPEAT_ALL, controller.playbackQueue.value.playMode)
        assertEquals("the icon alone does not say it", "Repeat all", viewModel.uiState.value.autoPairedSubtitleToast)

        viewModel.togglePlayMode()
        runCurrent()
        assertEquals(PlayMode.REPEAT_ONE, viewModel.uiState.value.playMode)

        viewModel.togglePlayMode()
        runCurrent()
        assertEquals(PlayMode.SHUFFLE, viewModel.uiState.value.playMode)

        viewModel.togglePlayMode()
        runCurrent()
        assertEquals(PlayMode.NORMAL, viewModel.uiState.value.playMode)

        viewModel.clearForTesting()
    }

    @Test
    fun delayStep_updatesStepSize() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertEquals(50L, viewModel.uiState.value.delayStepMs)
        viewModel.setDelayStep(100L)
        assertEquals(100L, viewModel.uiState.value.delayStepMs)

        viewModel.setDelayStep(10L)
        assertEquals(10L, viewModel.uiState.value.delayStepMs)

        viewModel.clearForTesting()
    }

    @Test
    fun equalizerAndSoundEnhancements_updateState() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertFalse(viewModel.uiState.value.audioEnhancement.enabled)
        viewModel.setEqualizerEnabled(true)
        runCurrent()
        assertTrue(viewModel.uiState.value.audioEnhancement.enabled)

        viewModel.setEqualizerPreset(EqualizerPreset.BASS_BOOST)
        runCurrent()
        assertEquals(EqualizerPreset.BASS_BOOST, viewModel.uiState.value.audioEnhancement.preset)

        viewModel.setBassBoost(80)
        runCurrent()
        assertEquals(80, viewModel.uiState.value.audioEnhancement.bassBoostPercent)

        viewModel.setVirtualizer(65)
        runCurrent()
        assertEquals(65, viewModel.uiState.value.audioEnhancement.virtualizerPercent)

        viewModel.setLoudnessBoost(40)
        runCurrent()
        assertEquals(40, viewModel.uiState.value.audioEnhancement.loudnessBoostPercent)

        viewModel.clearForTesting()
    }

    /** Launch audit ADD-05: a video filmed sideways stays turned, and the next video is not turned with it. */
    @Test
    fun pictureAdjustments_areKeptForTheirVideo_andNightModeStaysOnForAll() = runTest(testDispatcher) {
        val sideways = sampleVideo.copy(uri = "content://media/p1")
        val upright = sampleVideo.copy(uri = "content://media/p2", title = "Second")
        val repository = FakeMediaRepository()
        repository.items[sideways.uri] = sideways
        repository.items[upright.uri] = upright
        val saved = mutableMapOf<String, PictureAdjustmentState>()
        val viewModel = PlayerViewModel(
            playbackController = FakePlaybackController(),
            mediaRepository = repository,
            dispatcher = testDispatcher,
            loadPicture = { saved[it] ?: PictureAdjustmentState() },
            savePicture = { uri, picture -> saved[uri] = picture }
        )

        viewModel.playQueue(listOf(sideways, upright), 0)
        runCurrent()
        viewModel.setNightMode(enabled = true)
        viewModel.setContrast(1.1f)
        viewModel.setContrast(1.2f)
        viewModel.rotateVideo()
        // Straight on to the next video: what was just set is still kept for the one left.
        viewModel.playQueue(listOf(sideways, upright), 1)
        runCurrent()
        assertEquals(0, viewModel.uiState.value.pictureAdjustment.rotationDegrees)
        assertEquals(1.0f, viewModel.uiState.value.pictureAdjustment.contrast)
        assertTrue(viewModel.uiState.value.pictureAdjustment.isNightModeEnabled)
        advanceTimeBy(PlayerViewModel.PICTURE_SAVE_DELAY_MS + 10L)
        runCurrent()
        assertEquals(setOf(sideways.uri), saved.keys)

        viewModel.playQueue(listOf(sideways, upright), 0)
        runCurrent()
        assertEquals(90, viewModel.uiState.value.pictureAdjustment.rotationDegrees)
        assertEquals(1.2f, viewModel.uiState.value.pictureAdjustment.contrast)

        viewModel.clearForTesting()
    }

    @Test
    fun pictureAdjustments_andNightMode_updateAndResetState() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertEquals(1.0f, viewModel.uiState.value.pictureAdjustment.contrast)
        assertEquals(1.0f, viewModel.uiState.value.pictureAdjustment.saturation)
        assertFalse(viewModel.uiState.value.pictureAdjustment.isNightModeEnabled)

        viewModel.setContrast(1.25f)
        assertEquals(1.25f, viewModel.uiState.value.pictureAdjustment.contrast)

        viewModel.setSaturation(1.5f)
        assertEquals(1.5f, viewModel.uiState.value.pictureAdjustment.saturation)

        viewModel.setNightMode(enabled = true, warmth = 0.5f)
        assertTrue(viewModel.uiState.value.pictureAdjustment.isNightModeEnabled)
        assertEquals(0.5f, viewModel.uiState.value.pictureAdjustment.nightModeWarmth)

        viewModel.setRotationDegrees(90)
        assertEquals(90, viewModel.uiState.value.pictureAdjustment.rotationDegrees)
        viewModel.rotateVideo()
        assertEquals(180, viewModel.uiState.value.pictureAdjustment.rotationDegrees)

        viewModel.toggleMirrorFlip()
        assertTrue(viewModel.uiState.value.pictureAdjustment.isMirrored)

        viewModel.resetPictureAdjustments()
        assertEquals(1.0f, viewModel.uiState.value.pictureAdjustment.contrast)
        assertEquals(1.0f, viewModel.uiState.value.pictureAdjustment.saturation)
        assertFalse(viewModel.uiState.value.pictureAdjustment.isNightModeEnabled)
        assertEquals(0, viewModel.uiState.value.pictureAdjustment.rotationDegrees)
        assertFalse(viewModel.uiState.value.pictureAdjustment.isMirrored)

        viewModel.clearForTesting()
    }

    @Test
    fun abRepeat_setsPoints_andLoopsBetweenAandB() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 10_000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()

        // Set Point A at 10s
        viewModel.setAbPointA()
        assertEquals(10_000L, viewModel.uiState.value.abRepeat.pointA)
        assertNull(viewModel.uiState.value.abRepeat.pointB)
        assertFalse(viewModel.uiState.value.abRepeat.isLooping)

        // Advance to 25s and set Point B
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 25_000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()
        viewModel.setAbPointB()
        assertEquals(10_000L, viewModel.uiState.value.abRepeat.pointA)
        assertEquals(25_000L, viewModel.uiState.value.abRepeat.pointB)
        assertTrue(viewModel.uiState.value.abRepeat.isLooping)

        // Playback reaches 25,000ms -> should automatically loop back to Point A (10,000ms)
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 25_001L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()
        assertEquals(10_000L, controller.lastSeekPosition)

        // Clear A-B repeat
        viewModel.clearAbRepeat()
        assertNull(viewModel.uiState.value.abRepeat.pointA)
        assertNull(viewModel.uiState.value.abRepeat.pointB)
        assertFalse(viewModel.uiState.value.abRepeat.isLooping)

        viewModel.clearForTesting()
    }

    @Test
    fun stepFrame_isDelegatedToThePlayerSoItCanStepByRealFrames() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        viewModel.stepFrame(forward = true)
        viewModel.stepFrame(forward = false)
        runCurrent()

        // The fixed "+42 ms" guess that used to live here is gone: the real player decides what a frame is
        // (see Media3PlaybackControllerTest for the stepping behaviour against a real ExoPlayer).
        assertEquals(listOf(true, false), controller.steppedFrames)

        viewModel.clearForTesting()
    }

    @Test
    fun sleepTimer_fadesTheSoundOut_thenPausesAndRestoresVolume() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = FakeMediaRepository(),
            dispatcher = testDispatcher
        )
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        controller.play()

        viewModel.startSleepTimer(1)
        advanceTimeBy(49_500L)
        runCurrent()
        assertEquals("full volume until the last ten seconds", 1f, controller.volume, 0f)

        advanceTimeBy(5_000L)
        runCurrent()
        assertTrue("fading", controller.volume in 0.4f..0.6f)
        assertTrue(controller.isPlaying)

        advanceTimeBy(6_000L)
        runCurrent()
        assertFalse("paused at the deadline", controller.isPlaying)
        assertNull(viewModel.uiState.value.sleepTimerEndsAtElapsedRealtime)
        assertEquals("the next play is not silent", 1f, controller.volume, 0f)
        viewModel.clearForTesting()
    }

    @Test
    fun sleepTimer_fadeStartsExactlyTenSecondsBeforeTheDeadline() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = FakeMediaRepository(),
            dispatcher = testDispatcher
        )

        viewModel.startSleepTimer(1)

        advanceTimeBy(50_000L)
        runCurrent()
        assertEquals("nothing faded before the last ten seconds", 1f, controller.volume, 0f)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals("the first of ten equal steps", 0.9f, controller.volume, 0.001f)

        advanceTimeBy(9_000L)
        runCurrent()
        assertFalse(controller.isPlaying)
        viewModel.clearForTesting()
    }

    @Test
    fun sleepTimer_cancelDuringFade_restoresVolume_andExtendMovesTheDeadline() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = FakeMediaRepository(),
            dispatcher = testDispatcher
        )

        viewModel.startSleepTimer(1)
        advanceTimeBy(55_500L)
        runCurrent()
        assertTrue(controller.volume < 1f)

        viewModel.extendSleepTimer(5)
        runCurrent()
        assertEquals(1f, controller.volume, 0f)
        val endsAt = viewModel.uiState.value.sleepTimerEndsAtElapsedRealtime!!
        assertEquals("5 s already spent, plus 5 more minutes", 360_000L, endsAt)
        assertEquals("about 5 min 5 s left, not a fresh 5 min", 304_500L, endsAt - testScheduler.currentTime)

        viewModel.cancelSleepTimer()
        runCurrent()
        assertNull(viewModel.uiState.value.sleepTimerEndsAtElapsedRealtime)
        assertEquals(1f, controller.volume, 0f)
        viewModel.clearForTesting()
    }

    @Test
    fun sleepTimer_afterFiring_offersFiveMoreMinutes() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = FakeMediaRepository(),
            dispatcher = testDispatcher
        )
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        controller.play()
        runCurrent()

        viewModel.startSleepTimer(1)
        advanceTimeBy(60_000L)
        runCurrent()
        assertTrue("the offer appears instead of a dead end", viewModel.uiState.value.sleepTimerExpired)
        assertFalse(controller.isPlaying)
        assertNull(viewModel.uiState.value.sleepTimerEndsAtElapsedRealtime)

        viewModel.extendSleepTimer(5)
        runCurrent()
        assertFalse("extending dismisses the offer", viewModel.uiState.value.sleepTimerExpired)
        assertTrue("accepting the offer resumes playback", controller.isPlaying)
        assertEquals(
            "a fresh five minutes from now",
            testScheduler.currentTime + 5 * 60_000L,
            viewModel.uiState.value.sleepTimerEndsAtElapsedRealtime
        )

        advanceTimeBy(300_000L)
        runCurrent()
        assertFalse("the second deadline also pauses", controller.isPlaying)
        assertTrue("and offers a way out again", viewModel.uiState.value.sleepTimerExpired)
        viewModel.clearForTesting()
    }

    @Test
    fun resumingPlayback_dismissesTheSleepTimerOffer() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = FakeMediaRepository(),
            dispatcher = testDispatcher
        )

        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        viewModel.startSleepTimer(1)
        advanceTimeBy(60_000L)
        runCurrent()
        assertTrue(viewModel.uiState.value.sleepTimerExpired)

        controller.play()
        runCurrent()
        assertFalse("staying up is a choice, not a prompt that follows you", viewModel.uiState.value.sleepTimerExpired)
        viewModel.clearForTesting()
    }

    @Test
    fun sleepAtEndOfVideo_stopsAfterThisItem_andSkipsUpNext() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        val next = sampleVideo.copy(uri = "content://media/2", title = "Next Video")
        viewModel.playQueue(listOf(sampleVideo, next), 0)
        runCurrent()

        viewModel.startSleepTimer(30)
        viewModel.startSleepAtEndOfVideo()
        runCurrent()
        assertTrue(viewModel.uiState.value.sleepAtEndOfVideo)
        assertNull("replaces the timed countdown", viewModel.uiState.value.sleepTimerEndsAtElapsedRealtime)
        assertTrue(controller.stopAfterCurrentItem)

        controller._playbackState.value = DomainPlaybackState.Ended(sampleVideo.durationMs)
        runCurrent()
        assertNull("no Up Next countdown", viewModel.uiState.value.autoAdvanceCountdownSeconds)
        assertFalse("one-shot", viewModel.uiState.value.sleepAtEndOfVideo)
        assertFalse(controller.stopAfterCurrentItem)
        viewModel.clearForTesting()
    }

    // --- FUNC-03: the player route comes up again after the system recreated the activity ---

    private fun queueOfFour() = (1..4).map { sampleVideo.copy(uri = "content://media/$it", title = "Video $it") }

    @Test
    fun routeComingBackAfterTheQueueMovedOn_leavesTheQueueAlone() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        val queue = queueOfFour()
        // The user opened the queue at video 1, so that is the route key. Auto-advance has since reached video 4.
        viewModel.playQueue(queue, 0)
        runCurrent()
        controller._playbackQueue.value = DomainPlaybackQueue(queue, 3)
        runCurrent()
        assertEquals("setup: the queue reached video 4", queue[3].uri, viewModel.uiState.value.videoUri)

        // A dark-mode flip recreates the activity. The ViewModel survives, and the route comes up with its old key.
        viewModel.openRouteVideo(queue[0].uri)
        runCurrent()

        assertEquals("the queue was dropped", 4, viewModel.uiState.value.queueItems.size)
        assertEquals("playback went back to the first video", queue[3].uri, viewModel.uiState.value.videoUri)
        assertEquals(3, viewModel.uiState.value.currentQueueIndex)
        viewModel.clearForTesting()
    }

    @Test
    fun routeComingUpInAnEmptyViewModel_loadsItsVideo() = runTest(testDispatcher) {
        // The process was killed: the route is restored from the saved back stack, but nothing is loaded.
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)

        viewModel.openRouteVideo("content://media/7")
        runCurrent()

        assertEquals("content://media/7", controller.lastPlayedItem?.uri)
        assertEquals("content://media/7", viewModel.uiState.value.videoUri)
        viewModel.clearForTesting()
    }

    @Test
    fun routeComingUpAfterTheProcessWasKilled_isPausedWhereTheVideoWasLeft() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo.copy(playbackPositionMs = 50_000L)
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.openRouteVideo(sampleVideo.uri)
        runCurrent()

        assertEquals(sampleVideo.uri, controller.playbackQueue.value.currentItem?.uri)
        assertEquals("the place was lost", 48_000L, controller.lastSeekPosition)
        assertFalse("it started playing by itself", controller.isPlaying)

        viewModel.togglePlayPause()
        runCurrent()
        assertTrue("Play must start it", controller.isPlaying)
        viewModel.clearForTesting()
    }

    @Test
    fun routeComingUpAfterTheProcessWasKilled_bringsTheQueueBackPaused() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = viewModelWithSavedQueue(controller, currentIndex = 2)

        viewModel.openRouteVideo("content://q/1")
        runCurrent()

        assertEquals("content://q/3", controller.playbackQueue.value.currentItem?.uri)
        assertFalse("it started playing by itself", controller.isPlaying)
        viewModel.clearForTesting()
    }

    /** "Open with" and the file picker ask for the video and open the player screen at once, before it is loaded. */
    @Test
    fun aFileThatWasAskedFor_plays_thoughThePlayerScreenComesUpBeforeItIsLoaded() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)

        viewModel.loadAndPlay("content://files/clip")
        viewModel.openRouteVideo("content://files/clip")
        runCurrent()

        assertEquals("content://files/clip", controller.playbackQueue.value.currentItem?.uri)
        assertTrue("a video someone opened must play", controller.isPlaying)
        viewModel.clearForTesting()
    }

    @Test
    fun continueWatching_plays_thoughThePlayerScreenComesUpBeforeItIsLoaded() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = viewModelWithSavedQueue(controller, currentIndex = 2)

        viewModel.resumeQueue(listOf(sampleVideo.copy(uri = "content://q/3")), 0)
        viewModel.openRouteVideo("content://q/3")
        runCurrent()

        assertTrue("a video someone resumed must play", controller.isPlaying)
        viewModel.clearForTesting()
    }

    /**
     * The picture's surface is created while the video loads. A shape that changes at that moment is lost by Android:
     * the new video stayed in the shape of the one before.
     */
    @Test
    fun theSavedPictureShape_isShownBeforeTheVideoIsLoaded() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val fourByThree = sampleVideo.copy(resizeMode = "FIXED_4_3", resizeModeOverridden = true)
        val sixteenByNine = sampleVideo.copy(uri = "content://media/2", resizeMode = "FIXED_16_9", resizeModeOverridden = true)
        val noChoice = sampleVideo.copy(uri = "content://media/3")
        listOf(fourByThree, sixteenByNine, noChoice).forEach { repository.items[it.uri] = it }
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.playQueue(listOf(fourByThree), 0)
        runCurrent()
        assertEquals("setup", AspectRatioMode.FIXED_4_3, viewModel.uiState.value.resizeMode)

        controller.loading = CompletableDeferred()
        viewModel.playQueue(listOf(sixteenByNine), 0) // from the library
        runCurrent()
        assertEquals(AspectRatioMode.FIXED_16_9, viewModel.uiState.value.resizeMode)
        assertTrue(viewModel.uiState.value.resizeModeOverridden)

        viewModel.loadAndPlay(fourByThree.uri) // "Open with"
        runCurrent()
        assertEquals(AspectRatioMode.FIXED_4_3, viewModel.uiState.value.resizeMode)

        viewModel.playQueue(listOf(noChoice), 0)
        runCurrent()
        assertEquals("the shape of the video before leaked", AspectRatioMode.FIT, viewModel.uiState.value.resizeMode)
        assertFalse(viewModel.uiState.value.resizeModeOverridden)
        viewModel.clearForTesting()
    }

    private fun viewModelWithSavedQueue(controller: FakePlaybackController, currentIndex: Int): PlayerViewModel {
        val repository = FakeMediaRepository()
        // Video 2 is gone from the library since.
        listOf(1, 3, 4).forEach { repository.items["content://q/$it"] = sampleVideo.copy(uri = "content://q/$it") }
        return PlayerViewModel(
            playbackController = controller,
            mediaRepository = repository,
            dispatcher = testDispatcher,
            loadSavedQueue = { SavedQueue(List(4) { "content://q/${it + 1}" }, currentIndex) }
        )
    }

    /** Launch audit ADD-02. */
    @Test
    fun routeComingUpAfterTheProcessWasKilled_bringsTheQueueBack() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = viewModelWithSavedQueue(controller, currentIndex = 2)

        viewModel.openRouteVideo("content://q/1") // the route still names the video the queue was started with
        runCurrent()

        assertEquals(listOf("content://q/1", "content://q/3", "content://q/4"), viewModel.uiState.value.queueItems.map { it.uri })
        assertEquals("content://q/3", viewModel.uiState.value.videoUri)
        viewModel.clearForTesting()
    }

    @Test
    fun continueWatching_bringsTheQueueBack_onlyForTheVideoThatPlayedLast() = runTest(testDispatcher) {
        val library = listOf(sampleVideo.copy(uri = "content://q/4"), sampleVideo.copy(uri = "content://q/3"))

        val sameVideo = viewModelWithSavedQueue(FakePlaybackController(), currentIndex = 2)
        sameVideo.resumeQueue(library, 1)
        sameVideo.openRouteVideo("content://q/3") // the player screen opens at once
        runCurrent()
        assertEquals(3, sameVideo.uiState.value.queueItems.size)
        assertEquals("content://q/3", sameVideo.uiState.value.videoUri)
        sameVideo.clearForTesting()

        val otherVideo = viewModelWithSavedQueue(FakePlaybackController(), currentIndex = 2)
        otherVideo.resumeQueue(library, 0)
        runCurrent()
        assertEquals(library.map { it.uri }, otherVideo.uiState.value.queueItems.map { it.uri })
        assertEquals("content://q/4", otherVideo.uiState.value.videoUri)
        otherVideo.clearForTesting()
    }

    @Test
    fun routeOpenedForTheVideoJustLoaded_doesNotLoadItAgain() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        val queue = queueOfFour()
        viewModel.playQueue(queue, 1) // from the library
        runCurrent()

        viewModel.openRouteVideo(queue[1].uri) // then the route is pushed with that video's key
        runCurrent()

        assertEquals("the library queue was replaced by a one-item queue", 4, viewModel.uiState.value.queueItems.size)
        assertEquals(1, viewModel.uiState.value.currentQueueIndex)
        viewModel.clearForTesting()
    }

    @Test
    fun sleepAtEndOfVideo_isReplacedByATimedCountdown() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = FakeMediaRepository(),
            dispatcher = testDispatcher
        )

        viewModel.startSleepAtEndOfVideo()
        runCurrent()
        viewModel.startSleepTimer(15)
        runCurrent()
        assertFalse(viewModel.uiState.value.sleepAtEndOfVideo)
        assertFalse(controller.stopAfterCurrentItem)
        assertEquals(15 * 60_000L, viewModel.uiState.value.sleepTimerEndsAtElapsedRealtime)
        viewModel.clearForTesting()
    }

    /**
     * Galaxy S24 device test, 2026-10-29: swiping the app out of Recents clears this ViewModel while the playback
     * service keeps playing. The timer ran in `viewModelScope`, so it died and the sound went on past the deadline.
     */
    @Test
    fun sleepTimer_stillPausesAfterTheScreenIsGone() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        controller.play()
        runCurrent()

        viewModel.startSleepTimer(3)
        runCurrent()
        viewModel.clearForTesting() // the task is swiped away; the service plays on
        runCurrent()
        assertTrue("the screen going away does not stop the sound", controller.isPlaying)

        advanceTimeBy(3 * 60_000L - 5_000L)
        runCurrent()
        assertTrue("still fading out with no screen", controller.volume < 1f)

        advanceTimeBy(5_000L)
        runCurrent()
        assertFalse("paused at the deadline", controller.isPlaying)
        assertEquals("the next play is not silent", 1f, controller.volume, 0f)
        assertEquals(org.aptura.player.domain.usecase.SleepTimerState.Expired, controller.sleepTimer.state.value)
    }

    @Test
    fun sleepAtEndOfVideo_stillStopsAfterTheScreenIsGone_andThenDisarms() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val first = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        val next = sampleVideo.copy(uri = "content://media/2", title = "Next Video")
        first.playQueue(listOf(sampleVideo, next), 0)
        runCurrent()

        first.startSleepAtEndOfVideo()
        runCurrent()
        first.clearForTesting()
        runCurrent()
        assertTrue("clearing the screen used to disarm it, so the whole queue played on", controller.stopAfterCurrentItem)

        controller._playbackState.value = DomainPlaybackState.Ended(sampleVideo.durationMs)
        runCurrent()
        assertFalse("one-shot, even with no screen to clear it", controller.stopAfterCurrentItem)

        controller.play()
        controller._playbackState.value = DomainPlaybackState.Ready(0L, next.durationMs, isPlaying = true, playbackSpeed = 1f)
        runCurrent()
        assertEquals(org.aptura.player.domain.usecase.SleepTimerState.Off, controller.sleepTimer.state.value)
    }

    @Test
    fun aNewPlayerScreen_showsTheTimerAlreadyRunning_andHonoursEndOfVideo() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val first = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        first.startSleepTimer(20)
        runCurrent()
        val endsAt = first.uiState.value.sleepTimerEndsAtElapsedRealtime
        first.clearForTesting()

        val second = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        runCurrent()
        assertEquals("the countdown is the controller's, not the screen's", endsAt, second.uiState.value.sleepTimerEndsAtElapsedRealtime)

        // This screen subscribes to the player after the timer did, so it sees the end of the video second.
        val next = sampleVideo.copy(uri = "content://media/2", title = "Next Video")
        second.playQueue(listOf(sampleVideo, next), 0)
        runCurrent()
        second.startSleepAtEndOfVideo()
        runCurrent()
        val third = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        runCurrent()
        assertTrue(third.uiState.value.sleepAtEndOfVideo)
        controller._playbackQueue.value = DomainPlaybackQueue(listOf(sampleVideo, next), 0)
        controller._playbackState.value = DomainPlaybackState.Ended(sampleVideo.durationMs)
        runCurrent()
        assertNull("no Up Next countdown whichever side saw the end first", third.uiState.value.autoAdvanceCountdownSeconds)
        assertNull(second.uiState.value.autoAdvanceCountdownSeconds)
        assertFalse(third.uiState.value.sleepAtEndOfVideo)
        second.clearForTesting()
        third.clearForTesting()
    }

    @Test
    fun playbackEnded_withQueueHasNext_triggersAutoAdvanceCountdown() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val queue = listOf(
            sampleVideo,
            DomainMediaItem(
                uri = "content://media/2",
                title = "Next Video",
                durationMs = 60_000L,
                sizeBytes = 1000L,
                mimeType = "video/mp4",
                dateAddedSec = 2000L,
                folderPath = "Movies"
            )
        )
        viewModel.playQueue(queue, 0)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ended(sampleVideo.durationMs)
        runCurrent()

        assertEquals(10, viewModel.uiState.value.autoAdvanceCountdownSeconds)
        assertEquals("Next Video", viewModel.uiState.value.nextItemTitle)

        advanceTimeBy(1001L)
        runCurrent()
        assertEquals(9, viewModel.uiState.value.autoAdvanceCountdownSeconds)

        viewModel.cancelAutoAdvance()
        assertNull(viewModel.uiState.value.autoAdvanceCountdownSeconds)
        assertNull(viewModel.uiState.value.nextItemTitle)

        viewModel.clearForTesting()
    }

    @Test
    fun playNextImmediately_skipsToNextAndCancelsCountdown() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val nextItem = DomainMediaItem(
            uri = "content://media/2",
            title = "Next Video",
            durationMs = 60_000L,
            sizeBytes = 1000L,
            mimeType = "video/mp4",
            dateAddedSec = 2000L,
            folderPath = "Movies"
        )
        val queue = listOf(sampleVideo, nextItem)
        viewModel.playQueue(queue, 0)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ended(sampleVideo.durationMs)
        runCurrent()

        assertEquals(10, viewModel.uiState.value.autoAdvanceCountdownSeconds)

        viewModel.playNextImmediately()
        runCurrent()

        assertNull(viewModel.uiState.value.autoAdvanceCountdownSeconds)
        assertNull(viewModel.uiState.value.nextItemTitle)

        viewModel.clearForTesting()
    }

    @Test
    fun autoAdvanceCountdown_whenConfiguredToOff_doesNotStartCountdown() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val settingsFlow = MutableStateFlow(org.aptura.player.core.settings.ApturaSettings(autoAdvanceCountdownSeconds = -1))
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = repository,
            dispatcher = testDispatcher,
            playbackSettingsFlow = settingsFlow
        )
        runCurrent()

        val nextItem = DomainMediaItem(
            uri = "content://media/2",
            title = "Next Video",
            durationMs = 60_000L,
            sizeBytes = 1000L,
            mimeType = "video/mp4",
            dateAddedSec = 2000L,
            folderPath = "Movies"
        )
        viewModel.playQueue(listOf(sampleVideo, nextItem), 0)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ended(sampleVideo.durationMs)
        runCurrent()

        assertNull("Countdown must not start when auto advance is Off", viewModel.uiState.value.autoAdvanceCountdownSeconds)
        viewModel.clearForTesting()
    }

    @Test
    fun autoAdvanceCountdown_whenConfiguredToInstant_skipsImmediatelyWithoutCountdown() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val settingsFlow = MutableStateFlow(org.aptura.player.core.settings.ApturaSettings(autoAdvanceCountdownSeconds = 0))
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = repository,
            dispatcher = testDispatcher,
            playbackSettingsFlow = settingsFlow
        )
        runCurrent()

        val nextItem = DomainMediaItem(
            uri = "content://media/2",
            title = "Next Video",
            durationMs = 60_000L,
            sizeBytes = 1000L,
            mimeType = "video/mp4",
            dateAddedSec = 2000L,
            folderPath = "Movies"
        )
        viewModel.playQueue(listOf(sampleVideo, nextItem), 0)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ended(sampleVideo.durationMs)
        runCurrent()

        assertNull("Countdown overlay must not show when Instant", viewModel.uiState.value.autoAdvanceCountdownSeconds)
        assertEquals("Must skip to next video immediately", 1, controller.playbackQueue.value.currentIndex)
        viewModel.clearForTesting()
    }

    // --- Audit FUNC-06: the Up Next countdown must not outlive what started it ---

    private fun upNextVideo(n: Int) = DomainMediaItem(
        uri = "content://media/$n",
        title = "Video $n",
        durationMs = 60_000L,
        sizeBytes = 1000L,
        mimeType = "video/mp4",
        dateAddedSec = 2000L + n,
        folderPath = "Movies"
    )

    private fun TestScope.startCountdownOnFirstOfThree(controller: FakePlaybackController, viewModel: PlayerViewModel) {
        viewModel.playQueue(listOf(sampleVideo, upNextVideo(2), upNextVideo(3)), 0)
        runCurrent()
        controller._playbackState.value = DomainPlaybackState.Ended(sampleVideo.durationMs)
        runCurrent()
        assertEquals("the countdown is running", 10, viewModel.uiState.value.autoAdvanceCountdownSeconds)
    }

    @Test
    fun aHeadsetNext_duringTheCountdown_removesTheUpNextCard() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        startCountdownOnFirstOfThree(controller, viewModel)

        // A headset's Next button, the notification or another app goes straight to the controller, not through the
        // view model, so nothing here cancelled the countdown.
        controller.skipToNext()
        runCurrent()

        assertEquals("content://media/2", controller._playbackQueue.value.currentItem?.uri)
        assertNull(
            "the card for a video that is no longer next must not stay on screen",
            viewModel.uiState.value.autoAdvanceCountdownSeconds
        )
        assertNull(viewModel.uiState.value.nextItemTitle)

        viewModel.clearForTesting()
    }

    @Test
    fun aHeadsetNext_duringTheCountdown_doesNotSkipTheVideoThePersonChose() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        startCountdownOnFirstOfThree(controller, viewModel)

        controller.skipToNext() // the headset: now on video 2
        runCurrent()
        advanceTimeBy(15_000L) // longer than the whole countdown
        runCurrent()

        assertEquals(
            "the countdown must not move on from video 2 to video 3",
            "content://media/2",
            controller._playbackQueue.value.currentItem?.uri
        )

        viewModel.clearForTesting()
    }

    @Test
    fun playbackStartingAgain_duringTheCountdown_cancelsIt() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        startCountdownOnFirstOfThree(controller, viewModel)

        // Something other than the countdown started playback: the player is no longer parked at the end.
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 0L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()

        assertNull(viewModel.uiState.value.autoAdvanceCountdownSeconds)
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(
            "no skip after the countdown would have ended",
            sampleVideo.uri,
            controller._playbackQueue.value.currentItem?.uri
        )

        viewModel.clearForTesting()
    }

    @Test
    fun theQueueMovingOn_duringTheCountdown_cancelsIt() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        startCountdownOnFirstOfThree(controller, viewModel)

        // The current video changes (a queue jump from elsewhere) while the state still reads Ended.
        controller._playbackQueue.value = controller._playbackQueue.value.copy(currentIndex = 1)
        runCurrent()

        assertNull(viewModel.uiState.value.autoAdvanceCountdownSeconds)
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(
            "content://media/2",
            controller._playbackQueue.value.currentItem?.uri
        )

        viewModel.clearForTesting()
    }

    @Test
    fun aCountdownNobodyInterrupts_stillAdvancesToTheNextVideoOnce() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        startCountdownOnFirstOfThree(controller, viewModel)

        advanceTimeBy(10_500L)
        runCurrent()
        assertEquals("content://media/2", controller._playbackQueue.value.currentItem?.uri)

        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(
            "once only: nothing else ended, so nothing else advances",
            "content://media/2",
            controller._playbackQueue.value.currentItem?.uri
        )

        viewModel.clearForTesting()
    }

    // --- Audit FUNC-05 (interim step): with the screen gone, nothing can run the Up Next countdown ---

    @Test
    fun whenTheScreenIsGoneForGood_thePlayerStopsParkingAtTheEndOfEachVideo() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        // The Up Next countdown is on, so the player parks at the end of every video and waits for the countdown.
        controller.setPauseAtEndOfItems(true)
        runCurrent()
        assertEquals("while the screen exists the player parks for the countdown", true, controller.pauseAtEndOfItems)

        // The task is swiped out of Recents: the screen and its countdown are gone, the service plays on.
        viewModel.clearForTesting()
        advanceUntilIdle()

        assertEquals(
            "nothing is left to run a countdown, so the player must carry on to the next video by itself",
            false,
            controller.pauseAtEndOfItems
        )
    }

    /** Launch audit BUG-05: "Up next: Off" means off, with or without a screen. */
    @Test
    fun whenTheScreenIsGoneForGood_andUpNextIsOff_thePlayerGoesOnParking() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = FakeMediaRepository(),
            dispatcher = testDispatcher,
            playbackSettingsFlow = MutableStateFlow(
                org.aptura.player.core.settings.ApturaSettings(autoAdvanceCountdownSeconds = -1)
            )
        )
        runCurrent()
        assertEquals(true, controller.pauseAtEndOfItems)

        viewModel.clearForTesting()
        advanceUntilIdle()

        assertEquals("the next video must not start by itself", true, controller.pauseAtEndOfItems)
    }

    @Test
    fun addExternalSubtitle_delegatesToControllerWithInferredMimeType() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.addExternalSubtitle("content://downloads/my_subtitle.srt")
        runCurrent()

        assertEquals("content://downloads/my_subtitle.srt", controller.lastExternalSubtitleUri)
        assertEquals("application/x-subrip", controller.lastExternalSubtitleMimeType)
        assertEquals("my_subtitle.srt", controller.lastExternalSubtitleLabel)

        viewModel.addExternalSubtitle("content://downloads/captions.vtt")
        runCurrent()
        assertEquals("text/vtt", controller.lastExternalSubtitleMimeType)

        viewModel.clearForTesting()
    }

    @Test
    fun removeExternalSubtitles_delegatesToController() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.removeExternalSubtitles()
        runCurrent()

        assertTrue(controller.hasRemovedExternalSubtitles)
        assertNull(controller.lastExternalSubtitleUri)

        viewModel.clearForTesting()
    }

    @Test
    fun removeExternalSubtitle_delegatesToController() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.removeExternalSubtitle("English.srt")
        runCurrent()

        assertEquals("English.srt", controller.removedExternalSubtitleLabel)

        viewModel.clearForTesting()
    }

    @Test
    fun subtitleAppearance_updatesUiStateProperly() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.setSubtitleFontSize(26)
        assertEquals(26, viewModel.uiState.value.subtitleFontSizeSp)

        viewModel.setSubtitleTextColor("#00E5FF")
        assertEquals("#00E5FF", viewModel.uiState.value.subtitleTextColorHex)

        viewModel.setSubtitleBackgroundEnabled(true)
        assertTrue(viewModel.uiState.value.subtitleBackgroundEnabled)

        viewModel.setSubtitleUseSystemStyle(false)
        assertFalse(viewModel.uiState.value.subtitleUseSystemStyle)

        viewModel.setSubtitleUseSystemStyle(true)
        assertTrue(viewModel.uiState.value.subtitleUseSystemStyle)

        viewModel.setSubtitleEncoding("windows-1256")
        assertEquals("windows-1256", viewModel.uiState.value.subtitleEncoding)

        viewModel.setSubtitleEncoding(null)
        assertNull(viewModel.uiState.value.subtitleEncoding)

        viewModel.clearForTesting()
    }

    @Test
    fun addExternalSubtitles_batchesProperly() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val sidecars = listOf(
            org.aptura.player.domain.model.DomainExternalSubtitle(
                uri = "content://media/1",
                label = "English (movie.en.srt)",
                language = "en",
                isDefault = true
            ),
            org.aptura.player.domain.model.DomainExternalSubtitle(
                uri = "content://media/2",
                label = "Spanish (movie.es.srt)",
                language = "es"
            )
        )
        viewModel.addExternalSubtitles(sidecars)
        runCurrent()

        assertEquals(2, controller.lastExternalSubtitles?.size)
        assertEquals("content://media/1", controller.lastExternalSubtitles?.first()?.uri)
        assertEquals("English (movie.en.srt)", controller.lastExternalSubtitles?.first()?.label)

        viewModel.clearForTesting()
    }

    @Test
    fun bookmarks_addAndRemove_reflectedInState() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        repository.items[sampleVideo.uri] = sampleVideo
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        assertEquals(0, viewModel.uiState.value.bookmarks.size)

        // Add bookmark
        viewModel.addBookmark("Highlight 1")
        runCurrent()

        assertEquals(1, viewModel.uiState.value.bookmarks.size)
        val created = viewModel.uiState.value.bookmarks.first()
        assertEquals("Highlight 1", created.note)
        assertEquals(sampleVideo.uri, created.mediaUri)

        // Delete bookmark
        viewModel.deleteBookmark(created.id)
        runCurrent()

        assertEquals(0, viewModel.uiState.value.bookmarks.size)

        viewModel.clearForTesting()
    }

    @Test
    fun decoderStrategy_updatesStateCorrectly() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertEquals(0, viewModel.uiState.value.decoderStrategy)

        viewModel.setDecoderStrategy(1)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.decoderStrategy)
        assertEquals(1, controller.lastDecoderStrategy)

        viewModel.setDecoderStrategy(2)
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.decoderStrategy)
        assertEquals(2, controller.lastDecoderStrategy)

        viewModel.clearForTesting()
    }

    @Test
    fun errorState_enablesSoftwareFallbackAffordance() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        controller._playbackState.value = DomainPlaybackState.Error(
            errorCode = "UNSUPPORTED_PROFILE",
            message = "Decoder Profile Incompatible: 10-bit HEVC profile",
            isRecoverable = true
        )
        advanceUntilIdle()

        assertEquals("UNSUPPORTED_PROFILE", viewModel.uiState.value.errorCode)
        assertEquals("UNSUPPORTED_PROFILE", viewModel.uiState.value.errorTaxonomyCode)
        assertTrue(viewModel.uiState.value.canSwitchToSoftware)
        assertTrue(viewModel.uiState.value.isRecoverableError)

        viewModel.clearForTesting()
    }

    @Test
    fun compatibilityMode_updatesFromController() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        controller._isCompatibilityMode.value = true
        controller._compatibilityNotice.value = "Playing in compatibility mode (Software Decoder)"
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isCompatibilityMode)
        assertEquals("Playing in compatibility mode (Software Decoder)", viewModel.uiState.value.compatibilityNotice)

        viewModel.dismissCompatibilityNotice()
        assertEquals(null, viewModel.uiState.value.compatibilityNotice)

        viewModel.clearForTesting()
    }

    @Test
    fun subtitleWebSearch_queryAndDialogState_updatedCorrectly() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertFalse(viewModel.uiState.value.isWebSearchDialogVisible)
        viewModel.showWebSearchDialog(true)
        assertTrue(viewModel.uiState.value.isWebSearchDialogVisible)

        viewModel.setCleanSearchQuery("Oppenheimer 2023")
        assertEquals("Oppenheimer 2023", viewModel.uiState.value.cleanSearchQuery)

        viewModel.showWebSearchDialog(false)
        assertFalse(viewModel.uiState.value.isWebSearchDialogVisible)

        viewModel.clearForTesting()
    }

    @Test
    fun autoPairedSubtitleToast_andRecentDownload_updatedAndDismissed() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertNull(viewModel.uiState.value.autoPairedSubtitleToast)
        viewModel.setAutoPairedSubtitleToast("Auto-paired: English")
        assertEquals("Auto-paired: English", viewModel.uiState.value.autoPairedSubtitleToast)

        viewModel.dismissAutoPairToast()
        assertNull(viewModel.uiState.value.autoPairedSubtitleToast)

        val sidecar = org.aptura.player.domain.model.DetectedSidecarSubtitle(
            uri = "content://subtitles/1",
            displayName = "movie.srt",
            mimeType = "application/x-subrip",
            languageCode = "en",
            languageLabel = "English",
            isDefault = true
        )
        viewModel.setRecentDownloadedSubtitle(sidecar)
        assertEquals(sidecar, viewModel.uiState.value.recentDownloadedSubtitle)

        viewModel.setRecentDownloadedSubtitle(null)
        assertNull(viewModel.uiState.value.recentDownloadedSubtitle)

        viewModel.clearForTesting()
    }

    @Test
    fun checkpointPlayback_pausesAndPersistsPosition() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val recorder = recordProgress(controller, repository)
        val viewModel = PlayerViewModel(controller, repository, dispatcher = testDispatcher, saveProgress = recorder::saveNow)

        repository.items[sampleVideo.uri] = sampleVideo
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 1420500L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()

        viewModel.checkpointPlayback()
        runCurrent()

        assertFalse(controller.isPlaying)
        assertEquals(1420500L, repository.savedPositions[sampleVideo.uri]?.first)

        viewModel.clearForTesting()
    }

    @Test
    fun testQueueItemsEmittedToUiState() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val items = listOf(
            DomainMediaItem("uri:1", "Video 1", 60000L, 1000L, "video/mp4"),
            DomainMediaItem("uri:2", "Video 2", 120000L, 2000L, "video/mp4"),
            DomainMediaItem("uri:3", "Video 3", 180000L, 3000L, "video/mp4")
        )

        viewModel.playQueue(items, 1)
        runCurrent()

        assertEquals(3, viewModel.uiState.value.queueItems.size)
        assertEquals(1, viewModel.uiState.value.currentQueueIndex)
        assertEquals("uri:2", viewModel.uiState.value.videoUri)
        assertTrue(viewModel.uiState.value.hasNext)
        assertTrue(viewModel.uiState.value.hasPrevious)

        viewModel.clearForTesting()
    }

    @Test
    fun testJumpToQueueItem() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val items = listOf(
            DomainMediaItem("uri:1", "Video 1", 60000L, 1000L, "video/mp4"),
            DomainMediaItem("uri:2", "Video 2", 120000L, 2000L, "video/mp4"),
            DomainMediaItem("uri:3", "Video 3", 180000L, 3000L, "video/mp4")
        )

        viewModel.playQueue(items, 0)
        runCurrent()

        viewModel.jumpToQueueItem(2)
        runCurrent()

        assertEquals(2, viewModel.uiState.value.currentQueueIndex)
        assertEquals("uri:3", viewModel.uiState.value.videoUri)
        assertFalse(viewModel.uiState.value.hasNext)
        assertTrue(viewModel.uiState.value.hasPrevious)

        viewModel.clearForTesting()
    }

    @Test
    fun testMoveQueueItem() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val items = listOf(
            DomainMediaItem("uri:1", "Video 1", 60000L, 1000L, "video/mp4"),
            DomainMediaItem("uri:2", "Video 2", 120000L, 2000L, "video/mp4"),
            DomainMediaItem("uri:3", "Video 3", 180000L, 3000L, "video/mp4")
        )

        viewModel.playQueue(items, 0)
        runCurrent()

        // Move Video 1 from index 0 to index 2
        viewModel.moveQueueItem(0, 2)
        runCurrent()

        assertEquals(3, viewModel.uiState.value.queueItems.size)
        assertEquals("uri:2", viewModel.uiState.value.queueItems[0].uri)
        assertEquals("uri:3", viewModel.uiState.value.queueItems[1].uri)
        assertEquals("uri:1", viewModel.uiState.value.queueItems[2].uri)

        viewModel.clearForTesting()
    }

    @Test
    fun testRemoveFromQueue() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val items = listOf(
            DomainMediaItem("uri:1", "Video 1", 60000L, 1000L, "video/mp4"),
            DomainMediaItem("uri:2", "Video 2", 120000L, 2000L, "video/mp4"),
            DomainMediaItem("uri:3", "Video 3", 180000L, 3000L, "video/mp4")
        )

        viewModel.playQueue(items, 0)
        runCurrent()

        // Remove item at index 1
        viewModel.removeFromQueue(1)
        runCurrent()

        assertEquals(2, viewModel.uiState.value.queueItems.size)
        assertEquals("uri:1", viewModel.uiState.value.queueItems[0].uri)
        assertEquals("uri:3", viewModel.uiState.value.queueItems[1].uri)

        viewModel.clearForTesting()
    }

    @Test
    fun testClearQueue() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val items = listOf(
            DomainMediaItem("uri:1", "Video 1", 60000L, 1000L, "video/mp4"),
            DomainMediaItem("uri:2", "Video 2", 120000L, 2000L, "video/mp4")
        )

        viewModel.playQueue(items, 1)
        runCurrent()

        viewModel.clearQueue()
        runCurrent()

        assertEquals(1, viewModel.uiState.value.queueItems.size)
        assertEquals("uri:2", viewModel.uiState.value.queueItems[0].uri)
        assertEquals(0, viewModel.uiState.value.currentQueueIndex)

        viewModel.clearForTesting()
    }

    @Test
    fun testCyclePlayMode() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertEquals(PlayMode.NORMAL, viewModel.uiState.value.playMode)

        viewModel.togglePlayMode()
        runCurrent()
        assertEquals(PlayMode.REPEAT_ALL, viewModel.uiState.value.playMode)

        viewModel.togglePlayMode()
        runCurrent()
        assertEquals(PlayMode.REPEAT_ONE, viewModel.uiState.value.playMode)

        viewModel.togglePlayMode()
        runCurrent()
        assertEquals(PlayMode.SHUFFLE, viewModel.uiState.value.playMode)

        viewModel.togglePlayMode()
        runCurrent()
        assertEquals(PlayMode.NORMAL, viewModel.uiState.value.playMode)

        viewModel.clearForTesting()
    }

    @Test
    fun testAddToQueueAndPlayNext() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val items = listOf(
            DomainMediaItem("uri:1", "Video 1", 60000L, 1000L, "video/mp4"),
            DomainMediaItem("uri:2", "Video 2", 120000L, 2000L, "video/mp4")
        )

        viewModel.playQueue(items, 0)
        runCurrent()

        val itemToInsert = DomainMediaItem("uri:inserted", "Inserted Next", 90000L, 1500L, "video/mp4")
        viewModel.playNext(itemToInsert)
        runCurrent()

        assertEquals(3, viewModel.uiState.value.queueItems.size)
        assertEquals("uri:inserted", viewModel.uiState.value.queueItems[1].uri)

        val itemToAppend = DomainMediaItem("uri:appended", "Appended Last", 45000L, 800L, "video/mp4")
        viewModel.addToQueue(itemToAppend)
        runCurrent()

        assertEquals(4, viewModel.uiState.value.queueItems.size)
        assertEquals("uri:appended", viewModel.uiState.value.queueItems[3].uri)

        viewModel.clearForTesting()
    }

    @Test
    fun testReplayCurrentItem() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ended(sampleVideo.durationMs)
        runCurrent()
        assertTrue(viewModel.uiState.value.isEnded)

        viewModel.replayCurrentItem()
        runCurrent()

        assertEquals(0L, controller.lastSeekPosition)
        assertTrue(controller.isPlaying)
        assertFalse(viewModel.uiState.value.isEnded)

        viewModel.clearForTesting()
    }

    @Test
    fun testToggleStatsOverlay() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertFalse(viewModel.uiState.value.isStatsOverlayVisible)

        viewModel.toggleStatsOverlay()
        runCurrent()
        assertTrue(viewModel.uiState.value.isStatsOverlayVisible)

        viewModel.toggleStatsOverlay(false)
        runCurrent()
        assertFalse(viewModel.uiState.value.isStatsOverlayVisible)

        viewModel.clearForTesting()
    }

    @Test
    fun testWhyCompatibilitySheetVisibility() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertFalse(viewModel.uiState.value.isWhyCompatibilitySheetVisible)

        viewModel.setWhyCompatibilitySheetVisible(true)
        runCurrent()
        assertTrue(viewModel.uiState.value.isWhyCompatibilitySheetVisible)

        viewModel.setWhyCompatibilitySheetVisible(false)
        runCurrent()
        assertFalse(viewModel.uiState.value.isWhyCompatibilitySheetVisible)

        viewModel.clearForTesting()
    }

    @Test
    fun testRestorePerVideoPlaybackPreferencesOnPlayQueue() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val customVideo = DomainMediaItem(
            uri = "content://media/custom",
            title = "Custom Preferences Video",
            durationMs = 90000L,
            sizeBytes = 4096L,
            mimeType = "video/mp4",
            resizeMode = "ZOOM",
            playbackSpeed = 1.75f,
            decoderStrategy = 2,
            audioDelayMs = 250L,
            subtitleDelayMs = -150L
        )

        viewModel.playQueue(listOf(customVideo), 0)
        runCurrent()

        assertEquals(AspectRatioMode.ZOOM, viewModel.uiState.value.resizeMode)
        assertEquals(1.75f, viewModel.uiState.value.playbackSpeed)
        assertEquals(2, viewModel.uiState.value.decoderStrategy)
        assertEquals(250L, viewModel.uiState.value.audioDelayMs)
        assertEquals(-150L, viewModel.uiState.value.subtitleDelayMs)

        assertEquals(1.75f, controller.lastSpeed)
        assertEquals(2, controller.lastDecoderStrategy)
        assertEquals(250L, controller.lastAudioDelay)
        assertEquals(-150L, controller.lastSubtitleDelay)

        viewModel.clearForTesting()
    }

    @Test
    fun testResetVideoPreferencesRestoresDefaults() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        val customVideo = DomainMediaItem(
            uri = "content://media/to_reset",
            title = "To Reset Video",
            durationMs = 90000L,
            sizeBytes = 4096L,
            mimeType = "video/mp4",
            resizeMode = "ZOOM",
            playbackSpeed = 1.5f,
            decoderStrategy = 1,
            audioDelayMs = 100L,
            subtitleDelayMs = 50L
        )
        repository.items[customVideo.uri] = customVideo

        viewModel.playQueue(listOf(customVideo), 0)
        runCurrent()

        assertEquals(AspectRatioMode.ZOOM, viewModel.uiState.value.resizeMode)
        assertEquals(1.5f, viewModel.uiState.value.playbackSpeed)

        viewModel.resetVideoPreferences()
        runCurrent()

        assertEquals(AspectRatioMode.FIT, viewModel.uiState.value.resizeMode)
        assertEquals(1.0f, viewModel.uiState.value.playbackSpeed)
        assertEquals(0, viewModel.uiState.value.decoderStrategy)
        assertEquals(0L, viewModel.uiState.value.audioDelayMs)
        assertEquals(0L, viewModel.uiState.value.subtitleDelayMs)
        assertEquals("content://media/to_reset", repository.lastResetPreferencesUri)

        viewModel.clearForTesting()
    }

    @Test
    fun testModalMutualExclusivity_openingWhySheetDismissesQueueSheet() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.showQueueSheet(true)
        assertTrue(viewModel.uiState.value.isQueueSheetVisible)
        assertFalse(viewModel.uiState.value.isWhyCompatibilitySheetVisible)

        // Opening Why sheet must atomically dismiss Queue sheet
        viewModel.setWhyCompatibilitySheetVisible(true)
        assertTrue(viewModel.uiState.value.isWhyCompatibilitySheetVisible)
        assertFalse(viewModel.uiState.value.isQueueSheetVisible)

        viewModel.clearForTesting()
    }

    @Test
    fun testModalMutualExclusivity_openingAdvancedSheetDismissesAudioSheet() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.setAudioSheetVisible(true)
        assertTrue(viewModel.uiState.value.isAudioSheetVisible)
        assertFalse(viewModel.uiState.value.isAdvancedSheetVisible)

        // Opening Advanced sheet must atomically dismiss Audio sheet
        viewModel.setAdvancedSheetVisible(true)
        assertTrue(viewModel.uiState.value.isAdvancedSheetVisible)
        assertFalse(viewModel.uiState.value.isAudioSheetVisible)

        viewModel.clearForTesting()
    }

    @Test
    fun testModalMutualExclusivity_strictSingleActiveModalInvariant() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        fun countVisibleSheets(): Int {
            val s = viewModel.uiState.value
            return listOf(
                s.isAudioSheetVisible,
                s.isSubtitleSheetVisible,
                s.isSpeedSheetVisible,
                s.isAdvancedSheetVisible,
                s.isQueueSheetVisible,
                s.isChaptersSheetVisible,
                s.isWhyCompatibilitySheetVisible,
                s.isWebSearchDialogVisible
            ).count { it }
        }

        assertEquals(0, countVisibleSheets())
        assertFalse(viewModel.uiState.value.isAnySheetVisible)

        val sheetOpeners: List<() -> Unit> = listOf(
            { viewModel.showQueueSheet(true) },
            { viewModel.setChaptersSheetVisible(true) },
            { viewModel.setAudioSheetVisible(true) },
            { viewModel.setSubtitleSheetVisible(true) },
            { viewModel.setSpeedSheetVisible(true) },
            { viewModel.setWhyCompatibilitySheetVisible(true) },
            { viewModel.setAdvancedSheetVisible(true) },
            { viewModel.showWebSearchDialog(true) }
        )

        for (opener in sheetOpeners) {
            opener()
            assertEquals("Exactly one sheet must be visible at any given time", 1, countVisibleSheets())
            assertTrue(viewModel.uiState.value.isAnySheetVisible)
        }

        // Dismissing the last active sheet leaves 0 visible
        viewModel.showWebSearchDialog(false)
        assertEquals(0, countVisibleSheets())
        assertFalse(viewModel.uiState.value.isAnySheetVisible)

        viewModel.clearForTesting()
    }

    @Test
    fun testModalMutualExclusivity_exhaustivePairwiseTransitionMatrix() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        data class SheetDescriptor(
            val name: String,
            val open: (PlayerViewModel) -> Unit,
            val isVisible: (PlayerUiState) -> Boolean
        )

        val sheets = listOf(
            SheetDescriptor("Queue", { it.showQueueSheet(true) }, { it.isQueueSheetVisible }),
            SheetDescriptor("Chapters", { it.setChaptersSheetVisible(true) }, { it.isChaptersSheetVisible }),
            SheetDescriptor("Audio", { it.setAudioSheetVisible(true) }, { it.isAudioSheetVisible }),
            SheetDescriptor("Subtitle", { it.setSubtitleSheetVisible(true) }, { it.isSubtitleSheetVisible }),
            SheetDescriptor("Speed", { it.setSpeedSheetVisible(true) }, { it.isSpeedSheetVisible }),
            SheetDescriptor("WhyCompatibility", { it.setWhyCompatibilitySheetVisible(true) }, { it.isWhyCompatibilitySheetVisible }),
            SheetDescriptor("Advanced", { it.setAdvancedSheetVisible(true) }, { it.isAdvancedSheetVisible }),
            SheetDescriptor("WebSearch", { it.showWebSearchDialog(true) }, { it.isWebSearchDialogVisible })
        )

        fun countVisible(state: PlayerUiState): Int = sheets.count { it.isVisible(state) }

        // Test all N x (N - 1) pairwise transitions (90 distinct permutations)
        for (sheetA in sheets) {
            for (sheetB in sheets) {
                if (sheetA.name == sheetB.name) continue

                sheetA.open(viewModel)
                assertEquals("After opening ${sheetA.name}, exactly 1 sheet must be visible", 1, countVisible(viewModel.uiState.value))
                assertTrue("Sheet ${sheetA.name} must be visible", sheetA.isVisible(viewModel.uiState.value))
                assertFalse("Sheet ${sheetB.name} must NOT be visible yet", sheetB.isVisible(viewModel.uiState.value))

                sheetB.open(viewModel)
                assertEquals("Transitioning from ${sheetA.name} to ${sheetB.name} must maintain count == 1", 1, countVisible(viewModel.uiState.value))
                assertTrue("Sheet ${sheetB.name} must now be visible", sheetB.isVisible(viewModel.uiState.value))
                assertFalse("Sheet ${sheetA.name} must be atomically closed", sheetA.isVisible(viewModel.uiState.value))
            }
        }

        viewModel.clearForTesting()
    }

    @Test
    fun testModalMutualExclusivity_rapidInterleavedTriggers_maintainsInvariant() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        data class SheetDescriptor(
            val name: String,
            val open: (PlayerViewModel) -> Unit,
            val isVisible: (PlayerUiState) -> Boolean
        )

        val sheets = listOf(
            SheetDescriptor("Queue", { it.showQueueSheet(true) }, { it.isQueueSheetVisible }),
            SheetDescriptor("Chapters", { it.setChaptersSheetVisible(true) }, { it.isChaptersSheetVisible }),
            SheetDescriptor("Audio", { it.setAudioSheetVisible(true) }, { it.isAudioSheetVisible }),
            SheetDescriptor("Subtitle", { it.setSubtitleSheetVisible(true) }, { it.isSubtitleSheetVisible }),
            SheetDescriptor("Speed", { it.setSpeedSheetVisible(true) }, { it.isSpeedSheetVisible }),
            SheetDescriptor("WhyCompatibility", { it.setWhyCompatibilitySheetVisible(true) }, { it.isWhyCompatibilitySheetVisible }),
            SheetDescriptor("Advanced", { it.setAdvancedSheetVisible(true) }, { it.isAdvancedSheetVisible }),
            SheetDescriptor("WebSearch", { it.showWebSearchDialog(true) }, { it.isWebSearchDialogVisible })
        )

        fun countVisible(state: PlayerUiState): Int = sheets.count { it.isVisible(state) }

        // Rapid interleaved firing simulating multi-touch race conditions
        repeat(5) {
            for (sheet in sheets) {
                sheet.open(viewModel)
                assertEquals(1, countVisible(viewModel.uiState.value))
                assertTrue(sheet.isVisible(viewModel.uiState.value))
                assertTrue(viewModel.uiState.value.isAnySheetVisible)
            }
        }

        // Dismissing last sheet cleanly resets isAnySheetVisible
        viewModel.showWebSearchDialog(false)
        assertEquals(0, countVisible(viewModel.uiState.value))
        assertFalse(viewModel.uiState.value.isAnySheetVisible)

        viewModel.clearForTesting()
    }

    @Test
    fun testModalAlgebraicState_singleSourceOfTruth() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertEquals(null, viewModel.uiState.value.activeSheet)
        assertEquals(0, viewModel.uiState.value.countActiveModals())

        viewModel.setSheet(PlayerSheet.Audio)
        assertEquals(PlayerSheet.Audio, viewModel.uiState.value.activeSheet)
        assertTrue(viewModel.uiState.value.isAudioSheetVisible)
        assertFalse(viewModel.uiState.value.isSubtitleSheetVisible)
        assertEquals(1, viewModel.uiState.value.countActiveModals())

        // Atomically switch to Subtitle
        viewModel.setSheet(PlayerSheet.Subtitle)
        assertEquals(PlayerSheet.Subtitle, viewModel.uiState.value.activeSheet)
        assertFalse(viewModel.uiState.value.isAudioSheetVisible)
        assertTrue(viewModel.uiState.value.isSubtitleSheetVisible)
        assertEquals(1, viewModel.uiState.value.countActiveModals())

        // Close all sheets
        viewModel.closeAllSheets()
        assertEquals(null, viewModel.uiState.value.activeSheet)
        assertFalse(viewModel.uiState.value.isAnySheetVisible)
        assertEquals(0, viewModel.uiState.value.countActiveModals())

        viewModel.clearForTesting()
    }

    @Test
    fun testModalState_clearedOnEndedErrorAndLock() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        // 1. Cleared on toggleLock
        viewModel.setSheet(PlayerSheet.Speed)
        assertEquals(PlayerSheet.Speed, viewModel.uiState.value.activeSheet)
        viewModel.toggleLock()
        assertTrue(viewModel.uiState.value.isLocked)
        assertEquals(null, viewModel.uiState.value.activeSheet)
        assertFalse(viewModel.uiState.value.isAnySheetVisible)
        viewModel.toggleLock() // unlock

        // 2. Cleared on PlaybackState.Ended
        viewModel.setSheet(PlayerSheet.Advanced)
        assertEquals(PlayerSheet.Advanced, viewModel.uiState.value.activeSheet)
        controller._playbackState.value = DomainPlaybackState.Ended(durationMs = 120_000L)
        testScheduler.advanceUntilIdle()
        assertEquals(null, viewModel.uiState.value.activeSheet)
        assertFalse(viewModel.uiState.value.isAnySheetVisible)

        // 3. Cleared on PlaybackState.Error
        viewModel.setSheet(PlayerSheet.Audio)
        assertEquals(PlayerSheet.Audio, viewModel.uiState.value.activeSheet)
        controller._playbackState.value = DomainPlaybackState.Error(
            errorCode = "DECODER_FAILURE",
            message = "Decoder error",
            isRecoverable = false
        )
        testScheduler.advanceUntilIdle()
        assertEquals(null, viewModel.uiState.value.activeSheet)
        assertFalse(viewModel.uiState.value.isAnySheetVisible)

        viewModel.clearForTesting()
    }

    @Test
    fun testSeekRelative_rapidAccumulation_preservesTargetPositionAndSide() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 20000L,
            durationMs = 100000L,
            isPlaying = true
        )
        runCurrent()

        // 1st tap: +10s
        viewModel.seekRelative(10000L, SeekTapSide.RIGHT)
        runCurrent()
        assertEquals(30000L, controller.lastSeekPosition)
        assertEquals(10, viewModel.uiState.value.seekDeltaSeconds)
        assertEquals(SeekTapSide.RIGHT, viewModel.uiState.value.doubleTapSeekSide)

        // 2nd tap within 800ms: target should accumulate to 40000L even if currentPositionMs in state is still 20000L
        advanceTimeBy(200L)
        viewModel.seekRelative(10000L, SeekTapSide.RIGHT)
        runCurrent()
        assertEquals(40000L, controller.lastSeekPosition)
        assertEquals(20, viewModel.uiState.value.seekDeltaSeconds)
        assertEquals(SeekTapSide.RIGHT, viewModel.uiState.value.doubleTapSeekSide)

        // 3rd tap within 800ms: target accumulates to 50000L
        advanceTimeBy(200L)
        viewModel.seekRelative(10000L, SeekTapSide.RIGHT)
        runCurrent()
        assertEquals(50000L, controller.lastSeekPosition)
        assertEquals(30, viewModel.uiState.value.seekDeltaSeconds)
        assertEquals(SeekTapSide.RIGHT, viewModel.uiState.value.doubleTapSeekSide)

        // After feedback overlay delay (1200ms), state clears
        advanceTimeBy(1300L)
        runCurrent()
        assertNull(viewModel.uiState.value.seekDeltaSeconds)
        assertNull(viewModel.uiState.value.doubleTapSeekSide)

        viewModel.clearForTesting()
    }

    @Test
    fun testHorizontalSwipeSeek_lifecycle_calculatesDeltaAndCommits() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 30000L,
            durationMs = 120000L,
            isPlaying = true
        )
        runCurrent()

        // 1. Start swipe seek
        viewModel.onHorizontalSwipeSeekStart()
        assertEquals(30000L, viewModel.uiState.value.swipeSeekTargetMs)
        assertEquals(0L, viewModel.uiState.value.swipeSeekDeltaMs)

        // 2. Drag forward +15s
        viewModel.onHorizontalSwipeSeek(15000L)
        assertEquals(45000L, viewModel.uiState.value.swipeSeekTargetMs)
        assertEquals(15000L, viewModel.uiState.value.swipeSeekDeltaMs)

        // 3. Drag backward -10s relative to start
        viewModel.onHorizontalSwipeSeek(-10000L)
        assertEquals(20000L, viewModel.uiState.value.swipeSeekTargetMs)
        assertEquals(-10000L, viewModel.uiState.value.swipeSeekDeltaMs)

        // 4. Commit seek
        viewModel.onHorizontalSwipeSeekCommit()
        runCurrent()
        assertEquals(20000L, controller.lastSeekPosition)
        assertNull(viewModel.uiState.value.swipeSeekTargetMs)
        assertNull(viewModel.uiState.value.swipeSeekDeltaMs)

        viewModel.clearForTesting()
    }

    /**
     * Audit FUNC-01. While the controls are hidden the view model deliberately stops copying the playing position into
     * the UI state (nothing is drawn, so it saves recomposition). The swipe used to start from that stale UI value, so
     * after half an hour of playback a small swipe jumped back to wherever the controls were last shown.
     */
    @Test
    fun testHorizontalSwipeSeek_withHiddenControls_startsFromTheRealPosition() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 5_000L,
            durationMs = 3_600_000L,
            isPlaying = true
        )
        runCurrent()
        assertEquals(5_000L, viewModel.positionState.value.currentPositionMs)

        // The controls hide, and playback carries on for 30 minutes.
        if (viewModel.uiState.value.isControlsVisible) viewModel.toggleControlsVisibility()
        runCurrent()
        assertEquals(false, viewModel.uiState.value.isControlsVisible)
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 1_800_000L,
            durationMs = 3_600_000L,
            isPlaying = true
        )
        runCurrent()
        // The UI copy is never updated on playback ticks (PERF-01); positionState holds the live position.
        assertEquals(0L, viewModel.uiState.value.currentPositionMs)
        assertEquals(1_800_000L, viewModel.positionState.value.currentPositionMs)

        viewModel.onHorizontalSwipeSeekStart()
        assertEquals(1_800_000L, viewModel.uiState.value.swipeSeekTargetMs)

        viewModel.onHorizontalSwipeSeek(10_000L)
        viewModel.onHorizontalSwipeSeekCommit()
        runCurrent()
        assertEquals(1_810_000L, controller.lastSeekPosition)

        viewModel.clearForTesting()
    }

    @Test
    fun testHorizontalSwipeSeek_cancel_revertsWithoutSeeking() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 30000L,
            durationMs = 120000L,
            isPlaying = true
        )
        runCurrent()

        val initialSeekPos = controller.lastSeekPosition

        viewModel.onHorizontalSwipeSeekStart()
        viewModel.onHorizontalSwipeSeek(25000L)
        assertEquals(55000L, viewModel.uiState.value.swipeSeekTargetMs)

        // Cancel
        viewModel.onHorizontalSwipeSeekCancel()
        runCurrent()
        assertEquals(initialSeekPos, controller.lastSeekPosition)
        assertNull(viewModel.uiState.value.swipeSeekTargetMs)
        assertNull(viewModel.uiState.value.swipeSeekDeltaMs)

        viewModel.clearForTesting()
    }

    @Test
    fun testTriggerLockHint_showsAndAutoDismisses() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertFalse(viewModel.uiState.value.isLockHintVisible)

        viewModel.triggerLockHint()
        assertTrue(viewModel.uiState.value.isLockHintVisible)

        advanceTimeBy(1300L)
        runCurrent()
        assertFalse(viewModel.uiState.value.isLockHintVisible)

        viewModel.clearForTesting()
    }

    @Test
    fun testToggleControlsVisibility_whenLocked_triggersLockHintWithoutTogglingControls() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.toggleLock() // Lock screen
        assertTrue(viewModel.uiState.value.isLocked)
        assertFalse(viewModel.uiState.value.isControlsVisible)
        assertFalse(viewModel.uiState.value.isLockHintVisible)

        // Attempting to toggle controls should not make controls visible, but should trigger lock hint
        viewModel.toggleControlsVisibility()
        assertFalse(viewModel.uiState.value.isControlsVisible)
        assertTrue(viewModel.uiState.value.isLockHintVisible)

        advanceTimeBy(1300L)
        runCurrent()
        assertFalse(viewModel.uiState.value.isLockHintVisible)

        viewModel.clearForTesting()
    }

    // ---- progress persistence (audit P1-15) ---------------------------------------------------------------------

    private fun realViewModel(
        controller: FakePlaybackController,
        repository: FakeMediaRepository,
        store: androidx.lifecycle.ViewModelStore,
        saveProgress: () -> Unit = {}
    ): PlayerViewModel = androidx.lifecycle.ViewModelProvider(
        store,
        object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                PlayerViewModel(controller, repository, dispatcher = testDispatcher, saveProgress = saveProgress) as T
        }
    )[PlayerViewModel::class.java]

    /** The recorder that lives with the player, on this test's player: the only writer of progress. */
    private fun TestScope.recordProgress(
        controller: FakePlaybackController,
        repository: FakeMediaRepository
    ): PlaybackProgressRecorder = PlaybackProgressRecorder(
        playbackState = controller.playbackState,
        playbackQueue = controller.playbackQueue,
        save = repository::saveProgressOf
    ).also { it.start(backgroundScope) }

    @Test
    fun theViewModel_writesNoProgressItself() = runTest(testDispatcher) {
        // Two writers of one number is how a stale position could win (launch audit IMP-03).
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo
        var asked = 0
        val viewModel = PlayerViewModel(controller, repository, dispatcher = testDispatcher, saveProgress = { asked++ })
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        controller.emitPlayingTick(30_000L)
        runCurrent()

        viewModel.persistProgress()
        viewModel.onPlayerDismissed()
        runCurrent()
        controller._playbackState.value = DomainPlaybackState.Ended(sampleVideo.durationMs)
        runCurrent()
        viewModel.clearForTesting()
        runCurrent()

        assertTrue("the view model wrote ${repository.savedPositions}", repository.savedPositions.isEmpty())
        assertEquals("the background, leaving the player, and closing the screen each ask for a save", 3, asked)
    }

    @Test
    fun clearingTheViewModel_stillSavesTheFinalPosition() = runTest(testDispatcher) {
        // A real ViewModelStore.clear() cancels viewModelScope BEFORE onCleared(); the old code launched its last save
        // inside that cancelled scope, so the final position was silently dropped. Now the player's recorder saves it.
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo
        val store = androidx.lifecycle.ViewModelStore()
        val viewModel = realViewModel(controller, repository, store, recordProgress(controller, repository)::saveNow)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        controller.emitPlayingTick(42_000L)
        runCurrent()
        controller.emitPlayingTick(44_000L) // 2 s later: below the checkpoint interval, so not saved yet
        runCurrent()
        assertEquals(42_000L, repository.savedPositions[sampleVideo.uri]?.first)

        store.clear()
        runCurrent()

        assertEquals(44_000L, repository.savedPositions[sampleVideo.uri]?.first)
    }

    @Test
    fun pausingFromAnywhere_savesThePositionImmediately() = runTest(testDispatcher) {
        // e.g. the notification's pause button or a headset: nothing in the app UI is involved.
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo
        recordProgress(controller, repository)
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        controller.emitPlayingTick(30_000L)
        runCurrent()
        controller.emitPlayingTick(32_000L)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 32_500L, durationMs = sampleVideo.durationMs, isPlaying = false
        )
        runCurrent()

        assertEquals(32_500L, repository.savedPositions[sampleVideo.uri]?.first)
        viewModel.clearForTesting()
    }

    @Test
    fun movingToTheNextVideo_savesTheOldOnesPosition_andNeverFilesItUnderTheNewOne() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val next = sampleVideo.copy(uri = "content://media/2", title = "Next Video", playbackPositionMs = 0L)
        repository.items[sampleVideo.uri] = sampleVideo
        repository.items[next.uri] = next
        recordProgress(controller, repository)
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.playQueue(listOf(sampleVideo, next), 0)
        runCurrent()
        controller.emitPlayingTick(80_000L)
        runCurrent()
        controller.emitPlayingTick(83_000L)
        runCurrent()

        viewModel.skipToNext()
        runCurrent()

        assertEquals("the video that was left keeps where it stopped", 83_000L, repository.savedPositions[sampleVideo.uri]?.first)
        val savedForNext = repository.savedPositions[next.uri]?.first ?: 0L
        assertTrue("the old video's position was filed under the new video: $savedForNext", savedForNext < 5_000L)
        viewModel.clearForTesting()
    }

    // ---- sound effects (audit P1-16) -----------------------------------------------------------------------------

    /** In-memory stand-in for the settings file (the DataStore round trip has its own test). */
    private class FakeEffectsStore(var stored: org.aptura.player.domain.model.AudioEffectsSettings =
        org.aptura.player.domain.model.AudioEffectsSettings()) : org.aptura.player.domain.repository.AudioEffectsStore {
        val saves = mutableListOf<org.aptura.player.domain.model.AudioEffectsSettings>()
        override suspend fun load() = stored
        override suspend fun save(settings: org.aptura.player.domain.model.AudioEffectsSettings) {
            stored = settings
            saves += settings
        }
    }

    private fun effectsViewModel(
        controller: FakePlaybackController,
        fx: org.aptura.player.core.playback.AudioEnhancementController,
        store: FakeEffectsStore,
        viewModelStore: androidx.lifecycle.ViewModelStore,
        ownsEffects: Boolean = true
    ): PlayerViewModel = androidx.lifecycle.ViewModelProvider(
        viewModelStore,
        object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = PlayerViewModel(
                controller, FakeMediaRepository(), fx, null, testDispatcher, audioEffectsStore = store,
                ownsAudioEnhancement = ownsEffects
            ) as T
        }
    )[PlayerViewModel::class.java]

    @Test
    fun soundEffects_areRestoredOnStart_andEveryChangeIsSaved() = runTest(testDispatcher) {
        val store = FakeEffectsStore(
            org.aptura.player.domain.model.AudioEffectsSettings(enabled = true, bassBoostPercent = 40)
        )
        val backend = org.aptura.player.data.playback.FakeBackend()
        val fx = org.aptura.player.core.playback.AudioEnhancementController(backend)
        val controller = FakePlaybackController()
        val viewModelStore = androidx.lifecycle.ViewModelStore()
        val viewModel = effectsViewModel(controller, fx, store, viewModelStore)
        controller._audioSessionIds.value = 7
        runCurrent()

        assertEquals("saved settings never reached the controller", 40, fx.state.value.bassBoostPercent)
        assertEquals("and the effect on the player's session got them", 400, backend.bassBoosts.single().permille)
        assertTrue("restoring must not write the settings back", store.saves.isEmpty())

        viewModel.setBassBoost(70)
        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals("the change was not saved", 70, store.stored.bassBoostPercent)
        viewModelStore.clear()
    }

    @Test
    fun soundEffects_followThePlayersAudioSession_andAreReleasedWithTheViewModel() = runTest(testDispatcher) {
        val backend = org.aptura.player.data.playback.FakeBackend()
        val fx = org.aptura.player.core.playback.AudioEnhancementController(backend)
        val controller = FakePlaybackController()
        val viewModelStore = androidx.lifecycle.ViewModelStore()
        effectsViewModel(controller, fx, FakeEffectsStore(), viewModelStore)

        controller._audioSessionIds.value = 3
        runCurrent()
        assertEquals(1, backend.equalizers.size)

        controller._audioSessionIds.value = 9 // e.g. the audio track was re-created
        runCurrent()
        assertEquals(2, backend.equalizers.size)
        assertTrue("effects of the old session must be released", backend.equalizers[0].released)

        viewModelStore.clear()
        runCurrent()
        assertTrue("effects must be released when the player screen is gone", backend.equalizers[1].released)
        assertTrue(backend.bassBoosts[1].released && backend.virtualizers[1].released && backend.loudnessEffects[1].released)
    }

    // --- Audit FUNC-05: effects belong to the audio session, not to the screen ---

    @Test
    fun effectsLentByThePlayersOwner_surviveTheScreen_andTheirSettingsAreStillSaved() = runTest(testDispatcher) {
        val store = FakeEffectsStore()
        val backend = org.aptura.player.data.playback.FakeBackend()
        val fx = org.aptura.player.core.playback.AudioEnhancementController(backend)
        val controller = FakePlaybackController()
        val viewModelStore = androidx.lifecycle.ViewModelStore()
        val viewModel = effectsViewModel(controller, fx, store, viewModelStore, ownsEffects = false)
        controller._audioSessionIds.value = 3
        runCurrent()
        viewModel.setBassBoost(55) // a tweak just before the swipe

        // The task is swiped out of Recents: the screen is cleared and the service plays on.
        viewModelStore.clear()
        advanceUntilIdle()

        assertFalse(
            "the sound goes on after the screen, so the effects on its session must too",
            backend.equalizers.single().released
        )
        assertFalse(backend.bassBoosts.single().released || backend.virtualizers.single().released ||
            backend.loudnessEffects.single().released)
        assertEquals("the last tweak is still saved for the next start", 55, store.stored.bassBoostPercent)
    }

    // --- Audit FUNC-05: a screen that joins a player already playing adopts it, it does not reset it ---

    /**
     * The player went on after the task was swiped away; a new screen finds it mid-video. The queue still holds the
     * video as it was when the queue was built (resumed from 50 s), but the player is far past that.
     */
    private fun joinedPlayerMidVideo(controller: FakePlaybackController, repository: FakeMediaRepository) {
        val atTheStart = sampleVideo.copy(playbackPositionMs = 50_000L, audioDelayMs = 0L)
        repository.items[atTheStart.uri] = atTheStart.copy(playbackPositionMs = 3_000_000L, audioDelayMs = 300L)
        controller._playbackQueue.value = DomainPlaybackQueue(listOf(atTheStart), 0)
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 3_000_000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
    }

    @Test
    fun aScreenJoiningAPlayerAlreadyPlaying_doesNotSeekItBackToAnOldPosition() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        joinedPlayerMidVideo(controller, repository)

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        runCurrent()

        assertNull("the player is where the person is; the screen must not move it", controller.lastSeekPosition)
        assertEquals(sampleVideo.uri, viewModel.uiState.value.videoUri)
        viewModel.clearForTesting()
    }

    @Test
    fun aScreenJoiningAPlayerAlreadyPlaying_showsTheSavedSettingsAndLeavesThePlayerTheyAreOn() =
        runTest(testDispatcher) {
            val controller = FakePlaybackController()
            val repository = FakeMediaRepository()
            joinedPlayerMidVideo(controller, repository)

            val viewModel = PlayerViewModel(controller, repository, testDispatcher)
            runCurrent()

            assertEquals(
                "the sheet shows the delay saved for this video, not the one in the queue's old copy",
                300L,
                viewModel.uiState.value.audioDelayMs
            )
            assertNull("the player already has its delay; pushing a stale one would change the sound", controller.lastAudioDelay)
            assertNull(controller.lastSpeed)
            viewModel.clearForTesting()
        }

    /** Launch audit BUG-04: the real player reads each video's settings itself; sending them again could undo a seek. */
    @Test
    fun withAPlayerThatAppliesEachVideosSettings_theScreenOnlyShowsThem() = runTest(testDispatcher) {
        val controller = FakePlaybackController(appliesItemSettings = true)
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] =
            sampleVideo.copy(playbackPositionMs = 50_000L, playbackSpeed = 1.5f, speedOverridden = true, audioDelayMs = 300L)

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        assertEquals(300L, viewModel.uiState.value.audioDelayMs)
        assertTrue(viewModel.uiState.value.speedOverridden)
        assertNull(controller.lastSeekPosition)
        assertNull(controller.lastSpeed)
        assertNull(controller.lastAudioDelay)
        viewModel.clearForTesting()
    }

    @Test
    fun theRouteLoadingItsOwnVideo_leavesALivePlayerAlone_evenBeforeTheScreenHasCaughtUp() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val second = upNextVideo(2)
        controller._playbackQueue.value = DomainPlaybackQueue(listOf(sampleVideo, second, upNextVideo(3)), 1)
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 40_000L, durationMs = second.durationMs, isPlaying = true
        )

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        // The screen's route comes up before the view model has read the player (nothing has run yet).
        viewModel.openRouteVideo(sampleVideo.uri)
        runCurrent()

        assertEquals("the queue is not replaced by the route's one video", 3, controller._playbackQueue.value.items.size)
        assertEquals(second.uri, controller._playbackQueue.value.currentItem?.uri)
        viewModel.clearForTesting()
    }

    // --- Audit FUNC-08: resume reads the row as it is now, and one rule decides where to start ---

    @Test
    fun aVideoSavedJustBeforeItsEnd_isNotResumedThere() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        // A row saved before the near-end rule existed: a second from the end, never marked watched.
        repository.items[sampleVideo.uri] =
            sampleVideo.copy(playbackPositionMs = sampleVideo.durationMs - 1_000L, isCompleted = false)

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        assertNull("it starts from the beginning, not on the last frame", controller.lastSeekPosition)
        viewModel.clearForTesting()
    }

    @Test
    fun previousAfterNext_returnsToWhereTheVideoWasLeft_notToTheQueuesOldCopy() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val first = sampleVideo.copy(playbackPositionMs = 50_000L) // resumed from 50 s when the queue was built
        val second = sampleVideo.copy(uri = "content://media/2", title = "Tenet", playbackPositionMs = 0L)
        repository.items[first.uri] = first
        repository.items[second.uri] = second
        recordProgress(controller, repository)
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.playQueue(listOf(first, second), 0)
        runCurrent()

        controller.emitPlayingTick(1_200_000L) // twenty minutes in
        runCurrent()
        viewModel.skipToNext()
        runCurrent()
        viewModel.skipToPrevious()
        runCurrent()

        assertEquals(
            "back to where it was left, two seconds before",
            1_198_000L,
            controller.lastSeekPosition
        )
        viewModel.clearForTesting()
    }

    // --- Audit FUNC-07: Retry restarts the player, it does not rebuild the queue ---

    private fun failedOnItemThreeOfTen(controller: FakePlaybackController, repository: FakeMediaRepository) {
        val items = (1..10).map { n ->
            sampleVideo.copy(uri = "content://media/$n", title = "Video $n", playbackPositionMs = 0L)
                .also { repository.items[it.uri] = it }
        }
        controller._playbackQueue.value = DomainPlaybackQueue(items, 2)
        controller._playbackState.value = DomainPlaybackState.Error(
            errorCode = "UNKNOWN", message = "Something went wrong", isRecoverable = true
        )
    }

    @Test
    fun retryOnItemThreeOfTen_keepsTheQueue_andRetriesThroughThePlayer() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        failedOnItemThreeOfTen(controller, repository)
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        runCurrent()

        viewModel.retryPlayback()
        runCurrent()

        assertEquals("the other nine videos are still queued", 10, controller._playbackQueue.value.items.size)
        assertEquals("still on the third", 2, controller._playbackQueue.value.currentIndex)
        assertEquals("the player is told to try again", 1, controller.retryCalls)
        assertNull("it retries where it was; it does not seek to a saved position", controller.lastSeekPosition)
        viewModel.clearForTesting()
    }

    @Test
    fun trySoftwareDecoding_onTheFirstTap_staysOnSoftware() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        failedOnItemThreeOfTen(controller, repository)
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        runCurrent()

        // Exactly what the button does: choose software, then retry. The video has no decoder choice saved yet.
        viewModel.setDecoderStrategy(2)
        viewModel.retryPlayback()
        runCurrent()

        assertEquals("the player ends on software", 2, controller._decoderStrategy.value)
        assertEquals("the sheet shows software", 2, viewModel.uiState.value.decoderStrategy)
        viewModel.clearForTesting()
    }

    @Test
    fun retry_whenThePlayerHasNothingLoaded_startsTheCurrentVideoAgain() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        // The player was recreated and lost its queue; the screen still knows which video it was showing.
        controller._playbackQueue.value = DomainPlaybackQueue()
        controller.lastPlayedItem = null
        runCurrent()

        viewModel.retryPlayback()
        runCurrent()

        assertEquals(sampleVideo.uri, controller.lastPlayedItem?.uri)
        viewModel.clearForTesting()
    }

    // --- Audit FUNC-10: an audio track with no decoder on this device reaches the screen marked as unsupported ---

    @Test
    fun anAudioTrackWithNoDecoder_reachesTheScreenMarkedUnsupported() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        controller._trackSelection.value = DomainTrackSelection(
            availableAudioTracks = listOf(
                DomainTrackInfo(id = "a", index = 0, label = "English (Stereo)", isSelected = true),
                DomainTrackInfo(id = "b", index = 1, label = "TrueHD (7.1 Surround)", isSupported = false)
            ),
            selectedAudioTrackIndex = 0
        )
        runCurrent()

        assertEquals(listOf(true, false), viewModel.uiState.value.audioTracks.map { it.isSupported })
        viewModel.clearForTesting()
    }

    @Test
    fun aTweakMadeJustBeforeTheViewModelIsCleared_isNotLost() = runTest(testDispatcher) {
        val store = FakeEffectsStore()
        val fx = org.aptura.player.core.playback.AudioEnhancementController(org.aptura.player.data.playback.FakeBackend())
        val controller = FakePlaybackController()
        val viewModelStore = androidx.lifecycle.ViewModelStore()
        val viewModel = effectsViewModel(controller, fx, store, viewModelStore)
        controller._audioSessionIds.value = 3
        runCurrent()

        viewModel.setVirtualizer(55) // inside the 400 ms debounce window: not saved yet
        viewModelStore.clear()
        runCurrent()

        assertEquals("the last change before leaving was dropped", 55, store.stored.virtualizerPercent)
    }

    // ---- decoder: per-video choice vs the Settings default (audit P1-06) ------------------------------------------

    private fun decoderViewModel(
        controller: FakePlaybackController,
        repository: FakeMediaRepository,
        default: MutableStateFlow<Int>
    ) = PlayerViewModel(
        playbackController = controller,
        mediaRepository = repository,
        dispatcher = testDispatcher,
        defaultDecoderFlow = default
    )

    @Test
    fun aVideoWithNoChoiceOfItsOwn_usesTheDefault_insteadOfBeingForcedToAuto() = runTest(testDispatcher) {
        // Settings default = Hardware (1). The library item has never had a decoder chosen (decoderStrategy = null).
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = decoderViewModel(controller, repository, MutableStateFlow(1))
        runCurrent()

        viewModel.playQueue(listOf(sampleVideo.copy(decoderStrategy = null)), 0)
        runCurrent()

        assertEquals("the default must apply, not a stored 0", 1, controller.lastDecoderStrategy)
        assertEquals(1, viewModel.uiState.value.decoderStrategy)
        assertFalse(viewModel.uiState.value.decoderOverridden)
        viewModel.clearForTesting()
    }

    @Test
    fun aVideosOwnChoice_beatsTheDefault() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = decoderViewModel(controller, repository, MutableStateFlow(1))
        runCurrent()

        viewModel.playQueue(listOf(sampleVideo.copy(decoderStrategy = 2)), 0)
        runCurrent()

        assertEquals(2, controller.lastDecoderStrategy)
        assertTrue(viewModel.uiState.value.decoderOverridden)
        viewModel.clearForTesting()
    }

    @Test
    fun choosingADecoderInThePlayer_isSavedForThatVideoOnly_andNeverTouchesTheDefault() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo.copy(decoderStrategy = null)
        val defaultFlow = MutableStateFlow(0)
        val viewModel = decoderViewModel(controller, repository, defaultFlow)
        runCurrent()
        viewModel.playQueue(listOf(repository.items.getValue(sampleVideo.uri)), 0)
        runCurrent()

        viewModel.setDecoderStrategy(2)
        runCurrent()

        assertEquals("saved as this video's own choice", 2, repository.lastSavedDecoderStrategy)
        assertEquals("the default is not rewritten by a per-video choice", 0, defaultFlow.value)
        viewModel.clearForTesting()
    }

    @Test
    fun theAutomaticSoftwareFallback_isNotFrozenIntoTheVideosSavedChoice() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo.copy(decoderStrategy = null)
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.playQueue(listOf(repository.items.getValue(sampleVideo.uri)), 0)
        runCurrent()

        controller._decoderStrategy.value = 2 // the player fell back to software by itself
        runCurrent()
        viewModel.toggleResizeMode() // any unrelated per-video change persists the video's preferences
        runCurrent()

        assertEquals("a fallback is not the user's choice", null, repository.lastSavedDecoderStrategy)
        viewModel.clearForTesting()
    }

    @Test
    fun resettingAVideo_goesBackToTheDefault_notToAuto() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo.copy(decoderStrategy = 2)
        val viewModel = decoderViewModel(controller, repository, MutableStateFlow(1))
        runCurrent()
        viewModel.playQueue(listOf(repository.items.getValue(sampleVideo.uri)), 0)
        runCurrent()

        viewModel.resetVideoPreferences()
        runCurrent()

        assertEquals(1, controller.lastDecoderStrategy)
        assertEquals(1, viewModel.uiState.value.decoderStrategy)
        assertFalse(viewModel.uiState.value.decoderOverridden)
        viewModel.clearForTesting()
    }

    // ---- Audit Regression Tests (F-01, F-02, F-03, F-13, F-14, F-17, F-18, F-19) -----------------------------------

    @Test
    fun perItemPreferences_resetSpeedAndAudioDelay_whenAdvancingToUnconfiguredItem() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val video1 = sampleVideo.copy(
            uri = "content://media/1",
            playbackSpeed = 1.5f,
            audioDelayMs = 250L,
            subtitleDelayMs = -100L,
            resizeMode = "ZOOM"
        )
        val video2 = sampleVideo.copy(
            uri = "content://media/2",
            title = "Tenet",
            playbackSpeed = 1.0f,
            audioDelayMs = 0L,
            subtitleDelayMs = 0L,
            resizeMode = "FIT"
        )
        repository.items[video1.uri] = video1
        repository.items[video2.uri] = video2

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.playQueue(listOf(video1, video2), 0)
        runCurrent()

        assertEquals(1.5f, controller.lastSpeed ?: 0f, 0.01f)
        assertEquals(250L, controller.lastAudioDelay)
        assertEquals(-100L, controller.lastSubtitleDelay)
        assertEquals(AspectRatioMode.ZOOM, viewModel.uiState.value.resizeMode)

        // Advance to video2 which has default 1.0x speed and 0ms delays
        viewModel.skipToNext()
        runCurrent()

        assertEquals("Speed must reset to 1.0x for video2", 1.0f, controller.lastSpeed ?: 0f, 0.01f)
        assertEquals("Audio delay must reset to 0ms for video2", 0L, controller.lastAudioDelay)
        assertEquals("Subtitle delay must reset to 0ms for video2", 0L, controller.lastSubtitleDelay)
        assertEquals("Resize mode must reset to FIT for video2", AspectRatioMode.FIT, viewModel.uiState.value.resizeMode)
        viewModel.clearForTesting()
    }

    @Test
    fun holdSpeedBoost_isTransient_andDoesNotPersist2xToRepository() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val video = sampleVideo.copy(playbackSpeed = 1.25f)
        repository.items[video.uri] = video

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(video.uri)
        runCurrent()

        assertEquals(1.25f, controller.lastSpeed ?: 0f, 0.01f)
        repository.lastSavedSpeed = null

        viewModel.startHoldSpeedBoost()
        runCurrent()
        assertEquals(2.0f, controller.lastSpeed ?: 0f, 0.01f)
        assertNull("Hold-for-2x must never persist 2.0x to repository", repository.lastSavedSpeed)

        viewModel.endHoldSpeedBoost()
        runCurrent()
        assertEquals(1.25f, controller.lastSpeed ?: 0f, 0.01f)
        assertNull("Releasing hold-for-2x must not write to repository", repository.lastSavedSpeed)
        viewModel.clearForTesting()
    }

    @Test
    fun setResizeMode_selectsTargetAspectRatioDirectly_andPersists() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        viewModel.setResizeMode(AspectRatioMode.FIXED_16_9)
        runCurrent()

        assertEquals(AspectRatioMode.FIXED_16_9, viewModel.uiState.value.resizeMode)
        assertEquals("FIXED_16_9", repository.lastSavedResizeMode)
        viewModel.clearForTesting()
    }

    @Test
    fun playQueue_synchronouslyUpdatesVideoUriAndAudioOnly_preventingNavigationRace() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val video2 = sampleVideo.copy(uri = "content://media/99", title = "Dunkirk")
        repository.items[video2.uri] = video2

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        // Call playQueue WITHOUT advancing dispatcher yet
        viewModel.playQueue(listOf(video2), 0, audioOnly = true)

        // Immediately after playQueue returns, uiState.value.videoUri & isAudioOnly must already be updated
        assertEquals("content://media/99", viewModel.uiState.value.videoUri)
        assertTrue(viewModel.uiState.value.isAudioOnly)
        runCurrent()
        assertTrue(viewModel.uiState.value.isAudioOnly)
        viewModel.clearForTesting()
    }

    @Test
    fun extractTitleFromUri_decodesUrlEncodedSafDocumentIds() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val safUri = "content://com.android.externalstorage.documents/document/primary%3AMovies%2FMy%20Vacation%20Clip.mkv"

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(safUri)
        runCurrent()

        assertEquals("My Vacation Clip", viewModel.uiState.value.videoTitle)
        viewModel.clearForTesting()
    }

    @Test
    fun extractTitleFromUri_purelyNumericMediaStoreContentUri_avoidsRawNumericIdTitle() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val numericUri = "content://media/external/video/media/1000000475"

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(numericUri)
        runCurrent()

        // Numeric MediaStore ID should never be shown as raw title (UX-04)
        assertFalse("Title must not be raw numeric ID 1000000475", viewModel.uiState.value.videoTitle == "1000000475")
        assertEquals("External Video", viewModel.uiState.value.videoTitle)
        viewModel.clearForTesting()
    }

    @Test
    fun positionTicks_whenControlsHidden_suppressUiStateUpdates_untilControlsRevealed() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()
        assertTrue(viewModel.uiState.value.isControlsVisible)

        // Playing ticks update positionState, NOT uiState.currentPositionMs (avoids 4 Hz PlayerScreen recomposition)
        controller.emitPlayingTick(1000L)
        runCurrent()
        assertEquals(1000L, viewModel.positionState.value.currentPositionMs)
        assertEquals(0L, viewModel.uiState.value.currentPositionMs)

        // User hides controls
        viewModel.toggleControlsVisibility()
        assertFalse(viewModel.uiState.value.isControlsVisible)

        // Subsequent position ticks also update positionState without touching uiState
        controller.emitPlayingTick(1250L)
        runCurrent()
        controller.emitPlayingTick(1500L)
        runCurrent()
        controller.emitPlayingTick(1750L)
        runCurrent()
        assertEquals(1750L, viewModel.positionState.value.currentPositionMs)
        assertEquals(0L, viewModel.uiState.value.currentPositionMs)

        // Revealing controls keeps positionState at the latest position without copying into uiState
        viewModel.toggleControlsVisibility()
        assertTrue(viewModel.uiState.value.isControlsVisible)
        assertEquals(1750L, viewModel.positionState.value.currentPositionMs)

        viewModel.clearForTesting()
    }

    @Test
    fun clearQueue_andUndoClearQueue_restoresItemsBeforeAndAfterCurrent() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repo = FakeMediaRepository()
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = repo,
            dispatcher = testDispatcher
        )

        val item1 = DomainMediaItem(uri = "content://media/1", title = "Ep 1", durationMs = 60_000L, sizeBytes = 100L, mimeType = "video/mp4")
        val item2 = DomainMediaItem(uri = "content://media/2", title = "Ep 2", durationMs = 60_000L, sizeBytes = 100L, mimeType = "video/mp4")
        val item3 = DomainMediaItem(uri = "content://media/3", title = "Ep 3", durationMs = 60_000L, sizeBytes = 100L, mimeType = "video/mp4")

        viewModel.playQueue(listOf(item1, item2, item3), startIndex = 1)
        runCurrent()
        assertEquals(listOf(item1, item2, item3), viewModel.uiState.value.queueItems)
        assertEquals(1, viewModel.uiState.value.currentQueueIndex)

        viewModel.clearQueue()
        runCurrent()
        assertEquals(listOf(item2), viewModel.uiState.value.queueItems)
        assertEquals(0, viewModel.uiState.value.currentQueueIndex)

        viewModel.undoClearQueue()
        runCurrent()
        assertEquals(listOf(item1, item2, item3), viewModel.uiState.value.queueItems)
        assertEquals(1, viewModel.uiState.value.currentQueueIndex)

        viewModel.clearForTesting()
    }

    @Test
    fun audioDelay_followsGlobalDefaultUntilOverridden_andApplyToAllPersistsGlobally() = runTest(testDispatcher) {
        val defaultDelayFlow = MutableStateFlow(-200L)
        val controller = FakePlaybackController()
        val repo = FakeMediaRepository()
        val video1 = sampleVideo.copy(uri = "content://media/a1", audioDelayMs = 0L, audioDelayOverridden = false)
        val video2 = sampleVideo.copy(uri = "content://media/a2", title = "Second", audioDelayMs = 0L, audioDelayOverridden = false)
        repo.items[video1.uri] = video1
        repo.items[video2.uri] = video2

        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = repo,
            dispatcher = testDispatcher,
            defaultAudioDelayFlow = defaultDelayFlow,
            saveDefaultAudioDelay = { defaultDelayFlow.value = it }
        )
        runCurrent()

        // Non-overridden video inherits the global default
        viewModel.playQueue(listOf(video1, video2), 0)
        runCurrent()
        assertEquals(-200L, viewModel.uiState.value.audioDelayMs)
        assertEquals(-200L, controller.lastAudioDelay)
        assertFalse(viewModel.uiState.value.audioDelayOverridden)

        // User adjusts this video -> becomes per-video override
        viewModel.setAudioDelay(150L)
        advanceTimeBy(PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS + 10L)
        runCurrent()
        assertTrue(viewModel.uiState.value.audioDelayOverridden)
        assertEquals(true, repo.items[video1.uri]?.audioDelayOverridden)
        assertEquals(150L, repo.items[video1.uri]?.audioDelayMs)

        // "Apply to all videos" promotes 150ms to Settings default, clears overrides, and marks it not overridden
        viewModel.applyAudioDelayToAllVideos()
        runCurrent()
        assertEquals(150L, defaultDelayFlow.value)
        assertFalse(viewModel.uiState.value.audioDelayOverridden)
        assertEquals(1, repo.clearAudioDelayOverridesCount)
        assertEquals(false, repo.items[video1.uri]?.audioDelayOverridden)

        // Advancing to video2 inherits the newly promoted 150ms default
        viewModel.skipToNext()
        runCurrent()
        assertEquals(150L, viewModel.uiState.value.audioDelayMs)
        assertEquals(150L, controller.lastAudioDelay)
        assertFalse(viewModel.uiState.value.audioDelayOverridden)

        // Overriding video2 then clicking "Use default" reverts back to 150ms
        viewModel.setAudioDelay(-350L)
        advanceTimeBy(PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS + 10L)
        runCurrent()
        assertTrue(viewModel.uiState.value.audioDelayOverridden)

        viewModel.resetAudioDelayToDefault()
        runCurrent()
        assertFalse(viewModel.uiState.value.audioDelayOverridden)
        assertEquals(150L, viewModel.uiState.value.audioDelayMs)
        assertEquals(150L, controller.lastAudioDelay)
        assertEquals(false, repo.items[video2.uri]?.audioDelayOverridden)

        viewModel.clearForTesting()
    }

    @Test
    fun scheduleAutoHide_inAudioOnlyMode_neverHidesControls() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        repository.items[sampleVideo.uri] = sampleVideo

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.playQueue(listOf(sampleVideo), 0, audioOnly = true)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 10_000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()
        assertTrue(viewModel.uiState.value.isControlsVisible)

        advanceTimeBy(6000L) // Past the 5000ms autoHideDelayMs
        runCurrent()

        assertTrue("Controls must remain visible in Audio-only mode", viewModel.uiState.value.isControlsVisible)
        viewModel.clearForTesting()
    }

    @Test
    fun abRepeat_doesNotLoopWhilePausedOrScrubbing() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 10_000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()
        viewModel.setAbPointA()

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 25_000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()
        viewModel.setAbPointB()
        assertTrue(viewModel.uiState.value.abRepeat.isLooping)

        controller.lastSeekPosition = -1L

        // Paused at 26_000ms -> should not seek to Point A
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 26_000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = false
        )
        runCurrent()
        assertEquals(-1L, controller.lastSeekPosition)

        // Scrubbing while playing -> should not seek to Point A
        viewModel.onScrubStart(26_000L)
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 26_000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()
        assertEquals(-1L, controller.lastSeekPosition)

        viewModel.clearForTesting()
    }

    @Test
    fun abRepeat_loopsBackToPointAOnPlaybackEnded() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 10_000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()
        viewModel.setAbPointA()

        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 25_000L,
            durationMs = sampleVideo.durationMs,
            isPlaying = true
        )
        runCurrent()
        viewModel.setAbPointB()
        assertTrue(viewModel.uiState.value.abRepeat.isLooping)

        controller.lastSeekPosition = -1L
        controller._playbackState.value = DomainPlaybackState.Ended(durationMs = 25_000L)
        runCurrent()

        assertEquals(10_000L, controller.lastSeekPosition)
        viewModel.clearForTesting()
    }

    @Test
    fun chapters_loadedFromRepository_andExposedInUiState() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val testChapters = listOf(
            Chapter("ch1", "Prologue", 0L, 30_000L),
            Chapter("ch2", "The Journey", 30_000L, 90_000L),
            Chapter("ch3", "Finale", 90_000L, 120_000L)
        )
        repository.items[sampleVideo.uri] = sampleVideo
        repository.chaptersMap[sampleVideo.uri] = testChapters

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        assertEquals(3, viewModel.uiState.value.chapters.size)
        assertEquals("Prologue", viewModel.uiState.value.currentChapter?.title)

        viewModel.clearForTesting()
    }

    @Test
    fun chapters_navigation_nextAndPrevious() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val testChapters = listOf(
            Chapter("ch1", "Part 1", 0L, 30_000L),
            Chapter("ch2", "Part 2", 30_000L, 60_000L),
            Chapter("ch3", "Part 3", 60_000L, 90_000L)
        )
        repository.items[sampleVideo.uri] = sampleVideo
        repository.chaptersMap[sampleVideo.uri] = testChapters

        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        viewModel.loadAndPlay(sampleVideo.uri)
        runCurrent()

        // At position 5,000ms: next chapter should seek to 30,000ms
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 5_000L,
            durationMs = 90_000L,
            isPlaying = true
        )
        runCurrent()

        viewModel.seekToNextChapter()
        runCurrent()
        assertEquals(30_000L, controller.lastSeekPosition)

        // At position 40,000ms (10s into chapter 2): previous chapter should seek back to start of chapter 2 (30,000ms)
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 40_000L,
            durationMs = 90_000L,
            isPlaying = true
        )
        runCurrent()

        viewModel.seekToPreviousChapter()
        runCurrent()
        assertEquals(30_000L, controller.lastSeekPosition)

        // At position 31,000ms (within 3s of chapter 2): previous chapter should seek to chapter 1 (0ms)
        controller._playbackState.value = DomainPlaybackState.Ready(
            positionMs = 31_000L,
            durationMs = 90_000L,
            isPlaying = true
        )
        runCurrent()

        viewModel.seekToPreviousChapter()
        runCurrent()
        assertEquals(0L, controller.lastSeekPosition)

        viewModel.clearForTesting()
    }

    @Test
    fun chapters_sheet_obeysModalMutualExclusion() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)

        assertFalse(viewModel.uiState.value.isChaptersSheetVisible)
        assertEquals(0, viewModel.uiState.value.countActiveModals())

        viewModel.setChaptersSheetVisible(true)
        runCurrent()
        assertTrue(viewModel.uiState.value.isChaptersSheetVisible)
        assertEquals(1, viewModel.uiState.value.countActiveModals())

        // Opening audio sheet atomically closes chapters sheet
        viewModel.setAudioSheetVisible(true)
        runCurrent()
        assertFalse(viewModel.uiState.value.isChaptersSheetVisible)
        assertTrue(viewModel.uiState.value.isAudioSheetVisible)
        assertEquals(1, viewModel.uiState.value.countActiveModals())

        // closeAllSheets clears everything
        viewModel.closeAllSheets()
        runCurrent()
        assertFalse(viewModel.uiState.value.isChaptersSheetVisible)
        assertFalse(viewModel.uiState.value.isAudioSheetVisible)
        assertEquals(0, viewModel.uiState.value.countActiveModals())

        viewModel.clearForTesting()
    }

    @Test
    fun playbackStats_areIsolatedFromUiState_andToggleControlsObservation() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        runCurrent()

        assertFalse(controller.isStatsObservationEnabled)
        val initialUiState = viewModel.uiState.value

        val updatedStats = PlaybackStatsInfo(
            decoderPath = "Auto (Hardware)",
            videoResolution = "3840x2160",
            droppedFrames = 4,
            dropPercentage = 0.4f
        )
        controller._playbackStats.value = updatedStats
        runCurrent()

        // Isolated stream updates without mutating uiState (audit PERF-4)
        assertEquals(updatedStats, viewModel.playbackStats.value)
        assertEquals(initialUiState, viewModel.uiState.value)

        // Toggling stats overlay activates and deactivates controller observation
        viewModel.toggleStatsOverlay(true)
        assertTrue(viewModel.uiState.value.isStatsOverlayVisible)
        assertTrue(controller.isStatsObservationEnabled)

        viewModel.toggleStatsOverlay(false)
        assertFalse(viewModel.uiState.value.isStatsOverlayVisible)
        assertFalse(controller.isStatsObservationEnabled)

        viewModel.toggleStatsOverlay(true)
        assertTrue(controller.isStatsObservationEnabled)
        viewModel.onPlayerDismissed()
        assertFalse(controller.isStatsObservationEnabled)

        viewModel.clearForTesting()
    }

    /** Launch audit ADD-04: leaving the player pauses a picture nobody sees, but not sound that was asked for alone. */
    @Test
    fun leavingThePlayer_pausesAVideo_butKeepsSoundOnlyPlayingInsideTheApp() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        val item = DomainMediaItem("content://media/1", "Harbour Lights", 60_000L, 1_000L, "video/mp4")

        viewModel.playQueue(listOf(item), audioOnly = true)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)
        viewModel.onPlayerDismissed(staysInApp = true)
        runCurrent()
        assertTrue("sound only goes on in the library", controller.isPlaying)

        viewModel.onPlayerDismissed(staysInApp = false)
        runCurrent()
        assertFalse("nothing is left on screen to stop it", controller.isPlaying)

        viewModel.playQueue(listOf(item))
        runCurrent()
        viewModel.onPlayerDismissed(staysInApp = true)
        runCurrent()
        assertFalse("a video is paused", controller.isPlaying)

        viewModel.clearForTesting()
    }

    @Test
    fun closingTheVideoInTheLibrary_emptiesTheQueue_onlyForThatVideo() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        val item = DomainMediaItem("content://media/1", "Harbour Lights", 60_000L, 1_000L, "video/mp4")
        viewModel.playQueue(listOf(item))
        runCurrent()

        viewModel.closePlaybackOf("content://media/2")
        runCurrent()
        assertEquals(listOf(item), viewModel.uiState.value.queueItems)

        viewModel.closePlaybackOf(item.uri)
        runCurrent()
        assertTrue(viewModel.uiState.value.queueItems.isEmpty())
        assertFalse(controller.isPlaying)

        viewModel.clearForTesting()
    }

    @Test
    fun startHoldSpeedBoost_isNoOpWhenAlreadyAtOrAboveBoostSpeed() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repository = FakeMediaRepository()
        val viewModel = PlayerViewModel(controller, repository, testDispatcher)
        runCurrent()

        viewModel.setPlaybackSpeed(2.5f)
        runCurrent()
        assertEquals(2.5f, viewModel.uiState.value.playbackSpeed, 0.001f)

        // Holding for 2x boost while already at 2.5x must not slow playback down
        viewModel.startHoldSpeedBoost(2.0f)
        runCurrent()
        assertEquals(2.5f, viewModel.uiState.value.playbackSpeed, 0.001f)
        viewModel.endHoldSpeedBoost()
        runCurrent()
        assertEquals(2.5f, viewModel.uiState.value.playbackSpeed, 0.001f)

        // From 1.25x, hold boost raises to 2.0x and restores 1.25x cleanly
        viewModel.setPlaybackSpeed(1.25f)
        runCurrent()
        viewModel.startHoldSpeedBoost(2.0f)
        runCurrent()
        assertEquals(2.0f, viewModel.uiState.value.playbackSpeed, 0.001f)
        viewModel.endHoldSpeedBoost()
        runCurrent()
        assertEquals(1.25f, viewModel.uiState.value.playbackSpeed, 0.001f)

        viewModel.clearForTesting()
    }

    @Test
    fun perVideoOnePointZeroSpeed_andFitResizeMode_surviveNonDefaultGlobalSettings_andResetToDefault() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repo = FakeMediaRepository()
        val musicVideo = sampleVideo.copy(uri = "content://media/music_1x", title = "Music Video")
        val lectureVideo = sampleVideo.copy(uri = "content://media/lecture", title = "Lecture")
        repo.items[musicVideo.uri] = musicVideo
        repo.items[lectureVideo.uri] = lectureVideo

        val settingsFlow = MutableStateFlow(
            org.aptura.player.core.settings.ApturaSettings(
                defaultPlaybackSpeed = 1.5f,
                defaultResizeMode = AspectRatioMode.ZOOM.ordinal
            )
        )
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = repo,
            playbackSettingsFlow = settingsFlow,
            dispatcher = testDispatcher
        )
        runCurrent()

        // 1. Fresh video with no overrides adopts global Settings defaults (1.5x, ZOOM)
        viewModel.playQueue(listOf(musicVideo, lectureVideo), startIndex = 0)
        runCurrent()
        assertEquals(1.5f, viewModel.uiState.value.playbackSpeed, 0.001f)
        assertFalse(viewModel.uiState.value.speedOverridden)
        assertEquals(AspectRatioMode.ZOOM, viewModel.uiState.value.resizeMode)
        assertFalse(viewModel.uiState.value.resizeModeOverridden)

        // 2. Explicitly choosing 1.0x speed and FIT aspect ratio marks both overridden (audit PLY-18)
        viewModel.setPlaybackSpeed(1.0f)
        viewModel.setResizeMode(AspectRatioMode.FIT)
        runCurrent()
        assertEquals(1.0f, viewModel.uiState.value.playbackSpeed, 0.001f)
        assertTrue(viewModel.uiState.value.speedOverridden)
        assertEquals(AspectRatioMode.FIT, viewModel.uiState.value.resizeMode)
        assertTrue(viewModel.uiState.value.resizeModeOverridden)
        assertEquals(true, repo.items[musicVideo.uri]?.speedOverridden)
        assertEquals(true, repo.items[musicVideo.uri]?.resizeModeOverridden)

        // 3. Skipping to lectureVideo uses global defaults (1.5x, ZOOM), then returning to musicVideo restores 1.0x and FIT
        viewModel.skipToNext()
        runCurrent()
        assertEquals(1.5f, viewModel.uiState.value.playbackSpeed, 0.001f)
        assertFalse(viewModel.uiState.value.speedOverridden)
        assertEquals(AspectRatioMode.ZOOM, viewModel.uiState.value.resizeMode)
        assertFalse(viewModel.uiState.value.resizeModeOverridden)

        viewModel.skipToPrevious()
        runCurrent()
        assertEquals(1.0f, viewModel.uiState.value.playbackSpeed, 0.001f)
        assertTrue(viewModel.uiState.value.speedOverridden)
        assertEquals(AspectRatioMode.FIT, viewModel.uiState.value.resizeMode)
        assertTrue(viewModel.uiState.value.resizeModeOverridden)

        // 4. Changing global Settings defaults while musicVideo is overridden does NOT clobber its 1.0x / FIT choices
        settingsFlow.value = settingsFlow.value.copy(
            defaultPlaybackSpeed = 1.75f,
            defaultResizeMode = AspectRatioMode.FILL.ordinal
        )
        runCurrent()
        assertEquals(1.0f, viewModel.uiState.value.playbackSpeed, 0.001f)
        assertEquals(AspectRatioMode.FIT, viewModel.uiState.value.resizeMode)

        // 5. "Use default" clears each override individually and adopts the current global Settings defaults
        viewModel.resetSpeedToDefault()
        viewModel.resetResizeModeToDefault()
        runCurrent()
        assertEquals(1.75f, viewModel.uiState.value.playbackSpeed, 0.001f)
        assertFalse(viewModel.uiState.value.speedOverridden)
        assertEquals(AspectRatioMode.FILL, viewModel.uiState.value.resizeMode)
        assertFalse(viewModel.uiState.value.resizeModeOverridden)
        assertEquals(false, repo.items[musicVideo.uri]?.speedOverridden)
        assertEquals(false, repo.items[musicVideo.uri]?.resizeModeOverridden)

        viewModel.clearForTesting()
    }

    @Test
    fun skipSilence_andSubtitlePositionAndBoxOpacity_syncFromSettings_andClampUpdates() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val repo = FakeMediaRepository()
        val settingsFlow = MutableStateFlow(
            org.aptura.player.core.settings.ApturaSettings(
                skipSilenceEnabled = true,
                subtitleBottomOffsetPercent = 15,
                subtitleBackgroundOpacityPercent = 80
            )
        )
        val viewModel = PlayerViewModel(
            playbackController = controller,
            mediaRepository = repo,
            playbackSettingsFlow = settingsFlow,
            dispatcher = testDispatcher
        )
        runCurrent()

        assertTrue(viewModel.uiState.value.skipSilenceEnabled)
        assertTrue(controller.skipSilenceEnabled)
        assertEquals(15, viewModel.uiState.value.subtitleBottomOffsetPercent)
        assertEquals(80, viewModel.uiState.value.subtitleBackgroundOpacityPercent)

        viewModel.setSkipSilenceEnabled(false)
        viewModel.setSubtitleBottomOffsetPercent(99) // Clamps to 25%
        viewModel.setSubtitleBackgroundOpacityPercent(5) // Clamps to 25%
        runCurrent()

        assertFalse(viewModel.uiState.value.skipSilenceEnabled)
        assertFalse(controller.skipSilenceEnabled)
        assertEquals(25, viewModel.uiState.value.subtitleBottomOffsetPercent)
        assertEquals(25, viewModel.uiState.value.subtitleBackgroundOpacityPercent)

        viewModel.clearForTesting()
    }

    /** Launch audit IMP-03: the player screen sends events, and this is the only place that says what each one does. */
    @Test
    fun eventsFromTheScreen_reachWhatTheyAreFor() = runTest(testDispatcher) {
        val controller = FakePlaybackController()
        val viewModel = PlayerViewModel(controller, FakeMediaRepository(), testDispatcher)
        runCurrent()

        viewModel.onEvent(PlayerEvent.ShowSheet(PlayerSheet.Queue))
        assertEquals(PlayerSheet.Queue, viewModel.uiState.value.activeSheet)
        viewModel.onEvent(PlayerEvent.ShowSheet(null))
        assertNull(viewModel.uiState.value.activeSheet)

        viewModel.onEvent(PlayerEvent.ToggleLock)
        assertTrue(viewModel.uiState.value.isLocked)
        viewModel.onEvent(PlayerEvent.ToggleLock)
        assertFalse(viewModel.uiState.value.isLocked)

        viewModel.onEvent(PlayerEvent.SetSpeed(1.5f))
        runCurrent()
        assertEquals(1.5f, controller.lastSpeed)

        viewModel.onEvent(PlayerEvent.SetSkipSilence(true))
        runCurrent()
        assertTrue(controller.skipSilenceEnabled)

        val before = viewModel.uiState.value
        viewModel.onEvent(PlayerEvent.Back) // For the app to act on, not the view model
        assertEquals(before, viewModel.uiState.value)

        viewModel.clearForTesting()
    }
}
