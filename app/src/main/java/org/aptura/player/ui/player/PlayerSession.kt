package org.aptura.player.ui.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.aptura.player.domain.repository.PlaybackController
import kotlin.coroutines.CoroutineContext

/**
 * What the parts of the player's view model share: the state the screen shows, the player, and where work runs. Each part
 * ([ControlsVisibility], [PlayerSeeking], [VideoChoices], [PlayerQueue] and the smaller ones) looks after its own fields and
 * changes only its own corner of [ui]; [PlayerViewModel] puts them together.
 */
internal class PlayerSession(
    val player: PlaybackController,
    private val scope: CoroutineScope,
    private val context: CoroutineContext,
    /** Outlives the screen: a last write started when the view model is cleared must still finish (audit P1-15). */
    val persistScope: CoroutineScope
) {
    val ui = MutableStateFlow(PlayerUiState())
    val position = MutableStateFlow(PlayerPositionState())

    /** Where the player last said it was. [ui] is not refreshed on every tick, so this is the one to trust. */
    var lastKnownPositionMs: Long = 0L

    fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(context, block = block)

    fun currentPositionMs(): Long =
        lastKnownPositionMs.takeIf { it > 0L }
            ?: position.value.currentPositionMs.takeIf { it > 0L }
            ?: ui.value.currentPositionMs
}
