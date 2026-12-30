package org.aptura.player.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.aptura.player.core.diagnostics.ApturaErrorHandler
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.DomainPlaybackQueue
import org.aptura.player.domain.model.DomainPlaybackState
import org.aptura.player.domain.model.SavedQueue
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.domain.repository.AudioEffectsStore
import org.aptura.player.domain.repository.MediaRepository
import org.aptura.player.domain.repository.PlaybackController
import org.aptura.player.domain.usecase.SleepTimerState
import org.aptura.player.data.playback.AudioEnhancementController
import org.aptura.player.domain.model.AbRepeatState
import org.aptura.player.domain.model.AudioEnhancementState
import org.aptura.player.domain.model.EqualizerPreset
import org.aptura.player.domain.model.PictureAdjustmentState
import org.aptura.player.core.media.SubtitleQuerySanitizer
import org.aptura.player.ui.library.MediaFormatters
import org.aptura.player.data.settings.ApturaSettings
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.aptura.player.domain.model.DomainExternalSubtitle
import org.aptura.player.domain.model.DetectedSidecarSubtitle
import org.aptura.player.domain.usecase.ItemStartSettings
import org.aptura.player.domain.usecase.PlaybackDefaults
import java.io.File

/**
 * ViewModel orchestrating player HUD state, transport controls, and progress persistence.
 * Follows Unidirectional Data Flow (UDF); it holds no Compose, Activity or View types.
 */
class PlayerViewModel(
    private val playbackController: PlaybackController,
    private val mediaRepository: MediaRepository,
    private val audioEnhancementController: AudioEnhancementController = AudioEnhancementController(),
    private val settingsRepository: ApturaSettingsRepository? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val audioEffectsStore: AudioEffectsStore? = settingsRepository,
    private val playbackSettingsFlow: Flow<ApturaSettings>? = settingsRepository?.settingsFlow,
    /** The default decoder from Settings (0 Auto, 1 Hardware, 2 Software). Videos without a choice of their own follow it. */
    private val defaultDecoderFlow: Flow<Int>? = settingsRepository?.settingsFlow?.map { it.defaultDecoderStrategy },
    /** The global default audio sync offset from Settings (ISSUE-012). Videos without a choice of their own follow it. */
    private val defaultAudioDelayFlow: Flow<Long>? = settingsRepository?.settingsFlow?.map { it.defaultAudioDelayMs },
    private val saveDefaultAudioDelay: (suspend (Long) -> Unit)? = settingsRepository?.let { repo ->
        { delayMs -> repo.updateDefaultAudioDelayMs(delayMs) }
    },
    private val savePlayMode: (suspend (PlayMode) -> Unit)? = settingsRepository?.let { repo ->
        { mode -> repo.updatePlayMode(mode) }
    },
    /** The contrast, color, rotation and mirror flip kept for a video, by its URI (launch audit ADD-05). */
    private val loadPicture: (suspend (String) -> PictureAdjustmentState)? = settingsRepository?.let { repo ->
        { uri -> repo.pictureAdjustment(uri) }
    },
    private val savePicture: (suspend (String, PictureAdjustmentState) -> Unit)? = settingsRepository?.let { repo ->
        { uri, picture -> repo.rememberPictureAdjustment(uri, picture) }
    },
    /** The queue as it was when the app was last playing (launch audit ADD-02). */
    private val loadSavedQueue: (suspend () -> SavedQueue?)? = null,
    /**
     * Whether this view model releases [audioEnhancementController] when it is cleared. `true` (the default) for one it
     * created itself. `false` when the controller is lent by [org.aptura.player.data.playback.PlayerManager], which
     * keeps the effects on the player's audio session for as long as the player lives: the sound goes on after the
     * screen is swiped away, so the effects must too (audit FUNC-05).
     */
    private val ownsAudioEnhancement: Boolean = true
) : ViewModel() {

    constructor(
        playbackController: PlaybackController,
        mediaRepository: MediaRepository,
        dispatcher: CoroutineDispatcher
    ) : this(
        playbackController = playbackController,
        mediaRepository = mediaRepository,
        audioEnhancementController = AudioEnhancementController(),
        settingsRepository = null,
        dispatcher = dispatcher
    )

    constructor(
        playbackController: PlaybackController,
        mediaRepository: MediaRepository,
        audioEnhancementController: AudioEnhancementController
    ) : this(
        playbackController = playbackController,
        mediaRepository = mediaRepository,
        audioEnhancementController = audioEnhancementController,
        settingsRepository = null,
        dispatcher = Dispatchers.Main
    )

    /** Q-02: uncaught coroutine failures become local diagnostics events instead of process crashes. */
    private val errorHandler = ApturaErrorHandler.create("player_vm")

    /**
     * Progress saves run here, not in `viewModelScope`: when the ViewModel is cleared Android cancels `viewModelScope`
     * BEFORE it calls `onCleared()`, so a save launched from there never ran and the last stretch of every session
     * was lost (audit P1-15). This scope outlives the ViewModel; each save is a single short database write.
     */
    private val persistScope = CoroutineScope(SupervisorJob() + dispatcher + errorHandler)

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    /**
     * High-frequency playback position stream (4 Hz ticks) separated from [uiState]
     * so position updates only re-draw the seek bar and elapsed time label instead of
     * recomposing the entire [PlayerScreen].
     */
    private val _positionState = MutableStateFlow(PlayerPositionState())
    val positionState: StateFlow<PlayerPositionState> = _positionState.asStateFlow()

    /**
     * Playback diagnostics stream isolated from [uiState] so dropped-frame rate ticks never recompose
     * the parent [PlayerScreen] host (audit PERF-4).
     */
    val playbackStats: StateFlow<org.aptura.player.domain.model.PlaybackStatsInfo> = playbackController.playbackStats

    private var autoHideJob: Job? = null

    /** Set while a screen reader is on: hiding the controls would leave it nothing to focus (audit A11Y-01). */
    private var keepControlsVisible = false

    /** The auto-hide delay, lengthened when the person set a longer "time to take action" in system settings. */
    private var autoHideDelayMs = AUTO_HIDE_DELAY_MS
    private var volumeFeedbackJob: Job? = null
    private var brightnessFeedbackJob: Job? = null
    private var seekFeedbackJob: Job? = null
    private var lockHintJob: Job? = null
    private var audioSyncJob: Job? = null
    private var subtitleSyncJob: Job? = null
    private var hasPendingAudioSync: Boolean = false
    private var hasPendingSubtitleSync: Boolean = false
    private var autoAdvanceJob: Job? = null
    private var bookmarksJob: Job? = null
    private var lastPersistedPositionMs: Long = 0L
    private var lastKnownPositionMs: Long = 0L

    /** URI whose saved per-video preferences were last applied (so they are applied once per item, not per emission). */
    private var lastAppliedPreferencesUri: String? = null
    private var autoAdvanceCountdownSeconds: Int = 10

    /** False while the current video can only be played from the start; a new video is assumed to seek until it is ready. */
    private var isSeekable = true

    /** Global defaults from Settings: used when a video has not overridden its own speed, aspect ratio, audio delay, or decoder. */
    private var defaultDecoderStrategy: Int = 0
    private var defaultPlaybackSpeed: Float = 1.0f
    private var defaultResizeMode: AspectRatioMode = AspectRatioMode.FIT
    private var defaultAudioDelayMs: Long = 0L

    /** Saved playback speed prior to a transient hold-for-2x gesture; null when not holding. */
    private var preHoldPlaybackSpeed: Float? = null

    private var lastSeekTimestampMs: Long = 0L
    private var accumulatedSeekDeltaMs: Long = 0L
    private var accumulatedTargetPosMs: Long? = null
    private var swipeSeekStartPosMs: Long = 0L

    companion object {
        const val AUTO_HIDE_DELAY_MS = 5000L // FR-CTRL-001, Media3 DEFAULT_SHOW_TIMEOUT_MS
        const val FEEDBACK_OVERLAY_DELAY_MS = 1200L
        const val SEEK_ACCUMULATION_THRESHOLD_MS = 800L
        const val CHECKPOINT_INTERVAL_MS = 5000L // TST-REST-01, spec/12A §3.3
        const val AUDIO_EFFECTS_SAVE_DEBOUNCE_MS = 400L

        /**
         * A/V sync is dragged in 50 ms steps. Applying every step edits the audio stream mid-drag (audible) and
         * writes the row on every frame, so the player is only told once the drag has been still for this long.
         */
        const val SYNC_APPLY_DEBOUNCE_MS = 200L
        const val PICTURE_SAVE_DELAY_MS = 400L
    }

    init {
        observePlaybackState()
        observePlaybackQueue()
        observeTrackSelection()
        observeAudioEnhancements()
        observeCompatibilityMode()
        observeAutoPairedSubtitles()
        observeSkippedItems()
        observePlaybackSettings()
        observeAudioSession()
        restoreAndPersistAudioEffects()
        observeDefaultDecoder()
        observeDefaultAudioDelay()
        observeSleepTimer()
    }

    /** The playback controller owns the sleep timer (it outlives this screen); the UI state is a copy of it. */
    private val sleepTimer get() = playbackController.sleepTimer

    private fun observeSleepTimer() {
        viewModelScope.launch(dispatcher + errorHandler) {
            sleepTimer.state.collect { showSleepTimer(it) }
        }
    }

    /**
     * A player that applies each video's settings read the defaults itself. The first value a new screen loads is then no
     * news, and sending it could replace the playing video's own choice before the screen knows about that choice.
     */
    private val sendsFirstDefaults get() = !playbackController.appliesItemSettings

    private fun observeDefaultAudioDelay() {
        val flow = defaultAudioDelayFlow ?: return
        viewModelScope.launch(dispatcher + errorHandler) {
            var send = sendsFirstDefaults
            flow.distinctUntilChanged().collect { defaultDelay ->
                defaultAudioDelayMs = defaultDelay
                if (!_uiState.value.audioDelayOverridden) {
                    _uiState.update { it.copy(audioDelayMs = defaultDelay) }
                    if (send) playbackController.setAudioDelay(defaultDelay)
                }
                send = true
            }
        }
    }

    /**
     * Copies the timer's state into the UI state. Called by the collector for the changes the timer makes by itself
     * (it fired, the video it waited for ended) and right after each command, so the screen never lags a tap.
     */
    private fun showSleepTimer(timer: SleepTimerState = sleepTimer.state.value) {
        val expiredNow = timer == SleepTimerState.Expired && !_uiState.value.sleepTimerExpired
        _uiState.update {
            it.copy(
                sleepTimerEndsAtElapsedRealtime = (timer as? SleepTimerState.Counting)?.endsAtElapsedRealtime,
                sleepTimerTotalMs = (timer as? SleepTimerState.Counting)?.totalMs ?: 0L,
                sleepTimerExpired = timer == SleepTimerState.Expired,
                sleepAtEndOfVideo = timer == SleepTimerState.AtEndOfItem
            )
        }
        if (expiredNow) persistCurrentPosition()
    }

    private fun observeDefaultDecoder() {
        val flow = defaultDecoderFlow ?: return
        viewModelScope.launch(dispatcher + errorHandler) {
            var send = sendsFirstDefaults
            flow.distinctUntilChanged().collect { default ->
                defaultDecoderStrategy = default
                // A new default applies to what is playing only if that video has no choice of its own.
                if (!_uiState.value.decoderOverridden) {
                    _uiState.update { it.copy(decoderStrategy = default) }
                    if (send) playbackController.setDecoderStrategy(default)
                }
                send = true
            }
        }
    }

    /** Effects belong to the player's audio session; follow it instead of binding once and hoping it never changes. */
    private fun observeAudioSession() {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.audioSessionIds.collect { sessionId ->
                audioEnhancementController.attachToSession(sessionId)
            }
        }
    }

    /** A restored backup wrote new effects: take them over, or this view model would save its own over them later. */
    fun reloadAudioEffects() {
        val store = audioEffectsStore ?: return
        viewModelScope.launch(dispatcher + errorHandler) { audioEnhancementController.restore(store.load()) }
    }

    /** Equalizer / bass / virtualizer / loudness survive restarts: load them first, then save every later change. */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun restoreAndPersistAudioEffects() {
        val store = audioEffectsStore ?: return
        viewModelScope.launch(dispatcher + errorHandler) {
            audioEnhancementController.restore(store.load())
            audioEnhancementController.state
                .map { audioEnhancementController.snapshot() }
                .distinctUntilChanged()
                .drop(1) // the first value is what was just restored
                .debounce(AUDIO_EFFECTS_SAVE_DEBOUNCE_MS)
                .collect { store.save(it) }
        }
    }

    private fun observeSkippedItems() {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.skippedItems.collect { title ->
                setAutoPairedSubtitleToast("Skipped \"$title\": file unavailable")
            }
        }
    }

    private fun observeAutoPairedSubtitles() {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.autoPairedSubtitles.collect { label ->
                setAutoPairedSubtitleToast("Auto-paired: $label")
            }
        }
    }

    /** Playback-affecting settings: double-tap seek step, default speed/aspect ratio, and the Up Next countdown (0 = advance immediately). */
    private fun observePlaybackSettings() {
        val flow = playbackSettingsFlow ?: return
        viewModelScope.launch(dispatcher + errorHandler) {
            var appliedSkipSilence: Boolean? = null
            var sendSpeed = sendsFirstDefaults
            flow.collect { settings ->
                val prevDefaultSpeed = defaultPlaybackSpeed
                defaultPlaybackSpeed = settings.defaultPlaybackSpeed
                defaultResizeMode = AspectRatioMode.entries.getOrElse(settings.defaultResizeMode) { AspectRatioMode.FIT }
                autoAdvanceCountdownSeconds = settings.autoAdvanceCountdownSeconds
                _uiState.update {
                    it.copy(
                        seekStepMs = settings.seekDeltaSeconds * 1000L,
                        autoAdvanceTotalSeconds = if (settings.autoAdvanceCountdownSeconds > 0) settings.autoAdvanceCountdownSeconds else 0,
                        resizeMode = if (!it.resizeModeOverridden) defaultResizeMode else it.resizeMode,
                        playbackSpeed = if (!it.speedOverridden) defaultPlaybackSpeed else it.playbackSpeed,
                        subtitleFontSizeSp = settings.subtitleFontSizeSp,
                        subtitleTextColorHex = settings.subtitleTextColorHex,
                        subtitleBackgroundEnabled = settings.subtitleBackgroundEnabled,
                        subtitleBackgroundOpacityPercent = settings.subtitleBackgroundOpacityPercent,
                        subtitleBottomOffsetPercent = settings.subtitleBottomOffsetPercent,
                        subtitleUseSystemStyle = settings.subtitleUseSystemStyle,
                        subtitleEncoding = settings.subtitleEncoding,
                        swapSwipeGestures = settings.swapSwipeGestures,
                        volumeGestureEnabled = settings.volumeGestureEnabled,
                        brightnessGestureEnabled = settings.brightnessGestureEnabled,
                        swipeToSeekEnabled = settings.swipeToSeekEnabled,
                        doubleTapToSeekEnabled = settings.doubleTapToSeekEnabled,
                        holdFor2xSpeedEnabled = settings.holdFor2xSpeedEnabled,
                        holdToUnlockEnabled = settings.holdToUnlockEnabled,
                        matchVideoOrientation = settings.matchVideoOrientation,
                        skipSilenceEnabled = settings.skipSilenceEnabled
                    )
                }
                if (sendSpeed && !_uiState.value.speedOverridden && prevDefaultSpeed != defaultPlaybackSpeed) {
                    playbackController.setPlaybackSpeed(defaultPlaybackSpeed)
                }
                sendSpeed = true
                if (appliedSkipSilence != settings.skipSilenceEnabled) {
                    appliedSkipSilence = settings.skipSilenceEnabled
                    playbackController.setSkipSilenceEnabled(settings.skipSilenceEnabled)
                }
                playbackController.setPauseAtEndOfItems(settings.autoAdvanceCountdownSeconds != 0)
            }
        }
    }

    private fun observeCompatibilityMode() {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.isCompatibilityMode.collect { isCompat ->
                _uiState.update { it.copy(isCompatibilityMode = isCompat) }
            }
        }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.compatibilityNotice.collect { notice ->
                _uiState.update { it.copy(compatibilityNotice = notice) }
            }
        }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.decoderStrategy.collect { strategy ->
                _uiState.update { it.copy(decoderStrategy = strategy) }
            }
        }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.failedCodecName.collect { codec ->
                _uiState.update { it.copy(failedCodecName = codec) }
            }
        }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.failureReason.collect { reason ->
                _uiState.update { it.copy(failureReason = reason) }
            }
        }
    }

    private fun observeAudioEnhancements() {
        viewModelScope.launch(dispatcher + errorHandler) {
            audioEnhancementController.state.collect { enhancementState ->
                _uiState.update { it.copy(audioEnhancement = enhancementState) }
            }
        }
    }

    private fun observePlaybackState() {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.playbackState.collect { state ->
                // The Up Next countdown belongs to the player being parked at the end of a video, which the controller
                // reports as Ended for as long as it stays parked. Any other state means something else moved it on
                // (a headset's Next button, the notification, another app), and the countdown would then skip the video
                // the person just chose (audit FUNC-06).
                if (state !is DomainPlaybackState.Ended && autoAdvanceJob?.isActive == true) cancelAutoAdvance()
                when (state) {
                    is DomainPlaybackState.Idle -> {
                        _uiState.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = false,
                                isEnded = false
                            )
                        }
                    }
                    is DomainPlaybackState.Buffering -> {
                        lastKnownPositionMs = state.positionMs
                        _positionState.value = _positionState.value.copy(currentPositionMs = state.positionMs)
                        val cur = _uiState.value
                        if (!cur.isBuffering || cur.isPlaying || cur.isEnded || cur.errorMessage != null) {
                            _uiState.update {
                                it.copy(
                                    isBuffering = true,
                                    isPlaying = false,
                                    isEnded = false,
                                    errorMessage = null
                                )
                            }
                        }
                    }
                    is DomainPlaybackState.Ready -> {
                        val cur = _uiState.value
                        val wasPlaying = cur.isPlaying
                        val startedPlaying = state.isPlaying && !wasPlaying
                        lastKnownPositionMs = state.positionMs

                        // Update fast position stream without touching _uiState (eliminates 4 Hz PlayerScreen recomposition).
                        if (_positionState.value.currentPositionMs != state.positionMs ||
                            _positionState.value.bufferedPositionMs != state.bufferedPositionMs
                        ) {
                            _positionState.value = PlayerPositionState(
                                currentPositionMs = state.positionMs,
                                bufferedPositionMs = state.bufferedPositionMs
                            )
                        }

                        isSeekable = state.isSeekable

                        val shouldUpdateUi = cur.isBuffering ||
                            cur.isEnded ||
                            cur.isPlaying != state.isPlaying ||
                            state.durationMs != cur.durationMs ||
                            state.playbackSpeed != cur.playbackSpeed ||
                            cur.errorMessage != null

                        if (shouldUpdateUi) {
                            _uiState.update {
                                it.copy(
                                    isBuffering = false,
                                    isPlaying = state.isPlaying,
                                    isEnded = false,
                                    durationMs = state.durationMs,
                                    playbackSpeed = state.playbackSpeed,
                                    errorMessage = null
                                )
                            }
                        }
                        if (state.isPlaying && sleepTimer.state.value == SleepTimerState.Expired) {
                            // Resuming after a fired sleep timer dismisses the "+5 min" offer: the user chose to stay up.
                            sleepTimer.dismissOffer()
                            showSleepTimer()
                        }
                        if (wasPlaying && !state.isPlaying) {
                            // Paused by the notification, a headset, the sleep timer...: nothing else will save this.
                            lastPersistedPositionMs = state.positionMs
                            persistCurrentPosition(state.positionMs)
                        }
                        val ab = _uiState.value.abRepeat
                        if (ab.isLooping && ab.pointA != null && ab.pointB != null &&
                            state.isPlaying && !_uiState.value.isScrubbing &&
                            state.positionMs >= ab.pointB
                        ) {
                            playbackController.seekTo(ab.pointA)
                        }
                        if (state.isPlaying) {
                            if (Math.abs(state.positionMs - lastPersistedPositionMs) >= CHECKPOINT_INTERVAL_MS) {
                                lastPersistedPositionMs = state.positionMs
                                persistCurrentPosition(state.positionMs)
                            }
                            // Only (re)arm the 5 s timer when playback *starts*. The controller emits a new Ready
                            // state every 250 ms; rearming here on every tick would cancel the timer forever.
                            // Every user interaction re-arms it explicitly (tap, seek, sheet close, ...).
                            if (startedPlaying && _uiState.value.isControlsVisible) {
                                scheduleAutoHide()
                            }
                        }
                    }
                    is DomainPlaybackState.Ended -> {
                        val ab = _uiState.value.abRepeat
                        if (ab.isLooping && ab.pointA != null && ab.pointB != null) {
                            playbackController.seekTo(ab.pointA)
                            playbackController.play()
                            return@collect
                        }
                        lastKnownPositionMs = state.durationMs
                        _positionState.value = _positionState.value.copy(currentPositionMs = state.durationMs)
                        _uiState.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = false,
                                isEnded = true,
                                currentPositionMs = state.durationMs,
                                durationMs = state.durationMs,
                                isControlsVisible = true, // Always show controls on playback end
                                activeSheet = null
                            )
                        }
                        val currentUri = _uiState.value.videoUri
                        if (currentUri.isNotBlank()) {
                            mediaRepository.savePlaybackPosition(
                                uri = currentUri,
                                positionMs = state.durationMs,
                                isCompleted = true
                            )
                        }
                        // The sleep timer's "end of this video" stops here: no countdown to the next one. Both states
                        // count, because the timer may see this end before or after we do; it disarms itself (it has
                        // to, with no screen left after the task is swiped away).
                        val timer = sleepTimer.state.value
                        val stoppedBySleepTimer =
                            timer == SleepTimerState.AtEndOfItem || timer == SleepTimerState.StoppedAtEndOfItem
                        if (!stoppedBySleepTimer) handleAutoAdvanceOnEnded()
                    }
                    is DomainPlaybackState.Error -> {
                        _uiState.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = false,
                                errorMessage = state.message,
                                errorCode = state.errorCode,
                                errorTaxonomyCode = state.errorCode,
                                canSwitchToSoftware = state.errorCode in listOf("DECODER_FAILURE", "UNSUPPORTED_PROFILE", "UNKNOWN"),
                                isRecoverableError = state.isRecoverable,
                                isControlsVisible = true, // Lock controls open during error
                                activeSheet = null
                            )
                        }
                    }
                }
            }
        }
    }

    private fun observePlaybackQueue() {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.playbackQueue.collect { queue ->
                val currentItem = queue.currentItem
                val sanitized = currentItem?.let { SubtitleQuerySanitizer.sanitize(it.title) }
                if (currentItem != null && currentItem.uri != _uiState.value.videoUri) {
                    // A countdown still running was for the video just left. Whoever changed the video (a headset's
                    // Next, a queue jump from elsewhere), it must not go on to skip this one (audit FUNC-06).
                    if (autoAdvanceJob?.isActive == true) cancelAutoAdvance()
                    // Leaving a video: keep where it stopped BEFORE the state below switches to the next one, so its
                    // position is neither lost nor filed under the new video.
                    persistCurrentPosition()
                    lastPersistedPositionMs = 0L
                    lastKnownPositionMs = 0L
                    isSeekable = true
                    _positionState.value = PlayerPositionState()
                }
                _uiState.update {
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
                    observeBookmarks(currentItem.uri)
                    loadChapters(currentItem.uri)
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
                            applyItemPreferences(saved, resume = false, adoptOnly = true)
                        } else {
                            // Auto-advance, Next/Previous and queue jumps arrive here: restore that video's own settings.
                            // From the row as it is now: the queue's copy dates from when the queue was built, so going
                            // Next and then Previous used to return to the position of that old copy (audit FUNC-08).
                            val saved = mediaRepository.getVideoByUri(currentItem.uri) ?: currentItem
                            applyItemPreferences(saved, resume = true)
                        }
                    }
                }
            }
        }
    }

    /**
     * Restores a video's saved preferences (aspect, speed, A/V delays, decoder) and, when [resume] is set,
     * its saved position with a 2 s pre-roll. Also clears state that must not leak between videos (A-B loop).
     *
     * With [adoptOnly] the settings are only shown by this screen: the player already has them (it is playing on from an
     * earlier screen), so nothing is sent to it and it is not moved. The same goes for a player that gives each video
     * its settings itself ([PlaybackController.appliesItemSettings]).
     */
    private suspend fun applyItemPreferences(item: DomainMediaItem, resume: Boolean, adoptOnly: Boolean = false) {
        preHoldPlaybackSpeed = null
        // A debounced edit from the video we just left must not land on this one.
        audioSyncJob?.cancel()
        subtitleSyncJob?.cancel()
        val isResizeOverridden = item.resizeModeOverridden || item.resizeMode != "FIT"
        val restoredResizeMode = if (!isResizeOverridden) {
            defaultResizeMode
        } else {
            try {
                AspectRatioMode.valueOf(item.resizeMode)
            } catch (_: Throwable) {
                defaultResizeMode
            }
        }
        val start = ItemStartSettings.of(
            item,
            PlaybackDefaults(defaultPlaybackSpeed, defaultDecoderStrategy, defaultAudioDelayMs)
        )
        // The offer belongs to the video that was playing when the timer fired.
        sleepTimer.dismissOffer()
        showSleepTimer()
        val picture = loadPicture?.invoke(item.uri) ?: PictureAdjustmentState()
        _uiState.update {
            it.copy(
                // Night mode is about the room, not the video, so it stays as it is.
                pictureAdjustment = picture.copy(
                    isNightModeEnabled = it.pictureAdjustment.isNightModeEnabled,
                    nightModeWarmth = it.pictureAdjustment.nightModeWarmth
                ),
                resizeMode = restoredResizeMode,
                resizeModeOverridden = isResizeOverridden,
                playbackSpeed = start.speed,
                speedOverridden = start.speedIsOwn,
                decoderStrategy = start.decoderStrategy,
                decoderOverridden = start.decoderIsOwn,
                audioDelayMs = start.audioDelayMs,
                audioDelayOverridden = start.audioDelayIsOwn,
                subtitleDelayMs = start.subtitleDelayMs,
                abRepeat = AbRepeatState(),
                isEnded = false
            )
        }
        if (adoptOnly || playbackController.appliesItemSettings) return
        playbackController.setDecoderStrategy(start.decoderStrategy)
        playbackController.setPlaybackSpeed(start.speed)
        playbackController.setAudioDelay(start.audioDelayMs)
        playbackController.setSubtitleDelay(start.subtitleDelayMs)
        if (resume) {
            start.startPositionMs?.let { playbackController.seekTo(it) }
        }
    }

    private fun observeTrackSelection() {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.trackSelection.collect { selection ->
                _uiState.update {
                    it.copy(
                        playbackSpeed = selection.playbackSpeed,
                        audioTracks = selection.availableAudioTracks.map { track ->
                            TrackInfo(
                                id = track.id,
                                index = track.index,
                                label = track.label,
                                language = track.language,
                                isSelected = track.isSelected,
                                isSupported = track.isSupported,
                                mimeType = track.mimeType
                            )
                        },
                        subtitleTracks = selection.availableSubtitleTracks.map { track ->
                            TrackInfo(
                                id = track.id,
                                index = track.index,
                                label = track.label,
                                language = track.language,
                                isSelected = track.isSelected,
                                isExternal = track.isExternal,
                                isSupported = track.isSupported,
                                mimeType = track.mimeType
                            )
                        },
                        selectedAudioTrackIndex = selection.selectedAudioTrackIndex,
                        selectedSubtitleTrackIndex = selection.selectedSubtitleTrackIndex
                        // The A/V delays are deliberately not copied back: the ViewModel owns them, and the player
                        // only hears about a drag after the debounce. Reading the old value back here would snap
                        // the label back mid-drag whenever the controller emitted for any other reason.
                    )
                }
            }
        }
    }

    fun playQueue(items: List<DomainMediaItem>, startIndex: Int = 0, audioOnly: Boolean = false) {
        autoAdvanceJob?.cancel()
        val targetItem = if (items.isNotEmpty()) items[startIndex.coerceIn(0, items.size - 1)] else null
        if (targetItem != null && _uiState.value.videoUri != targetItem.uri) {
            persistCurrentPosition()
            lastPersistedPositionMs = 0L
        }
        _uiState.update {
            it.copy(
                videoUri = targetItem?.uri ?: it.videoUri,
                isAudioOnly = audioOnly,
                autoAdvanceCountdownSeconds = null,
                nextItemTitle = null
            )
        }
        viewModelScope.launch(dispatcher + errorHandler) {
            startQueue(items, startIndex, audioOnly)
        }
    }

    /** Turns audio-only mode on/off: stops decoding/rendering video (saves battery) while audio keeps playing. */
    fun setAudioOnly(enabled: Boolean) {
        _uiState.update { it.copy(isAudioOnly = enabled, isControlsVisible = true) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setVideoEnabled(!enabled)
        }
        if (enabled) autoHideJob?.cancel() else scheduleAutoHide()
    }

    /** Enables or disables Skip Silence on the active playback engine and persists the preference (FEAT-14). */
    fun setSkipSilenceEnabled(enabled: Boolean) {
        _uiState.update { it.copy(skipSilenceEnabled = enabled) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setSkipSilenceEnabled(enabled)
            settingsRepository?.updateSkipSilenceEnabled(enabled)
        }
    }

    private suspend fun startQueue(items: List<DomainMediaItem>, startIndex: Int, audioOnly: Boolean = false) {
        if (items.isEmpty()) return
        val clampedIndex = startIndex.coerceIn(0, items.size - 1)
        val currentItem = items[clampedIndex]
        val sanitized = SubtitleQuerySanitizer.sanitize(currentItem.title)

        if (_uiState.value.videoUri != currentItem.uri) {
            persistCurrentPosition() // the video being replaced keeps where it stopped
            lastPersistedPositionMs = 0L
            lastKnownPositionMs = 0L
            isSeekable = true
        }
        _uiState.update {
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
        _uiState.update { it.copy(isAudioOnly = audioOnly) }
        playbackController.setVideoEnabled(!audioOnly)
        playbackController.playQueue(items, clampedIndex)
        val freshItem = mediaRepository.getVideoByUri(currentItem.uri) ?: currentItem
        applyItemPreferences(freshItem, resume = true)
        observeBookmarks(currentItem.uri)
        loadChapters(currentItem.uri)
        scheduleAutoHide()
    }

    fun skipToNext() {
        autoAdvanceJob?.cancel()
        _uiState.update { it.copy(autoAdvanceCountdownSeconds = null, nextItemTitle = null) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.skipToNext()
            scheduleAutoHide()
        }
    }

    fun skipToPrevious() {
        autoAdvanceJob?.cancel()
        _uiState.update { it.copy(autoAdvanceCountdownSeconds = null, nextItemTitle = null) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.skipToPrevious()
            scheduleAutoHide()
        }
    }

    private fun handleAutoAdvanceOnEnded() {
        autoAdvanceJob?.cancel()
        if (autoAdvanceCountdownSeconds < 0) {
            // Auto-advance disabled ("Off")
            return
        }
        val queue = playbackController.playbackQueue.value
        if (queue.hasNext) {
            if (autoAdvanceCountdownSeconds == 0) {
                // Instant auto-advance: skip immediately
                skipToNext()
                return
            }
            val nextIndex = queue.nextIndex ?: when (queue.playMode) {
                PlayMode.REPEAT_ALL -> (queue.currentIndex + 1) % queue.items.size
                else -> queue.currentIndex + 1
            }
            val nextItem = if (nextIndex in queue.items.indices) queue.items[nextIndex] else null
            val nextTitle = nextItem?.title?.let { MediaFormatters.cleanTitle(it) } ?: "Next Video"
            val nextDuration = nextItem?.durationMs
            val nextUri = nextItem?.uri

            autoAdvanceJob = viewModelScope.launch(dispatcher + errorHandler) {
                val totalSeconds = autoAdvanceCountdownSeconds
                for (s in totalSeconds downTo 1) {
                    _uiState.update {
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
                _uiState.update {
                    it.copy(
                        autoAdvanceCountdownSeconds = null,
                        nextItemTitle = null,
                        nextItemDurationMs = null,
                        nextItemUri = null
                    )
                }
                skipToNext()
            }
        }
    }

    fun cancelAutoAdvance() {
        autoAdvanceJob?.cancel()
        _uiState.update {
            it.copy(
                autoAdvanceCountdownSeconds = null,
                nextItemTitle = null,
                nextItemDurationMs = null,
                nextItemUri = null
            )
        }
    }

    fun playNextImmediately() {
        autoAdvanceJob?.cancel()
        _uiState.update {
            it.copy(
                autoAdvanceCountdownSeconds = null,
                nextItemTitle = null,
                nextItemDurationMs = null,
                nextItemUri = null
            )
        }
        skipToNext()
    }

    fun replayCurrentItem() {
        autoAdvanceJob?.cancel()
        _uiState.update {
            it.copy(
                autoAdvanceCountdownSeconds = null,
                nextItemTitle = null,
                nextItemDurationMs = null,
                nextItemUri = null,
                isEnded = false
            )
        }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.seekTo(0L)
            playbackController.play()
            scheduleAutoHide()
        }
    }

    fun setSheet(sheet: PlayerSheet?) {
        _uiState.update { it.copy(activeSheet = sheet) }
        if (sheet != null) autoHideJob?.cancel() else scheduleAutoHide()
    }

    fun closeAllSheets() {
        setSheet(null)
    }

    fun showQueueSheet(visible: Boolean) {
        setSheet(if (visible) PlayerSheet.Queue else null)
    }

    fun setPlayMode(mode: PlayMode) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setPlayMode(mode)
            _uiState.update { it.copy(playMode = mode) }
            savePlayMode?.invoke(mode)
            scheduleAutoHide()
        }
    }

    fun jumpToQueueItem(index: Int) {
        autoAdvanceJob?.cancel()
        _uiState.update {
            it.copy(
                autoAdvanceCountdownSeconds = null,
                nextItemTitle = null,
                nextItemDurationMs = null,
                nextItemUri = null,
                activeSheet = if (it.activeSheet == PlayerSheet.Queue) null else it.activeSheet
            )
        }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.playQueueItem(index)
            scheduleAutoHide()
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.moveQueueItem(fromIndex, toIndex)
        }
    }

    fun removeFromQueue(index: Int) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.removeFromQueue(index)
        }
    }

    private var lastClearedQueue: Pair<List<DomainMediaItem>, List<DomainMediaItem>>? = null

    fun clearQueue() {
        val queue = playbackController.playbackQueue.value
        if (queue.items.size > 1 && queue.currentIndex in queue.items.indices) {
            val before = queue.items.subList(0, queue.currentIndex).toList()
            val after = queue.items.subList(queue.currentIndex + 1, queue.items.size).toList()
            lastClearedQueue = before to after
        }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.clearQueue()
        }
    }

    fun undoClearQueue() {
        val cleared = lastClearedQueue ?: return
        lastClearedQueue = null
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.restoreClearedQueue(cleared.first, cleared.second)
        }
    }

    fun addToQueue(item: DomainMediaItem) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.addToQueue(item)
        }
    }

    fun playNext(item: DomainMediaItem) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.playNext(item)
        }
    }

    fun loadAndPlay(videoUri: String) {
        viewModelScope.launch(dispatcher + errorHandler) {
            val item = mediaRepository.getVideoByUri(videoUri)
            val domainItem = item ?: DomainMediaItem(
                uri = videoUri,
                title = MediaFormatters.cleanTitle(extractTitleFromUri(videoUri)),
                durationMs = 0L,
                sizeBytes = 0L,
                mimeType = "video/*"
            )
            startQueue(listOf(domainItem), 0)
        }
    }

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
     * from the saved back stack into an empty ViewModel.
     */
    fun openRouteVideo(videoUri: String) {
        if (_uiState.value.videoUri.isNotEmpty()) return
        // A player that already has a video is not this screen's to replace, even when this view model has not read it
        // yet: a screen opened from the notification after the task was swiped away starts empty, one step behind a
        // player that is playing on (audit FUNC-05).
        if (playbackController.playbackQueue.value.currentItem != null) return
        if (loadSavedQueue == null) {
            loadAndPlay(videoUri)
            return
        }
        viewModelScope.launch(dispatcher + errorHandler) {
            // The key names the video the queue was started with, which may not be the one that was playing last.
            val saved = savedQueue()?.takeIf { (_, uris) -> videoUri in uris }?.first
            // Something else may have been opened while the file was read.
            if (_uiState.value.videoUri.isNotEmpty() || playbackController.playbackQueue.value.currentItem != null) return@launch
            if (saved != null) startQueue(saved.items, saved.currentIndex) else loadAndPlay(videoUri)
        }
    }

    /**
     * "Continue watching": the queue the person left comes back with the video, when it is the one that was playing last.
     * Any other video starts [items], as a tap in the library does.
     */
    fun resumeQueue(items: List<DomainMediaItem>, startIndex: Int) {
        val target = items.getOrNull(startIndex)
        val playing = playbackController.playbackQueue.value
        if (loadSavedQueue == null || target == null || playing.currentItem != null) {
            // The player still has its queue, so the saved copy is not needed and could be a moment old.
            val same = target != null && playing.currentItem?.uri == target.uri
            if (same) playQueue(playing.items, playing.currentIndex) else playQueue(items, startIndex)
            return
        }
        // Named at once, so the player screen that opens next finds its video taken care of (see openRouteVideo).
        _uiState.update { it.copy(videoUri = target.uri) }
        viewModelScope.launch(dispatcher + errorHandler) {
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

    fun togglePlayPause() {
        viewModelScope.launch(dispatcher + errorHandler) {
            if (_uiState.value.isEnded) {
                playbackController.seekTo(0L)
                playbackController.play()
                _uiState.update { it.copy(isEnded = false) }
            } else if (_uiState.value.isPlaying) {
                playbackController.pause()
                persistCurrentPosition()
            } else {
                playbackController.play()
            }
            scheduleAutoHide()
        }
    }

    /**
     * The furthest position a jump may ask for. The length of some videos (transport streams, damaged files) is unknown
     * and reported as 0; limiting a jump to that sent every one of them to 0:00 (launch audit BUG-01).
     */
    private fun seekLimitMs(): Long = _uiState.value.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE

    /** True, with a notice, when the player can only play this video from the start. */
    private fun refuseSeek(): Boolean {
        if (isSeekable) return false
        setAutoPairedSubtitleToast("This video can't be skipped through")
        scheduleAutoHide()
        return true
    }

    fun seekRelative(deltaMs: Long, side: SeekTapSide? = null) {
        viewModelScope.launch(dispatcher + errorHandler) {
            if (refuseSeek()) return@launch
            val now = System.currentTimeMillis()
            val isSameDirection = (deltaMs > 0 && accumulatedSeekDeltaMs > 0) ||
                    (deltaMs < 0 && accumulatedSeekDeltaMs < 0)

            val shouldAccumulate = (seekFeedbackJob?.isActive == true || (now - lastSeekTimestampMs < FEEDBACK_OVERLAY_DELAY_MS)) &&
                isSameDirection && accumulatedTargetPosMs != null
            val baseTarget = if (shouldAccumulate) {
                accumulatedSeekDeltaMs += deltaMs
                accumulatedTargetPosMs!!
            } else {
                accumulatedSeekDeltaMs = deltaMs
                if (lastKnownPositionMs > 0L) lastKnownPositionMs else _uiState.value.currentPositionMs
            }
            lastSeekTimestampMs = now

            val targetPos = (baseTarget + deltaMs).coerceIn(0L, seekLimitMs())
            accumulatedTargetPosMs = targetPos
            lastKnownPositionMs = targetPos

            playbackController.seekTo(targetPos)

            val assignedSide = side ?: if (deltaMs < 0) SeekTapSide.LEFT else SeekTapSide.RIGHT

            _uiState.update {
                it.copy(
                    seekDeltaSeconds = (accumulatedSeekDeltaMs / 1000).toInt(),
                    doubleTapSeekSide = assignedSide
                )
            }

            seekFeedbackJob?.cancel()
            seekFeedbackJob = viewModelScope.launch(dispatcher + errorHandler) {
                delay(FEEDBACK_OVERLAY_DELAY_MS)
                _uiState.update {
                    it.copy(
                        seekDeltaSeconds = null,
                        doubleTapSeekSide = null
                    )
                }
                accumulatedSeekDeltaMs = 0L
                accumulatedTargetPosMs = null
            }

            scheduleAutoHide()
        }
    }

    fun onHorizontalSwipeSeekStart() {
        autoHideJob?.cancel()
        // The UI copy of the position is not refreshed while the controls are hidden, so it can be minutes old (audit
        // FUNC-01). The last position the player reported is always current; it is 0 only before the first report.
        val startPos = if (lastKnownPositionMs > 0L) lastKnownPositionMs else _uiState.value.effectivePositionMs
        swipeSeekStartPosMs = startPos
        _uiState.update {
            it.copy(
                swipeSeekTargetMs = startPos,
                swipeSeekDeltaMs = 0L
            )
        }
    }

    fun onHorizontalSwipeSeek(deltaMs: Long) {
        val targetPos = (swipeSeekStartPosMs + deltaMs).coerceIn(0L, seekLimitMs())
        val effectiveDelta = targetPos - swipeSeekStartPosMs
        _uiState.update {
            it.copy(
                swipeSeekTargetMs = targetPos,
                swipeSeekDeltaMs = effectiveDelta
            )
        }
    }

    fun onHorizontalSwipeSeekCommit() {
        if (refuseSeek()) {
            onHorizontalSwipeSeekCancel()
            return
        }
        val targetMs = _uiState.value.swipeSeekTargetMs ?: swipeSeekStartPosMs
        _uiState.update {
            it.copy(
                swipeSeekTargetMs = null,
                swipeSeekDeltaMs = null,
                currentPositionMs = targetMs
            )
        }
        lastKnownPositionMs = targetMs
        _positionState.value = _positionState.value.copy(currentPositionMs = targetMs)
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.seekTo(targetMs)
            scheduleAutoHide()
        }
    }

    fun onHorizontalSwipeSeekCancel() {
        _uiState.update {
            it.copy(
                swipeSeekTargetMs = null,
                swipeSeekDeltaMs = null
            )
        }
        scheduleAutoHide()
    }

    fun onScrubStart(positionMs: Long) {
        autoHideJob?.cancel()
        _uiState.update {
            it.copy(
                isScrubbing = true,
                scrubPositionMs = positionMs.coerceIn(0L, it.durationMs.coerceAtLeast(0L))
            )
        }
    }

    fun onScrubMove(positionMs: Long) {
        _uiState.update {
            it.copy(
                scrubPositionMs = positionMs.coerceIn(0L, it.durationMs.coerceAtLeast(0L))
            )
        }
    }

    fun onScrubEnd() {
        // Without a length the bar has no positions, so letting go of it must not mean "go to 0:00".
        if (_uiState.value.durationMs <= 0L || refuseSeek()) {
            _uiState.update { it.copy(isScrubbing = false) }
            scheduleAutoHide()
            return
        }
        val targetMs = _uiState.value.scrubPositionMs
        lastKnownPositionMs = targetMs
        _positionState.value = _positionState.value.copy(currentPositionMs = targetMs)
        _uiState.update { it.copy(isScrubbing = false) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.seekTo(targetMs)
            scheduleAutoHide()
        }
    }

    fun triggerLockHint() {
        _uiState.update { it.copy(isLockHintVisible = true) }
        lockHintJob?.cancel()
        lockHintJob = viewModelScope.launch(dispatcher + errorHandler) {
            delay(1200L)
            _uiState.update { it.copy(isLockHintVisible = false) }
        }
    }

    /**
     * The system's accessibility settings as they apply to the controls (audit A11Y-01).
     *
     * [keepVisible] is true while touch exploration (TalkBack) is on: the controls then never hide on their own, because a
     * hidden control cannot be focused or announced. [autoHideDelayMs] is the system's recommended timeout; it can make the
     * delay longer than the default 5 s for someone who asked for more time, never shorter.
     */
    fun setAccessibilityControlsPolicy(keepVisible: Boolean, autoHideDelayMs: Long) {
        keepControlsVisible = keepVisible
        this.autoHideDelayMs = autoHideDelayMs.coerceAtLeast(AUTO_HIDE_DELAY_MS)
        _uiState.update { it.copy(isTouchExplorationActive = keepVisible) }
        if (keepVisible) {
            if (!_uiState.value.isLocked) showControls()
        } else {
            scheduleAutoHide()
        }
    }

    fun toggleControlsVisibility() {
        if (_uiState.value.isLocked) {
            triggerLockHint()
            return
        }
        val willBeVisible = !_uiState.value.isControlsVisible
        _uiState.update {
            it.copy(
                isControlsVisible = willBeVisible,
                currentPositionMs = if (willBeVisible && lastKnownPositionMs > 0L) lastKnownPositionMs else it.currentPositionMs
            )
        }
        if (willBeVisible) {
            scheduleAutoHide()
        } else {
            autoHideJob?.cancel()
        }
    }

    fun showControls() {
        if (!_uiState.value.isLocked) {
            _uiState.update {
                it.copy(
                    isControlsVisible = true,
                    currentPositionMs = if (lastKnownPositionMs > 0L) lastKnownPositionMs else it.currentPositionMs
                )
            }
            scheduleAutoHide()
        }
    }

    fun toggleLock() {
        val nextLockState = !_uiState.value.isLocked
        _uiState.update {
            it.copy(
                isLocked = nextLockState,
                isControlsVisible = !nextLockState,
                activeSheet = if (nextLockState) null else it.activeSheet
            )
        }
        if (!nextLockState) {
            scheduleAutoHide()
        } else {
            autoHideJob?.cancel()
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = (kotlin.math.round(speed.coerceIn(0.25f, 4.0f) * 100f) / 100f)
        preHoldPlaybackSpeed = null
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setPlaybackSpeed(clamped)
            _uiState.update {
                it.copy(playbackSpeed = clamped, speedOverridden = true)
            }
            persistPlaybackPreferences()
            scheduleAutoHide()
        }
    }

    /** Clears this video's playback speed override and reverts to the global Settings default (audit PLY-18). */
    fun resetSpeedToDefault() {
        preHoldPlaybackSpeed = null
        val targetSpeed = defaultPlaybackSpeed
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setPlaybackSpeed(targetSpeed)
            _uiState.update {
                it.copy(playbackSpeed = targetSpeed, speedOverridden = false)
            }
            persistPlaybackPreferences()
            scheduleAutoHide()
        }
    }

    /** Transiently boosts speed while the user holds the screen (FR-CTRL-004); never writes to Room DB. */
    fun startHoldSpeedBoost(boostSpeed: Float = 2.0f) {
        val currentSpeed = _uiState.value.playbackSpeed
        if (currentSpeed >= boostSpeed) return
        if (preHoldPlaybackSpeed == null) {
            preHoldPlaybackSpeed = currentSpeed
        }
        _uiState.update { it.copy(playbackSpeed = boostSpeed) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setPlaybackSpeed(boostSpeed)
        }
    }

    /** Restores the exact pre-hold playback speed when the user releases or cancels a hold-for-2x gesture. */
    fun endHoldSpeedBoost() {
        val restoreSpeed = preHoldPlaybackSpeed ?: return
        preHoldPlaybackSpeed = null
        _uiState.update { it.copy(playbackSpeed = restoreSpeed) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setPlaybackSpeed(restoreSpeed)
            scheduleAutoHide()
        }
    }

    fun toggleResizeMode() {
        _uiState.update {
            it.copy(resizeMode = it.resizeMode.next(), resizeModeOverridden = true)
        }
        // One tap on an unlabelled icon: say what it chose (launch audit IMP-04).
        setAutoPairedSubtitleToast("Aspect ratio: ${_uiState.value.resizeMode.label}")
        persistPlaybackPreferences()
        scheduleAutoHide()
    }

    fun setResizeMode(mode: AspectRatioMode) {
        _uiState.update {
            it.copy(resizeMode = mode, resizeModeOverridden = true)
        }
        persistPlaybackPreferences()
        scheduleAutoHide()
    }

    /** Clears this video's aspect ratio override and reverts to the global Settings default (audit PLY-18). */
    fun resetResizeModeToDefault() {
        val targetMode = defaultResizeMode
        _uiState.update {
            it.copy(resizeMode = targetMode, resizeModeOverridden = false)
        }
        persistPlaybackPreferences()
        scheduleAutoHide()
    }

    fun togglePlayMode() {
        val nextMode = when (_uiState.value.playMode) {
            PlayMode.NORMAL -> PlayMode.REPEAT_ALL
            PlayMode.REPEAT_ALL -> PlayMode.REPEAT_ONE
            PlayMode.REPEAT_ONE -> PlayMode.SHUFFLE
            PlayMode.SHUFFLE -> PlayMode.NORMAL
        }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setPlayMode(nextMode)
            _uiState.update { it.copy(playMode = nextMode) }
            setAutoPairedSubtitleToast(
                when (nextMode) {
                    PlayMode.NORMAL -> "Play in order"
                    PlayMode.REPEAT_ALL -> "Repeat all"
                    PlayMode.REPEAT_ONE -> "Repeat this video"
                    PlayMode.SHUFFLE -> "Shuffle"
                }
            )
            scheduleAutoHide()
            savePlayMode?.invoke(nextMode)
        }
    }

    fun setVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        _uiState.update { it.copy(volumePercent = clamped) }
        volumeFeedbackJob?.cancel()
        volumeFeedbackJob = viewModelScope.launch(dispatcher + errorHandler) {
            delay(FEEDBACK_OVERLAY_DELAY_MS)
            _uiState.update { it.copy(volumePercent = null) }
        }
    }

    fun setBrightnessPercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        _uiState.update { it.copy(brightnessPercent = clamped) }
        brightnessFeedbackJob?.cancel()
        brightnessFeedbackJob = viewModelScope.launch(dispatcher + errorHandler) {
            delay(FEEDBACK_OVERLAY_DELAY_MS)
            _uiState.update { it.copy(brightnessPercent = null) }
        }
    }

    fun setAudioSheetVisible(visible: Boolean) {
        setSheet(if (visible) PlayerSheet.Audio else null)
    }

    fun setSubtitleSheetVisible(visible: Boolean) {
        setSheet(if (visible) PlayerSheet.Subtitle else null)
    }

    fun setSpeedSheetVisible(visible: Boolean) {
        setSheet(if (visible) PlayerSheet.Speed else null)
    }

    fun selectAudioTrack(index: Int?) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.selectAudioTrack(index)
            setAudioSheetVisible(false)
        }
    }

    fun selectSubtitleTrack(index: Int?) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.selectSubtitleTrack(index)
            setSubtitleSheetVisible(false)
        }
    }

    fun retryPlayback() {
        _uiState.update {
            it.copy(
                errorMessage = null,
                errorCode = null,
                errorTaxonomyCode = null,
                canSwitchToSoftware = false
            )
        }
        val currentUri = _uiState.value.videoUri
        viewModelScope.launch(dispatcher + errorHandler) {
            if (playbackController.playbackQueue.value.currentItem != null) {
                // The player still has the queue and where the person was, so it is only told to try again. Rebuilding
                // the queue from this one video dropped the rest of it, and re-applying the video's saved settings put
                // the decoder back to its saved value just after "Try software decoding" had chosen software (the
                // choice is saved a moment later), so the first tap often did nothing (audit FUNC-07).
                playbackController.retryPlayback()
            } else if (currentUri.isNotBlank()) {
                // Nothing is loaded any more (the player was recreated): start the video again.
                loadAndPlay(currentUri)
            }
        }
    }

    /**
     * Sync offsets are dragged in 50 ms steps. The value is shown immediately, but the player is only told after the
     * drag has been still for [SYNC_APPLY_DEBOUNCE_MS]: an audio offset inserts or drops PCM, so applying every step
     * garbled the sound, and every step also wrote the row and refreshed the playback stats.
     */
    fun setSubtitleDelay(delayMs: Long) {
        _uiState.update { it.copy(subtitleDelayMs = delayMs) }
        hasPendingSubtitleSync = true
        subtitleSyncJob?.cancel()
        subtitleSyncJob = viewModelScope.launch(dispatcher + errorHandler) {
            delay(SYNC_APPLY_DEBOUNCE_MS)
            playbackController.setSubtitleDelay(delayMs)
            hasPendingSubtitleSync = false
            persistPlaybackPreferences()
        }
    }

    fun setAudioDelay(delayMs: Long) {
        _uiState.update { it.copy(audioDelayMs = delayMs, audioDelayOverridden = true) }
        hasPendingAudioSync = true
        audioSyncJob?.cancel()
        audioSyncJob = viewModelScope.launch(dispatcher + errorHandler) {
            delay(SYNC_APPLY_DEBOUNCE_MS)
            playbackController.setAudioDelay(delayMs)
            hasPendingAudioSync = false
            persistPlaybackPreferences()
        }
    }

    /**
     * Applies the current audio sync offset to all videos by saving it as the Settings default and clearing
     * per-video audio sync overrides (ISSUE-012).
     */
    fun applyAudioDelayToAllVideos() {
        val targetDelayMs = _uiState.value.audioDelayMs
        audioSyncJob?.cancel()
        hasPendingAudioSync = false
        defaultAudioDelayMs = targetDelayMs
        _uiState.update { it.copy(audioDelayOverridden = false) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setAudioDelay(targetDelayMs)
            saveDefaultAudioDelay?.invoke(targetDelayMs)
            mediaRepository.clearAllAudioDelayOverrides()
            persistPlaybackPreferences()
        }
    }

    /** Clears this video's audio sync override and reverts to the global Settings default (ISSUE-012). */
    fun resetAudioDelayToDefault() {
        audioSyncJob?.cancel()
        hasPendingAudioSync = false
        val targetDelayMs = defaultAudioDelayMs
        _uiState.update { it.copy(audioDelayMs = targetDelayMs, audioDelayOverridden = false) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setAudioDelay(targetDelayMs)
            persistPlaybackPreferences()
        }
    }

    fun addExternalSubtitle(
        uri: String,
        mimeType: String = when {
            uri.endsWith(".vtt", ignoreCase = true) -> "text/vtt"
            uri.endsWith(".ass", ignoreCase = true) || uri.endsWith(".ssa", ignoreCase = true) -> "text/x-ssa"
            else -> "application/x-subrip"
        },
        label: String = try {
            val name = File(uri).name
            if (name.isNotBlank()) name else "External Subtitle"
        } catch (_: Throwable) {
            "External Subtitle"
        }
    ) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.addExternalSubtitle(uri, mimeType, label)
        }
    }

    fun addExternalSubtitles(subtitles: List<DomainExternalSubtitle>) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.addExternalSubtitles(subtitles)
        }
    }

    fun removeExternalSubtitles() {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.removeExternalSubtitles()
        }
    }

    fun removeExternalSubtitle(trackLabel: String) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.removeExternalSubtitle(trackLabel)
        }
    }

    fun setSubtitleFontSize(sizeSp: Int) {
        _uiState.update { it.copy(subtitleFontSizeSp = sizeSp) }
        viewModelScope.launch(dispatcher + errorHandler) {
            settingsRepository?.updateSubtitleFontSize(sizeSp)
        }
    }

    fun setSubtitleTextColor(colorHex: String) {
        _uiState.update { it.copy(subtitleTextColorHex = colorHex) }
        viewModelScope.launch(dispatcher + errorHandler) {
            settingsRepository?.updateSubtitleTextColor(colorHex)
        }
    }

    fun setSubtitleBackgroundEnabled(enabled: Boolean) {
        _uiState.update { it.copy(subtitleBackgroundEnabled = enabled) }
        viewModelScope.launch(dispatcher + errorHandler) {
            settingsRepository?.updateSubtitleBackground(enabled)
        }
    }

    fun setSubtitleBackgroundOpacityPercent(percent: Int) {
        val clamped = percent.coerceIn(25, 100)
        _uiState.update { it.copy(subtitleBackgroundOpacityPercent = clamped) }
        viewModelScope.launch(dispatcher + errorHandler) {
            settingsRepository?.updateSubtitleBackgroundOpacityPercent(clamped)
        }
    }

    fun setSubtitleBottomOffsetPercent(percent: Int) {
        val clamped = percent.coerceIn(2, 25)
        _uiState.update { it.copy(subtitleBottomOffsetPercent = clamped) }
        viewModelScope.launch(dispatcher + errorHandler) {
            settingsRepository?.updateSubtitleBottomOffsetPercent(clamped)
        }
    }

    fun setSubtitleUseSystemStyle(enabled: Boolean) {
        _uiState.update { it.copy(subtitleUseSystemStyle = enabled) }
        viewModelScope.launch(dispatcher + errorHandler) {
            settingsRepository?.updateSubtitleUseSystemStyle(enabled)
        }
    }

    fun setSubtitleEncoding(encoding: String?) {
        _uiState.update { it.copy(subtitleEncoding = encoding) }
        viewModelScope.launch(dispatcher + errorHandler) {
            settingsRepository?.updateSubtitleEncoding(encoding)
        }
    }

    fun setCleanSearchQuery(query: String) {
        _uiState.update { it.copy(cleanSearchQuery = query) }
    }

    fun setRecentDownloadedSubtitle(subtitle: DetectedSidecarSubtitle?) {
        _uiState.update { it.copy(recentDownloadedSubtitle = subtitle) }
    }

    fun showWebSearchDialog(visible: Boolean) {
        setSheet(if (visible) PlayerSheet.WebSearch else null)
    }

    fun setAutoPairedSubtitleToast(message: String?) {
        _uiState.update { it.copy(autoPairedSubtitleToast = message) }
    }

    fun dismissAutoPairToast() {
        _uiState.update { it.copy(autoPairedSubtitleToast = null) }
    }

    private var chaptersJob: Job? = null

    fun loadChapters(uri: String) {
        chaptersJob?.cancel()
        if (uri.isBlank()) {
            _uiState.update { it.copy(chapters = emptyList()) }
            return
        }
        chaptersJob = viewModelScope.launch(dispatcher + errorHandler) {
            val chapters = mediaRepository.getChapters(uri)
            _uiState.update { it.copy(chapters = chapters) }
        }
    }

    fun setChaptersSheetVisible(visible: Boolean) {
        setSheet(if (visible) PlayerSheet.Chapters else null)
    }

    fun seekTo(positionMs: Long) {
        val targetMs = positionMs.coerceIn(0L, seekLimitMs())
        if (targetMs > 0L && refuseSeek()) return
        lastKnownPositionMs = targetMs
        _positionState.value = _positionState.value.copy(currentPositionMs = targetMs)
        _uiState.update { it.copy(currentPositionMs = targetMs) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.seekTo(targetMs)
            scheduleAutoHide()
        }
    }

    fun seekToChapter(chapter: org.aptura.player.domain.model.Chapter) {
        seekTo(chapter.startTimeMs)
    }

    fun seekToNextChapter() {
        val chapters = _uiState.value.chapters
        if (chapters.isEmpty()) return
        val currentPos = currentEffectivePositionMs()
        val nextChapter = chapters.firstOrNull { it.startTimeMs > currentPos + 1000L }
        if (nextChapter != null) {
            seekTo(nextChapter.startTimeMs)
        }
    }

    fun seekToPreviousChapter() {
        val chapters = _uiState.value.chapters
        if (chapters.isEmpty()) return
        val currentPos = currentEffectivePositionMs()
        val curIndex = chapters.indexOfLast { it.startTimeMs <= currentPos }
        if (curIndex < 0) {
            seekTo(0L)
            return
        }
        val currentChapter = chapters[curIndex]
        if (currentPos - currentChapter.startTimeMs > 3000L || curIndex == 0) {
            seekTo(currentChapter.startTimeMs)
        } else {
            seekTo(chapters[curIndex - 1].startTimeMs)
        }
    }

    private fun observeBookmarks(uri: String) {
        bookmarksJob?.cancel()
        bookmarksJob = viewModelScope.launch(dispatcher + errorHandler) {
            mediaRepository.getBookmarks(uri).collect { list ->
                _uiState.update { it.copy(bookmarks = list) }
            }
        }
    }

    fun addBookmark(note: String = "") {
        val uri = _uiState.value.videoUri
        val pos = currentEffectivePositionMs()
        if (uri.isNotBlank()) {
            viewModelScope.launch(dispatcher + errorHandler) {
                mediaRepository.addBookmark(uri, pos, note)
            }
        }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch(dispatcher + errorHandler) {
            mediaRepository.deleteBookmark(id)
        }
    }

    fun updateBookmarkNote(id: Long, note: String) {
        viewModelScope.launch(dispatcher + errorHandler) {
            mediaRepository.updateBookmarkNote(id, note)
        }
    }

    /** The user picked a decoder in the player: that is THIS video's choice and never changes the Settings default. */
    fun setDecoderStrategy(strategy: Int) {
        _uiState.update { it.copy(decoderStrategy = strategy, decoderOverridden = true) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.setDecoderStrategy(strategy)
            persistPlaybackPreferences()
        }
    }

    fun toggleStatsOverlay(visible: Boolean? = null) {
        var nextVisible = false
        _uiState.update {
            nextVisible = visible ?: !it.isStatsOverlayVisible
            it.copy(isStatsOverlayVisible = nextVisible)
        }
        playbackController.setStatsObservationActive(nextVisible)
    }

    fun setWhyCompatibilitySheetVisible(visible: Boolean) {
        setSheet(if (visible) PlayerSheet.WhyCompatibility else null)
    }

    fun resetVideoPreferences() {
        val uri = _uiState.value.videoUri
        if (uri.isNotBlank()) {
            preHoldPlaybackSpeed = null
            // The reset below sets the offsets to 0; a pending drag must not put them back afterwards.
            audioSyncJob?.cancel()
            subtitleSyncJob?.cancel()
            viewModelScope.launch(dispatcher + errorHandler) {
                mediaRepository.resetPlaybackPreferences(uri)
                playbackController.setPlaybackSpeed(defaultPlaybackSpeed)
                playbackController.setDecoderStrategy(defaultDecoderStrategy)
                playbackController.setAudioDelay(defaultAudioDelayMs)
                playbackController.setSubtitleDelay(0L)
                _uiState.update {
                    it.copy(
                        resizeMode = defaultResizeMode,
                        resizeModeOverridden = false,
                        playbackSpeed = defaultPlaybackSpeed,
                        speedOverridden = false,
                        decoderStrategy = defaultDecoderStrategy,
                        decoderOverridden = false,
                        audioDelayMs = defaultAudioDelayMs,
                        audioDelayOverridden = false,
                        subtitleDelayMs = 0L
                    )
                }
            }
        }
    }

    private fun persistPlaybackPreferences() {
        val uri = _uiState.value.videoUri
        if (uri.isBlank()) return
        val state = _uiState.value
        val persistedSpeed = preHoldPlaybackSpeed ?: state.playbackSpeed
        viewModelScope.launch(dispatcher + errorHandler) { savePlaybackPreferences(uri, state, persistedSpeed) }
    }

    private suspend fun savePlaybackPreferences(
        uri: String,
        state: PlayerUiState,
        persistedSpeed: Float = preHoldPlaybackSpeed ?: state.playbackSpeed
    ) {
        mediaRepository.savePlaybackPreferences(
            uri = uri,
            resizeMode = if (state.resizeModeOverridden) state.resizeMode.name else "FIT",
            playbackSpeed = if (state.speedOverridden) persistedSpeed else 1.0f,
            // Only a decoder the user chose is saved. The automatic software fallback and the Settings default
            // are not this video's choice, and must not be frozen into it.
            decoderStrategy = if (state.decoderOverridden) state.decoderStrategy else null,
            audioDelayMs = if (state.audioDelayOverridden) state.audioDelayMs else 0L,
            subtitleDelayMs = state.subtitleDelayMs,
            audioDelayOverridden = state.audioDelayOverridden,
            resizeModeOverridden = state.resizeModeOverridden,
            speedOverridden = state.speedOverridden
        )
    }



    fun dismissCompatibilityNotice() {
        _uiState.update { it.copy(compatibilityNotice = null) }
    }

    fun startSleepTimer(minutes: Int) {
        sleepTimer.start(minutes)
        showSleepTimer()
    }

    /**
     * "Add 5 min" on a running timer moves the deadline instead of restarting from a fixed choice. After the timer has
     * fired it starts a fresh five minutes from now and resumes playback, so expiry is an offer to stay up rather than
     * a dead end.
     */
    fun extendSleepTimer(minutes: Int) {
        val wasExpired = sleepTimer.state.value == SleepTimerState.Expired
        sleepTimer.extend(minutes)
        showSleepTimer()
        if (wasExpired) {
            // Accepting the offer means "I am still awake": the timer is only useful if playback comes back.
            viewModelScope.launch(dispatcher + errorHandler) { playbackController.play() }
        }
    }

    /** Pause when this video ends; Up Next does not start. Replaces a timed countdown. */
    fun startSleepAtEndOfVideo() {
        sleepTimer.stopAtEndOfItem()
        showSleepTimer()
    }

    fun cancelSleepTimer() {
        sleepTimer.cancel()
        showSleepTimer()
    }

    fun setAdvancedSheetVisible(visible: Boolean) {
        setSheet(if (visible) PlayerSheet.Advanced else null)
    }

    fun setDelayStep(stepMs: Long) {
        _uiState.update { it.copy(delayStepMs = stepMs) }
    }

    fun setEqualizerEnabled(enabled: Boolean) {
        audioEnhancementController.setEnabled(enabled)
    }

    fun setEqualizerPreset(preset: EqualizerPreset) {
        audioEnhancementController.setPreset(preset)
    }

    fun setEqualizerBandLevel(bandIndex: Int, levelMilliBels: Int) {
        audioEnhancementController.setBandLevel(bandIndex, levelMilliBels)
    }

    fun setBassBoost(percent: Int) {
        audioEnhancementController.setBassBoost(percent)
    }

    fun setVirtualizer(percent: Int) {
        audioEnhancementController.setVirtualizer(percent)
    }

    fun setLoudnessBoost(percent: Int) {
        audioEnhancementController.setLoudnessBoost(percent)
    }

    private var pictureSaveJob: Job? = null
    private var pictureSaveUri: String? = null

    /** Keeps the picture for the video on screen. A drag changes it many times a second, so only where it rests is saved. */
    private fun rememberPicture() {
        val save = savePicture ?: return
        val uri = _uiState.value.videoUri
        if (uri.isBlank()) return
        val picture = _uiState.value.pictureAdjustment
        if (pictureSaveUri == uri) pictureSaveJob?.cancel() // a save for the video just left still goes through
        pictureSaveUri = uri
        pictureSaveJob = persistScope.launch {
            delay(PICTURE_SAVE_DELAY_MS)
            save(uri, picture)
        }
    }

    fun setContrast(contrast: Float) {
        _uiState.update {
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(contrast = contrast.coerceIn(0.5f, 1.5f)))
        }
        rememberPicture()
    }

    fun setSaturation(saturation: Float) {
        _uiState.update {
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(saturation = saturation.coerceIn(0.0f, 2.0f)))
        }
        rememberPicture()
    }

    fun setNightMode(enabled: Boolean, warmth: Float = 0.4f) {
        _uiState.update {
            it.copy(
                pictureAdjustment = it.pictureAdjustment.copy(
                    isNightModeEnabled = enabled,
                    nightModeWarmth = warmth.coerceIn(0.1f, 0.8f)
                )
            )
        }
    }

    fun setRotationDegrees(degrees: Int) {
        _uiState.update {
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(rotationDegrees = (degrees % 360 + 360) % 360))
        }
        rememberPicture()
    }

    fun rotateVideo() {
        _uiState.update {
            val next = (it.pictureAdjustment.rotationDegrees + 90) % 360
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(rotationDegrees = next))
        }
        rememberPicture()
    }

    fun setMirrorFlip(mirrored: Boolean) {
        _uiState.update {
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(isMirrored = mirrored))
        }
        rememberPicture()
    }

    fun toggleMirrorFlip() {
        _uiState.update {
            it.copy(pictureAdjustment = it.pictureAdjustment.copy(isMirrored = !it.pictureAdjustment.isMirrored))
        }
        rememberPicture()
    }

    fun resetPictureAdjustments() {
        _uiState.update {
            it.copy(pictureAdjustment = PictureAdjustmentState())
        }
        rememberPicture()
    }

    fun setAbPointA() {
        val current = currentEffectivePositionMs()
        _uiState.update {
            val nextPointB = if (it.abRepeat.pointB != null && it.abRepeat.pointB <= current) null else it.abRepeat.pointB
            it.copy(
                abRepeat = it.abRepeat.copy(
                    pointA = current,
                    pointB = nextPointB,
                    isLooping = nextPointB != null
                )
            )
        }
    }

    fun setAbPointB() {
        val current = currentEffectivePositionMs()
        val pointA = _uiState.value.abRepeat.pointA
        if (pointA != null && current > pointA) {
            _uiState.update {
                it.copy(
                    abRepeat = it.abRepeat.copy(
                        pointB = current,
                        isLooping = true
                    )
                )
            }
        }
    }

    fun clearAbRepeat() {
        _uiState.update {
            it.copy(abRepeat = AbRepeatState())
        }
    }

    fun stepFrame(forward: Boolean) {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.stepFrame(forward)
        }
    }

    fun pauseAutoHide(paused: Boolean) {
        if (paused) {
            autoHideJob?.cancel()
        } else {
            scheduleAutoHide()
        }
    }

    private fun scheduleAutoHide() {
        autoHideJob?.cancel()
        if (keepControlsVisible) return
        if (_uiState.value.isPlaying &&
            !_uiState.value.isScrubbing &&
            !_uiState.value.isAnySheetVisible &&
            !_uiState.value.isAudioOnly &&
            _uiState.value.errorMessage == null
        ) {
            autoHideJob = viewModelScope.launch(dispatcher + errorHandler) {
                delay(autoHideDelayMs)
                if (_uiState.value.isPlaying && !keepControlsVisible) {
                    _uiState.update { it.copy(isControlsVisible = false) }
                }
            }
        }
    }

    private fun currentEffectivePositionMs(): Long =
        lastKnownPositionMs.takeIf { it > 0L }
            ?: _positionState.value.currentPositionMs.takeIf { it > 0L }
            ?: _uiState.value.currentPositionMs

    private fun persistCurrentPosition(positionOverride: Long? = null) {
        val uri = _uiState.value.videoUri
        val pos = positionOverride ?: lastKnownPositionMs.takeIf { it > 0L } ?: _uiState.value.currentPositionMs
        val isEnded = _uiState.value.isEnded
        if (uri.isNotBlank() && pos > 0L) {
            // Captured above, written from a scope that survives the ViewModel (see persistScope).
            persistScope.launch {
                mediaRepository.savePlaybackPosition(uri, pos, isEnded)
            }
        }
    }

    /**
     * A sync drag can end inside the [SYNC_APPLY_DEBOUNCE_MS] window. Closing the player cancels [viewModelScope], so
     * the pending job would neither reach the controller nor be saved; apply and save the last value from
     * [persistScope] instead, which is the scope built to outlive the screen.
     */
    private fun flushPendingSyncEdits() {
        val audioPending = hasPendingAudioSync
        val subtitlePending = hasPendingSubtitleSync
        if (!audioPending && !subtitlePending) return
        hasPendingAudioSync = false
        hasPendingSubtitleSync = false
        val uri = _uiState.value.videoUri
        if (uri.isBlank()) return
        val state = _uiState.value
        persistScope.launch {
            if (audioPending) playbackController.setAudioDelay(state.audioDelayMs)
            if (subtitlePending) playbackController.setSubtitleDelay(state.subtitleDelayMs)
            savePlaybackPreferences(uri, state)
        }
    }

    /** Saves progress without touching playback; called when the app goes to the background (ON_STOP). */
    fun persistProgress() {
        persistCurrentPosition()
    }

    internal fun extractTitleFromUri(uri: String): String {
        return try {
            val decoded = java.net.URLDecoder.decode(uri, "UTF-8")
            val segment = decoded
                .substringBefore('?')
                .substringBefore('#')
                .trimEnd('/')
                .substringAfterLast('/')
                .substringAfterLast(':')
            if (segment.isNotBlank() && !segment.all { it.isDigit() }) {
                segment
            } else {
                val fileName = try { File(uri).name } catch (_: Throwable) { "" }
                if (fileName.isNotBlank() && !fileName.all { it.isDigit() }) {
                    fileName
                } else {
                    "External Video"
                }
            }
        } catch (_: Throwable) {
            try {
                val fileName = File(uri).name
                if (fileName.isNotBlank() && !fileName.all { it.isDigit() }) fileName else "External Video"
            } catch (_: Throwable) {
                "External Video"
            }
        }
    }

    fun checkpointPlayback() {
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.pause()
            persistCurrentPosition()
        }
    }

    /**
     * The person left the player. A picture nobody sees is paused; sound the person asked for on its own goes on while
     * they browse, with the library's bar to pause it (launch audit ADD-04). Unless they leave for another app
     * ([staysInApp] false): then nothing is left on screen to stop it.
     */
    fun onPlayerDismissed(staysInApp: Boolean = false) {
        playbackController.setStatsObservationActive(false)
        if (staysInApp && _uiState.value.isAudioOnly && _uiState.value.isPlaying) {
            persistCurrentPosition()
            return
        }
        autoAdvanceJob?.cancel()
        _uiState.update { it.copy(autoAdvanceCountdownSeconds = null, nextItemTitle = null) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.pause()
            persistCurrentPosition()
        }
    }

    /** Closes the video that waits in the library's bar, keeping its position. */
    fun closePlayback() {
        autoAdvanceJob?.cancel()
        _uiState.update { it.copy(autoAdvanceCountdownSeconds = null, nextItemTitle = null) }
        viewModelScope.launch(dispatcher + errorHandler) {
            playbackController.pause()
            persistCurrentPosition()
            playbackController.closeQueue()
        }
    }

    /** Closes the player when [uri] is what it holds: the video has just been hidden or deleted. */
    fun closePlaybackOf(uri: String) {
        if (playbackController.playbackQueue.value.currentItem?.uri == uri) closePlayback()
    }

    fun clearForTesting() {
        onCleared()
        viewModelScope.coroutineContext.cancelChildren()
    }

    override fun onCleared() {
        playbackController.setStatsObservationActive(false)
        autoHideJob?.cancel()
        volumeFeedbackJob?.cancel()
        brightnessFeedbackJob?.cancel()
        seekFeedbackJob?.cancel()
        lockHintJob?.cancel()
        // The sleep timer is left alone on purpose: it belongs to the playback controller, and the sound goes on
        // after this screen is gone (the task swiped out of Recents), so the timer must too.
        autoAdvanceJob?.cancel()
        // The screen is gone for good (the task was swiped out of Recents) and the service plays on. The player was told
        // to park at the end of every video so this screen's Up Next countdown could run, and nothing is left to run it,
        // so it would stop at the end of the first video. Let it carry on to the next one by itself (audit FUNC-05,
        // interim step). The sleep timer's own "end of this video" stop is a separate flag and stays in force, and the
        // next screen tells the player again from the settings. With "Up next" off the player must go on parking, or it
        // would play videos nobody asked for (launch audit BUG-05).
        if (autoAdvanceCountdownSeconds >= 0) persistScope.launch { playbackController.setPauseAtEndOfItems(false) }
        bookmarksJob?.cancel()
        flushPendingSyncEdits()
        persistCurrentPosition()
        // Keep the last tweak even if it is inside the debounce window.
        audioEffectsStore?.let { store ->
            val effects = audioEnhancementController.snapshot()
            persistScope.launch { store.save(effects) }
        }
        // Free the system's (limited) effect instances, but only ones this view model made. Effects lent by the player's
        // owner stay on the audio session: the sound goes on after the screen, and so must they.
        if (ownsAudioEnhancement) audioEnhancementController.releaseEffects()
        super.onCleared()
    }
}
