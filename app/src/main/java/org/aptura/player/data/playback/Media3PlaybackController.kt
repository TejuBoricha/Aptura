@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import org.aptura.player.R
import org.aptura.player.core.diagnostics.ApturaErrorHandler
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.TrackLanguages
import org.aptura.player.domain.model.PlaybackStatsInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.ErrorTaxonomy
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.core.diagnostics.TaxonomyError
import org.aptura.player.domain.model.DecoderStrategy
import org.aptura.player.domain.model.DomainExternalSubtitle
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.DomainPlaybackQueue
import org.aptura.player.domain.model.DomainPlaybackState
import org.aptura.player.domain.model.DomainTrackSelection
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.domain.model.cleanDisplayTitle
import org.aptura.player.domain.repository.PlaybackController
import org.aptura.player.domain.repository.SidecarSubtitleResolver
import org.aptura.player.domain.usecase.ItemStartSettings
import org.aptura.player.domain.usecase.PlaybackNavigationRules
import org.aptura.player.domain.usecase.PreviousActionOutcome
import org.aptura.player.domain.usecase.SleepTimer
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * How long a video that was asked to play may sit without playing before the player is considered stuck. A local file
 * starts in well under a second; this is long enough for a slow card or a very large first frame, and short enough
 * that a person is not left looking at a black, paused player (the owner's Samsung S24, where nothing said why).
 */
internal const val PLAYBACK_START_TIMEOUT_MS = 8_000L

/**
 * The most a new start waits for the subtitle and artwork lookup before playing without them. The lookup normally
 * takes a tenth of this; the cap only matters on a slow card or a folder with a huge number of files, where waiting
 * would break the first-frame budget (NFR-PERF-003) for the sake of an optional extra.
 */
internal const val START_LOOKUP_BUDGET_MS = 400L

/**
 * Concrete implementation of domain PlaybackController backed by Media3 Player.
 * Maps low-level ExoPlayer/MediaController events into immutable domain states
 * and enforces platform navigation rules (FR-CTRL-002, W8, W9).
 *
 * The queue lives INSIDE the player's playlist (audit P0-03/P0-07). Earlier versions played one item at a time with
 * `setMediaItem`, which made `REPEAT_MODE_ALL` loop a single file, made shuffle a no-op, and disabled next/previous
 * in the notification, lock screen and Bluetooth headsets. Now repeat/shuffle/next/previous are the player's own.
 */
class Media3PlaybackController(
    val player: Player,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val enablePositionTicker: Boolean = true,
    initialDecoderStrategy: Int = DecoderStrategy.AUTO,
    var apturaTextRenderer: ApturaTextRenderer? = null,
    private val sidecarResolver: SidecarSubtitleResolver? = null,
    private val artworkProvider: (suspend (mediaUri: String) -> ByteArray?)? = null,
    var audioDelayProcessor: AudioDelayProcessor? = null,
    private val isPrivateMode: () -> Boolean = { false },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Reads how a video starts (its own settings and resume position) from the library; null leaves that to the caller. */
    private val itemSettings: (suspend (item: DomainMediaItem) -> ItemStartSettings)? = null,
    /** Keeps the languages the person chose while [item] played, for the other videos in its folder. */
    private val saveLanguages: (suspend (item: DomainMediaItem, languages: TrackLanguages) -> Unit)? = null,
    /** Monotonic clock for the sleep timer's deadline. */
    elapsedRealtime: () -> Long = { android.os.SystemClock.elapsedRealtime() }
) : PlaybackController {

    @Volatile
    var currentDecoderStrategy: Int = initialDecoderStrategy
        private set

    /**
     * The decoder that was asked for, by the person or by Settings. [currentDecoderStrategy] is the one in use: the
     * automatic fallback changes only that, so one failed video does not move the rest of the queue to the software
     * decoder (launch audit BUG-07).
     */
    private var chosenDecoderStrategy: Int = initialDecoderStrategy

    private var hasAttemptedSoftwareFallback = false
    private var hasAttemptedAudioTrackFallback = false

    /** Whether the software decoder is in use or has failed for this video, so it is no longer something to suggest. */
    private val softwareAlreadyTried: Boolean
        get() = hasAttemptedSoftwareFallback || currentDecoderStrategy == DecoderStrategy.SOFTWARE

    private val _isCompatibilityMode = MutableStateFlow(initialDecoderStrategy == DecoderStrategy.SOFTWARE)
    override val isCompatibilityMode: StateFlow<Boolean> = _isCompatibilityMode.asStateFlow()

    private val _compatibilityNotice = MutableStateFlow<String?>(
        if (initialDecoderStrategy == DecoderStrategy.SOFTWARE) AppText.get(R.string.player_playing_in_compatibility_mode_software_decoder) else null
    )
    override val compatibilityNotice: StateFlow<String?> = _compatibilityNotice.asStateFlow()

    private val _decoderStrategy = MutableStateFlow(initialDecoderStrategy)
    override val decoderStrategy: StateFlow<Int> = _decoderStrategy.asStateFlow()

    private val statsTracker = PlaybackStatsTracker(player, onChanged = { updatePlaybackStats() })
    internal val analyticsListener: AnalyticsListener get() = statsTracker

    private val _playbackStats = MutableStateFlow(PlaybackStatsInfo())
    override val playbackStats: StateFlow<PlaybackStatsInfo> = _playbackStats.asStateFlow()

    private val _failedCodecName = MutableStateFlow<String?>(
        if (initialDecoderStrategy == DecoderStrategy.SOFTWARE) AppText.get(R.string.player_hardware_decoder_manual_override) else null
    )
    override val failedCodecName: StateFlow<String?> = _failedCodecName.asStateFlow()

    private val _failureReason = MutableStateFlow<String?>(
        if (initialDecoderStrategy == DecoderStrategy.SOFTWARE) AppText.get(R.string.player_software_decoding_explicitly_selected_in) else null
    )
    override val failureReason: StateFlow<String?> = _failureReason.asStateFlow()

    val audioSessionId: Int
        get() = (player as? ExoPlayer)?.audioSessionId ?: 0

    private val _audioSessionIds = MutableStateFlow(audioSessionId.coerceAtLeast(0))
    override val audioSessionIds: StateFlow<Int> = _audioSessionIds.asStateFlow()

    private val _playbackState = MutableStateFlow<DomainPlaybackState>(DomainPlaybackState.Idle)
    override val playbackState: StateFlow<DomainPlaybackState> = _playbackState.asStateFlow()

    /**
     * Lives with the player, which [PlayerManager] keeps for the whole process: swiping the task away clears the
     * player screen's ViewModel, but playback and this timer go on until the timer pauses it.
     */
    override val sleepTimer = SleepTimer(
        scope = CoroutineScope(scope.coroutineContext + mainDispatcher),
        clock = elapsedRealtime,
        playbackState = playbackState,
        pause = { pause() },
        setVolume = { setVolume(it) },
        setStopAfterCurrentItem = { setStopAfterCurrentItem(it) }
    )

    private val _skippedItems = MutableSharedFlow<String>(extraBufferCapacity = 8)
    override val skippedItems: SharedFlow<String> = _skippedItems.asSharedFlow()

    /** Items skipped in a row because they could not be opened; bounds the skipping so an all-broken queue cannot loop. */
    private var consecutiveSkips = 0

    /** Counts down while playback has been asked for and has not started; see [updateStartWatch]. */
    private var startWatchdog: Job? = null

    /** What the player was doing when playback was asked for, never started and nothing was left to try; shown as an error. */
    private var stalledReason: String? = null

    /**
     * Whether the current video has played since it was last (re)started. The start watchdog guards only the start: a
     * video that played and then buffers (a slow network share, a long seek) is slow, not a failed start, and must not
     * be switched to the software decoder (audit FUNC-09). Cleared whenever the player goes idle, a new video begins
     * without playback carrying over, or a new queue is loaded.
     */
    private var currentItemStarted = false

    /** Why play-when-ready last changed (a person, an audio-focus loss, the end of an item...), for the stall report. */
    private var lastPlayWhenReadyChangeReason = -1

    /** When the current request to play was made (nanoTime), so the diagnostic log can say how long the start took; 0 once logged. */
    private var playRequestedAtNanos = 0L

    private val _autoPairedSubtitles = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override val autoPairedSubtitles: SharedFlow<String> = _autoPairedSubtitles.asSharedFlow()

    private var positionTickerJob: Job? = null

    /** Only refresh stats at 4 Hz in the position ticker while the Stats overlay is actually visible (audit PERF-4). */
    @Volatile
    private var statsObservationActive = false

    override fun setStatsObservationActive(active: Boolean) {
        val changed = statsObservationActive != active
        statsObservationActive = active
        if (active && changed) {
            scope.launch(mainDispatcher) { updatePlaybackStats() }
        }
    }

    // ---- Queue (mirror of the player's playlist; index N here == media item N in the player) ----------------
    /** Replaced, never changed in place, so it can be published as it is: a queue can be the whole library. */
    private var queueItems: List<DomainMediaItem> = emptyList()
    private val externalSubtitleLabels = mutableSetOf<String>()
    private var playMode: PlayMode = PlayMode.NORMAL
    private var pauseAtEndOfItems = false
    private var stopAfterCurrentItem = false

    /** Sidecar subtitles already resolved per media URI (they are baked into that item's MediaItem). */
    private val sidecarsByUri = mutableMapOf<String, List<DomainExternalSubtitle>>()
    private var currentMediaId: String? = null
    private var currentQueueIndex: Int = -1

    override val appliesItemSettings: Boolean get() = itemSettings != null

    /** Counts the videos started, so settings that load late are never applied to a later video. */
    private var itemStartCount = 0

    /** A seek asked for since the current video began: a resume position that loads late must not undo it. */
    private var seekRequestedForItem = false

    /** True while an item has finished and the player is parked at its end waiting for the Up Next decision. */
    private var pausedAtItemEnd = false

    private fun checkPositionTicker(isPlaying: Boolean) {
        if (!enablePositionTicker) return
        if (isPlaying) {
            if (positionTickerJob == null || positionTickerJob?.isActive == false) {
                positionTickerJob = scope.launch(mainDispatcher) {
                    while (isActive && player.isPlaying) {
                        delay(250L)
                        updatePlaybackState(calledFromTicker = true)
                        if (statsObservationActive) {
                            updatePlaybackStats()
                        }
                    }
                }
            }
        } else {
            positionTickerJob?.cancel()
            positionTickerJob = null
        }
    }

    private val _playbackQueue = MutableStateFlow(DomainPlaybackQueue())
    override val playbackQueue: StateFlow<DomainPlaybackQueue> = _playbackQueue.asStateFlow()

    private val _trackSelection = MutableStateFlow(DomainTrackSelection())
    override val trackSelection: StateFlow<DomainTrackSelection> = _trackSelection.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED || state == Player.STATE_IDLE) {
                checkPositionTicker(false)
            }
            // Every restart (stop and prepare for a decoder change, a retry, a fallback) passes through idle.
            if (state == Player.STATE_IDLE) currentItemStarted = false
            updatePlaybackState()
            updatePlaybackStats()
            publishQueue()
            updateStartWatch()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                pausedAtItemEnd = false
                consecutiveSkips = 0
                stalledReason = null
                currentItemStarted = true
                logPlaybackStarted()
            }
            checkPositionTicker(isPlaying)
            updatePlaybackState()
            updatePlaybackStats()
            updateStartWatch()
        }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            updateStartWatch()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            lastPlayWhenReadyChangeReason = reason
            updateStartWatch()
            // `pauseAtEndOfMediaItems`: the player parks at the end of a finished item instead of advancing.
            // Surface that as "Ended" so the Up Next countdown can run (same contract as the last item ending).
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                pausedAtItemEnd = true
                checkPositionTicker(false)
                updatePlaybackState()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            pausedAtItemEnd = false
            // Playing on through the change (gapless advance, a repeat) has started; otherwise the new video must start.
            currentItemStarted = player.isPlaying
            val newId = mediaItem?.mediaId
            val newIndex = player.currentMediaItemIndex
            if (newId != currentMediaId || newIndex != currentQueueIndex) {
                currentMediaId = newId
                currentQueueIndex = newIndex
                resetPerItemState()
                val subs = sidecarsByUri[newId].orEmpty()
                registerExternalLabels(subs)
                enableSubtitlesFor(subs)
                announceAutoPair(subs)
                prefetchNeighbours()
                startCurrentItemSettings(newIndex)
            }
            publishQueue()
            updatePlaybackState()
            // The new video has its own start to wait for; nothing else may call this before it is needed.
            updateStartWatch()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            publishQueue()
        }

        override fun onPlayerError(error: PlaybackException) {
            checkPositionTicker(false)

            // A file that has vanished or cannot be opened must not strand the whole queue on an error screen.
            if (error.errorCode in UNOPENABLE_FILE_ERRORS && skipUnopenableItem()) return

            val isAudioFailure = ErrorTaxonomy.isAudioError(error)
            if (isAudioFailure && !hasAttemptedAudioTrackFallback && player.currentMediaItem != null) {
                val altTrack = _trackSelection.value.availableAudioTracks.firstOrNull {
                    !it.isSelected && it.index != _trackSelection.value.selectedAudioTrackIndex && it.isSupported
                }
                if (altTrack != null) {
                    hasAttemptedAudioTrackFallback = true
                    _compatibilityNotice.value = AppText.get(R.string.player_switched_to_alternate_audio_track, altTrack.label)
                    applyAudioTrackSelection(altTrack.index)
                    restartPlayer()
                    return
                }
            }

            val isDecoderFailure = !isAudioFailure && error.errorCode in DECODER_ERRORS

            // FR-PLAY-003: Controlled fallback bounded at most once per failure class
            // Only Auto recovers by itself: with Hardware chosen the person is told, and decides (audit FUNC-10).
            if (isDecoderFailure && canFallBackToSoftware() && deviceHasSoftwareDecoder()) {
                ApturaDiagnostics.logEvent(
                    code = EventCode.EV_010,
                    payload = mapOf(
                        "strategy" to "software_fallback",
                        "reason" to error.errorCodeName
                    )
                )
                fallBackToSoftware(reason = AppText.get(R.string.player_hardware_decoder_initialization_or_capability, error.errorCodeName))
                return
            }

            // Fallback unavailable or failed: clear any active compatibility notice so the HUD never claims
            // "Playing in compatibility mode" on top of a terminal Playback Error modal, and log EV_011 (spec/14 §4).
            _isCompatibilityMode.value = false
            _compatibilityNotice.value = null
            val taxonomy = ErrorTaxonomy.mapException(error, softwareAlreadyTried)
            ApturaDiagnostics.logEvent(
                code = EventCode.EV_011,
                payload = mapOf(
                    "errorCode" to taxonomy.code,
                    "reason" to error.errorCodeName,
                    "stage" to when {
                        isDecoderFailure -> "decode"
                        error.errorCode in CONTAINER_ERRORS -> "prepare"
                        error.errorCode in AUDIO_TRACK_ERRORS -> "audio"
                        else -> "render"
                    }
                )
            )

            // Audit FUNC-09: Do not clear the video surface on runtime check error.
            // Clearing the surface detaches it permanently from PlayerView without any way to restore it on Retry,
            // leaving a black screen. Keeping the surface allows retryPlayback to cleanly resume rendering.

            updatePlaybackState()
            updatePlaybackStats()
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            _trackSelection.value = _trackSelection.value.copy(
                playbackSpeed = playbackParameters.speed
            )
            updatePlaybackState()
            updatePlaybackStats()
        }

        override fun onTracksChanged(tracks: Tracks) {
            updateTracks(tracks)
            updatePlaybackStats()
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            _audioSessionIds.value = audioSessionId.coerceAtLeast(0)
        }
    }

    init {
        player.addListener(playerListener)
        (player as? ExoPlayer)?.addAnalyticsListener(analyticsListener)
        updatePlaybackState()
        updatePlaybackStats()
        updateTracks(player.currentTracks)
    }

    private fun updatePlaybackState(calledFromTicker: Boolean = false) {
        stalledReason?.let { facts ->
            val taxonomy = ErrorTaxonomy.playbackNotStarted(
                PLAYBACK_START_TIMEOUT_MS / 1000,
                softwareAlreadyTried,
                hardwareOnly = currentDecoderStrategy == DecoderStrategy.HARDWARE
            )
            _playbackState.value = taxonomy.toPlaybackState()
            _failureReason.value = facts
            return
        }
        val error = player.playerError
        if (error != null) {
            _playbackState.value = ErrorTaxonomy.mapException(error, softwareAlreadyTried).toPlaybackState()
            return
        }

        val currentPosition = player.currentPosition.coerceAtLeast(0L)
        val duration = player.duration.coerceAtLeast(0L)
        val bufferedPosition = player.bufferedPosition.coerceAtLeast(0L)

        if (pausedAtItemEnd && player.playbackState == Player.STATE_READY) {
            _playbackState.value = DomainPlaybackState.Ended(duration)
            return
        }

        _playbackState.value = when (player.playbackState) {
            Player.STATE_IDLE -> DomainPlaybackState.Idle
            Player.STATE_BUFFERING -> DomainPlaybackState.Buffering(currentPosition)
            Player.STATE_READY -> DomainPlaybackState.Ready(
                positionMs = currentPosition,
                durationMs = duration,
                isPlaying = player.isPlaying,
                playbackSpeed = player.playbackParameters.speed,
                bufferedPositionMs = bufferedPosition,
                isSeekable = player.isCurrentMediaItemSeekable
            )
            Player.STATE_ENDED -> DomainPlaybackState.Ended(duration)
            else -> DomainPlaybackState.Idle
        }
        if (!calledFromTicker) {
            checkPositionTicker(player.isPlaying)
        }
    }

    private fun TaxonomyError.toPlaybackState() = DomainPlaybackState.Error(
        errorCode = code,
        message = "$title: $whatHappened",
        isRecoverable = isRecoverable,
        suggestedAction = suggestedActions.firstOrNull()
    )

    fun updatePlaybackStats() {
        val selection = _trackSelection.value
        _playbackStats.value = statsTracker.snapshot(currentDecoderStrategy, selection.audioDelayMs, selection.subtitleDelayMs)
    }

    // ------------------------------------------------------------------------------------------------------
    // Queue
    // ------------------------------------------------------------------------------------------------------

    /** Pushes the player's real queue state (index, next/previous availability incl. shuffle order) to the domain. */
    private fun publishQueue() {
        val index = if (queueItems.isEmpty()) -1 else player.currentMediaItemIndex.coerceIn(0, queueItems.lastIndex)
        _playbackQueue.value = DomainPlaybackQueue(
            items = queueItems,
            currentIndex = index,
            playMode = playMode,
            nextAvailable = player.hasNextMediaItem(),
            previousAvailable = player.hasPreviousMediaItem(),
            nextIndex = player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }
        )
    }

    /**
     * Applies a change of Screen security to the videos that are already queued: their titles and pictures were set when
     * the queue was built, and the notification went on showing them (launch audit BUG-12). Only the metadata changes,
     * so the player does not restart the video. Switching it off brings the titles back at once, pictures with the next
     * video. Call on the player's thread.
     */
    fun refreshPrivacy() {
        for (index in 0 until minOf(player.mediaItemCount, queueItems.size)) {
            val current = player.getMediaItemAt(index)
            val title = metadataTitle(queueItems[index])
            val metadata = current.mediaMetadata.buildUpon()
                .setTitle(title)
                .setDisplayTitle(title)
                .apply { if (isPrivateMode()) setArtworkData(null, null) }
                .build()
            if (metadata != current.mediaMetadata) {
                player.replaceMediaItem(index, current.buildUpon().setMediaMetadata(metadata).build())
            }
        }
    }

    private fun metadataTitle(item: DomainMediaItem): String =
        if (isPrivateMode()) "Aptura" else cleanDisplayTitle(item.title)

    private fun buildMediaItem(
        item: DomainMediaItem,
        subtitles: List<DomainExternalSubtitle>,
        artwork: ByteArray?
    ): MediaItem {
        val privateMode = isPrivateMode()
        val metadataTitle = metadataTitle(item)
        val metadata = MediaMetadata.Builder()
            .setTitle(metadataTitle)
            .setDisplayTitle(metadataTitle)
            .apply { if (artwork != null && !privateMode) setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
            .build()
        return MediaItem.Builder()
            .setUri(item.uri)
            .setMediaId(item.uri)
            .setMediaMetadata(metadata)
            .build()
            // Through the helper, so the player rebuilds the item when its subtitles change (audit FUNC-02): this is
            // also how the next item's sidecars get baked into an item that was queued without them.
            .withSubtitleConfigurations(subtitles.map { it.toSubtitleConfiguration() })
    }

    /**
     * Playback that was asked for and does not start must never end as a silent, paused, black player. While the player
     * is meant to be playing but is not (and nothing explains it: not an error, not the end, not the system holding
     * audio back), a timer runs; when it fires the software decoder is tried once, and if that does not start either
     * the player says so, with what it was doing. Any sign of life (playing, paused by a person, an error) stops it.
     * It guards the start of a video only: once the video has played, buffering is left to the player ([currentItemStarted]).
     */
    private fun updateStartWatch() {
        val waiting = player.playWhenReady && !player.isPlaying && player.mediaItemCount > 0 &&
            player.playbackState != Player.STATE_ENDED && player.playerError == null &&
            player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            stalledReason == null && !currentItemStarted
        if (!waiting) {
            cancelStartWatch()
        } else if (startWatchdog?.isActive != true) {
            startWatchdog = scope.launch(mainDispatcher) {
                delay(PLAYBACK_START_TIMEOUT_MS)
                onStartTimeout()
            }
        }
    }

    private fun cancelStartWatch() {
        startWatchdog?.cancel()
        startWatchdog = null
    }

    private fun onStartTimeout() {
        val facts = describePlayerForStall()
        ApturaDiagnostics.logEvent(
            code = EventCode.EV_011,
            payload = mapOf("errorCode" to "PLAYBACK_STALLED", "stage" to "start", "reason" to facts)
        )
        startWatchdog = null // this is its own last act, so there is nothing to cancel
        if (canFallBackToSoftware()) {
            fallBackToSoftware(
                reason = AppText.get(R.string.player_playback_did_not_start_within_s, PLAYBACK_START_TIMEOUT_MS / 1000, facts)
            )
            updateStartWatch()
        } else {
            stalledReason = facts
            _isCompatibilityMode.value = false
            _compatibilityNotice.value = null
            updatePlaybackState()
            updatePlaybackStats()
        }
    }

    /** Only Auto tries the software decoder by itself, once per video. With Hardware chosen, a failure is reported. */
    private fun canFallBackToSoftware(): Boolean =
        !hasAttemptedSoftwareFallback && currentDecoderStrategy == DecoderStrategy.AUTO && player.currentMediaItem != null

    /** False only when the device is known to have no software decoder for the video that is playing. */
    private fun deviceHasSoftwareDecoder(): Boolean {
        val mimeType = statsTracker.lastVideoFormat?.sampleMimeType
        if (mimeType.isNullOrBlank()) return true
        return try {
            MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, false, false)
                .any { it.softwareOnly || !it.hardwareAccelerated }
        } catch (_: MediaCodecUtil.DecoderQueryException) {
            true
        }
    }

    private fun fallBackToSoftware(reason: String) {
        hasAttemptedSoftwareFallback = true
        currentDecoderStrategy = DecoderStrategy.SOFTWARE
        showDecoderInUse(
            failedCodec = statsTracker.videoDecoderName.ifBlank { AppText.get(R.string.player_hardware_decoder) },
            reason = reason
        )
        restartPlayer()
    }

    /** Publishes the decoder in use. With the software one, the screen also says so, and why. */
    private fun showDecoderInUse(
        failedCodec: String = AppText.get(R.string.player_hardware_decoder_manual_override),
        reason: String = AppText.get(R.string.player_software_decoding_explicitly_selected_in)
    ) {
        val isSoftware = currentDecoderStrategy == DecoderStrategy.SOFTWARE
        _decoderStrategy.value = currentDecoderStrategy
        _isCompatibilityMode.value = isSoftware
        _compatibilityNotice.value =
            if (isSoftware) AppText.get(R.string.player_playing_in_compatibility_mode_software_decoder) else null
        _failedCodecName.value = failedCodec.takeIf { isSoftware }
        _failureReason.value = reason.takeIf { isSoftware }
        updatePlaybackStats()
    }

    /** Keeps the playlist and the position; prepare() clears an error and chooses the decoders again. */
    private fun restartPlayer() {
        player.stop()
        player.prepare()
        player.play()
    }

    /** The other half of the "requested" line: how long it took for the picture to move, so a slow start shows in the report. */
    private fun logPlaybackStarted() {
        val requestedAt = playRequestedAtNanos
        if (requestedAt == 0L) return
        playRequestedAtNanos = 0L
        ApturaDiagnostics.logEvent(
            code = EventCode.EV_009,
            payload = mapOf("stage" to "playing", "afterMs" to ((System.nanoTime() - requestedAt) / 1_000_000L).toString())
        )
    }

    private fun describePlayerForStall(): String =
        "state=${stateName(player.playbackState)} playWhenReady=${player.playWhenReady} " +
            "suppression=${player.playbackSuppressionReason} lastPlayChange=$lastPlayWhenReadyChangeReason " +
            "position=${player.currentPosition}ms item=${player.currentMediaItemIndex + 1}/${player.mediaItemCount} " +
            "skipped=$consecutiveSkips decoder=${currentDecoderStrategy}"

    private fun stateName(state: Int) = when (state) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> state.toString()
    }

    /** Moves on to the next queue item after the current one could not be opened. @return false when there is nowhere to go. */
    private fun skipUnopenableItem(): Boolean {
        if (queueItems.size < 2 || !player.hasNextMediaItem()) return false
        if (consecutiveSkips >= queueItems.size - 1) return false
        consecutiveSkips++
        queueItems.getOrNull(player.currentMediaItemIndex)?.let { _skippedItems.tryEmit(cleanDisplayTitle(it.title)) }
        pausedAtItemEnd = false
        player.seekToNextMediaItem()
        player.prepare() // recovers the player from its error state; the playlist and settings are kept
        player.play()
        return true
    }

    /** These only add to a video, so one that fails must not stop it from playing: the video then plays without it. */
    private suspend fun <T : Any> lookUp(read: suspend () -> T?): T? = try {
        withContext(ioDispatcher) { read() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null // a picture that is too large to load
    }

    private suspend fun resolveSidecars(item: DomainMediaItem): List<DomainExternalSubtitle> =
        sidecarResolver?.let { resolver -> lookUp { resolver.resolve(item.uri) } }.orEmpty()

    private suspend fun resolveArtwork(item: DomainMediaItem): ByteArray? =
        artworkProvider?.let { provide -> lookUp { provide(item.uri) } }

    /** @return null when there is nothing to read them with, or reading failed: the video then plays with the defaults. */
    private suspend fun loadItemSettings(item: DomainMediaItem): ItemStartSettings? =
        itemSettings?.let { load -> lookUp { load(item) } }

    /**
     * Gives the video the player has just moved to its own speed, sync, decoder and resume position. It happens here
     * and not in the screen, because the queue also plays on after the screen is gone (launch audit BUG-04).
     */
    private fun startCurrentItemSettings(index: Int) {
        val item = queueItems.getOrNull(index)
        if (itemSettings == null || item == null) {
            useDecoder(chosenDecoderStrategy)
            return
        }
        applyWhenLoaded { loadItemSettings(item) }
    }

    private fun applyWhenLoaded(load: suspend () -> ItemStartSettings?) {
        val start = itemStartCount
        scope.launch(mainDispatcher) {
            val settings = load()
            if (start != itemStartCount) return@launch // another video has started meanwhile
            if (settings == null) {
                useDecoder(chosenDecoderStrategy)
                return@launch
            }
            // The position first: a decoder change restarts the player from wherever it is.
            settings.startPositionMs?.let { if (!seekRequestedForItem) seekTo(it) }
            setDecoderStrategy(settings.decoderStrategy)
            applySpeedAndSync(settings)
        }
    }

    private suspend fun applySpeedAndSync(settings: ItemStartSettings) {
        applyLanguages(settings.languages)
        setPlaybackSpeed(settings.speed)
        setAudioDelay(settings.audioDelayMs)
        setSubtitleDelay(settings.subtitleDelayMs)
    }

    /** The languages the player prefers now, and what it preferred for subtitles before any choice (Android's captions). */
    private var languages = TrackLanguages()
    private var systemTextLanguages: List<String>? = null

    /** Asks the player to pick tracks in these languages when the file has them; otherwise it picks as it always did. */
    private fun applyLanguages(wanted: TrackLanguages) {
        if (wanted == languages) return
        val params = player.trackSelectionParameters
        val systemLanguages = systemTextLanguages ?: params.preferredTextLanguages.toList().also { systemTextLanguages = it }
        val textLanguages = wanted.subtitles?.let { listOf(it) } ?: systemLanguages
        val builder = params.buildUpon()
            .setPreferredAudioLanguage(wanted.audio)
            .setPreferredTextLanguages(*textLanguages.toTypedArray())
        // Subtitles may be off because of a video in another folder.
        if (wanted.subtitles != null) builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        player.trackSelectionParameters = builder.build()
        languages = wanted
    }

    /** Called after a choice by hand: the videos that follow in this folder get the same languages. */
    private fun rememberLanguages(chosen: TrackLanguages) {
        if (chosen == languages) return
        applyLanguages(chosen)
        val save = saveLanguages ?: return
        val item = queueItems.getOrNull(player.currentMediaItemIndex) ?: return
        scope.launch(ioDispatcher + ApturaErrorHandler.create("track_languages")) { save(item, chosen) }
    }

    /** A code worth remembering, or null for a track that does not say its language. */
    private fun knownLanguage(code: String?): String? = code?.takeUnless { it.isBlank() || it.equals("und", ignoreCase = true) }

    private fun registerExternalLabels(subs: List<DomainExternalSubtitle>) {
        subs.forEach { externalSubtitleLabels.add(it.label) }
    }

    private fun announceAutoPair(subs: List<DomainExternalSubtitle>) {
        subs.firstOrNull { it.isDefault }?.let {
            _autoPairedSubtitles.tryEmit(it.label.substringBefore(" ("))
        }
    }

    /** A default sidecar must actually turn subtitles on, even if the user switched them off for a previous video. */
    private fun enableSubtitlesFor(subs: List<DomainExternalSubtitle>) {
        if (subs.none { it.isDefault }) return
        val params = player.trackSelectionParameters
        player.trackSelectionParameters = params.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
    }

    /** Resolves subtitles and artwork for the next/previous items in the background and bakes them into those media items. */
    private fun prefetchNeighbours() {
        if (sidecarResolver == null && artworkProvider == null) return
        val candidates = listOf(player.nextMediaItemIndex, player.previousMediaItemIndex)
            .filter { it != C.INDEX_UNSET && it in queueItems.indices }
            .distinct()
        for (index in candidates) {
            val item = queueItems[index]
            if (sidecarsByUri.containsKey(item.uri)) continue
            scope.launch(mainDispatcher) {
                val subs = resolveSidecars(item)
                val art = resolveArtwork(item)
                sidecarsByUri[item.uri] = subs
                if (subs.isEmpty() && art == null) return@launch
                val liveIndex = if (index in queueItems.indices && queueItems[index].uri == item.uri) {
                    index
                } else {
                    queueItems.indexOfFirst { it.uri == item.uri }
                }
                // Never replace the item that is playing now (that would restart it); it was resolved up front.
                if (liveIndex >= 0 && liveIndex != player.currentMediaItemIndex &&
                    liveIndex < player.mediaItemCount && player.getMediaItemAt(liveIndex).mediaId == item.uri
                ) {
                    player.replaceMediaItem(liveIndex, buildMediaItem(item, subs, art))
                }
            }
        }
    }

    /** Everything that belongs to "the video that is playing" and must start fresh for each new item. */
    private fun resetPerItemState() {
        itemStartCount++
        seekRequestedForItem = false
        externalSubtitleLabels.clear()
        lastStepTargetMs = null
        apturaTextRenderer?.subtitleDelayMs = 0L
        audioDelayProcessor?.delayMs = 0L
        player.setPlaybackSpeed(1.0f)
        _trackSelection.value = _trackSelection.value.copy(
            subtitleDelayMs = 0L,
            audioDelayMs = 0L,
            playbackSpeed = 1.0f
        )
        hasAttemptedSoftwareFallback = false
        hasAttemptedAudioTrackFallback = false
        statsTracker.startNewItem()
        showDecoderInUse()
    }

    private fun applyPlayModeToPlayer() {
        player.repeatMode = when (playMode) {
            PlayMode.REPEAT_ONE -> Player.REPEAT_MODE_ONE
            PlayMode.REPEAT_ALL -> Player.REPEAT_MODE_ALL
            PlayMode.NORMAL, PlayMode.SHUFFLE -> Player.REPEAT_MODE_OFF
        }
        player.shuffleModeEnabled = (playMode == PlayMode.SHUFFLE)
        applyPauseAtEnd()
    }

    private fun applyPauseAtEnd() {
        (player as? ExoPlayer)?.pauseAtEndOfMediaItems =
            (pauseAtEndOfItems && playMode != PlayMode.REPEAT_ONE) || stopAfterCurrentItem
    }

    override suspend fun playMediaItem(item: DomainMediaItem) {
        playQueue(listOf(item), 0)
    }

    override suspend fun playQueue(items: List<DomainMediaItem>, startIndex: Int) = startQueue(items, startIndex, play = true)

    // Never starts and then pauses: even a moment of playing would take the sound from another app.
    override suspend fun loadQueue(items: List<DomainMediaItem>, startIndex: Int) = startQueue(items, startIndex, play = false)

    private suspend fun startQueue(items: List<DomainMediaItem>, startIndex: Int, play: Boolean) {
        if (items.isEmpty()) return
        // The clock for "how long did the start take" begins here, the moment playback is asked for, so the time
        // spent looking for subtitles below is counted. It used to begin only after that wait, which hid it.
        val requestedAt = System.nanoTime()
        val clampedIndex = startIndex.coerceIn(0, items.size - 1)
        val target = items[clampedIndex]

        // Resolve everything that has to be baked into the first MediaItem BEFORE touching the player, off the main
        // thread, so playback never starts and then restarts when subtitles are found (audit P0-10). The wait is
        // capped: a slow or huge folder must not hold the picture back, so a lookup that overruns is dropped for this
        // start (the person can still add the subtitle by hand) and the overrun is logged.
        val subsLookup = scope.async(ioDispatcher) { resolveSidecars(target) }
        val artLookup = scope.async(ioDispatcher) { resolveArtwork(target) }
        val settingsLookup = scope.async(ioDispatcher) { loadItemSettings(target) }
        // One entry for every video in the list, which can be the whole library. Built here, because for thousands of
        // videos it would hold up the screen, and before anything is changed, so a second request cannot find this one
        // half done (launch audit IMP-09).
        val privateWhenBuilt = isPrivateMode()
        val entriesLookup = scope.async(ioDispatcher) { items.map { buildMediaItem(it, emptyList(), null) } }
        withTimeoutOrNull(START_LOOKUP_BUDGET_MS) {
            settingsLookup.join()
            subsLookup.join()
            artLookup.join()
        }
        val subtitles = if (subsLookup.isCompleted && !subsLookup.isCancelled) subsLookup.await() else emptyList()
        val artwork = if (artLookup.isCompleted && !artLookup.isCancelled) artLookup.await() else null
        val settingsReady = settingsLookup.isCompleted && !settingsLookup.isCancelled
        val settings = if (settingsReady) settingsLookup.await() else null
        val mediaItems = entriesLookup.await().toMutableList()
        mediaItems[clampedIndex] = buildMediaItem(target, subtitles, artwork)
        val lookupOverran = !subsLookup.isCompleted || !artLookup.isCompleted || !settingsLookup.isCompleted
        val prepMs = (System.nanoTime() - requestedAt) / 1_000_000L

        pausedAtItemEnd = false
        consecutiveSkips = 0
        stalledReason = null
        currentItemStarted = false
        queueItems = items.toList()
        sidecarsByUri.clear()
        sidecarsByUri[target.uri] = subtitles
        currentMediaId = target.uri
        currentQueueIndex = clampedIndex

        settings?.let { chosenDecoderStrategy = it.decoderStrategy }
        if (currentDecoderStrategy != chosenDecoderStrategy) {
            // The player would keep the codec it has open for the next video; stopping makes it choose again.
            currentDecoderStrategy = chosenDecoderStrategy
            if (player.playbackState != Player.STATE_IDLE) player.stop()
        }
        resetPerItemState()
        settings?.let { applySpeedAndSync(it) }
        registerExternalLabels(subtitles)
        enableSubtitlesFor(subtitles)

        // The player starts at the right place, instead of showing the opening and then jumping (launch audit BUG-08).
        player.setMediaItems(mediaItems, clampedIndex, settings?.startPositionMs ?: 0L)
        if (isPrivateMode() != privateWhenBuilt) refreshPrivacy() // switched while the entries were being built
        applyPlayModeToPlayer()
        if (playMode == PlayMode.SHUFFLE) (player as? ExoPlayer)?.shuffleRemainingAfterCurrent()
        player.prepare()
        if (play) player.play() else player.pause()
        // Measured from the request to play. A video that only waits has none yet.
        playRequestedAtNanos = if (play) requestedAt else 0L
        ApturaDiagnostics.logEvent(
            code = EventCode.EV_009,
            payload = buildMap {
                put("stage", "requested")
                put("items", items.size.toString())
                put("start", clampedIndex.toString())
                put("decoder", currentDecoderStrategy.toString())
                // How long the subtitle/artwork lookup held the start back, so a slow start can be told apart in the report.
                put("prepMs", prepMs.toString())
                if (lookupOverran) put("lookup", "overran")
            }
        )
        // A new request starts its own wait; the one for the video it replaced no longer counts.
        cancelStartWatch()
        updateStartWatch()

        publishQueue()
        announceAutoPair(subtitles)
        prefetchNeighbours()
        // A busy database must not hold the start back; what it has to say is applied as soon as it arrives.
        if (itemSettings != null && !settingsReady) applyWhenLoaded { settingsLookup.await() }
    }

    override suspend fun play() {
        pausedAtItemEnd = false
        stalledReason = null
        player.play()
        updateStartWatch()
    }

    override suspend fun pause() {
        player.pause()
    }

    override suspend fun seekTo(positionMs: Long) {
        // Right after a queue is loaded the player does not know the duration yet (TIME_UNSET). Clamping to that
        // "duration" used to turn every early seek — notably "resume where you left off" — into a seek to 0:00.
        val duration = player.duration
        val clampedPosition = if (duration == C.TIME_UNSET || duration <= 0L) {
            positionMs.coerceAtLeast(0L)
        } else {
            PlaybackNavigationRules.clampSeekPosition(positionMs, duration)
        }
        pausedAtItemEnd = false
        seekRequestedForItem = true
        player.seekTo(clampedPosition)
    }

    override suspend fun skipToNext() {
        if (!player.hasNextMediaItem()) return
        pausedAtItemEnd = false
        player.seekToNextMediaItem()
        if (player.playbackState == Player.STATE_IDLE) player.prepare() // left over from a video that failed
        player.play()
    }

    override suspend fun skipToPrevious() {
        val currentPosition = player.currentPosition.coerceAtLeast(0L)
        val queue = _playbackQueue.value
        pausedAtItemEnd = false
        when (PlaybackNavigationRules.evaluatePreviousAction(currentPosition, queue)) {
            PreviousActionOutcome.RestartCurrentItem -> player.seekTo(0L)
            PreviousActionOutcome.NavigateToPreviousItem -> {
                player.seekToPreviousMediaItem()
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
    }

    override suspend fun playQueueItem(index: Int) {
        if (index !in queueItems.indices) return
        pausedAtItemEnd = false
        player.seekToDefaultPosition(index)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    override suspend fun addToQueue(item: DomainMediaItem) {
        if (queueItems.isEmpty()) {
            playQueue(listOf(item), 0)
            return
        }
        queueItems = queueItems + item
        player.addMediaItem(buildMediaItem(item, sidecarsByUri[item.uri].orEmpty(), null))
        publishQueue()
        prefetchNeighbours()
    }

    override suspend fun playNext(item: DomainMediaItem) {
        if (queueItems.isEmpty()) {
            playQueue(listOf(item), 0)
            return
        }
        val insertIndex = (player.currentMediaItemIndex + 1).coerceIn(0, queueItems.size)
        queueItems = queueItems.toMutableList().apply { add(insertIndex, item) }
        player.addMediaItem(insertIndex, buildMediaItem(item, sidecarsByUri[item.uri].orEmpty(), null))
        if (playMode == PlayMode.SHUFFLE) (player as? ExoPlayer)?.placeInShuffleOrderRightAfterCurrent(insertIndex)
        publishQueue()
        prefetchNeighbours()
    }

    /**
     * An edit can move the playing video to another index without a transition. Unless that is followed, the next
     * repeat of the same video looks like a new one and its speed and sync are reset (launch audit BUG-06).
     */
    private fun followCurrentIndex() {
        if (player.currentMediaItem?.mediaId == currentMediaId) currentQueueIndex = player.currentMediaItemIndex
    }

    override suspend fun removeFromQueue(index: Int) {
        if (index !in queueItems.indices) return
        queueItems = queueItems.toMutableList().apply { removeAt(index) }
        player.removeMediaItem(index)
        if (queueItems.isEmpty()) {
            closeQueue()
            return
        }
        followCurrentIndex()
        publishQueue()
    }

    override suspend fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in queueItems.indices || toIndex !in queueItems.indices || fromIndex == toIndex) return
        queueItems = queueItems.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        player.moveMediaItem(fromIndex, toIndex)
        followCurrentIndex()
        publishQueue()
    }

    override suspend fun closeQueue() {
        player.stop()
        player.clearMediaItems()
        queueItems = emptyList()
        currentMediaId = null
        currentQueueIndex = -1
        _playbackQueue.value = DomainPlaybackQueue()
        _playbackState.value = DomainPlaybackState.Idle
    }

    override suspend fun clearQueue() {
        if (queueItems.isEmpty()) return
        val current = player.currentMediaItemIndex
        if (current !in queueItems.indices) {
            closeQueue()
            return
        }
        val keep = queueItems[current]
        if (current < queueItems.lastIndex) player.removeMediaItems(current + 1, queueItems.size)
        if (current > 0) player.removeMediaItems(0, current)
        queueItems = listOf(keep)
        followCurrentIndex()
        publishQueue()
    }

    override suspend fun restoreClearedQueue(
        beforeCurrent: List<DomainMediaItem>,
        afterCurrent: List<DomainMediaItem>
    ) {
        if (queueItems.isEmpty()) return
        val sidecars = sidecarsByUri.toMap()
        val (beforeMedia, afterMedia) = scope.async(ioDispatcher) {
            listOf(beforeCurrent, afterCurrent).map { list ->
                list.map { buildMediaItem(it, sidecars[it.uri].orEmpty(), null) }
            }
        }.await()
        if (queueItems.isEmpty()) return // emptied while the entries were being built
        if (beforeCurrent.isNotEmpty()) {
            queueItems = beforeCurrent + queueItems
            player.addMediaItems(0, beforeMedia)
        }
        if (afterCurrent.isNotEmpty()) {
            queueItems = queueItems + afterCurrent
            player.addMediaItems(afterMedia)
        }
        followCurrentIndex()
        publishQueue()
        prefetchNeighbours()
    }

    override suspend fun setPlaybackSpeed(speed: Float) {
        val clampedSpeed = speed.coerceIn(0.1f, 4.0f)
        player.setPlaybackSpeed(clampedSpeed)
    }

    override suspend fun setPlayMode(mode: PlayMode) {
        val enteringShuffle = mode == PlayMode.SHUFFLE && playMode != PlayMode.SHUFFLE
        playMode = mode
        applyPlayModeToPlayer()
        if (enteringShuffle) (player as? ExoPlayer)?.shuffleRemainingAfterCurrent()
        publishQueue()
    }

    override suspend fun setPauseAtEndOfItems(enabled: Boolean) {
        pauseAtEndOfItems = enabled
        applyPauseAtEnd()
    }

    override suspend fun setStopAfterCurrentItem(enabled: Boolean) {
        stopAfterCurrentItem = enabled
        applyPauseAtEnd()
    }

    override suspend fun setVolume(volume: Float) {
        player.volume = volume.coerceIn(0f, 1f)
    }

    private fun applyAudioTrackSelection(index: Int?) {
        if (index == null) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .build()
        } else if (!player.overrideTrack(C.TRACK_TYPE_AUDIO, index)) {
            return
        }
        _trackSelection.value = _trackSelection.value.copy(selectedAudioTrackIndex = index)
    }

    override suspend fun selectAudioTrack(index: Int?) {
        applyAudioTrackSelection(index)
        val selection = _trackSelection.value
        if (index == null) {
            rememberLanguages(languages.copy(audio = null))
        } else if (selection.selectedAudioTrackIndex == index) {
            knownLanguage(selection.availableAudioTracks.firstOrNull { it.index == index }?.language)
                ?.let { rememberLanguages(languages.copy(audio = it)) }
        }
    }

    override suspend fun selectSubtitleTrack(index: Int?) {
        applySubtitleTrackSelection(index)
        val selection = _trackSelection.value
        if (index == null) {
            rememberLanguages(languages.copy(subtitles = null))
        } else if (selection.selectedSubtitleTrackIndex == index) {
            knownLanguage(selection.availableSubtitleTracks.firstOrNull { it.index == index }?.language)
                ?.let { rememberLanguages(languages.copy(subtitles = it)) }
        }
    }

    private fun applySubtitleTrackSelection(index: Int?) {
        if (index == null) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        } else if (!player.overrideTrack(C.TRACK_TYPE_TEXT, index)) {
            return
        }
        _trackSelection.value = _trackSelection.value.copy(
            selectedSubtitleTrackIndex = index,
            subtitlesEnabled = index != null
        )
    }

    override suspend fun setSubtitleDelay(delayMs: Long) {
        apturaTextRenderer?.subtitleDelayMs = delayMs
        _trackSelection.value = _trackSelection.value.copy(subtitleDelayMs = delayMs)
        updatePlaybackStats()
    }

    override suspend fun setAudioDelay(delayMs: Long) {
        audioDelayProcessor?.delayMs = delayMs
        _trackSelection.value = _trackSelection.value.copy(audioDelayMs = delayMs)
        updatePlaybackStats()
    }

    override suspend fun addExternalSubtitle(uri: String, mimeType: String, label: String) {
        addExternalSubtitles(
            listOf(
                DomainExternalSubtitle(
                    uri = uri,
                    mimeType = mimeType,
                    label = label,
                    isDefault = true
                )
            )
        )
    }

    /** Manual import: rebuilds the playing item with the extra subtitle(s) and resumes exactly where it was. */
    override suspend fun addExternalSubtitles(subtitles: List<DomainExternalSubtitle>) {
        if (subtitles.isEmpty()) return
        val currentItem = player.currentMediaItem ?: return
        val existingConfigs = currentItem.localConfiguration?.subtitleConfigurations ?: emptyList()
        val newUris = subtitles.map { it.uri.toUri() }.toSet()
        val hasNewDefault = subtitles.any { it.isDefault }

        val retainedConfigs = existingConfigs
            .filter { it.uri !in newUris }
            .map { config ->
                if (hasNewDefault && (config.selectionFlags and C.SELECTION_FLAG_DEFAULT) != 0) {
                    config.buildUpon().setSelectionFlags(config.selectionFlags and C.SELECTION_FLAG_DEFAULT.inv()).build()
                } else {
                    config
                }
            }

        registerExternalLabels(subtitles)
        val newConfigs = subtitles.map { it.toSubtitleConfiguration() }

        replaceCurrentItem(currentItem.withSubtitleConfigurations(retainedConfigs + newConfigs))
        enableSubtitlesFor(subtitles)
    }

    override suspend fun removeExternalSubtitles() {
        externalSubtitleLabels.clear()
        val currentItem = player.currentMediaItem ?: return
        replaceCurrentItem(currentItem.withSubtitleConfigurations(emptyList()))
    }

    override suspend fun removeExternalSubtitle(trackLabel: String) {
        externalSubtitleLabels.remove(trackLabel)
        val currentItem = player.currentMediaItem ?: return
        val existingConfigs = currentItem.localConfiguration?.subtitleConfigurations ?: emptyList()
        val remaining = existingConfigs.filterNot { it.label == trackLabel }
        replaceCurrentItem(currentItem.withSubtitleConfigurations(remaining))
    }

    /** Swaps the playing media item in place and restores position + play state (no global seek-mode side effects). */
    private fun replaceCurrentItem(updated: MediaItem) {
        val index = player.currentMediaItemIndex
        val position = player.currentPosition
        val playWhenReady = player.playWhenReady
        player.replaceMediaItem(index, updated)
        player.seekTo(index, position)
        player.playWhenReady = playWhenReady
    }

    private fun updateTracks(tracks: Tracks) {
        val audioTracks = tracks.toAudioTracks()
        val subtitleTracks = tracks.toSubtitleTracks(externalSubtitleLabels)
        val selectedSubtitle = subtitleTracks.lastOrNull { it.isSelected }
        _trackSelection.value = _trackSelection.value.copy(
            availableAudioTracks = audioTracks,
            availableSubtitleTracks = subtitleTracks,
            selectedAudioTrackIndex = audioTracks.lastOrNull { it.isSelected }?.index,
            selectedSubtitleTrackIndex = selectedSubtitle?.index,
            subtitlesEnabled = selectedSubtitle != null
        )
    }

    override suspend fun setDecoderStrategy(strategy: Int) {
        chosenDecoderStrategy = strategy
        useDecoder(strategy)
    }

    /** Switches the decoder in use, restarting the player only when it really changes. */
    private fun useDecoder(strategy: Int) {
        if (currentDecoderStrategy == strategy) return
        currentDecoderStrategy = strategy
        hasAttemptedSoftwareFallback = strategy == DecoderStrategy.SOFTWARE
        showDecoderInUse()

        if (player.currentMediaItem != null && player.playbackState != Player.STATE_IDLE) {
            val wasPlaying = player.playWhenReady
            // stop() keeps the playlist and position; prepare() re-creates the codecs with the new strategy.
            player.stop()
            player.prepare()
            player.playWhenReady = wasPlaying
        }
    }

    override suspend fun retryPlayback() {
        if (player.currentMediaItem == null) return
        stalledReason = null
        cancelStartWatch()
        restartPlayer()
        updatePlaybackState()
        updateStartWatch()
    }

    /** Frame stepping: pauses, seeks *exactly* one frame (using the real frame rate), then restores seek mode. */
    private var lastStepTargetMs: Double? = null

    override suspend fun stepFrame(forward: Boolean) {
        pausedAtItemEnd = false
        player.pause()
        val exo = player as? ExoPlayer
        val fps = statsTracker.videoFormat?.frameRate?.takeIf { it > 0f } ?: DEFAULT_FRAME_RATE
        val frameMs = 1000.0 / fps
        val position = player.currentPosition.coerceAtLeast(0L)
        // Continue from the previous *unrounded* target while stepping repeatedly: rounding every step to whole
        // milliseconds drifts and eventually repeats or skips frames.
        val base = lastStepTargetMs?.takeIf { abs(it - position) <= 2.0 } ?: position.toDouble()
        val rawDuration = player.duration
        val nextTarget = base + if (forward) frameMs else -frameMs
        val target = if (rawDuration == C.TIME_UNSET || rawDuration <= 0L) {
            nextTarget.coerceAtLeast(0.0)
        } else {
            nextTarget.coerceIn(0.0, rawDuration.toDouble())
        }
        lastStepTargetMs = target

        val previous = exo?.seekParameters
        exo?.setSeekParameters(SeekParameters.EXACT)
        player.seekTo(target.roundToLong())
        exo?.setSeekParameters(previous ?: SeekParameters.DEFAULT)
    }

    override suspend fun setVideoEnabled(enabled: Boolean) {
        val params = player.trackSelectionParameters
        player.trackSelectionParameters = params.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled)
            .build()
    }

    override suspend fun setSkipSilenceEnabled(enabled: Boolean) {
        (player as? ExoPlayer)?.skipSilenceEnabled = enabled
    }

    fun releaseNow() {
        sleepTimer.close()
        positionTickerJob?.cancel()
        positionTickerJob = null
        cancelStartWatch()
        scope.cancel()
        player.removeListener(playerListener)
        (player as? ExoPlayer)?.removeAnalyticsListener(analyticsListener)
        player.release()
        _playbackState.value = DomainPlaybackState.Idle
    }

    override suspend fun release() {
        releaseNow()
    }

    private companion object {
        const val DEFAULT_FRAME_RATE = 30f
        val UNOPENABLE_FILE_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        )
        val DECODER_ERRORS = setOf(
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
        )
        val CONTAINER_ERRORS = setOf(
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        )
        val AUDIO_TRACK_ERRORS = setOf(
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
        )
    }
}
