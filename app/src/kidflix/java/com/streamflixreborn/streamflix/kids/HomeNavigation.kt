package com.streamflixreborn.streamflix.kids

/** Owned by the shelf, independent of its recycled views and position in the feed. */
internal class ShelfCursor {
    private var column = 0

    var offset = 0
        private set

    fun remember(index: Int, left: Int = 0) {
        if (index < 0) return
        column = index
        offset = left.coerceAtLeast(0)
    }

    fun target(count: Int): Int = minOf(column, count - 1)
}

/** Discard bunched hold events after a slow frame, never discrete presses. */
internal class HomeRepeatGate {
    private var lastMove = 0L

    fun accept(repeatCount: Int, now: Long): Boolean {
        if (repeatCount > 0 && now - lastMove < 110L) return false
        lastMove = now
        return true
    }
}

internal fun rowScrollDelta(top: Int, bottom: Int, height: Int): Int = when {
    top < 0 -> top
    bottom > height -> bottom - height
    else -> 0
}
