package org.aptura.player.ui.player

import org.aptura.player.domain.model.DetectedSidecarSubtitle
import org.aptura.player.domain.model.EqualizerPreset

/**
 * Everything a person can do in the player. [PlayerScreen] shows a [PlayerUiState] and reports what was done through one
 * callback, so a new control does not add a parameter to every layer between the button and the view model.
 */
sealed interface PlayerEvent {

    /** For the app around the player: leaving it, other apps, small messages. The view model does not see these. */
    sealed interface ForApp : PlayerEvent

    // Moving between screens
    data object Back : ForApp
    data object EnterPip : ForApp

    // Playing
    data object PlayPause : PlayerEvent
    data object Retry : PlayerEvent
    data object Replay : PlayerEvent
    data object SkipNext : PlayerEvent
    data object SkipPrevious : PlayerEvent
    data object NextPlayMode : PlayerEvent
    data object PlayNextNow : PlayerEvent
    data object CancelUpNext : PlayerEvent
    data class SetAudioOnly(val enabled: Boolean) : PlayerEvent

    // Moving within the video
    data class SeekBy(val deltaMs: Long, val side: SeekTapSide? = null) : PlayerEvent
    data object SwipeSeekStart : PlayerEvent
    data class SwipeSeekMove(val deltaMs: Long) : PlayerEvent
    data object SwipeSeekCommit : PlayerEvent
    data object SwipeSeekCancel : PlayerEvent
    data class ScrubStart(val positionMs: Long) : PlayerEvent
    data class ScrubMove(val positionMs: Long) : PlayerEvent
    data object ScrubEnd : PlayerEvent
    data class StepFrame(val forward: Boolean) : PlayerEvent
    data object NextChapter : PlayerEvent
    data object PreviousChapter : PlayerEvent
    data object SetLoopStart : PlayerEvent
    data object SetLoopEnd : PlayerEvent
    data object ClearLoop : PlayerEvent

    // Controls, sheets and messages
    data object ToggleControls : PlayerEvent
    data object ShowControls : PlayerEvent
    data class PauseAutoHide(val paused: Boolean) : PlayerEvent
    data class SetControlsPolicy(val keepVisible: Boolean, val autoHideMs: Long) : PlayerEvent
    data object ToggleLock : PlayerEvent
    data object ShowLockHint : PlayerEvent
    data class ShowSheet(val sheet: PlayerSheet?) : PlayerEvent
    data class VolumeChanged(val percent: Int) : PlayerEvent
    data class BrightnessChanged(val percent: Int) : PlayerEvent
    data object DismissNotice : PlayerEvent
    data object DismissCompatibilityNotice : PlayerEvent
    data object ToggleStats : PlayerEvent

    // Speed, picture and decoder
    data class SetSpeed(val speed: Float) : PlayerEvent
    data object ResetSpeed : PlayerEvent
    data object StartHoldSpeed : PlayerEvent
    data object EndHoldSpeed : PlayerEvent
    data object NextResizeMode : PlayerEvent
    data class SetResizeMode(val mode: AspectRatioMode) : PlayerEvent
    data object ResetResizeMode : PlayerEvent
    data class SetDecoder(val strategy: Int) : PlayerEvent
    data class SetContrast(val contrast: Float) : PlayerEvent
    data class SetSaturation(val saturation: Float) : PlayerEvent
    data class SetNightMode(val enabled: Boolean) : PlayerEvent
    data class SetNightWarmth(val warmth: Float) : PlayerEvent
    data class SetRotation(val degrees: Int) : PlayerEvent
    data class SetMirrored(val mirrored: Boolean) : PlayerEvent
    data object ResetPicture : PlayerEvent
    data object ResetVideoChoices : PlayerEvent

    // Sound
    data class SelectAudioTrack(val index: Int?) : PlayerEvent
    data class SetAudioDelay(val delayMs: Long) : PlayerEvent
    data object ApplyAudioDelayToAll : PlayerEvent
    data object ResetAudioDelay : PlayerEvent
    data class SetSkipSilence(val enabled: Boolean) : PlayerEvent
    data class SetEqualizerEnabled(val enabled: Boolean) : PlayerEvent
    data class SetEqualizerPreset(val preset: EqualizerPreset) : PlayerEvent
    data class SetEqualizerBand(val bandIndex: Int, val levelMilliBels: Int) : PlayerEvent
    data class SetBassBoost(val percent: Int) : PlayerEvent
    data class SetVirtualizer(val percent: Int) : PlayerEvent
    data class SetLoudnessBoost(val percent: Int) : PlayerEvent

    // Subtitles
    data class SelectSubtitleTrack(val index: Int?) : PlayerEvent
    data class SetSubtitleDelay(val delayMs: Long) : PlayerEvent
    data class AddSubtitleFile(val uri: String, val mimeType: String, val label: String) : PlayerEvent
    data class RemoveSubtitleFile(val label: String) : PlayerEvent
    data class SetSubtitleFontSize(val sizeSp: Int) : PlayerEvent
    data class SetSubtitleTextColor(val colorHex: String) : PlayerEvent
    data class SetSubtitleBackground(val enabled: Boolean) : PlayerEvent
    data class SetSubtitleBackgroundOpacity(val percent: Int) : PlayerEvent
    data class SetSubtitleBottomOffset(val percent: Int) : PlayerEvent
    data class SetSubtitleSystemStyle(val enabled: Boolean) : PlayerEvent
    data class SetSubtitleEncoding(val encoding: String?) : PlayerEvent
    data class SearchWebForSubtitles(val query: String, val provider: Int) : ForApp
    data class AttachRecentSubtitle(val subtitle: DetectedSidecarSubtitle) : ForApp
    data object DismissRecentSubtitle : PlayerEvent

    // Sleep timer and bookmarks
    data class StartSleepTimer(val minutes: Int) : PlayerEvent
    data class ExtendSleepTimer(val minutes: Int) : PlayerEvent
    data object SleepAtEndOfVideo : PlayerEvent
    data object CancelSleepTimer : PlayerEvent
    data object AddBookmark : PlayerEvent
    data class UpdateBookmarkNote(val id: Long, val note: String) : PlayerEvent
    data class DeleteBookmark(val id: Long) : PlayerEvent

    // The queue
    data class JumpToQueueItem(val index: Int) : PlayerEvent
    data class MoveQueueItem(val from: Int, val to: Int) : PlayerEvent
    data class RemoveQueueItem(val index: Int) : PlayerEvent
    data object ClearQueue : PlayerEvent
    data object UndoClearQueue : PlayerEvent
}
