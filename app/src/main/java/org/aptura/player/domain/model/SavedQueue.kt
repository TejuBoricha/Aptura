package org.aptura.player.domain.model

/** The queue as it was when the app was last playing, so it can come back after the app was closed (launch audit ADD-02). */
data class SavedQueue(
    val uris: List<String>,
    val currentIndex: Int
) {
    val currentUri: String? get() = uris.getOrNull(currentIndex)

    companion object {
        /** "Play all" on a big library makes a queue of everything; this much around the current video is enough. */
        const val MAX_ITEMS = 500
        private const val KEPT_BEFORE_CURRENT = 100

        /** Null when nothing is playing. */
        fun of(queue: DomainPlaybackQueue): SavedQueue? {
            if (queue.currentItem == null) return null
            val lastStart = (queue.items.size - MAX_ITEMS).coerceAtLeast(0)
            val start = (queue.currentIndex - KEPT_BEFORE_CURRENT).coerceIn(0, lastStart)
            return SavedQueue(
                uris = queue.items.subList(start, minOf(start + MAX_ITEMS, queue.items.size)).map { it.uri },
                currentIndex = queue.currentIndex - start
            )
        }
    }
}
