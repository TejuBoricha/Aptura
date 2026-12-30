package org.aptura.player.ui.player

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.AbRepeatState
import org.aptura.player.domain.model.AudioEnhancementState
import org.aptura.player.domain.model.DetectedSidecarSubtitle
import org.aptura.player.domain.model.PictureAdjustmentState
import org.aptura.player.domain.model.PlayMode

/**
 * Aspect ratio display modes for the video surface (FR-CTRL-005, SCR-010).
 */
enum class AspectRatioMode(@param:StringRes private val labelRes: Int) {
    FIT(R.string.common_fit),
    FILL(R.string.common_fill),
    ZOOM(R.string.common_zoom),
    FIXED_16_9(R.string.common_ratio_16_9),
    FIXED_4_3(R.string.common_ratio_4_3);

    val label: String get() = AppText.get(labelRes)

    fun next(): AspectRatioMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Edge side for double-tap seek gesture feedback (FR-CTRL-002).
 */
enum class SeekTapSide {
    LEFT,
    RIGHT
}

/**
 * Track metadata for audio and subtitle track selection sheets (FR-CTRL-009, SCR-010c/d).
 */
@Immutable
data class TrackInfo(
    val id: String,
    val index: Int,
    val label: String,
    val language: String? = null,
    val isSelected: Boolean = false,
    val isExternal: Boolean = false,
    /** False when the device has no decoder for this track: it is listed, but cannot be chosen (audit FUNC-10). */
    val isSupported: Boolean = true,
    val mimeType: String? = null
) {
    /** True for pre-rendered bitmap subtitle streams (Blu-ray PGS, DVD VobSub, DVB) where font/color styling does not apply. */
    val isImageSubtitle: Boolean
        get() = imageSubtitleFormatLabel != null

    val imageSubtitleFormatLabel: String?
        get() = when (mimeType?.lowercase(java.util.Locale.US)) {
            "application/pgs" -> "Blu-ray PGS"
            "application/vobsub" -> "DVD VobSub"
            "application/dvbsubs" -> "DVB"
            else -> null
        }
}

/**
 * Algebraic sum type representing the currently active modal sheet or dialog on the player screen.
 * Conforms to Aptura Coding Standards §6 (eliminating boolean explosion & illegal overlapping states).
 */
sealed interface PlayerSheet {
    data object Audio : PlayerSheet
    data object Subtitle : PlayerSheet
    data object Speed : PlayerSheet
    data object Advanced : PlayerSheet
    data object Queue : PlayerSheet
    data object WhyCompatibility : PlayerSheet
    data object WebSearch : PlayerSheet
    data object Chapters : PlayerSheet
}

/**
 * Fast-changing playback position separated from [PlayerUiState] so 250 ms position ticks
 * only invalidate the leaf time label and scrubber draw phase without recomposing [PlayerScreen].
 */
@Immutable
data class PlayerPositionState(
    val currentPositionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L
)

/**
 * Immutable UI state for the video player screen (SCR-010).
 * Backed by Unidirectional Data Flow (UDF) from PlayerViewModel.
 */
@Immutable
data class PlayerUiState(
    val videoUri: String = "",
    val videoTitle: String = "",
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    /** True when [playbackSpeed] is this video's own choice rather than the Settings default (audit PLY-18). */
    val speedOverridden: Boolean = false,
    val playMode: PlayMode = PlayMode.NORMAL,
    val isControlsVisible: Boolean = true,
    val isLocked: Boolean = false,
    val resizeMode: AspectRatioMode = AspectRatioMode.FIT,
    /** True when [resizeMode] is this video's own choice rather than the Settings default (audit PLY-18). */
    val resizeModeOverridden: Boolean = false,
    val audioTracks: List<TrackInfo> = emptyList(),
    val subtitleTracks: List<TrackInfo> = emptyList(),
    val selectedAudioTrackIndex: Int? = null,
    val selectedSubtitleTrackIndex: Int? = null,
    val activeSheet: PlayerSheet? = null,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val subtitleDelayMs: Long = 0L,
    val audioDelayMs: Long = 0L,
    /** True when [audioDelayMs] is this video's own choice rather than the Settings default (ISSUE-012). */
    val audioDelayOverridden: Boolean = false,
    val delayStepMs: Long = 50L,
    val audioEnhancement: AudioEnhancementState = AudioEnhancementState(),
    val pictureAdjustment: PictureAdjustmentState = PictureAdjustmentState(),
    val abRepeat: AbRepeatState = AbRepeatState(),
    /**
     * When the timed sleep countdown pauses playback, on the ViewModel's monotonic clock. The view derives the
     * countdown from this while it is on screen; the ViewModel never ticks just to refresh the UI.
     */
    val sleepTimerEndsAtElapsedRealtime: Long? = null,
    /**
     * How long the running countdown was set for, extensions included, or 0 when none runs. The sheet draws "what is
     * left of it" and marks the preset that was chosen; it is never used to decide when playback pauses.
     */
    val sleepTimerTotalMs: Long = 0L,
    /** The timed sleep timer has fired: playback is paused, and the UI offers five more minutes instead of a dead end. */
    val sleepTimerExpired: Boolean = false,
    /** The sleep timer is set to pause when this video ends rather than after a time. */
    val sleepAtEndOfVideo: Boolean = false,
    val volumePercent: Int? = null,
    val brightnessPercent: Int? = null,
    val seekDeltaSeconds: Int? = null,
    val doubleTapSeekSide: SeekTapSide? = null,
    val swipeSeekTargetMs: Long? = null,
    val swipeSeekDeltaMs: Long? = null,
    val isLockHintVisible: Boolean = false,
    val errorMessage: String? = null,
    val errorCode: String? = null,
    val errorTaxonomyCode: String? = null,
    val canSwitchToSoftware: Boolean = false,
    val isCompatibilityMode: Boolean = false,
    val compatibilityNotice: String? = null,
    val isRecoverableError: Boolean = true,
    val isScrubbing: Boolean = false,
    val scrubPositionMs: Long = 0L,
    val autoAdvanceCountdownSeconds: Int? = null,
    val autoAdvanceTotalSeconds: Int = 10,
    val nextItemTitle: String? = null,
    val subtitleFontSizeSp: Int = 18,
    val subtitleTextColorHex: String = "#FFFFFF",
    val subtitleBackgroundEnabled: Boolean = false,
    val subtitleBackgroundOpacityPercent: Int = 70,
    val subtitleBottomOffsetPercent: Int = 9,
    val subtitleUseSystemStyle: Boolean = true,
    val subtitleEncoding: String? = null,
    val bookmarks: List<org.aptura.player.domain.model.Bookmark> = emptyList(),
    /** The decoder in effect for the current video (its own choice, else the Settings default, else a fallback). */
    val decoderStrategy: Int = 0,
    /** True when [decoderStrategy] is this video's own choice rather than the Settings default. */
    val decoderOverridden: Boolean = false,
    val cleanSearchQuery: String = "",
    val sanitizedTitle: String = "",
    val recentDownloadedSubtitle: DetectedSidecarSubtitle? = null,
    val autoPairedSubtitleToast: String? = null,
    val queueItems: List<org.aptura.player.domain.model.DomainMediaItem> = emptyList(),
    val currentQueueIndex: Int = -1,
    val nextItemDurationMs: Long? = null,
    val nextItemUri: String? = null,
    val isStatsOverlayVisible: Boolean = false,
    val playbackStats: org.aptura.player.domain.model.PlaybackStatsInfo = org.aptura.player.domain.model.PlaybackStatsInfo(),
    val failedCodecName: String? = null,
    val failureReason: String? = null,
    /** Double-tap / transport seek step from Settings (was hard-coded to 10 s). */
    val seekStepMs: Long = 10_000L,
    /** Audio-only mode: video is not decoded or rendered; audio keeps playing. */
    val isAudioOnly: Boolean = false,
    /** Skip silence: trims dead air and silent pauses during playback (FEAT-14). */
    val skipSilenceEnabled: Boolean = false,
    val swapSwipeGestures: Boolean = false,
    val volumeGestureEnabled: Boolean = true,
    val brightnessGestureEnabled: Boolean = true,
    val swipeToSeekEnabled: Boolean = true,
    val doubleTapToSeekEnabled: Boolean = true,
    val holdFor2xSpeedEnabled: Boolean = true,
    val holdToUnlockEnabled: Boolean = true,
    val isTouchExplorationActive: Boolean = false,
    val matchVideoOrientation: Boolean = true,
    val chapters: List<org.aptura.player.domain.model.Chapter> = emptyList()
) {
    // Computed property compatibility bridges for Compose bindings & legacy tests
    val isAudioSheetVisible: Boolean get() = activeSheet == PlayerSheet.Audio
    val isSubtitleSheetVisible: Boolean get() = activeSheet == PlayerSheet.Subtitle
    val isSpeedSheetVisible: Boolean get() = activeSheet == PlayerSheet.Speed
    val isAdvancedSheetVisible: Boolean get() = activeSheet == PlayerSheet.Advanced
    val isQueueSheetVisible: Boolean get() = activeSheet == PlayerSheet.Queue
    val isWhyCompatibilitySheetVisible: Boolean get() = activeSheet == PlayerSheet.WhyCompatibility
    val isWebSearchDialogVisible: Boolean get() = activeSheet == PlayerSheet.WebSearch
    val isChaptersSheetVisible: Boolean get() = activeSheet == PlayerSheet.Chapters

    val currentChapter: org.aptura.player.domain.model.Chapter?
        get() {
            if (chapters.isEmpty()) return null
            val pos = effectivePositionMs
            return chapters.lastOrNull { it.startTimeMs <= pos } ?: chapters.firstOrNull()
        }

    val isAnySheetVisible: Boolean get() = activeSheet != null

    fun countActiveModals(): Int = if (activeSheet != null) 1 else 0

    val effectivePositionMs: Long
        get() = if (isScrubbing) scrubPositionMs else currentPositionMs

    val progressFraction: Float
        get() = if (durationMs > 0L) {
            (effectivePositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f

    val bufferedFraction: Float
        get() = if (durationMs > 0L) {
            (bufferedPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f
}
