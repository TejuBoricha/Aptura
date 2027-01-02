@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder

/**
 * ExoPlayer's default shuffle order is a random permutation in which the playing item can sit anywhere; "next"
 * then only reaches the items AFTER it in that permutation, silently skipping the rest. Make the playing item
 * the head of the order so that one pass visits every other video exactly once.
 */
internal fun ExoPlayer.shuffleRemainingAfterCurrent() {
    val count = mediaItemCount
    if (count == 0) return
    val current = currentMediaItemIndex.coerceIn(0, count - 1)
    val others = (0 until count).filter { it != current }.shuffled()
    setShuffleOrder(DefaultShuffleOrder((listOf(current) + others).toIntArray(), System.nanoTime()))
}

/**
 * ExoPlayer puts a newly added item at a random place in the shuffle order, so "Play next" under shuffle played a
 * random video next (audit FUNC-10). Keep the order as it is, with the new item moved to right after the one
 * playing: the videos already played in this pass stay behind it, and the others follow, so the pass still
 * visits every video exactly once.
 */
internal fun ExoPlayer.placeInShuffleOrderRightAfterCurrent(newIndex: Int) {
    val timeline = currentTimeline
    val count = timeline.windowCount
    val current = currentMediaItemIndex
    if (count < 2 || newIndex !in 0 until count || current !in 0 until count) return

    // The order as it stands, read from its first video to its last.
    var first = current
    while (true) {
        val before = timeline.getPreviousWindowIndex(first, Player.REPEAT_MODE_OFF, /* shuffleModeEnabled = */ true)
        if (before == C.INDEX_UNSET) break
        first = before
    }
    val order = mutableListOf<Int>()
    var index = first
    while (index != C.INDEX_UNSET && order.size <= count) {
        order += index
        index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, /* shuffleModeEnabled = */ true)
    }
    if (order.size != count || order.toSet().size != count) return // not an order we understand: leave it as it is

    order.remove(newIndex)
    order.add(order.indexOf(current) + 1, newIndex)
    setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), System.nanoTime()))
}
