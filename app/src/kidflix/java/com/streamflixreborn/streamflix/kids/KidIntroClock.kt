package com.streamflixreborn.streamflix.kids

/** Count visible frame time only. A stalled startup frame cannot consume the intro. */
internal class KidIntroClock {
    private var previous: Long? = null
    private var elapsed = 0L
    fun pause() { previous = null }
    fun advance(now: Long): Float {
        val delta = (now - (previous ?: now)).coerceIn(0L, 80L)
        previous = now
        elapsed = (elapsed + delta).coerceAtMost(1600L)
        return elapsed / 1600f
    }
}
