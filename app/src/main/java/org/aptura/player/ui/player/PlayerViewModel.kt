package org.aptura.player.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.aptura.player.R
import org.aptura.player.core.diagnostics.ApturaErrorHandler
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.DomainPlaybackState
import org.aptura.player.domain.model.SavedQueue
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.domain.repository.AudioEffectsStore
import org.aptura.player.domain.repository.MediaRepository
import org.aptura.player.domain.repository.PlaybackController
import org.aptura.player.core.playback.AudioEnhancementController
import org.aptura.player.domain.model.EqualizerPreset
import org.aptura.player.domain.model.PictureAdjustmentState
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.core.settings.PlayerSettingsStore
import org.aptura.player.domain.model.DomainExternalSubtitle
import org.aptura.player.domain.model.DetectedSidecarSubtitle
import java.io.File

/**
 * The player screen's view model: it turns what the player reports into [uiState], and hands what the person does to the
 * part that looks after it ([ControlsVisibility], [PlayerSeeking], [VideoChoices], [PictureChoices], [PlayerQueue],
 * [SubtitleChoices], [VideoMarks], [PlayerSleepTimer]). It holds no Compose, Activity or View types.
 */
class PlayerViewModel(
    private val playbackController: PlaybackController,
    mediaRepository: MediaRepository,
    private val audioEnhancementController: AudioEnhancementController = AudioEnhancementController(),
    private val settingsRepository: PlayerSettingsStore? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val audioEffectsStore: AudioEffectsStore? = settingsRepository,
    private val playbackSettingsFlow: Flow<ApturaSettings>? = settingsRepository?.settingsFlow,
    /** The default decoder from Settings (0 Auto, 1 Hardware, 2 Software). Videos without a choice of their own follow it. */
    defaultDecoderFlow: Flow<Int>? = settingsRepository?.settingsFlow?.map { it.defaultDecoderStrategy },
    /** The global default audio sync offset from Settings (ISSUE-012). Videos without a choice of their own follow it. */
    defaultAudioDelayFlow: Flow<Long>? = settingsRepository?.settingsFlow?.map { it.defaultAudioDelayMs },
    saveDefaultAudioDelay: (suspend (Long) -> Unit)? = settingsRepository?.let { repo ->
        { delayMs -> repo.updateDefaultAudioDelayMs(delayMs) }
    },
    savePlayMode: (suspend (PlayMode) -> Unit)? = settingsRepository?.let { repo ->
        { mode -> repo.updatePlayMode(mode) }
    },
    /** The contrast, color, rotation and mirror flip kept for a video, by its URI (launch audit ADD-05). */
    loadPicture: (suspend (String) -> PictureAdjustmentState)? = settingsRepository?.let { repo ->
        { uri -> repo.pictureAdjustment(uri) }
    },
    savePicture: (suspend (String, PictureAdjustmentState) -> Unit)? = settingsRepository?.let { repo ->
        { uri, picture -> repo.rememberPictureAdjustment(uri, picture) }
    },
    /** The queue as it was when the app was last playing (launch audit ADD-02). */
    loadSavedQueue: (suspend () -> SavedQueue?)? = null,
    /**
     * Puts the position of the current video on disk now. The recorder that lives with the player is the only one that
     * writes progress (launch audit IMP-03); the screen only says when it cannot wait for the next checkpoint.
     */
    private val saveProgress: () -> Unit = {},
    /**
     * Whether this view model releases [audioEnhancementController] when it is cleared. `true` (the default) for one it
     * created itself. `false` when the controller is lent by the player manager, which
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
     * The last saves run here, not in `viewModelScope`: when the ViewModel is cleared Android cancels `viewModelScope`
     * BEFORE it calls `onCleared()`, so a save launched from there never ran (audit P1-15). This scope outlives the
     * ViewModel; each save is a single short database write.
     */
    private val persistScope = CoroutineScope(SupervisorJob() + dispatcher + errorHandler)

    private val session = PlayerSession(playbackController, viewModelScope, dispatcher + errorHandler, persistScope)
    private val controls = ControlsVisibility(session)
    private val seeking = PlayerSeeking(session, controls)
    private val picture = PictureChoices(session, loadPicture, savePicture)
    private val choices = VideoChoices(
        session, controls, picture, mediaRepository, defaultDecoderFlow, defaultAudioDelayFlow, saveDefaultAudioDelay
    )
    private val marks = VideoMarks(session, mediaRepository)
    private val subtitles = SubtitleChoices(session, settingsRepository)
    private val sleep = PlayerSleepTimer(session)
    private val queue = PlayerQueue(
        session, controls, seeking, choices, marks, sleep, mediaRepository, savePlayMode, loadSavedQueue
    )

    val uiState: StateFlow<PlayerUiState> = session.ui.asStateFlow()

    /**
     * High-frequency playback position stream (4 Hz ticks) separated from [uiState]
     * so position updates only re-draw the seek bar and elapsed time label instead of
     * recomposing the entire [PlayerScreen].
     */
    val positionState: StateFlow<PlayerPositionState> = session.position.asStateFlow()

    /**
     * Playback diagnostics stream isolated from [uiState] so dropped-frame rate ticks never recompose
     * the parent [PlayerScreen] host (audit PERF-4).
     */
    val playbackStats: StateFlow<org.aptura.player.domain.model.PlaybackStatsInfo> = playbackController.playbackStats

    companion object {
        const val AUTO_HIDE_DELAY_MS = 5000L // FR-CTRL-001, Media3 DEFAULT_SHOW_TIMEOUT_MS
        const val FEEDBACK_OVERLAY_DELAY_MS = 1200L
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
        queue.observe()
        observeTrackSelection()
        observeAudioEnhancements()
        observeCompatibilityMode()
        observeAutoPairedSubtitles()
        observeSkippedItems()
        observePlaybackSettings()
        observeAudioSession()
        restoreAndPersistAudioEffects()
        choices.observeDefaults()
        sleep.observe()
    }

    /** Effects belong to the player's audio session; follow it instead of binding once and hoping it never changes. */
    private fun observeAudioSession() {
        session.launch {
            playbackController.audioSessionIds.collect { sessionId ->
                audioEnhancementController.attachToSession(sessionId)
            }
        }
    }

    /** A restored backup wrote new effects: take them over, or this view model would save its own over them later. */
    fun reloadAudioEffects() {
        val store = audioEffectsStore ?: return
        session.launch { audioEnhancementController.restore(store.load()) }
    }

    /** Equalizer / bass / virtualizer / loudness survive restarts: load them first, then save every later change. */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun restoreAndPersistAudioEffects() {
        val store = audioEffectsStore ?: return
        session.launch {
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
        session.launch {
            playbackController.skippedItems.collect { title ->
                controls.showNotice(AppText.get(R.string.player_skipped_file_unavailable, title))
            }
        }
    }

    private fun observeAutoPairedSubtitles() {
        session.launch {
            playbackController.autoPairedSubtitles.collect { label ->
                controls.showNotice(AppText.get(R.string.player_auto_paired, label))
            }
        }
    }

    /** Playback-affecting settings: double-tap seek step, default speed/aspect ratio, and the Up Next countdown (0 = advance immediately). */
    private fun observePlaybackSettings() {
        val flow = playbackSettingsFlow ?: return
        session.launch {
            var appliedSkipSilence: Boolean? = null
            flow.collect { settings ->
                queue.countdownSeconds = settings.autoAdvanceCountdownSeconds
                session.ui.update {
                    it.copy(
                        seekStepMs = settings.seekDeltaSeconds * 1000L,
                        autoAdvanceTotalSeconds = if (settings.autoAdvanceCountdownSeconds > 0) settings.autoAdvanceCountdownSeconds else 0,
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
                choices.onSettings(settings)
                if (appliedSkipSilence != settings.skipSilenceEnabled) {
                    appliedSkipSilence = settings.skipSilenceEnabled
                    playbackController.setSkipSilenceEnabled(settings.skipSilenceEnabled)
                }
                playbackController.setPauseAtEndOfItems(settings.autoAdvanceCountdownSeconds != 0)
            }
        }
    }

    private fun observeCompatibilityMode() {
        session.launch {
            playbackController.isCompatibilityMode.collect { isCompat ->
                session.ui.update { it.copy(isCompatibilityMode = isCompat) }
            }
        }
        session.launch {
            playbackController.compatibilityNotice.collect { notice ->
                session.ui.update { it.copy(compatibilityNotice = notice) }
            }
        }
        session.launch {
            playbackController.decoderStrategy.collect { strategy ->
                session.ui.update { it.copy(decoderStrategy = strategy) }
            }
        }
        session.launch {
            playbackController.failedCodecName.collect { codec ->
                session.ui.update { it.copy(failedCodecName = codec) }
            }
        }
        session.launch {
            playbackController.failureReason.collect { reason ->
                session.ui.update { it.copy(failureReason = reason) }
            }
        }
    }

    private fun observeAudioEnhancements() {
        session.launch {
            audioEnhancementController.state.collect { enhancementState ->
                session.ui.update { it.copy(audioEnhancement = enhancementState) }
            }
        }
    }

    private fun observePlaybackState() {
        session.launch {
            playbackController.playbackState.collect { state ->
                // The Up Next countdown belongs to the player being parked at the end of a video, which the controller
                // reports as Ended for as long as it stays parked. Any other state means something else moved it on
                // (a headset's Next button, the notification, another app), and the countdown would then skip the video
                // the person just chose (audit FUNC-06).
                if (state !is DomainPlaybackState.Ended) queue.stopCountdownIfRunning()
                when (state) {
                    is DomainPlaybackState.Idle -> {
                        session.ui.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = false,
                                isEnded = false
                            )
                        }
                    }
                    is DomainPlaybackState.Buffering -> {
                        session.lastKnownPositionMs = state.positionMs
                        session.position.value = session.position.value.copy(currentPositionMs = state.positionMs)
                        val cur = session.ui.value
                        if (!cur.isBuffering || cur.isPlaying || cur.isEnded || cur.errorMessage != null) {
                            session.ui.update {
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
                        val cur = session.ui.value
                        val startedPlaying = state.isPlaying && !cur.isPlaying
                        session.lastKnownPositionMs = state.positionMs

                        // Update fast position stream without touching the UI state (eliminates 4 Hz PlayerScreen recomposition).
                        if (session.position.value.currentPositionMs != state.positionMs ||
                            session.position.value.bufferedPositionMs != state.bufferedPositionMs
                        ) {
                            session.position.value = PlayerPositionState(
                                currentPositionMs = state.positionMs,
                                bufferedPositionMs = state.bufferedPositionMs
                            )
                        }

                        seeking.isSeekable = state.isSeekable

                        val shouldUpdateUi = cur.isBuffering ||
                            cur.isEnded ||
                            cur.isPlaying != state.isPlaying ||
                            state.durationMs != cur.durationMs ||
                            state.playbackSpeed != cur.playbackSpeed ||
                            cur.errorMessage != null

                        if (shouldUpdateUi) {
                            session.ui.update {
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
                        if (state.isPlaying) {
                            sleep.onPlaying()
                            seeking.loopIfPastEnd(state.positionMs)
                            // Only (re)arm the 5 s timer when playback *starts*. The controller emits a new Ready
                            // state every 250 ms; rearming here on every tick would cancel the timer forever.
                            // Every user interaction re-arms it explicitly (tap, seek, sheet close, ...).
                            if (startedPlaying && session.ui.value.isControlsVisible) {
                                controls.scheduleAutoHide()
                            }
                        }
                    }
                    is DomainPlaybackState.Ended -> {
                        val loopStart = seeking.loopStartMs
                        if (loopStart != null) {
                            playbackController.seekTo(loopStart)
                            playbackController.play()
                            return@collect
                        }
                        session.lastKnownPositionMs = state.durationMs
                        session.position.value = session.position.value.copy(currentPositionMs = state.durationMs)
                        session.ui.update {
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
                        // The sleep timer's "end of this video" stops here: no countdown to the next one.
                        if (!sleep.stopsAtThisEnd) queue.handleAutoAdvanceOnEnded()
                    }
                    is DomainPlaybackState.Error -> {
                        session.ui.update {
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

    private fun observeTrackSelection() {
        session.launch {
            playbackController.trackSelection.collect { selection ->
                session.ui.update {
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

    // ---- the queue -----------------------------------------------------------------------------------------------------
    fun playQueue(items: List<DomainMediaItem>, startIndex: Int = 0, audioOnly: Boolean = false) { queue.playQueue(items, startIndex, audioOnly) }
    fun resumeQueue(items: List<DomainMediaItem>, startIndex: Int) { queue.resumeQueue(items, startIndex) }
    fun loadAndPlay(videoUri: String) { queue.loadAndPlay(videoUri) }
    fun openRouteVideo(videoUri: String) { queue.openRouteVideo(videoUri) }
    fun skipToNext() { queue.skipToNext() }
    fun skipToPrevious() { queue.skipToPrevious() }
    fun playNextImmediately() { queue.playNextImmediately() }
    fun replayCurrentItem() { queue.replayCurrentItem() }
    fun cancelAutoAdvance() { queue.cancelAutoAdvance() }
    fun setPlayMode(mode: PlayMode) { queue.setPlayMode(mode) }
    fun togglePlayMode() { queue.togglePlayMode() }
    fun jumpToQueueItem(index: Int) { queue.jumpToQueueItem(index) }
    fun moveQueueItem(fromIndex: Int, toIndex: Int) { queue.moveQueueItem(fromIndex, toIndex) }
    fun removeFromQueue(index: Int) { queue.removeFromQueue(index) }
    fun clearQueue() { queue.clearQueue() }
    fun undoClearQueue() { queue.undoClearQueue() }
    fun addToQueue(item: DomainMediaItem) { queue.addToQueue(item) }
    fun playNext(item: DomainMediaItem) { queue.playNext(item) }
    internal fun extractTitleFromUri(uri: String): String = queue.extractTitleFromUri(uri)

    // ---- moving within the video ---------------------------------------------------------------------------------------
    fun seekTo(positionMs: Long) { seeking.seekTo(positionMs) }
    fun seekRelative(deltaMs: Long, side: SeekTapSide? = null) { seeking.seekRelative(deltaMs, side) }
    fun onHorizontalSwipeSeekStart() { seeking.onHorizontalSwipeSeekStart() }
    fun onHorizontalSwipeSeek(deltaMs: Long) { seeking.onHorizontalSwipeSeek(deltaMs) }
    fun onHorizontalSwipeSeekCommit() { seeking.onHorizontalSwipeSeekCommit() }
    fun onHorizontalSwipeSeekCancel() { seeking.onHorizontalSwipeSeekCancel() }
    fun onScrubStart(positionMs: Long) { seeking.onScrubStart(positionMs) }
    fun onScrubMove(positionMs: Long) { seeking.onScrubMove(positionMs) }
    fun onScrubEnd() { seeking.onScrubEnd() }
    fun seekToChapter(chapter: org.aptura.player.domain.model.Chapter) { seeking.seekTo(chapter.startTimeMs) }
    fun seekToNextChapter() { seeking.seekToNextChapter() }
    fun seekToPreviousChapter() { seeking.seekToPreviousChapter() }
    fun setAbPointA() { seeking.setAbPointA() }
    fun setAbPointB() { seeking.setAbPointB() }
    fun clearAbRepeat() { seeking.clearAbRepeat() }
    fun stepFrame(forward: Boolean) { session.launch { playbackController.stepFrame(forward) } }

    // ---- controls and sheets -------------------------------------------------------------------------------------------
    fun toggleControlsVisibility() { controls.toggleControlsVisibility() }
    fun showControls() { controls.showControls() }
    fun pauseAutoHide(paused: Boolean) { controls.pauseAutoHide(paused) }
    fun setAccessibilityControlsPolicy(keepVisible: Boolean, autoHideDelayMs: Long) { controls.setAccessibilityControlsPolicy(keepVisible, autoHideDelayMs) }
    fun toggleLock() { controls.toggleLock() }
    fun triggerLockHint() { controls.triggerLockHint() }
    fun setVolumePercent(percent: Int) { controls.setVolumePercent(percent) }
    fun setBrightnessPercent(percent: Int) { controls.setBrightnessPercent(percent) }
    fun setSheet(sheet: PlayerSheet?) { controls.setSheet(sheet) }
    fun closeAllSheets() { setSheet(null) }
    fun showQueueSheet(visible: Boolean) { setSheet(if (visible) PlayerSheet.Queue else null) }
    fun setAudioSheetVisible(visible: Boolean) { setSheet(if (visible) PlayerSheet.Audio else null) }
    fun setSubtitleSheetVisible(visible: Boolean) { setSheet(if (visible) PlayerSheet.Subtitle else null) }
    fun setSpeedSheetVisible(visible: Boolean) { setSheet(if (visible) PlayerSheet.Speed else null) }
    fun setChaptersSheetVisible(visible: Boolean) { setSheet(if (visible) PlayerSheet.Chapters else null) }
    fun setAdvancedSheetVisible(visible: Boolean) { setSheet(if (visible) PlayerSheet.Advanced else null) }
    fun setWhyCompatibilitySheetVisible(visible: Boolean) { setSheet(if (visible) PlayerSheet.WhyCompatibility else null) }
    fun showWebSearchDialog(visible: Boolean) { setSheet(if (visible) PlayerSheet.WebSearch else null) }
    fun setAutoPairedSubtitleToast(message: String?) { controls.showNotice(message) }
    fun dismissAutoPairToast() { controls.showNotice(null) }
    fun dismissCompatibilityNotice() { session.ui.update { it.copy(compatibilityNotice = null) } }

    // ---- what a video remembers ----------------------------------------------------------------------------------------
    fun setPlaybackSpeed(speed: Float) { choices.setPlaybackSpeed(speed) }
    fun resetSpeedToDefault() { choices.resetSpeedToDefault() }
    fun startHoldSpeedBoost(boostSpeed: Float = 2.0f) { choices.startHoldSpeedBoost(boostSpeed) }
    fun endHoldSpeedBoost() { choices.endHoldSpeedBoost() }
    fun toggleResizeMode() { choices.toggleResizeMode() }
    fun setResizeMode(mode: AspectRatioMode) { choices.setResizeMode(mode) }
    fun resetResizeModeToDefault() { choices.resetResizeModeToDefault() }
    fun setDecoderStrategy(strategy: Int) { choices.setDecoderStrategy(strategy) }
    fun setSubtitleDelay(delayMs: Long) { choices.setSubtitleDelay(delayMs) }
    fun setAudioDelay(delayMs: Long) { choices.setAudioDelay(delayMs) }
    fun applyAudioDelayToAllVideos() { choices.applyAudioDelayToAllVideos() }
    fun resetAudioDelayToDefault() { choices.resetAudioDelayToDefault() }
    fun resetVideoPreferences() { choices.resetVideoPreferences() }
    fun setDelayStep(stepMs: Long) { session.ui.update { it.copy(delayStepMs = stepMs) } }
    fun setContrast(contrast: Float) { picture.setContrast(contrast) }
    fun setSaturation(saturation: Float) { picture.setSaturation(saturation) }
    fun setNightMode(enabled: Boolean, warmth: Float = 0.4f) { picture.setNightMode(enabled, warmth) }
    fun setRotationDegrees(degrees: Int) { picture.setRotationDegrees(degrees) }
    fun rotateVideo() { picture.rotateVideo() }
    fun setMirrorFlip(mirrored: Boolean) { picture.setMirrorFlip(mirrored) }
    fun toggleMirrorFlip() { picture.toggleMirrorFlip() }
    fun resetPictureAdjustments() { picture.resetPictureAdjustments() }

    // ---- chapters, bookmarks and the sleep timer -----------------------------------------------------------------------
    fun loadChapters(uri: String) { marks.loadChapters(uri) }
    fun addBookmark(note: String = "") { marks.addBookmark(note) }
    fun deleteBookmark(id: Long) { marks.deleteBookmark(id) }
    fun updateBookmarkNote(id: Long, note: String) { marks.updateBookmarkNote(id, note) }
    fun startSleepTimer(minutes: Int) { sleep.startSleepTimer(minutes) }
    fun extendSleepTimer(minutes: Int) { sleep.extendSleepTimer(minutes) }
    fun startSleepAtEndOfVideo() { sleep.startSleepAtEndOfVideo() }
    fun cancelSleepTimer() { sleep.cancelSleepTimer() }

    // ---- subtitles and sound --------------------------------------------------------------------------------

    fun addExternalSubtitle(
        uri: String,
        mimeType: String = when {
            uri.endsWith(".vtt", ignoreCase = true) -> "text/vtt"
            uri.endsWith(".ass", ignoreCase = true) || uri.endsWith(".ssa", ignoreCase = true) -> "text/x-ssa"
            else -> "application/x-subrip"
        },
        label: String = try {
            val name = File(uri).name
            if (name.isNotBlank()) name else AppText.get(R.string.common_external_subtitle)
        } catch (_: Throwable) {
            AppText.get(R.string.common_external_subtitle)
        }
    ) {
        session.launch {
            playbackController.addExternalSubtitle(uri, mimeType, label)
        }
    }

    fun addExternalSubtitles(files: List<DomainExternalSubtitle>) { subtitles.addExternalSubtitles(files) }
    fun removeExternalSubtitles() { subtitles.removeExternalSubtitles() }
    fun removeExternalSubtitle(trackLabel: String) { subtitles.removeExternalSubtitle(trackLabel) }
    fun setSubtitleFontSize(sizeSp: Int) { subtitles.setSubtitleFontSize(sizeSp) }
    fun setSubtitleTextColor(colorHex: String) { subtitles.setSubtitleTextColor(colorHex) }
    fun setSubtitleBackgroundEnabled(enabled: Boolean) { subtitles.setSubtitleBackgroundEnabled(enabled) }
    fun setSubtitleBackgroundOpacityPercent(percent: Int) { subtitles.setSubtitleBackgroundOpacityPercent(percent) }
    fun setSubtitleBottomOffsetPercent(percent: Int) { subtitles.setSubtitleBottomOffsetPercent(percent) }
    fun setSubtitleUseSystemStyle(enabled: Boolean) { subtitles.setSubtitleUseSystemStyle(enabled) }
    fun setSubtitleEncoding(encoding: String?) { subtitles.setSubtitleEncoding(encoding) }
    fun setCleanSearchQuery(query: String) { session.ui.update { it.copy(cleanSearchQuery = query) } }
    fun setRecentDownloadedSubtitle(subtitle: DetectedSidecarSubtitle?) { session.ui.update { it.copy(recentDownloadedSubtitle = subtitle) } }
    fun setEqualizerEnabled(enabled: Boolean) { audioEnhancementController.setEnabled(enabled) }
    fun setEqualizerPreset(preset: EqualizerPreset) { audioEnhancementController.setPreset(preset) }
    fun setEqualizerBandLevel(bandIndex: Int, levelMilliBels: Int) { audioEnhancementController.setBandLevel(bandIndex, levelMilliBels) }
    fun setBassBoost(percent: Int) { audioEnhancementController.setBassBoost(percent) }
    fun setVirtualizer(percent: Int) { audioEnhancementController.setVirtualizer(percent) }
    fun setLoudnessBoost(percent: Int) { audioEnhancementController.setLoudnessBoost(percent) }

    fun selectAudioTrack(index: Int?) {
        session.launch {
            playbackController.selectAudioTrack(index)
            setAudioSheetVisible(false)
        }
    }

    fun selectSubtitleTrack(index: Int?) {
        session.launch {
            playbackController.selectSubtitleTrack(index)
            setSubtitleSheetVisible(false)
        }
    }

    /** Turns audio-only mode on/off: stops decoding/rendering video (saves battery) while audio keeps playing. */
    fun setAudioOnly(enabled: Boolean) {
        session.ui.update { it.copy(isAudioOnly = enabled, isControlsVisible = true) }
        session.launch {
            playbackController.setVideoEnabled(!enabled)
        }
        if (enabled) controls.stopAutoHide() else controls.scheduleAutoHide()
    }

    /** Enables or disables Skip Silence on the active playback engine and persists the preference (FEAT-14). */
    fun setSkipSilenceEnabled(enabled: Boolean) {
        session.ui.update { it.copy(skipSilenceEnabled = enabled) }
        session.launch {
            playbackController.setSkipSilenceEnabled(enabled)
            settingsRepository?.updateSkipSilenceEnabled(enabled)
        }
    }

    // ---- playback as a whole --------------------------------------------------------------------------------

    fun togglePlayPause() {
        session.launch {
            if (session.ui.value.isEnded) {
                playbackController.seekTo(0L)
                playbackController.play()
                session.ui.update { it.copy(isEnded = false) }
            } else if (session.ui.value.isPlaying) {
                playbackController.pause()
            } else {
                playbackController.play()
            }
            controls.scheduleAutoHide()
        }
    }

    fun retryPlayback() {
        session.ui.update {
            it.copy(
                errorMessage = null,
                errorCode = null,
                errorTaxonomyCode = null,
                canSwitchToSoftware = false
            )
        }
        val currentUri = session.ui.value.videoUri
        session.launch {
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

    fun toggleStatsOverlay(visible: Boolean? = null) {
        var nextVisible = false
        session.ui.update {
            nextVisible = visible ?: !it.isStatsOverlayVisible
            it.copy(isStatsOverlayVisible = nextVisible)
        }
        playbackController.setStatsObservationActive(nextVisible)
    }

    /** Saves progress without touching playback; called when the app goes to the background (ON_STOP). */
    fun persistProgress() {
        saveProgress()
    }

    fun checkpointPlayback() {
        session.launch {
            playbackController.pause()
            saveProgress()
        }
    }

    /**
     * The person left the player. A picture nobody sees is paused; sound the person asked for on its own goes on while
     * they browse, with the library's bar to pause it (launch audit ADD-04). Unless they leave for another app
     * ([staysInApp] false): then nothing is left on screen to stop it.
     */
    fun onPlayerDismissed(staysInApp: Boolean = false) {
        playbackController.setStatsObservationActive(false)
        if (staysInApp && session.ui.value.isAudioOnly && session.ui.value.isPlaying) {
            saveProgress()
            return
        }
        queue.cancelAutoAdvance()
        session.launch {
            playbackController.pause()
            saveProgress()
        }
    }

    /** Closes the video that waits in the library's bar, keeping its position. */
    fun closePlayback() {
        queue.cancelAutoAdvance()
        session.launch {
            playbackController.pause()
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
        controls.cancelAll()
        seeking.cancelAll()
        // The sleep timer is left alone on purpose: it belongs to the playback controller, and the sound goes on
        // after this screen is gone (the task swiped out of Recents), so the timer must too.
        queue.cancelAutoAdvance()
        // The screen is gone for good (the task was swiped out of Recents) and the service plays on. The player was told
        // to park at the end of every video so this screen's Up Next countdown could run, and nothing is left to run it,
        // so it would stop at the end of the first video. Let it carry on to the next one by itself (audit FUNC-05,
        // interim step). The sleep timer's own "end of this video" stop is a separate flag and stays in force, and the
        // next screen tells the player again from the settings. With "Up next" off the player must go on parking, or it
        // would play videos nobody asked for (launch audit BUG-05).
        if (queue.countdownSeconds >= 0) persistScope.launch { playbackController.setPauseAtEndOfItems(false) }
        marks.cancelAll()
        choices.flushPendingSyncEdits()
        saveProgress()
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
