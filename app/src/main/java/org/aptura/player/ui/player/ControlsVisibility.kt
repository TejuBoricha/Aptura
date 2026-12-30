package org.aptura.player.ui.player

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update

/** When the controls, the sheets and the short messages over the picture come and go. */
internal class ControlsVisibility(private val session: PlayerSession) {

    private val ui = session.ui

    private var autoHideJob: Job? = null

    /** Set while a screen reader is on: hiding the controls would leave it nothing to focus (audit A11Y-01). */
    private var keepControlsVisible = false

    /** The auto-hide delay, lengthened when the person set a longer "time to take action" in system settings. */
    private var autoHideDelayMs = PlayerViewModel.AUTO_HIDE_DELAY_MS
    private var volumeFeedbackJob: Job? = null
    private var brightnessFeedbackJob: Job? = null
    private var lockHintJob: Job? = null

    /** One line over the picture that says what just happened. */
    fun showNotice(message: String?) {
        ui.update { it.copy(autoPairedSubtitleToast = message) }
    }

    /** Keeps the controls up until [scheduleAutoHide] is called again. */
    fun stopAutoHide() {
        autoHideJob?.cancel()
    }

    fun cancelAll() {
        autoHideJob?.cancel()
        volumeFeedbackJob?.cancel()
        brightnessFeedbackJob?.cancel()
        lockHintJob?.cancel()
    }

    fun setSheet(sheet: PlayerSheet?) {
        ui.update { it.copy(activeSheet = sheet) }
        if (sheet != null) autoHideJob?.cancel() else scheduleAutoHide()
    }

    fun triggerLockHint() {
        ui.update { it.copy(isLockHintVisible = true) }
        lockHintJob?.cancel()
        lockHintJob = session.launch {
            delay(1200L)
            ui.update { it.copy(isLockHintVisible = false) }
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
        this.autoHideDelayMs = autoHideDelayMs.coerceAtLeast(PlayerViewModel.AUTO_HIDE_DELAY_MS)
        ui.update { it.copy(isTouchExplorationActive = keepVisible) }
        if (keepVisible) {
            if (!ui.value.isLocked) showControls()
        } else {
            scheduleAutoHide()
        }
    }

    fun toggleControlsVisibility() {
        if (ui.value.isLocked) {
            triggerLockHint()
            return
        }
        val willBeVisible = !ui.value.isControlsVisible
        ui.update {
            it.copy(
                isControlsVisible = willBeVisible,
                currentPositionMs = if (willBeVisible && session.lastKnownPositionMs > 0L) session.lastKnownPositionMs else it.currentPositionMs
            )
        }
        if (willBeVisible) {
            scheduleAutoHide()
        } else {
            autoHideJob?.cancel()
        }
    }

    fun showControls() {
        if (!ui.value.isLocked) {
            ui.update {
                it.copy(
                    isControlsVisible = true,
                    currentPositionMs = if (session.lastKnownPositionMs > 0L) session.lastKnownPositionMs else it.currentPositionMs
                )
            }
            scheduleAutoHide()
        }
    }

    fun toggleLock() {
        val nextLockState = !ui.value.isLocked
        ui.update {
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

    fun setVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        ui.update { it.copy(volumePercent = clamped) }
        volumeFeedbackJob?.cancel()
        volumeFeedbackJob = session.launch {
            delay(PlayerViewModel.FEEDBACK_OVERLAY_DELAY_MS)
            ui.update { it.copy(volumePercent = null) }
        }
    }

    fun setBrightnessPercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        ui.update { it.copy(brightnessPercent = clamped) }
        brightnessFeedbackJob?.cancel()
        brightnessFeedbackJob = session.launch {
            delay(PlayerViewModel.FEEDBACK_OVERLAY_DELAY_MS)
            ui.update { it.copy(brightnessPercent = null) }
        }
    }

    fun pauseAutoHide(paused: Boolean) {
        if (paused) {
            autoHideJob?.cancel()
        } else {
            scheduleAutoHide()
        }
    }

    fun scheduleAutoHide() {
        autoHideJob?.cancel()
        if (keepControlsVisible) return
        if (ui.value.isPlaying &&
            !ui.value.isScrubbing &&
            !ui.value.isAnySheetVisible &&
            !ui.value.isAudioOnly &&
            ui.value.errorMessage == null
        ) {
            autoHideJob = session.launch {
                delay(autoHideDelayMs)
                if (ui.value.isPlaying && !keepControlsVisible) {
                    ui.update { it.copy(isControlsVisible = false) }
                }
            }
        }
    }
}
