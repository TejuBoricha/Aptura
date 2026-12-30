@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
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
import org.aptura.player.core.media.MediaLanguageLabels
import org.aptura.player.domain.model.DomainExternalSubtitle
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.DomainPlaybackQueue
import org.aptura.player.domain.model.DomainPlaybackState
import org.aptura.player.domain.model.DomainTrackInfo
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
    initialDecoderStrategy: Int = 0,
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

    private val _isCompatibilityMode = MutableStateFlow(initialDecoderStrategy == 2)
    override val isCompatibilityMode: StateFlow<Boolean> = _isCompatibilityMode.asStateFlow()

    private val _compatibilityNotice = MutableStateFlow<String?>(
        if (initialDecoderStrategy == 2) AppText.get(R.string.player_playing_in_compatibility_mode_software_decoder) else null
    )
    override val compatibilityNotice: StateFlow<String?> = _compatibilityNotice.asStateFlow()

    private val _decoderStrategy = MutableStateFlow(initialDecoderStrategy)
    override val decoderStrategy: StateFlow<Int> = _decoderStrategy.asStateFlow()

    private var totalDroppedFrames = 0

    /** Frames rendered by video renderers that have since been disabled (a decoder change starts a new counter). */
    private var renderedVideoFrames = 0

    /** The enabled video renderer's live counters, and how much of them belongs to earlier items. */
    private var videoCounters: DecoderCounters? = null
    private var videoCountersBaseline = 0

    /** Frames rendered for the current item so far: finished renderers plus the live one. */
    private fun renderedFramesNow(): Int {
        val live = videoCounters?.let { counters ->
            counters.ensureUpdated()
            (counters.renderedOutputBufferCount - videoCountersBaseline).coerceAtLeast(0)
        } ?: 0
        return renderedVideoFrames + live
    }
    private var currentVideoDecoderName = "Auto"
    private var currentAudioDecoderName = "Auto"
    private var isVideoHardware = true
    private var currentVideoFormat: androidx.media3.common.Format? = null
    private var currentAudioFormat: androidx.media3.common.Format? = null

    private val _playbackStats = MutableStateFlow(PlaybackStatsInfo())
    override val playbackStats: StateFlow<PlaybackStatsInfo> = _playbackStats.asStateFlow()

    private val _failedCodecName = MutableStateFlow<String?>(
        if (initialDecoderStrategy == 2) AppText.get(R.string.player_hardware_decoder_manual_override) else null
    )
    override val failedCodecName: StateFlow<String?> = _failedCodecName.asStateFlow()

    private val _failureReason = MutableStateFlow<String?>(
        if (initialDecoderStrategy == 2) AppText.get(R.string.player_software_decoding_explicitly_enabled_via) else null
    )
    override val failureReason: StateFlow<String?> = _failureReason.asStateFlow()

    val audioSessionId: Int
        get() = (player as? androidx.media3.exoplayer.ExoPlayer)?.audioSessionId ?: 0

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
    private val queueItems = mutableListOf<DomainMediaItem>()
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
                    player.stop()
                    player.prepare()
                    player.play()
                    return
                }
            }

            val isDecoderFailure = !isAudioFailure && (
                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                )

            // Check if software fallback is viable before attempting:
            // Device platform must actually have a software decoder available for this mime type.
            val mimeType = currentVideoFormat?.sampleMimeType
            val hasSoftwareDecoder = if (!mimeType.isNullOrBlank()) {
                try {
                    androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
                        .getDecoderInfos(mimeType, false, false)
                        .any { it.softwareOnly || !it.hardwareAccelerated }
                } catch (_: Throwable) {
                    true
                }
            } else {
                true
            }

            // FR-PLAY-003: Controlled fallback bounded at most once per failure class
            // Only Auto recovers by itself: with Hardware chosen the person is told, and decides (audit FUNC-10).
            if (isDecoderFailure && !hasAttemptedSoftwareFallback && currentDecoderStrategy == 0 && hasSoftwareDecoder && player.currentMediaItem != null) {
                hasAttemptedSoftwareFallback = true
                currentDecoderStrategy = 2
                _decoderStrategy.value = 2
                _isCompatibilityMode.value = true
                _failedCodecName.value = currentVideoDecoderName.ifBlank { AppText.get(R.string.player_hardware_decoder) }
                _failureReason.value = AppText.get(R.string.player_hardware_decoder_initialization_or_capability, error.errorCodeName)
                _compatibilityNotice.value = AppText.get(R.string.player_playing_in_compatibility_mode_software_decoder)
                updatePlaybackStats()

                ApturaDiagnostics.logEvent(
                    code = EventCode.EV_010,
                    payload = mapOf(
                        "strategy" to "software_fallback",
                        "reason" to error.errorCodeName
                    )
                )

                // Keeps the playlist and the position; prepare() clears the error and re-selects decoders.
                player.stop()
                player.prepare()
                player.play()
                return
            }

            // Fallback unavailable or failed: clear any active compatibility notice so the HUD never claims
            // "Playing in compatibility mode" on top of a terminal Playback Error modal, and log EV_011 (spec/14 §4).
            _isCompatibilityMode.value = false
            _compatibilityNotice.value = null
            val isSoftwareAlreadyAttempted = hasAttemptedSoftwareFallback || currentDecoderStrategy == 2
            val taxonomy = ErrorTaxonomy.mapException(error, isSoftwareAlreadyAttempted)
            ApturaDiagnostics.logEvent(
                code = EventCode.EV_011,
                payload = mapOf(
                    "errorCode" to taxonomy.code,
                    "reason" to error.errorCodeName,
                    "stage" to when {
                        isDecoderFailure -> "decode"
                        error.errorCode in listOf(
                            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                        ) -> "prepare"
                        error.errorCode in listOf(
                            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
                            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
                        ) -> "audio"
                        error.errorCode == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK -> "render"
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

    internal val analyticsListener = object : AnalyticsListener {
        override fun onVideoEnabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
            videoCounters = decoderCounters
            videoCountersBaseline = 0
        }

        override fun onVideoDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
            // Keep what this renderer drew, so a decoder change in the middle of an item does not zero the count.
            renderedVideoFrames = renderedFramesNow()
            videoCounters = null
            videoCountersBaseline = 0
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            currentVideoDecoderName = decoderName
            val lower = decoderName.lowercase(java.util.Locale.ROOT)
            isVideoHardware = !lower.startsWith("c2.android.") &&
                !lower.startsWith("omx.google.") &&
                !lower.contains(".sw.") &&
                !lower.endsWith(".sw") &&
                !lower.contains("software") &&
                !lower.contains("ffmpeg")
            updatePlaybackStats()
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            currentAudioDecoderName = decoderName
            updatePlaybackStats()
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long
        ) {
            totalDroppedFrames += droppedFrames
            updatePlaybackStats()
        }

        override fun onVideoSizeChanged(
            eventTime: AnalyticsListener.EventTime,
            videoSize: androidx.media3.common.VideoSize
        ) {
            updatePlaybackStats()
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: androidx.media3.common.Format,
            decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
        ) {
            currentVideoFormat = format
            updatePlaybackStats()
        }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: androidx.media3.common.Format,
            decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
        ) {
            currentAudioFormat = format
            updatePlaybackStats()
        }
    }

    init {
        player.addListener(playerListener)
        (player as? ExoPlayer)?.addAnalyticsListener(analyticsListener)
        updatePlaybackState()
        updatePlaybackStats()
        val currentTracks = try { player.currentTracks } catch (_: Throwable) { null } ?: Tracks.EMPTY
        updateTracks(currentTracks)
    }

    private fun updatePlaybackState(calledFromTicker: Boolean = false) {
        stalledReason?.let { facts ->
            val taxonomy = ErrorTaxonomy.playbackNotStarted(
                PLAYBACK_START_TIMEOUT_MS / 1000,
                hasAttemptedSoftwareFallback || currentDecoderStrategy == 2,
                hardwareOnly = currentDecoderStrategy == 1
            )
            _playbackState.value = DomainPlaybackState.Error(
                errorCode = taxonomy.code,
                message = "${taxonomy.title}: ${taxonomy.whatHappened}",
                isRecoverable = taxonomy.isRecoverable,
                suggestedAction = taxonomy.suggestedActions.firstOrNull()
            )
            _failureReason.value = facts
            return
        }
        val error = player.playerError
        if (error != null) {
            val isSoftwareAlreadyAttempted = hasAttemptedSoftwareFallback || currentDecoderStrategy == 2
            val taxonomyError = ErrorTaxonomy.mapException(error, isSoftwareAlreadyAttempted)
            _playbackState.value = DomainPlaybackState.Error(
                errorCode = taxonomyError.code,
                message = "${taxonomyError.title}: ${taxonomyError.whatHappened}",
                isRecoverable = taxonomyError.isRecoverable,
                suggestedAction = taxonomyError.suggestedActions.firstOrNull()
            )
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

    fun updatePlaybackStats() {
        val exo = player as? ExoPlayer
        val videoFormat = exo?.videoFormat ?: currentVideoFormat
        val audioFormat = exo?.audioFormat ?: currentAudioFormat

        val size = try { player.videoSize } catch (_: Throwable) { null }
        val width = videoFormat?.width?.takeIf { it > 0 } ?: size?.width ?: 0
        val height = videoFormat?.height?.takeIf { it > 0 } ?: size?.height ?: 0
        val frameRate = if (videoFormat != null && videoFormat.frameRate > 0f) videoFormat.frameRate else 0f
        val videoBitrateKbps = if (videoFormat != null && videoFormat.bitrate > 0) videoFormat.bitrate / 1000 else 0

        val audioChannels = when (audioFormat?.channelCount) {
            1 -> AppText.get(R.string.player_mono_1_ch)
            2 -> AppText.get(R.string.player_stereo_2_ch)
            6 -> AppText.get(R.string.common_5_1_surround_6_ch)
            8 -> AppText.get(R.string.common_7_1_surround_8_ch)
            null -> AppText.get(R.string.common_unknown)
            else -> "${audioFormat.channelCount} ch"
        }
        val audioSampleRateHz = audioFormat?.sampleRate?.takeIf { it > 0 } ?: 0
        val audioBitrateKbps = if (audioFormat != null && audioFormat.bitrate > 0) audioFormat.bitrate / 1000 else 0

        val isDolbyVision = videoFormat?.sampleMimeType == androidx.media3.common.MimeTypes.VIDEO_DOLBY_VISION ||
            videoFormat?.codecs?.let { it.startsWith("dvhe") || it.startsWith("dvh1") || it.startsWith("dav1") } == true
        val hdrFormat = when {
            isDolbyVision -> "Dolby Vision"
            videoFormat?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10 (PQ)"
            videoFormat?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HDR (HLG)"
            else -> "SDR"
        }

        val decoderPath = when {
            currentDecoderStrategy == 2 -> AppText.get(R.string.player_software_override)
            !isVideoHardware -> AppText.get(R.string.player_software_fallback)
            currentDecoderStrategy == 1 -> AppText.get(R.string.player_hardware_forced)
            else -> AppText.get(R.string.player_auto_hardware)
        }

        val dropPct = dropPercentage(totalDroppedFrames, renderedFramesNow())

        _playbackStats.value = PlaybackStatsInfo(
            decoderPath = decoderPath,
            isHardwareAccelerated = isVideoHardware && currentDecoderStrategy != 2,
            videoDecoderName = currentVideoDecoderName,
            videoMimeType = videoFormat?.sampleMimeType.orEmpty(),
            videoCodec = videoFormat?.codecs ?: videoFormat?.sampleMimeType?.substringAfter('/') ?: "",
            videoResolution = if (width > 0 && height > 0) "${width}x${height}" else "",
            frameRate = frameRate,
            videoBitrateKbps = videoBitrateKbps,
            droppedFrames = totalDroppedFrames,
            dropPercentage = dropPct,
            audioDecoderName = currentAudioDecoderName,
            audioMimeType = audioFormat?.sampleMimeType.orEmpty(),
            audioCodec = audioFormat?.codecs ?: audioFormat?.sampleMimeType?.substringAfter('/') ?: "",
            audioChannels = audioChannels,
            audioSampleRateHz = audioSampleRateHz,
            audioBitrateKbps = audioBitrateKbps,
            audioDelayMs = _trackSelection.value.audioDelayMs,
            subtitleDelayMs = _trackSelection.value.subtitleDelayMs,
            hdrFormat = hdrFormat
        )
    }

    // ------------------------------------------------------------------------------------------------------
    // Queue
    // ------------------------------------------------------------------------------------------------------

    /** Pushes the player's real queue state (index, next/previous availability incl. shuffle order) to the domain. */
    private fun publishQueue() {
        val index = if (queueItems.isEmpty()) -1 else player.currentMediaItemIndex.coerceIn(0, queueItems.lastIndex)
        _playbackQueue.value = DomainPlaybackQueue(
            items = queueItems.toList(),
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
            .withSubtitleConfigurations(subtitles.map { sub ->
                MediaItem.SubtitleConfiguration.Builder(sub.uri.toUri())
                    .setMimeType(sub.mimeType)
                    .setLanguage(sub.language ?: "und")
                    .setLabel(sub.label)
                    .setSelectionFlags(if (sub.isDefault) C.SELECTION_FLAG_DEFAULT else 0)
                    .build()
            })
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
            startWatchdog?.cancel()
            startWatchdog = null
        } else if (startWatchdog?.isActive != true) {
            startWatchdog = scope.launch(mainDispatcher) {
                delay(PLAYBACK_START_TIMEOUT_MS)
                onStartTimeout()
            }
        }
    }

    private fun onStartTimeout() {
        val facts = describePlayerForStall()
        ApturaDiagnostics.logEvent(
            code = EventCode.EV_011,
            payload = mapOf("errorCode" to "PLAYBACK_STALLED", "stage" to "start", "reason" to facts)
        )
        // Only Auto tries the software decoder by itself. With Hardware chosen, a video that does not start is reported.
        val canTrySoftware = !hasAttemptedSoftwareFallback && currentDecoderStrategy == 0 && player.currentMediaItem != null
        if (canTrySoftware) {
            hasAttemptedSoftwareFallback = true
            currentDecoderStrategy = 2
            _decoderStrategy.value = 2
            _isCompatibilityMode.value = true
            _failedCodecName.value = currentVideoDecoderName.ifBlank { AppText.get(R.string.player_hardware_decoder) }
            _failureReason.value = AppText.get(R.string.player_playback_did_not_start_within_s, PLAYBACK_START_TIMEOUT_MS / 1000, facts)
            _compatibilityNotice.value = AppText.get(R.string.player_playing_in_compatibility_mode_software_decoder)
            updatePlaybackStats()
            // Keeps the playlist and the position; prepare() re-creates the codecs with the new strategy.
            player.stop()
            player.prepare()
            player.play()
            startWatchdog = null
            updateStartWatch()
        } else {
            startWatchdog = null
            stalledReason = facts
            _isCompatibilityMode.value = false
            _compatibilityNotice.value = null
            updatePlaybackState()
            updatePlaybackStats()
        }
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

    private suspend fun resolveSidecars(item: DomainMediaItem): List<DomainExternalSubtitle> {
        val resolver = sidecarResolver ?: return emptyList()
        return try {
            withContext(ioDispatcher) { resolver.resolve(item.uri) }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private suspend fun resolveArtwork(item: DomainMediaItem): ByteArray? {
        val provider = artworkProvider ?: return null
        return try {
            withContext(ioDispatcher) { provider(item.uri) }
        } catch (_: Throwable) {
            null
        }
    }

    /** @return null when there is nothing to read them with, or reading failed: the video then plays with the defaults. */
    private suspend fun loadItemSettings(item: DomainMediaItem): ItemStartSettings? {
        val load = itemSettings ?: return null
        return try {
            withContext(ioDispatcher) { load(item) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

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
        val params = try { player.trackSelectionParameters } catch (_: Throwable) { null } ?: return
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
        val params = try { player.trackSelectionParameters } catch (_: Throwable) { null } ?: return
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
        try { player.setPlaybackSpeed(1.0f) } catch (_: Throwable) {}
        _trackSelection.value = _trackSelection.value.copy(
            subtitleDelayMs = 0L,
            audioDelayMs = 0L,
            playbackSpeed = 1.0f
        )
        hasAttemptedSoftwareFallback = false
        hasAttemptedAudioTrackFallback = false
        totalDroppedFrames = 0
        renderedVideoFrames = 0
        videoCountersBaseline = videoCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount } ?: 0
        _decoderStrategy.value = currentDecoderStrategy
        _isCompatibilityMode.value = (currentDecoderStrategy == 2)
        _compatibilityNotice.value = if (currentDecoderStrategy == 2) AppText.get(R.string.player_playing_in_compatibility_mode_software_decoder) else null
        if (currentDecoderStrategy == 2) {
            _failedCodecName.value = AppText.get(R.string.player_hardware_decoder_manual_override)
            _failureReason.value = AppText.get(R.string.player_software_decoding_explicitly_selected_in)
        } else {
            _failedCodecName.value = null
            _failureReason.value = null
        }
        updatePlaybackStats()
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

    /**
     * ExoPlayer's default shuffle order is a random permutation in which the playing item can sit anywhere; "next"
     * then only reaches the items AFTER it in that permutation, silently skipping the rest. Make the playing item
     * the head of the order so that one pass visits every other video exactly once.
     */
    private fun shuffleRemainingAfterCurrent() {
        val exo = player as? ExoPlayer ?: return
        val count = exo.mediaItemCount
        if (count == 0) return
        val current = exo.currentMediaItemIndex.coerceIn(0, count - 1)
        val others = (0 until count).filter { it != current }.shuffled()
        exo.setShuffleOrder(DefaultShuffleOrder((listOf(current) + others).toIntArray(), System.nanoTime()))
    }

    override suspend fun playMediaItem(item: DomainMediaItem) {
        playQueue(listOf(item), 0)
    }

    override suspend fun playQueue(items: List<DomainMediaItem>, startIndex: Int) {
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
        queueItems.clear()
        queueItems.addAll(items)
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
        if (playMode == PlayMode.SHUFFLE) shuffleRemainingAfterCurrent()
        player.prepare()
        player.play()
        playRequestedAtNanos = requestedAt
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
        startWatchdog?.cancel()
        startWatchdog = null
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
        queueItems.add(item)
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
        queueItems.add(insertIndex, item)
        player.addMediaItem(insertIndex, buildMediaItem(item, sidecarsByUri[item.uri].orEmpty(), null))
        if (playMode == PlayMode.SHUFFLE) placeInShuffleOrderRightAfterCurrent(insertIndex)
        publishQueue()
        prefetchNeighbours()
    }

    /**
     * ExoPlayer puts a newly added item at a random place in the shuffle order, so "Play next" under shuffle played a
     * random video next (audit FUNC-10). Keep the order as it is, with the new item moved to right after the one
     * playing: the videos already played in this pass stay behind it, and the others follow, so the pass still
     * visits every video exactly once.
     */
    private fun placeInShuffleOrderRightAfterCurrent(newIndex: Int) {
        val exo = player as? ExoPlayer ?: return
        val timeline = exo.currentTimeline
        val count = timeline.windowCount
        val current = exo.currentMediaItemIndex
        if (count < 2 || newIndex !in 0 until count || current !in 0 until count) return

        // The order as it stands, read from its first video to its last.
        var first = current
        while (true) {
            val before = timeline.getPreviousWindowIndex(first, Player.REPEAT_MODE_OFF, /* shuffleModeEnabled = */ true)
            if (before == C.INDEX_UNSET) break
            first = before
        }
        val order = mutableListOf<Int>()
        var index = first
        while (index != C.INDEX_UNSET && order.size <= count) {
            order += index
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, /* shuffleModeEnabled = */ true)
        }
        if (order.size != count || order.toSet().size != count) return // not an order we understand: leave it as it is

        order.remove(newIndex)
        order.add(order.indexOf(current) + 1, newIndex)
        exo.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), System.nanoTime()))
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
        queueItems.removeAt(index)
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
        queueItems.add(toIndex, queueItems.removeAt(fromIndex))
        player.moveMediaItem(fromIndex, toIndex)
        followCurrentIndex()
        publishQueue()
    }

    override suspend fun closeQueue() {
        player.stop()
        player.clearMediaItems()
        queueItems.clear()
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
        queueItems.clear()
        queueItems.add(keep)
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
            queueItems.addAll(0, beforeCurrent)
            player.addMediaItems(0, beforeMedia)
        }
        if (afterCurrent.isNotEmpty()) {
            queueItems.addAll(afterCurrent)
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
        if (enteringShuffle) shuffleRemainingAfterCurrent()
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
        val params = try { player.trackSelectionParameters } catch (_: Throwable) { null }
        if (index == null) {
            params?.let {
                player.trackSelectionParameters = it
                    .buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                    .build()
            }
            _trackSelection.value = _trackSelection.value.copy(selectedAudioTrackIndex = null)
            return
        }

        val currentTracks = try { player.currentTracks } catch (_: Throwable) { null } ?: Tracks.EMPTY
        var audioCount = 0
        for (group in currentTracks.groups) {
            if (group.type == C.TRACK_TYPE_AUDIO) {
                for (i in 0 until group.length) {
                    if (audioCount == index) {
                        // A track with no decoder on this device would leave the video silent: refuse it.
                        if (!group.isTrackSupported(i, /* allowExceedsCapabilities = */ true)) return
                        params?.let {
                            player.trackSelectionParameters = it
                                .buildUpon()
                                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                                .build()
                        }
                        _trackSelection.value = _trackSelection.value.copy(selectedAudioTrackIndex = index)
                        return
                    }
                    audioCount++
                }
            }
        }
        // Fallback if currentTracks is empty or mock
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
        val params = try { player.trackSelectionParameters } catch (_: Throwable) { null }
        if (index == null) {
            params?.let {
                player.trackSelectionParameters = it
                    .buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
            _trackSelection.value = _trackSelection.value.copy(
                selectedSubtitleTrackIndex = null,
                subtitlesEnabled = false
            )
            return
        }

        val currentTracks = try { player.currentTracks } catch (_: Throwable) { null } ?: Tracks.EMPTY
        var subCount = 0
        for (group in currentTracks.groups) {
            if (group.type == C.TRACK_TYPE_TEXT) {
                for (i in 0 until group.length) {
                    if (subCount == index) {
                        if (!group.isTrackSupported(i, /* allowExceedsCapabilities = */ true)) return
                        params?.let {
                            player.trackSelectionParameters = it
                                .buildUpon()
                                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .build()
                        }
                        _trackSelection.value = _trackSelection.value.copy(
                            selectedSubtitleTrackIndex = index,
                            subtitlesEnabled = true
                        )
                        return
                    }
                    subCount++
                }
            }
        }
        // Fallback if currentTracks is empty or mock
        _trackSelection.value = _trackSelection.value.copy(
            selectedSubtitleTrackIndex = index,
            subtitlesEnabled = true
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

        val newConfigs = subtitles.map { sub ->
            externalSubtitleLabels.add(sub.label)
            MediaItem.SubtitleConfiguration.Builder(sub.uri.toUri())
                .setMimeType(sub.mimeType)
                .setLanguage(sub.language ?: "und")
                .setLabel(sub.label)
                .setSelectionFlags(if (sub.isDefault) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }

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
        val audioTracks = mutableListOf<DomainTrackInfo>()
        val subtitleTracks = mutableListOf<DomainTrackInfo>()
        var selectedAudioIndex: Int? = null
        var selectedSubtitleIndex: Int? = null

        var audioTrackCount = 0
        var subtitleTrackCount = 0

        for (group in tracks.groups) {
            val trackType = group.type
            for (i in 0 until group.length) {
                val isSelected = group.isTrackSelected(i)
                val format = group.getTrackFormat(i)
                val id = format.id ?: "${group.mediaTrackGroup.id}_$i"
                val language = format.language
                val resolvedLanguage = MediaLanguageLabels.displayName(language)

                val channelDesc = when (format.channelCount) {
                    1 -> AppText.get(R.string.player_mono)
                    2 -> AppText.get(R.string.player_stereo)
                    6 -> AppText.get(R.string.player_5_1_surround)
                    8 -> AppText.get(R.string.player_7_1_surround)
                    else -> null
                }

                val trackOrdinal = when (trackType) {
                    C.TRACK_TYPE_AUDIO -> audioTrackCount + 1
                    C.TRACK_TYPE_TEXT -> subtitleTrackCount + 1
                    else -> i + 1
                }

                val label = when {
                    !format.label.isNullOrBlank() && !format.label.equals("und", ignoreCase = true) -> format.label!!
                    resolvedLanguage != null -> if (channelDesc != null) "$resolvedLanguage ($channelDesc)" else resolvedLanguage
                    else -> if (channelDesc != null) AppText.get(R.string.player_track_2, trackOrdinal, channelDesc) else AppText.get(R.string.player_track, trackOrdinal)
                }

                when (trackType) {
                    C.TRACK_TYPE_AUDIO -> {
                        val index = audioTrackCount++
                        if (isSelected) {
                            selectedAudioIndex = index
                        }
                        audioTracks.add(
                            DomainTrackInfo(
                                id = id,
                                index = index,
                                label = label,
                                language = language,
                                isSelected = isSelected,
                                // Exceeding the device's capabilities still plays (ExoPlayer selects such tracks by
                                // default); "unsupported" means there is no decoder for it at all (audit FUNC-10).
                                isSupported = group.isTrackSupported(i, /* allowExceedsCapabilities = */ true),
                                mimeType = format.sampleMimeType
                            )
                        )
                    }
                    C.TRACK_TYPE_TEXT -> {
                        val index = subtitleTrackCount++
                        if (isSelected) {
                            selectedSubtitleIndex = index
                        }
                        val isExternal = externalSubtitleLabels.contains(label)
                        val rawSubtitleMime = format.sampleMimeType.orEmpty()
                        val effectiveSubtitleMime = if (
                            rawSubtitleMime.equals("application/x-media3-cues", ignoreCase = true) &&
                            !format.codecs.isNullOrBlank()
                        ) {
                            format.codecs
                        } else {
                            rawSubtitleMime.takeIf { it.isNotBlank() }
                        }
                        subtitleTracks.add(
                            DomainTrackInfo(
                                id = id,
                                index = index,
                                label = label,
                                language = language,
                                isSelected = isSelected,
                                isExternal = isExternal,
                                isSupported = group.isTrackSupported(i, /* allowExceedsCapabilities = */ true),
                                mimeType = effectiveSubtitleMime
                            )
                        )
                    }
                }
            }
        }

        _trackSelection.value = _trackSelection.value.copy(
            availableAudioTracks = audioTracks,
            availableSubtitleTracks = subtitleTracks,
            selectedAudioTrackIndex = selectedAudioIndex,
            selectedSubtitleTrackIndex = selectedSubtitleIndex,
            subtitlesEnabled = selectedSubtitleIndex != null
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
        _decoderStrategy.value = strategy
        hasAttemptedSoftwareFallback = (strategy == 2)
        _isCompatibilityMode.value = (strategy == 2)
        _compatibilityNotice.value = if (strategy == 2) AppText.get(R.string.player_playing_in_compatibility_mode_software_decoder) else null
        if (strategy == 2) {
            _failedCodecName.value = AppText.get(R.string.player_hardware_decoder_manual_override)
            _failureReason.value = AppText.get(R.string.player_software_decoding_explicitly_enabled_via)
        } else {
            _failedCodecName.value = null
            _failureReason.value = null
        }
        updatePlaybackStats()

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
        startWatchdog?.cancel()
        startWatchdog = null
        player.stop()
        player.prepare()
        player.play()
        updatePlaybackState()
        updateStartWatch()
    }

    /** Frame stepping: pauses, seeks *exactly* one frame (using the real frame rate), then restores seek mode. */
    private var lastStepTargetMs: Double? = null

    override suspend fun stepFrame(forward: Boolean) {
        pausedAtItemEnd = false
        player.pause()
        val exo = player as? ExoPlayer
        val fps = (exo?.videoFormat ?: currentVideoFormat)?.frameRate?.takeIf { it > 0f } ?: DEFAULT_FRAME_RATE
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
        val params = try { player.trackSelectionParameters } catch (_: Throwable) { null } ?: return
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
        startWatchdog?.cancel()
        startWatchdog = null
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
    }
}

/** Fewer frames than this (about a second of video) say nothing about a rate. */
internal const val MIN_FRAMES_FOR_DROP_RATE = 30

/**
 * Share of frames dropped, as a percentage, for the stats overlay (audit FUNC-10). The overlay turns the line into a
 * warning above 5%, so a rate from the first few frames (one drop in two would read 50%) is held back until there are
 * [MIN_FRAMES_FOR_DROP_RATE] frames to judge by; the count of dropped frames is shown regardless.
 */
internal fun dropPercentage(dropped: Int, rendered: Int): Float {
    val total = dropped + rendered
    if (total < MIN_FRAMES_FOR_DROP_RATE || dropped <= 0) return 0f
    val raw = dropped.toFloat() / total.toFloat() * 100f
    return kotlin.math.round(raw * 10f) / 10f
}
