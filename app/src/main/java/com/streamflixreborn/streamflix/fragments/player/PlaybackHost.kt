package com.streamflixreborn.streamflix.fragments.player

import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.models.Video

/** Optional in-process dependency supplied by the non-exported debug activity only. */
internal interface PlaybackHost {
    val directPlayback: Boolean get() = false
    val provider: Provider
    val originalLanguage: String? get() = null
    fun nowMs(): Long = com.streamflixreborn.streamflix.utils.monotonicMs()
    val limits: Deadlines
    fun event(name: String, server: Video.Server? = null)
}
