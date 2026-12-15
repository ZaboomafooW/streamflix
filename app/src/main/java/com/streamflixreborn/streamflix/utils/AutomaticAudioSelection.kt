package com.streamflixreborn.streamflix.utils

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Rank observed, supported dialogue languages, never provider labels.
 * Saved track intent is ranked separately; an unavailable saved intent must
 * not alter the edition's ordinary language order.
 */
internal fun automaticAudioRank(languages: Set<String>, evidence: AudioEvidence, preferences: List<String>, kids: Boolean): Int {
    val observed = languages.map(::languageCode).filter(String::isNotEmpty).toSet()
    val defaults = preferences.map(::languageCode).filter(String::isNotEmpty).distinct()
    val index = defaults.indexOfFirst { it in observed }
    if (!kids) return if (index >= 0) index else if (evidence == AudioEvidence.UNKNOWN) defaults.size else defaults.size + 1
    if ("en" in observed || evidence == AudioEvidence.ENGLISH) return 0
    if (evidence == AudioEvidence.UNKNOWN) return 1
    return if (index >= 0) 2 else 3
}

internal fun preferenceWaitMs(deadline: Long, now: Long): Long = (deadline - now).coerceAtLeast(0L)

/** One monotonic grace window per owned playback decision, not per discovery run. */
internal class AudioPreferenceWindow(private val ceilingMs: Long = 4000L) {
    private var deadline: Long? = null
    private var closed = false

    fun observeFallback(now: Long) {
        if (!closed && deadline == null) deadline = now + ceilingMs
    }

    fun remaining(now: Long): Long = if (closed) 0L else deadline?.let { preferenceWaitMs(it, now) } ?: 0L

    fun mayDispatch(now: Long, hasEligible: Boolean, hasTarget: Boolean, finished: Boolean, waitForTarget: Boolean): Boolean =
        hasEligible && (!waitForTarget || hasTarget || finished || remaining(now) == 0L)

    fun close() { closed = true }
}

/** Suspends on producer publication or loss of ownership, never on a stale UI copy.
 * The caller must re-read the producer after this returns, including on timeout.
 */
internal suspend fun <S, O : Any> awaitDecisionChange(
    snapshot: StateFlow<S>, owner: StateFlow<O>, expected: O, timeoutMs: Long?,
    ready: (S) -> Boolean
) {
    val await: suspend () -> Unit = {
        combine(snapshot, owner) { data, state -> state !== expected || ready(data) }.first { it }
        Unit
    }
    if (timeoutMs == null) await() else withTimeoutOrNull(timeoutMs) { await() }
}
