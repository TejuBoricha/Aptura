package org.aptura.player.data.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.DomainPlaybackQueue
import org.aptura.player.domain.model.DomainPlaybackState
import org.aptura.player.domain.repository.MediaRepository
import org.aptura.player.domain.usecase.ResumeRules
import kotlin.math.abs

/**
 * Saves how far the person got in each video, with or without a screen (audit FUNC-05). Nothing else in the app writes
 * the progress of what is playing (launch audit IMP-03), so there is one answer to "where was I".
 *
 * It is owned by [PlayerManager] next to the player and reads only the player's own state and queue, because the sound
 * goes on after the task is swiped out of Recents, when no screen and no view model is left. It saves:
 *  - a checkpoint every [checkpointIntervalMs] of playback;
 *  - where playback stopped, when it pauses;
 *  - the video that was left, under its own name, when another one becomes current;
 *  - a finished video, marked complete, at its full length;
 *  - whatever is not on disk yet, when [saveNow] asks: the app goes to the background, or the screen closes.
 *
 * Everything is handled by one collector, so the fields below need no locking. Start it on the player's own thread: the
 * player reports a change of video and the new position one after the other, and only one thread keeps that order.
 */
class PlaybackProgressRecorder(
    private val playbackState: StateFlow<DomainPlaybackState>,
    private val playbackQueue: StateFlow<DomainPlaybackQueue>,
    private val save: suspend (item: DomainMediaItem, positionMs: Long, isCompleted: Boolean) -> Unit,
    private val checkpointIntervalMs: Long = CHECKPOINT_INTERVAL_MS
) {
    private sealed interface Event {
        class Queue(val queue: DomainPlaybackQueue) : Event
        class State(val state: DomainPlaybackState) : Event
        data object SaveNow : Event
    }

    private val saveRequests = MutableSharedFlow<Event>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    // The video being played, where it was last seen, and what has been written for it.
    private var currentItem: DomainMediaItem? = null
    private var lastPositionMs = 0L
    private var lastSavedPositionMs = 0L
    private var wasPlaying = false
    private var currentFinished = false

    /** Starts recording in [scope]. The job lives as long as the scope; cancel it when the player is released. */
    fun start(scope: CoroutineScope): Job = scope.launch {
        merge(
            playbackQueue.map<DomainPlaybackQueue, Event> { Event.Queue(it) },
            playbackState.map<DomainPlaybackState, Event> { Event.State(it) },
            saveRequests
        ).collect { event ->
            when (event) {
                is Event.Queue -> onQueue(event.queue)
                is Event.State -> onState(event.state)
                is Event.SaveNow -> onSaveNow()
            }
        }
    }

    /**
     * Writes the last known position now instead of at the next checkpoint. The process can be killed at any time once
     * the app is in the background, and a jump made while paused has not been saved by anything else.
     */
    fun saveNow() {
        saveRequests.tryEmit(Event.SaveNow)
    }

    private suspend fun onSaveNow() {
        val item = currentItem ?: return
        if (currentFinished || lastPositionMs <= 0L || lastPositionMs == lastSavedPositionMs) return
        persist(item, lastPositionMs, isCompleted = false)
        lastSavedPositionMs = lastPositionMs
    }

    private suspend fun onQueue(queue: DomainPlaybackQueue) {
        val next = queue.currentItem
        if (next?.uri == currentItem?.uri) return
        // Leaving a video: keep where it stopped, under its own name, before anything is attributed to the next one.
        // A video that ended was already saved as complete; an ordinary save must not undo that.
        val left = currentItem
        if (left != null && !currentFinished && lastPositionMs > 0L) {
            persist(left, lastPositionMs, isCompleted = false)
        }
        currentItem = next
        lastPositionMs = 0L
        lastSavedPositionMs = 0L
        wasPlaying = false
        currentFinished = false
    }

    private suspend fun onState(state: DomainPlaybackState) {
        val item = currentItem ?: return
        when (state) {
            is DomainPlaybackState.Ready -> {
                val position = state.positionMs
                lastPositionMs = position
                if (currentFinished && state.isPlaying && !ResumeRules.isFinished(position, state.durationMs)) {
                    currentFinished = false
                }
                if (state.isPlaying) {
                    if (position > 0L && abs(position - lastSavedPositionMs) >= checkpointIntervalMs) {
                        persist(item, position, isCompleted = false)
                        lastSavedPositionMs = position
                    }
                } else if (wasPlaying) {
                    // Paused by the notification, a headset, the sleep timer: nothing else will save this.
                    if (position > 0L) persist(item, position, isCompleted = false)
                    lastSavedPositionMs = position
                }
                wasPlaying = state.isPlaying
            }
            is DomainPlaybackState.Ended -> {
                // The length of some videos is unknown and reported as 0: those end where they were last seen.
                val end = if (state.durationMs > 0L) state.durationMs else lastPositionMs
                if (!currentFinished && end > 0L) {
                    persist(item, end, isCompleted = true)
                    currentFinished = true
                    lastPositionMs = end
                    lastSavedPositionMs = end
                }
                wasPlaying = false
            }
            is DomainPlaybackState.Buffering -> {
                // A seek lands here first: where the person moved to is where they would resume.
                if (state.positionMs > 0L) lastPositionMs = state.positionMs
            }
            is DomainPlaybackState.Idle, is DomainPlaybackState.Error -> Unit
        }
    }

    /** A failed write (a busy or closed database) must not end the recording: the next checkpoint tries again. */
    private suspend fun persist(item: DomainMediaItem, positionMs: Long, isCompleted: Boolean) {
        try {
            save(item, positionMs, isCompleted)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Progress is a convenience, not data worth stopping playback or the recorder for.
        }
    }

    companion object {
        const val CHECKPOINT_INTERVAL_MS = 5_000L
    }
}

/**
 * Saves the progress of [item], unless it was a library video that has been deleted meanwhile. Saving inserts a row for
 * a video it does not know (one opened from another app), so the last save of a deleted video used to bring it back.
 */
internal suspend fun MediaRepository.saveProgressOf(item: DomainMediaItem, positionMs: Long, isCompleted: Boolean) {
    val wasInTheLibrary = item.folderPath.isNotBlank()
    if (wasInTheLibrary && getVideoByUri(item.uri) == null) return
    savePlaybackPosition(item.uri, positionMs, isCompleted)
}
