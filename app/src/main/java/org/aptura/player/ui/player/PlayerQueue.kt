package org.aptura.player.ui.player

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import org.aptura.player.R
import org.aptura.player.core.media.SubtitleQuerySanitizer
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.DomainPlaybackQueue
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.domain.model.SavedQueue
import org.aptura.player.domain.repository.MediaRepository
import org.aptura.player.ui.library.MediaFormatters
import java.io.File
import java.net.URLDecoder

/** Which video plays, what comes next, and the Up Next countdown in between. */
internal class PlayerQueue(
    private val session: PlayerSession,
    private val controls: ControlsVisibility,
    private val seeking: PlayerSeeking,
    private val choices: VideoChoices,
    private val marks: VideoMarks,
    private val sleepTimer: PlayerSleepTimer,
    private val mediaRepository: MediaRepository,
    private val savePlayMode: (suspend (PlayMode) -> Unit)?,
    /** The queue as it was when the app was last playing (launch audit ADD-02). */
    private val loadSavedQueue: (suspend () -> SavedQueue?)?
) {
    private val ui = session.ui
    private val player = session.player

    private var autoAdvanceJob: Job? = null

    /** The Up Next countdown from Settings. 0 moves on at once, below 0 never does. */
    var countdownSeconds: Int = 10

    /** URI whose saved per-video preferences were last applied (so they are applied once per item, not per emission). */
    private var lastAppliedPreferencesUri: String? = null

    private var lastClearedQueue: Pair<List<DomainMediaItem>, List<DomainMediaItem>>? = null

    /** Something else moved the player on while the countdown ran: it must not skip what was just chosen. */
    fun stopCountdownIfRunning() {
        if (autoAdvanceJob?.isActive == true) cancelAutoAdvance()
    }

    fun observe() {
        session.launch {
            player.playbackQueue.collect { queue ->
                val currentItem = queue.currentItem
                val sanitized = currentItem?.let { SubtitleQuerySanitizer.sanitize(it.title) }
                if (currentItem != null && currentItem.uri != ui.value.videoUri) {
                    // A countdown still running was for the video just left. Whoever changed the video (a headset's
                    // Next, a queue jump from elsewhere), it must not go on to skip this one (audit FUNC-06).
                    stopCountdownIfRunning()
                    seeking.onVideoChanged()
                    session.position.value = PlayerPositionState()
                }
                ui.update {
                    it.copy(
                        queueItems = queue.items,
                        currentQueueIndex = queue.currentIndex,
                        playMode = queue.playMode,
                        hasNext = queue.hasNext,
                        hasPrevious = queue.hasPrevious,
                        videoUri = currentItem?.uri ?: it.videoUri,
                        videoTitle = currentItem?.let { item -> MediaFormatters.cleanTitle(item.title) } ?: it.videoTitle,
                        durationMs = if (currentItem != null && currentItem.durationMs > 0) currentItem.durationMs else it.durationMs,
                        cleanSearchQuery = sanitized?.searchQuery ?: it.cleanSearchQuery,
                        sanitizedTitle = sanitized?.displayTitle ?: it.sanitizedTitle
                    )
                }
                if (currentItem != null && currentItem.uri.isNotBlank()) {
                    marks.load(currentItem.uri)
                    if (currentItem.uri != lastAppliedPreferencesUri) {
                        // Nothing applied yet means this view model has just come up and the video was already there: the
                        // task was swiped away and the player played on, and a screen now joins it (audit FUNC-05).
                        val joiningALivePlayer = lastAppliedPreferencesUri == null
                        lastAppliedPreferencesUri = currentItem.uri
                        if (joiningALivePlayer) {
                            // The queue holds the video as it was when the queue was built, which can be hours old. The
                            // saved row is current, and the player already has what the earlier screen set, so show the
                            // row and touch nothing: no seek back, no stale speed or delay pushed into the sound.
                            val saved = mediaRepository.getVideoByUri(currentItem.uri) ?: currentItem
                            showChoicesOf(saved, resume = false, adoptOnly = true)
                        } else {
                            // Auto-advance, Next/Previous and queue jumps arrive here: restore that video's own settings.
                            // From the row as it is now: the queue's copy dates from when the queue was built, so going
                            // Next and then Previous used to return to the position of that old copy (audit FUNC-08).
                            val saved = mediaRepository.getVideoByUri(currentItem.uri) ?: currentItem
                            showChoicesOf(saved, resume = true)
                        }
                    }
                }
            }
        }
    }

    private suspend fun showChoicesOf(item: DomainMediaItem, resume: Boolean, adoptOnly: Boolean = false) {
        sleepTimer.dismissOffer()
        choices.applyItemPreferences(item, resume, adoptOnly)
    }

    fun playQueue(items: List<DomainMediaItem>, startIndex: Int = 0, audioOnly: Boolean = false) {
        cancelAutoAdvance()
        val targetItem = if (items.isNotEmpty()) items[startIndex.coerceIn(0, items.size - 1)] else null
        if (targetItem != null && ui.value.videoUri != targetItem.uri) seeking.onVideoChanged()
        ui.update { it.copy(videoUri = targetItem?.uri ?: it.videoUri, isAudioOnly = audioOnly) }
        session.launch {
            startQueue(items, startIndex, audioOnly)
        }
    }

    /** With [paused] the video is only brought up, at the place it was left, and waits for Play. */
    private suspend fun startQueue(
        items: List<DomainMediaItem>,
        startIndex: Int,
        audioOnly: Boolean = false,
        paused: Boolean = false
    ) {
        if (items.isEmpty()) return
        val clampedIndex = startIndex.coerceIn(0, items.size - 1)
        val currentItem = items[clampedIndex]
        val sanitized = SubtitleQuerySanitizer.sanitize(currentItem.title)

        if (ui.value.videoUri != currentItem.uri) seeking.onVideoChanged()
        ui.update {
            it.copy(
                videoUri = currentItem.uri,
                videoTitle = MediaFormatters.cleanTitle(currentItem.title),
                durationMs = currentItem.durationMs,
                cleanSearchQuery = sanitized.searchQuery,
                sanitizedTitle = sanitized.displayTitle,
                isControlsVisible = true
            )
        }
        // Mark before starting so the queue emission below doesn't re-apply the same preferences.
        lastAppliedPreferencesUri = currentItem.uri
        ui.update { it.copy(isAudioOnly = audioOnly) }
        choices.showShapeOf(currentItem)
        player.setVideoEnabled(!audioOnly)
        if (paused) player.loadQueue(items, clampedIndex) else player.playQueue(items, clampedIndex)
        val freshItem = mediaRepository.getVideoByUri(currentItem.uri) ?: currentItem
        showChoicesOf(freshItem, resume = true)
        marks.load(currentItem.uri)
        controls.scheduleAutoHide()
    }

    fun skipToNext() {
        cancelAutoAdvance()
        session.launch {
            player.skipToNext()
            controls.scheduleAutoHide()
        }
    }

    fun skipToPrevious() {
        cancelAutoAdvance()
        session.launch {
            player.skipToPrevious()
            controls.scheduleAutoHide()
        }
    }

    fun handleAutoAdvanceOnEnded() {
        autoAdvanceJob?.cancel()
        if (countdownSeconds < 0) {
            // Auto-advance disabled ("Off")
            return
        }
        val queue = player.playbackQueue.value
        if (queue.hasNext) {
            if (countdownSeconds == 0) {
                // Instant auto-advance: skip immediately
                skipToNext()
                return
            }
            val nextIndex = queue.nextIndex ?: when (queue.playMode) {
                PlayMode.REPEAT_ALL -> (queue.currentIndex + 1) % queue.items.size
                else -> queue.currentIndex + 1
            }
            val nextItem = if (nextIndex in queue.items.indices) queue.items[nextIndex] else null
            val nextTitle = nextItem?.title?.let { MediaFormatters.cleanTitle(it) } ?: AppText.get(R.string.player_next_video)
            val nextDuration = nextItem?.durationMs
            val nextUri = nextItem?.uri

            autoAdvanceJob = session.launch {
                val totalSeconds = countdownSeconds
                for (s in totalSeconds downTo 1) {
                    ui.update {
                        it.copy(
                            autoAdvanceCountdownSeconds = s,
                            autoAdvanceTotalSeconds = totalSeconds,
                            nextItemTitle = nextTitle,
                            nextItemDurationMs = nextDuration,
                            nextItemUri = nextUri
                        )
                    }
                    delay(1000L)
                }
                skipToNext()
            }
        }
    }

    fun cancelAutoAdvance() {
        autoAdvanceJob?.cancel()
        ui.update {
            it.copy(
                autoAdvanceCountdownSeconds = null,
                nextItemTitle = null,
                nextItemDurationMs = null,
                nextItemUri = null
            )
        }
    }

    fun playNextImmediately() {
        skipToNext()
    }

    fun replayCurrentItem() {
        cancelAutoAdvance()
        ui.update { it.copy(isEnded = false) }
        session.launch {
            player.seekTo(0L)
            player.play()
            controls.scheduleAutoHide()
        }
    }

    fun setPlayMode(mode: PlayMode) {
        session.launch {
            player.setPlayMode(mode)
            ui.update { it.copy(playMode = mode) }
            savePlayMode?.invoke(mode)
            controls.scheduleAutoHide()
        }
    }

    fun togglePlayMode() {
        val nextMode = when (ui.value.playMode) {
            PlayMode.NORMAL -> PlayMode.REPEAT_ALL
            PlayMode.REPEAT_ALL -> PlayMode.REPEAT_ONE
            PlayMode.REPEAT_ONE -> PlayMode.SHUFFLE
            PlayMode.SHUFFLE -> PlayMode.NORMAL
        }
        session.launch {
            player.setPlayMode(nextMode)
            ui.update { it.copy(playMode = nextMode) }
            controls.showNotice(
                when (nextMode) {
                    PlayMode.NORMAL -> AppText.get(R.string.player_play_in_order_2)
                    PlayMode.REPEAT_ALL -> AppText.get(R.string.player_repeat_all)
                    PlayMode.REPEAT_ONE -> AppText.get(R.string.player_repeat_this_video_2)
                    PlayMode.SHUFFLE -> AppText.get(R.string.common_shuffle)
                }
            )
            controls.scheduleAutoHide()
            savePlayMode?.invoke(nextMode)
        }
    }

    fun jumpToQueueItem(index: Int) {
        cancelAutoAdvance()
        ui.update { it.copy(activeSheet = if (it.activeSheet == PlayerSheet.Queue) null else it.activeSheet) }
        session.launch {
            player.playQueueItem(index)
            controls.scheduleAutoHide()
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        session.launch {
            player.moveQueueItem(fromIndex, toIndex)
        }
    }

    fun removeFromQueue(index: Int) {
        session.launch {
            player.removeFromQueue(index)
        }
    }

    fun clearQueue() {
        val queue = player.playbackQueue.value
        if (queue.items.size > 1 && queue.currentIndex in queue.items.indices) {
            val before = queue.items.subList(0, queue.currentIndex).toList()
            val after = queue.items.subList(queue.currentIndex + 1, queue.items.size).toList()
            lastClearedQueue = before to after
        }
        session.launch {
            player.clearQueue()
        }
    }

    fun undoClearQueue() {
        val cleared = lastClearedQueue ?: return
        lastClearedQueue = null
        session.launch {
            player.restoreClearedQueue(cleared.first, cleared.second)
        }
    }

    fun addToQueue(item: DomainMediaItem) {
        session.launch {
            player.addToQueue(item)
        }
    }

    fun playNext(item: DomainMediaItem) {
        session.launch {
            player.playNext(item)
        }
    }

    fun loadAndPlay(videoUri: String) {
        // Named at once, so the player screen that opens next finds its video taken care of (see openRouteVideo).
        if (ui.value.videoUri != videoUri) seeking.onVideoChanged()
        ui.update { it.copy(videoUri = videoUri) }
        session.launch { startQueue(listOf(itemFor(videoUri)), 0) }
    }

    private suspend fun itemFor(videoUri: String): DomainMediaItem =
        mediaRepository.getVideoByUri(videoUri) ?: DomainMediaItem(
            uri = videoUri,
            title = MediaFormatters.cleanTitle(extractTitleFromUri(videoUri)),
            durationMs = 0L,
            sizeBytes = 0L,
            mimeType = "video/*"
        )

    /**
     * The player screen came up for the route key [videoUri] (audit FUNC-03).
     *
     * Every way into the player (the library, the file picker, "Open with") loads its video or queue first and only
     * then pushes the route, so a screen that finds something loaded must leave it alone. The key names the video the
     * route was opened with, which for a queue is its first video. Once the queue has moved on and the system recreates
     * the activity (a dark-mode flip, a font-size or density change), the ViewModel survives and the route comes up
     * again with that old key. Loading the key then restarted video 1 as a one-item queue and dropped the rest.
     *
     * The screen loads the key itself only when nothing is loaded: the process was killed, and the route came back
     * from the saved back stack into an empty ViewModel. Nobody asked for the video to play then, so it waits, paused,
     * where it was left.
     */
    fun openRouteVideo(videoUri: String) {
        if (ui.value.videoUri.isNotEmpty()) return
        // A player that already has a video is not this screen's to replace, even when this view model has not read it
        // yet: a screen opened from the notification after the task was swiped away starts empty, one step behind a
        // player that is playing on (audit FUNC-05).
        if (player.playbackQueue.value.currentItem != null) return
        session.launch {
            // The key names the video the queue was started with, which may not be the one that was playing last.
            val saved = savedQueue()?.takeIf { (_, uris) -> videoUri in uris }?.first
            // Something else may have been opened while the file was read.
            if (ui.value.videoUri.isNotEmpty() || player.playbackQueue.value.currentItem != null) return@launch
            if (saved != null) {
                startQueue(saved.items, saved.currentIndex, paused = true)
            } else {
                startQueue(listOf(itemFor(videoUri)), 0, paused = true)
            }
        }
    }

    /**
     * "Continue watching": the queue the person left comes back with the video, when it is the one that was playing last.
     * Any other video starts [items], as a tap in the library does.
     */
    fun resumeQueue(items: List<DomainMediaItem>, startIndex: Int) {
        val target = items.getOrNull(startIndex)
        val playing = player.playbackQueue.value
        if (loadSavedQueue == null || target == null || playing.currentItem != null) {
            // The player still has its queue, so the saved copy is not needed and could be a moment old.
            val same = target != null && playing.currentItem?.uri == target.uri
            if (same) playQueue(playing.items, playing.currentIndex) else playQueue(items, startIndex)
            return
        }
        // Named at once, so the player screen that opens next finds its video taken care of (see openRouteVideo).
        ui.update { it.copy(videoUri = target.uri) }
        session.launch {
            val saved = savedQueue()?.first
            if (saved?.currentItem?.uri == target.uri) playQueue(saved.items, saved.currentIndex) else playQueue(items, startIndex)
        }
    }

    /** The saved queue with today's rows, without the videos that are gone or hidden since, and its addresses as saved. */
    private suspend fun savedQueue(): Pair<DomainPlaybackQueue, List<String>>? {
        val saved = loadSavedQueue?.invoke() ?: return null
        val library = mediaRepository.getAllVideos().first().filterNot { it.isMissing }.associateBy { it.uri }
        val items = saved.uris.mapNotNull { library[it] }
        val index = items.indexOfFirst { it.uri == saved.currentUri }
        return if (index < 0) null else DomainPlaybackQueue(items, index) to saved.uris
    }

    fun extractTitleFromUri(uri: String): String {
        val decoded = try {
            URLDecoder.decode(uri, "UTF-8")
        } catch (_: IllegalArgumentException) {
            uri // a stray "%" in the address
        }
        val segment = decoded
            .substringBefore('?')
            .substringBefore('#')
            .trimEnd('/')
            .substringAfterLast('/')
            .substringAfterLast(':')
        return listOf(segment, File(uri).name).firstOrNull { name -> name.isNotBlank() && !name.all { it.isDigit() } }
            ?: AppText.get(R.string.common_external_video)
    }
}
