package org.aptura.player.domain.repository

import kotlinx.coroutines.flow.StateFlow
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.DomainPlaybackQueue
import org.aptura.player.domain.model.DomainPlaybackState
import org.aptura.player.domain.model.DomainTrackSelection
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.domain.usecase.SleepTimer

object SharedEmptyFlows {
    val BOOLEAN_FALSE: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
    val STRING_NULL: StateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null)
    val INT_ZERO: StateFlow<Int> = kotlinx.coroutines.flow.MutableStateFlow(0)
    val PLAYBACK_STATS: StateFlow<org.aptura.player.domain.model.PlaybackStatsInfo> =
        kotlinx.coroutines.flow.MutableStateFlow(org.aptura.player.domain.model.PlaybackStatsInfo())
    val STRING_SHARED: kotlinx.coroutines.flow.SharedFlow<String> =
        kotlinx.coroutines.flow.MutableSharedFlow()
}

/**
 * Pure domain interface for playback orchestration.
 * Invariant: ZERO Android framework or Media3 types in this interface.
 * Implemented by Media3SessionController in the data layer.
 */
interface PlaybackController {
    val playbackState: StateFlow<DomainPlaybackState>
    val playbackQueue: StateFlow<DomainPlaybackQueue>
    val trackSelection: StateFlow<DomainTrackSelection>

    val isCompatibilityMode: StateFlow<Boolean> get() = SharedEmptyFlows.BOOLEAN_FALSE
    val compatibilityNotice: StateFlow<String?> get() = SharedEmptyFlows.STRING_NULL
    val decoderStrategy: StateFlow<Int> get() = SharedEmptyFlows.INT_ZERO
    val playbackStats: StateFlow<org.aptura.player.domain.model.PlaybackStatsInfo>
        get() = SharedEmptyFlows.PLAYBACK_STATS
    val failedCodecName: StateFlow<String?> get() = SharedEmptyFlows.STRING_NULL
    val failureReason: StateFlow<String?> get() = SharedEmptyFlows.STRING_NULL

    /** Emits a user-facing label (e.g. "English") each time a sidecar subtitle was found and enabled for the current item. */
    val autoPairedSubtitles: kotlinx.coroutines.flow.SharedFlow<String>
        get() = SharedEmptyFlows.STRING_SHARED

    /** The player's current audio session id (0 = none). Sound effects are bound to it and must follow it. */
    val audioSessionIds: StateFlow<Int> get() = SharedEmptyFlows.INT_ZERO

    /** Emits the title of a queue item that was skipped because its file could not be opened (deleted, unmounted, no access). */
    val skippedItems: kotlinx.coroutines.flow.SharedFlow<String>
        get() = SharedEmptyFlows.STRING_SHARED

    suspend fun playMediaItem(item: DomainMediaItem)
    suspend fun playQueue(items: List<DomainMediaItem>, startIndex: Int = 0)

    /** Like [playQueue], but the video waits, paused, at the place it starts from. */
    suspend fun loadQueue(items: List<DomainMediaItem>, startIndex: Int = 0) {
        playQueue(items, startIndex)
        pause()
    }
    suspend fun play()
    suspend fun pause()
    suspend fun seekTo(positionMs: Long)
    suspend fun skipToNext()
    suspend fun skipToPrevious()
    suspend fun setPlaybackSpeed(speed: Float)
    suspend fun setPlayMode(mode: PlayMode)
    suspend fun selectAudioTrack(index: Int?)
    suspend fun selectSubtitleTrack(index: Int?)
    suspend fun setSubtitleDelay(delayMs: Long)
    suspend fun setAudioDelay(delayMs: Long)
    suspend fun addExternalSubtitle(uri: String, mimeType: String = "application/x-subrip", label: String = "External Subtitle")
    suspend fun addExternalSubtitles(subtitles: List<org.aptura.player.domain.model.DomainExternalSubtitle>) {}
    suspend fun removeExternalSubtitles() {}
    suspend fun removeExternalSubtitle(trackLabel: String) {}
    suspend fun setDecoderStrategy(strategy: Int) {}
    suspend fun retryPlayback() {}
    suspend fun playQueueItem(index: Int) {}
    suspend fun addToQueue(item: DomainMediaItem) {}
    suspend fun playNext(item: DomainMediaItem) {}
    suspend fun removeFromQueue(index: Int) {}
    suspend fun moveQueueItem(fromIndex: Int, toIndex: Int) {}
    suspend fun clearQueue() {}

    /** Stops and lets go of every video: nothing is playing any more. */
    suspend fun closeQueue() {}
    suspend fun restoreClearedQueue(
        beforeCurrent: List<DomainMediaItem>,
        afterCurrent: List<DomainMediaItem>
    ) {
        afterCurrent.forEach { addToQueue(it) }
        beforeCurrent.forEachIndexed { idx, item ->
            addToQueue(item)
            val lastIdx = playbackQueue.value.items.lastIndex
            if (lastIdx > idx) moveQueueItem(lastIdx, idx)
        }
    }

    /** When true the player pauses at the end of every item (so the Up Next countdown can run); false = gapless. */
    suspend fun setPauseAtEndOfItems(enabled: Boolean) {}

    /** The sleep timer's "end of this video": pause when the playing item ends, even when it is set to repeat. */
    suspend fun setStopAfterCurrentItem(enabled: Boolean) {}

    /** The player's own gain, 0..1, under the system volume; the sleep timer fades the sound out with it. */
    suspend fun setVolume(volume: Float) {}

    /**
     * The sleep timer belongs to the player, not to a screen: playback outlives the activity (background audio, the
     * task swiped out of Recents), and the timer has to outlive it too. Every controller owns exactly one.
     */
    val sleepTimer: SleepTimer

    /** Steps exactly one video frame (pauses first). */
    suspend fun stepFrame(forward: Boolean) {}

    /** Audio-only mode: disables video decoding/rendering while audio keeps playing. */
    suspend fun setVideoEnabled(enabled: Boolean) {}

    /** Skip silence: trims dead air and silent pauses during playback (FEAT-14). */
    suspend fun setSkipSilenceEnabled(enabled: Boolean) {}

    /** Enables or disables periodic 4 Hz stats refreshes while the stats overlay is visible (audit PERF-4). */
    fun setStatsObservationActive(active: Boolean) {}

    /**
     * True when the controller itself gives each video its saved speed, sync, decoder and resume position. A screen
     * then only shows those settings, and must not send them again.
     */
    val appliesItemSettings: Boolean get() = false

    suspend fun release()
}
