package com.streamflixreborn.streamflix.kids

/** Count visible frame time only. A stalled startup frame cannot consume the intro. */
internal class KidIntroClock {
    private var previous: Long? = null
    private var elapsed = 0L
    // The reveal stays complete while the loading wave repeats independently.
    val loadingWave: Float
        get() = if (elapsed < 3200L) -1f else ((elapsed - 3200L) % 2880L) / 2880f

    fun pause() { previous = null }
    fun advance(now: Long): Float {
        val delta = (now - (previous ?: now)).coerceIn(0L, 80L)
        previous = now
        elapsed += delta
        return elapsed.coerceAtMost(3200L) / 3200f
    }
}

/** Home pages can be rebuilt in the same session without running the launch intro again. */
internal class KidLaunchIntro {
    private var finished = false

    fun shouldShow() = !finished

    fun complete() {
        finished = true
    }
}
