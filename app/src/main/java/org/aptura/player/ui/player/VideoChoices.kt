package org.aptura.player.ui.player

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.domain.model.AbRepeatState
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.repository.MediaRepository
import org.aptura.player.domain.usecase.ItemStartSettings
import org.aptura.player.domain.usecase.PlaybackDefaults

/**
 * What each video remembers for itself (speed, aspect ratio, decoder, sound and subtitle offsets), and the defaults from
 * Settings for the videos without a choice of their own.
 */
internal class VideoChoices(
    private val session: PlayerSession,
    private val controls: ControlsVisibility,
    private val picture: PictureChoices,
    private val mediaRepository: MediaRepository,
    private val defaultDecoderFlow: Flow<Int>?,
    private val defaultAudioDelayFlow: Flow<Long>?,
    private val saveDefaultAudioDelay: (suspend (Long) -> Unit)?
) {
    private val ui = session.ui
    private val player = session.player

    private var audioSyncJob: Job? = null
    private var subtitleSyncJob: Job? = null
    private var hasPendingAudioSync: Boolean = false
    private var hasPendingSubtitleSync: Boolean = false

    /** Global defaults from Settings: used when a video has not overridden its own speed, aspect ratio, audio delay, or decoder. */
    private var defaultDecoderStrategy: Int = 0
    private var defaultPlaybackSpeed: Float = 1.0f
    private var defaultResizeMode: AspectRatioMode = AspectRatioMode.FIT
    private var defaultAudioDelayMs: Long = 0L

    /** Saved playback speed prior to a transient hold-for-2x gesture; null when not holding. */
    private var preHoldPlaybackSpeed: Float? = null

    /**
     * A player that applies each video's settings read the defaults itself. The first value a new screen loads is then no
     * news, and sending it could replace the playing video's own choice before the screen knows about that choice.
     */
    private var sendSpeedDefault = !player.appliesItemSettings

    fun observeDefaults() {
        observeDefaultDecoder()
        observeDefaultAudioDelay()
    }

    private fun observeDefaultAudioDelay() {
        val flow = defaultAudioDelayFlow ?: return
        session.launch {
            var send = !player.appliesItemSettings
            flow.distinctUntilChanged().collect { defaultDelay ->
                defaultAudioDelayMs = defaultDelay
                if (!ui.value.audioDelayOverridden) {
                    ui.update { it.copy(audioDelayMs = defaultDelay) }
                    if (send) player.setAudioDelay(defaultDelay)
                }
                send = true
            }
        }
    }

    private fun observeDefaultDecoder() {
        val flow = defaultDecoderFlow ?: return
        session.launch {
            var send = !player.appliesItemSettings
            flow.distinctUntilChanged().collect { default ->
                defaultDecoderStrategy = default
                // A new default applies to what is playing only if that video has no choice of its own.
                if (!ui.value.decoderOverridden) {
                    ui.update { it.copy(decoderStrategy = default) }
                    if (send) player.setDecoderStrategy(default)
                }
                send = true
            }
        }
    }

    /** New default speed and aspect ratio: they apply to what is playing only if that video has no choice of its own. */
    suspend fun onSettings(settings: ApturaSettings) {
        val previousSpeed = defaultPlaybackSpeed
        defaultPlaybackSpeed = settings.defaultPlaybackSpeed
        defaultResizeMode = AspectRatioMode.entries.getOrElse(settings.defaultResizeMode) { AspectRatioMode.FIT }
        ui.update {
            it.copy(
                resizeMode = if (!it.resizeModeOverridden) defaultResizeMode else it.resizeMode,
                playbackSpeed = if (!it.speedOverridden) defaultPlaybackSpeed else it.playbackSpeed
            )
        }
        if (sendSpeedDefault && !ui.value.speedOverridden && previousSpeed != defaultPlaybackSpeed) {
            player.setPlaybackSpeed(defaultPlaybackSpeed)
        }
        sendSpeedDefault = true
    }

    /**
     * Restores a video's saved preferences (aspect, speed, A/V delays, decoder) and, when [resume] is set,
     * its saved position with a 2 s pre-roll. Also clears state that must not leak between videos (A-B loop).
     *
     * With [adoptOnly] the settings are only shown by this screen: the player already has them (it is playing on from an
     * earlier screen), so nothing is sent to it and it is not moved. The same goes for a player that gives each video
     * its settings itself ([PlaybackController.appliesItemSettings]).
     */
    suspend fun applyItemPreferences(item: DomainMediaItem, resume: Boolean, adoptOnly: Boolean = false) {
        preHoldPlaybackSpeed = null
        // A debounced edit from the video we just left must not land on this one.
        audioSyncJob?.cancel()
        subtitleSyncJob?.cancel()
        val start = ItemStartSettings.of(
            item,
            PlaybackDefaults(defaultPlaybackSpeed, defaultDecoderStrategy, defaultAudioDelayMs)
        )
        val saved = picture.of(item.uri)
        ui.update {
            it.withShapeOf(item).copy(
                // Night mode is about the room, not the video, so it stays as it is.
                pictureAdjustment = saved.copy(
                    isNightModeEnabled = it.pictureAdjustment.isNightModeEnabled,
                    nightModeWarmth = it.pictureAdjustment.nightModeWarmth
                ),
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
        if (adoptOnly || player.appliesItemSettings) return
        player.setDecoderStrategy(start.decoderStrategy)
        player.setPlaybackSpeed(start.speed)
        player.setAudioDelay(start.audioDelayMs)
        player.setSubtitleDelay(start.subtitleDelayMs)
        if (resume) {
            start.startPositionMs?.let { player.seekTo(it) }
        }
    }

    /**
     * Shows the picture shape saved for [item], ahead of the rest of its settings. The player screen opens while the
     * video still loads, and a shape that only changes then can arrive just as the picture's surface is created.
     * Android loses that change, and the picture stayed in the shape of the video before.
     */
    fun showShapeOf(item: DomainMediaItem) {
        ui.update { it.withShapeOf(item) }
    }

    private fun PlayerUiState.withShapeOf(item: DomainMediaItem): PlayerUiState {
        val isOwn = item.resizeModeOverridden || item.resizeMode != "FIT"
        val saved = if (isOwn) AspectRatioMode.entries.firstOrNull { it.name == item.resizeMode } else null
        return copy(resizeMode = saved ?: defaultResizeMode, resizeModeOverridden = isOwn)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = (kotlin.math.round(speed.coerceIn(0.25f, 4.0f) * 100f) / 100f)
        preHoldPlaybackSpeed = null
        session.launch {
            player.setPlaybackSpeed(clamped)
            ui.update {
                it.copy(playbackSpeed = clamped, speedOverridden = true)
            }
            persistPlaybackPreferences()
            controls.scheduleAutoHide()
        }
    }

    /** Clears this video's playback speed override and reverts to the global Settings default (audit PLY-18). */
    fun resetSpeedToDefault() {
        preHoldPlaybackSpeed = null
        val targetSpeed = defaultPlaybackSpeed
        session.launch {
            player.setPlaybackSpeed(targetSpeed)
            ui.update {
                it.copy(playbackSpeed = targetSpeed, speedOverridden = false)
            }
            persistPlaybackPreferences()
            controls.scheduleAutoHide()
        }
    }

    /** Transiently boosts speed while the user holds the screen (FR-CTRL-004); never writes to Room DB. */
    fun startHoldSpeedBoost(boostSpeed: Float = 2.0f) {
        val currentSpeed = ui.value.playbackSpeed
        if (currentSpeed >= boostSpeed) return
        if (preHoldPlaybackSpeed == null) {
            preHoldPlaybackSpeed = currentSpeed
        }
        ui.update { it.copy(playbackSpeed = boostSpeed) }
        session.launch {
            player.setPlaybackSpeed(boostSpeed)
        }
    }

    /** Restores the exact pre-hold playback speed when the user releases or cancels a hold-for-2x gesture. */
    fun endHoldSpeedBoost() {
        val restoreSpeed = preHoldPlaybackSpeed ?: return
        preHoldPlaybackSpeed = null
        ui.update { it.copy(playbackSpeed = restoreSpeed) }
        session.launch {
            player.setPlaybackSpeed(restoreSpeed)
            controls.scheduleAutoHide()
        }
    }

    fun toggleResizeMode() {
        ui.update {
            it.copy(resizeMode = it.resizeMode.next(), resizeModeOverridden = true)
        }
        // One tap on an unlabelled icon: say what it chose (launch audit IMP-04).
        controls.showNotice(AppText.get(R.string.player_aspect_ratio_2, ui.value.resizeMode.label))
        persistPlaybackPreferences()
        controls.scheduleAutoHide()
    }

    fun setResizeMode(mode: AspectRatioMode) {
        ui.update {
            it.copy(resizeMode = mode, resizeModeOverridden = true)
        }
        persistPlaybackPreferences()
        controls.scheduleAutoHide()
    }

    /** Clears this video's aspect ratio override and reverts to the global Settings default (audit PLY-18). */
    fun resetResizeModeToDefault() {
        val targetMode = defaultResizeMode
        ui.update {
            it.copy(resizeMode = targetMode, resizeModeOverridden = false)
        }
        persistPlaybackPreferences()
        controls.scheduleAutoHide()
    }

    /**
     * Sync offsets are dragged in 50 ms steps. The value is shown immediately, but the player is only told after the
     * drag has been still for [PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS]: an audio offset inserts or drops PCM, so applying every step
     * garbled the sound, and every step also wrote the row and refreshed the playback stats.
     */
    fun setSubtitleDelay(delayMs: Long) {
        ui.update { it.copy(subtitleDelayMs = delayMs) }
        hasPendingSubtitleSync = true
        subtitleSyncJob?.cancel()
        subtitleSyncJob = session.launch {
            delay(PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS)
            player.setSubtitleDelay(delayMs)
            hasPendingSubtitleSync = false
            persistPlaybackPreferences()
        }
    }

    fun setAudioDelay(delayMs: Long) {
        ui.update { it.copy(audioDelayMs = delayMs, audioDelayOverridden = true) }
        hasPendingAudioSync = true
        audioSyncJob?.cancel()
        audioSyncJob = session.launch {
            delay(PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS)
            player.setAudioDelay(delayMs)
            hasPendingAudioSync = false
            persistPlaybackPreferences()
        }
    }

    /**
     * Applies the current audio sync offset to all videos by saving it as the Settings default and clearing
     * per-video audio sync overrides (ISSUE-012).
     */
    fun applyAudioDelayToAllVideos() {
        val targetDelayMs = ui.value.audioDelayMs
        audioSyncJob?.cancel()
        hasPendingAudioSync = false
        defaultAudioDelayMs = targetDelayMs
        ui.update { it.copy(audioDelayOverridden = false) }
        session.launch {
            player.setAudioDelay(targetDelayMs)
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
        ui.update { it.copy(audioDelayMs = targetDelayMs, audioDelayOverridden = false) }
        session.launch {
            player.setAudioDelay(targetDelayMs)
            persistPlaybackPreferences()
        }
    }

    /** The user picked a decoder in the player: that is THIS video's choice and never changes the Settings default. */
    fun setDecoderStrategy(strategy: Int) {
        ui.update { it.copy(decoderStrategy = strategy, decoderOverridden = true) }
        session.launch {
            player.setDecoderStrategy(strategy)
            persistPlaybackPreferences()
        }
    }

    fun resetVideoPreferences() {
        val uri = ui.value.videoUri
        if (uri.isNotBlank()) {
            preHoldPlaybackSpeed = null
            // The reset below sets the offsets to 0; a pending drag must not put them back afterwards.
            audioSyncJob?.cancel()
            subtitleSyncJob?.cancel()
            session.launch {
                mediaRepository.resetPlaybackPreferences(uri)
                player.setPlaybackSpeed(defaultPlaybackSpeed)
                player.setDecoderStrategy(defaultDecoderStrategy)
                player.setAudioDelay(defaultAudioDelayMs)
                player.setSubtitleDelay(0L)
                ui.update {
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
        val uri = ui.value.videoUri
        if (uri.isBlank()) return
        val state = ui.value
        val persistedSpeed = preHoldPlaybackSpeed ?: state.playbackSpeed
        session.launch { savePlaybackPreferences(uri, state, persistedSpeed) }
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

    /**
     * A sync drag can end inside the [PlayerViewModel.SYNC_APPLY_DEBOUNCE_MS] window. Closing the player cancels [viewModelScope], so
     * the pending job would neither reach the controller nor be saved; apply and save the last value from
     * [session.persistScope] instead, which is the scope built to outlive the screen.
     */
    fun flushPendingSyncEdits() {
        val audioPending = hasPendingAudioSync
        val subtitlePending = hasPendingSubtitleSync
        if (!audioPending && !subtitlePending) return
        hasPendingAudioSync = false
        hasPendingSubtitleSync = false
        val uri = ui.value.videoUri
        if (uri.isBlank()) return
        val state = ui.value
        session.persistScope.launch {
            if (audioPending) player.setAudioDelay(state.audioDelayMs)
            if (subtitlePending) player.setSubtitleDelay(state.subtitleDelayMs)
            savePlaybackPreferences(uri, state)
        }
    }
}
