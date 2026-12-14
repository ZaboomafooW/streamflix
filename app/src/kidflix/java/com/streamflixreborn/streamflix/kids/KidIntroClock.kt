package com.streamflixreborn.streamflix.kids

/** Count visible frame time only. A stalled startup frame cannot consume the intro. */
internal class KidIntroClock {
    private var previous: Long? = null
    private var elapsed = 0L
    // The reveal stays complete while the loading wave repeats independently.
    val loadingWave: Float
        get() = if (elapsed < 1600L) -1f else ((elapsed - 1600L) % 1200L) / 1200f

    fun pause() { previous = null }
    fun advance(now: Long): Float {
        val delta = (now - (previous ?: now)).coerceIn(0L, 80L)
        previous = now
        elapsed += delta
        return elapsed.coerceAtMost(1600L) / 1600f
    }
}
