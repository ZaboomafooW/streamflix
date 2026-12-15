package com.streamflixreborn.streamflix.utils

/** Rank observed, supported dialogue languages, never provider labels. */
internal fun automaticAudioRank(languages: Set<String>, evidence: AudioEvidence, preferences: List<String>, kids: Boolean): Int {
    val index = preferences.indexOfFirst { it in languages }
    if (!kids) return if (index >= 0) index else if (evidence == AudioEvidence.UNKNOWN) preferences.size else preferences.size + 1
    if ("en" in languages || evidence == AudioEvidence.ENGLISH) return 0
    if (evidence == AudioEvidence.UNKNOWN) return 1
    return if (index >= 0) 2 else 3
}

internal fun preferenceWaitMs(deadline: Long, now: Long): Long = (deadline - now).coerceAtLeast(0L)
