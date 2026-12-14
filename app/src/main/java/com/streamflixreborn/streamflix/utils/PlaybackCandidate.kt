package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video

internal enum class Outcome { DISCOVERED, RESOLVED, PREPARED, RENDERING, CONFIRMED, COMPLETED, FAILED, EXPIRED }

/** One resolution of one representation. Never shared across discovery keys or refreshes. */
internal class PlaybackCandidate(val order: Int, val representation: Int = 0) {
    @Volatile var outcome = Outcome.DISCOVERED
        private set
    private var resolvedAt = 0L

    @Synchronized fun resolved(now: Long) {
        resolvedAt = now
        outcome = Outcome.RESOLVED
    }

    @Synchronized fun record(value: Outcome) {
        if (outcome == Outcome.FAILED || outcome == Outcome.EXPIRED) return
        outcome = value
    }

    @Synchronized fun reusable(now: Long): Boolean {
        if (outcome == Outcome.DISCOVERED || outcome == Outcome.RESOLVED) return false
        if (now - resolvedAt >= 60_000L) record(Outcome.EXPIRED)
        return outcome != Outcome.EXPIRED && outcome != Outcome.FAILED
    }
}

internal fun monotonicMs() = System.nanoTime() / 1_000_000L
internal fun Video.Server.fresh() = candidate?.reusable(monotonicMs()) != false
