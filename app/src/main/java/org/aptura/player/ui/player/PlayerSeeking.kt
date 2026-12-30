package org.aptura.player.ui.player

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.AbRepeatState

/** Every way to move within a video: double taps, swipes, the seek bar, chapters and the A-B loop. */
internal class PlayerSeeking(private val session: PlayerSession, private val controls: ControlsVisibility) {

    private val ui = session.ui
    private val player = session.player

    /** False while the current video can only be played from the start; a new video is assumed to seek until it is ready. */
    var isSeekable = true

    private var seekFeedbackJob: Job? = null
    private var lastSeekTimestampMs: Long = 0L
    private var accumulatedSeekDeltaMs: Long = 0L
    private var accumulatedTargetPosMs: Long? = null
    private var swipeSeekStartPosMs: Long = 0L

    /** Nothing known about the video that was left may be applied to the next one. */
    fun onVideoChanged() {
        session.lastKnownPositionMs = 0L
        isSeekable = true
    }

    /** The start of a running A-B loop, or null when nothing loops. */
    val loopStartMs: Long?
        get() = ui.value.abRepeat.takeIf { it.isLooping && it.pointB != null }?.pointA

    /** Sends a running A-B loop back to its start once [positionMs] has passed its end. */
    suspend fun loopIfPastEnd(positionMs: Long) {
        val start = loopStartMs ?: return
        val end = ui.value.abRepeat.pointB ?: return
        if (positionMs >= end && !ui.value.isScrubbing) player.seekTo(start)
    }

    fun cancelAll() {
        seekFeedbackJob?.cancel()
    }

    /**
     * The furthest position a jump may ask for. The length of some videos (transport streams, damaged files) is unknown
     * and reported as 0; limiting a jump to that sent every one of them to 0:00 (launch audit BUG-01).
     */
    private fun seekLimitMs(): Long = ui.value.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE

    /** True, with a notice, when the player can only play this video from the start. */
    private fun refuseSeek(): Boolean {
        if (isSeekable) return false
        controls.showNotice(AppText.get(R.string.player_this_video_cant_be_skipped_through))
        controls.scheduleAutoHide()
        return true
    }

    fun seekRelative(deltaMs: Long, side: SeekTapSide? = null) {
        session.launch {
            if (refuseSeek()) return@launch
            val now = System.currentTimeMillis()
            val isSameDirection = (deltaMs > 0 && accumulatedSeekDeltaMs > 0) ||
                    (deltaMs < 0 && accumulatedSeekDeltaMs < 0)

            val shouldAccumulate = (seekFeedbackJob?.isActive == true || (now - lastSeekTimestampMs < PlayerViewModel.FEEDBACK_OVERLAY_DELAY_MS)) &&
                isSameDirection && accumulatedTargetPosMs != null
            val baseTarget = if (shouldAccumulate) {
                accumulatedSeekDeltaMs += deltaMs
                accumulatedTargetPosMs!!
            } else {
                accumulatedSeekDeltaMs = deltaMs
                if (session.lastKnownPositionMs > 0L) session.lastKnownPositionMs else ui.value.currentPositionMs
            }
            lastSeekTimestampMs = now

            val targetPos = (baseTarget + deltaMs).coerceIn(0L, seekLimitMs())
            accumulatedTargetPosMs = targetPos
            session.lastKnownPositionMs = targetPos

            player.seekTo(targetPos)

            val assignedSide = side ?: if (deltaMs < 0) SeekTapSide.LEFT else SeekTapSide.RIGHT

            ui.update {
                it.copy(
                    seekDeltaSeconds = (accumulatedSeekDeltaMs / 1000).toInt(),
                    doubleTapSeekSide = assignedSide
                )
            }

            seekFeedbackJob?.cancel()
            seekFeedbackJob = session.launch {
                delay(PlayerViewModel.FEEDBACK_OVERLAY_DELAY_MS)
                ui.update {
                    it.copy(
                        seekDeltaSeconds = null,
                        doubleTapSeekSide = null
                    )
                }
                accumulatedSeekDeltaMs = 0L
                accumulatedTargetPosMs = null
            }

            controls.scheduleAutoHide()
        }
    }

    fun onHorizontalSwipeSeekStart() {
        controls.stopAutoHide()
        // The UI copy of the position is not refreshed while the controls are hidden, so it can be minutes old (audit
        // FUNC-01). The last position the player reported is always current; it is 0 only before the first report.
        val startPos = if (session.lastKnownPositionMs > 0L) session.lastKnownPositionMs else ui.value.effectivePositionMs
        swipeSeekStartPosMs = startPos
        ui.update {
            it.copy(
                swipeSeekTargetMs = startPos,
                swipeSeekDeltaMs = 0L
            )
        }
    }

    fun onHorizontalSwipeSeek(deltaMs: Long) {
        val targetPos = (swipeSeekStartPosMs + deltaMs).coerceIn(0L, seekLimitMs())
        val effectiveDelta = targetPos - swipeSeekStartPosMs
        ui.update {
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
        val targetMs = ui.value.swipeSeekTargetMs ?: swipeSeekStartPosMs
        ui.update {
            it.copy(
                swipeSeekTargetMs = null,
                swipeSeekDeltaMs = null,
                currentPositionMs = targetMs
            )
        }
        session.lastKnownPositionMs = targetMs
        session.position.value = session.position.value.copy(currentPositionMs = targetMs)
        session.launch {
            player.seekTo(targetMs)
            controls.scheduleAutoHide()
        }
    }

    fun onHorizontalSwipeSeekCancel() {
        ui.update {
            it.copy(
                swipeSeekTargetMs = null,
                swipeSeekDeltaMs = null
            )
        }
        controls.scheduleAutoHide()
    }

    fun onScrubStart(positionMs: Long) {
        controls.stopAutoHide()
        ui.update {
            it.copy(
                isScrubbing = true,
                scrubPositionMs = positionMs.coerceIn(0L, it.durationMs.coerceAtLeast(0L))
            )
        }
    }

    fun onScrubMove(positionMs: Long) {
        ui.update {
            it.copy(
                scrubPositionMs = positionMs.coerceIn(0L, it.durationMs.coerceAtLeast(0L))
            )
        }
    }

    fun onScrubEnd() {
        // Without a length the bar has no positions, so letting go of it must not mean "go to 0:00".
        if (ui.value.durationMs <= 0L || refuseSeek()) {
            ui.update { it.copy(isScrubbing = false) }
            controls.scheduleAutoHide()
            return
        }
        val targetMs = ui.value.scrubPositionMs
        session.lastKnownPositionMs = targetMs
        session.position.value = session.position.value.copy(currentPositionMs = targetMs)
        ui.update { it.copy(isScrubbing = false) }
        session.launch {
            player.seekTo(targetMs)
            controls.scheduleAutoHide()
        }
    }

    fun seekTo(positionMs: Long) {
        val targetMs = positionMs.coerceIn(0L, seekLimitMs())
        if (targetMs > 0L && refuseSeek()) return
        session.lastKnownPositionMs = targetMs
        session.position.value = session.position.value.copy(currentPositionMs = targetMs)
        ui.update { it.copy(currentPositionMs = targetMs) }
        session.launch {
            player.seekTo(targetMs)
            controls.scheduleAutoHide()
        }
    }

    fun seekToNextChapter() {
        val chapters = ui.value.chapters
        if (chapters.isEmpty()) return
        val currentPos = session.currentPositionMs()
        val nextChapter = chapters.firstOrNull { it.startTimeMs > currentPos + 1000L }
        if (nextChapter != null) {
            seekTo(nextChapter.startTimeMs)
        }
    }

    fun seekToPreviousChapter() {
        val chapters = ui.value.chapters
        if (chapters.isEmpty()) return
        val currentPos = session.currentPositionMs()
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

    fun setAbPointA() {
        val current = session.currentPositionMs()
        ui.update {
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
        val current = session.currentPositionMs()
        val pointA = ui.value.abRepeat.pointA
        if (pointA != null && current > pointA) {
            ui.update {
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
        ui.update {
            it.copy(abRepeat = AbRepeatState())
        }
    }
}
