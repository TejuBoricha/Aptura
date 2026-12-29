package org.aptura.player.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange

/** The part of the height at the top, and at the bottom, that belongs to Android's own swipes. */
internal const val EDGE_FRACTION = 0.1f

/** Whether a touch at [y] starts where people pull down notifications or go Home, rather than on the picture. */
internal fun startsAtScreenEdge(y: Float, height: Int): Boolean =
    y < height * EDGE_FRACTION || y > height * (1f - EDGE_FRACTION)

/**
 * Vertical drags for brightness and volume, except those that start at the top or bottom edge: they are meant for the
 * notification shade or the Home gesture, and changed the picture or the sound by accident (launch audit IMP-16). What
 * counts is where the finger came down, not where the drag was recognised: a fast pull is well inside by then.
 */
internal suspend fun PointerInputScope.detectVerticalDragsAwayFromEdges(
    onDragStart: () -> Unit,
    onVerticalDrag: (change: PointerInputChange, dragAmount: Float) -> Unit
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (startsAtScreenEdge(down.position.y, size.height)) return@awaitEachGesture
    var overSlop = 0f
    val drag = awaitVerticalTouchSlopOrCancellation(down.id) { change, over ->
        change.consume()
        overSlop = over
    } ?: return@awaitEachGesture
    onDragStart()
    onVerticalDrag(drag, overSlop)
    verticalDrag(drag.id) { change -> onVerticalDrag(change, change.positionChange().y) }
}
