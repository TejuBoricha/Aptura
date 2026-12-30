package org.aptura.player.ui.player

import kotlinx.coroutines.flow.update
import org.aptura.player.domain.usecase.SleepTimerState

/** Shows the sleep timer. The playback controller owns it (it outlives this screen); the UI state is a copy of it. */
internal class PlayerSleepTimer(private val session: PlayerSession) {

    private val ui = session.ui
    private val sleepTimer get() = session.player.sleepTimer

    fun observe() {
        session.launch { sleepTimer.state.collect { showSleepTimer(it) } }
    }

    /**
     * True when the timer stops playback at the end of this video. Both states count, because the timer may see the end
     * before or after the screen does; it disarms itself (it has to, with no screen left after the task is swiped away).
     */
    val stopsAtThisEnd: Boolean
        get() = sleepTimer.state.value.let { it == SleepTimerState.AtEndOfItem || it == SleepTimerState.StoppedAtEndOfItem }

    /** Resuming after a fired sleep timer dismisses the "+5 min" offer: the person chose to stay up. */
    fun onPlaying() {
        if (sleepTimer.state.value == SleepTimerState.Expired) dismissOffer()
    }

    /** The offer belongs to the video that was playing when the timer fired. */
    fun dismissOffer() {
        sleepTimer.dismissOffer()
        showSleepTimer()
    }

    /**
     * Copies the timer's state into the UI state. Called by the collector for the changes the timer makes by itself
     * (it fired, the video it waited for ended) and right after each command, so the screen never lags a tap.
     */
    private fun showSleepTimer(timer: SleepTimerState = sleepTimer.state.value) {
        ui.update {
            it.copy(
                sleepTimerEndsAtElapsedRealtime = (timer as? SleepTimerState.Counting)?.endsAtElapsedRealtime,
                sleepTimerTotalMs = (timer as? SleepTimerState.Counting)?.totalMs ?: 0L,
                sleepTimerExpired = timer == SleepTimerState.Expired,
                sleepAtEndOfVideo = timer == SleepTimerState.AtEndOfItem
            )
        }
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
            session.launch { session.player.play() }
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
}
