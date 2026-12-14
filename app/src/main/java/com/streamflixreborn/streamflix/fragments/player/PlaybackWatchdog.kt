package com.streamflixreborn.streamflix.fragments.player

/** Provisional TV defaults. Time is monotonic and only eligible samples count. */
data class Deadlines(val startupMs: Long = 30_000, val stallMs: Long = 20_000)

internal class PlaybackTimeout(val stage: Stage) : java.io.IOException(stage.name) {
    enum class Stage { FIRST_FRAME, PROGRESS }
}

internal class PlaybackWatchdog(private val limits: Deadlines) {
    private var lastProgress: Long? = null
    private var previous = 0L
    private var seenFrame = false
    private var failed = false

    fun interrupt() { lastProgress = null }

    fun poll(now: Long, eligible: Boolean, rendered: Boolean, playing: Boolean, position: Long): PlaybackTimeout? {
        if (failed) return null
        if (!eligible) {
            interrupt()
            return null
        }
        if (lastProgress == null || rendered && (!seenFrame || playing && position > previous)) {
            lastProgress = now
        }
        seenFrame = rendered
        previous = position
        if (now - checkNotNull(lastProgress) < (if (rendered) limits.stallMs else limits.startupMs)) return null
        failed = true
        return PlaybackTimeout(if (rendered) PlaybackTimeout.Stage.PROGRESS else PlaybackTimeout.Stage.FIRST_FRAME)
    }
}
