package com.streamflixreborn.streamflix.fragments.player

/** Count only observed, contiguous video progression. Discontinuities break the window. */
internal class PlaybackConfirmationTracker(
    private val thresholdMs: Long = 10_000L,
    private val monotonicNowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    var rendered = false
        private set
    var confirmed = false
        private set
    private var since: Long? = null
    private var startPosition = 0L
    private var previous = 0L

    fun firstFrame() { rendered = true }

    fun sample(isPlaying: Boolean, position: Long): Boolean {
        if (confirmed || !rendered) return false
        if (!isPlaying) {
            positionDiscontinuity()
            return false
        }
        val now = monotonicNowMs()
        val start = since
        if (start == null || position <= previous) {
            since = now
            startPosition = position
        }
        previous = position
        if (now - (since ?: now) < thresholdMs || position - startPosition < thresholdMs / 4) return false
        confirmed = true
        return true
    }

    fun positionDiscontinuity() { since = null }
}
