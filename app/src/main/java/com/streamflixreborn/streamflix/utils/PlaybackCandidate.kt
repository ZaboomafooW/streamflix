package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video

internal enum class Outcome { DISCOVERED, RESOLVED, PREPARED, RENDERING, CONFIRMED, COMPLETED, FAILED, EXPIRED }

/** One resolution of one representation. Never shared across discovery keys or refreshes. */
internal class PlaybackCandidate(val order: Int, val representation: Int, val selectionId: String) {
    @Volatile var audio = AudioEvidence.UNKNOWN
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

// Only opaque IDs travel through MediaMetadata. Neither signed URLs nor headers are logged.
internal fun identity(vararg fields: String): String =
    java.util.UUID.nameUUIDFromBytes(fields.joinToString("") { "${it.length}:$it" }.toByteArray()).toString()

internal val Video.Server.selectionId: String get() = candidate?.selectionId ?: id

internal fun Video.representations(): List<Video> =
    (listOf(copy(alternateSources = emptyList())) + alternateSources)
        .distinctBy { Triple(it.source, it.type, it.headers) }

internal enum class AudioEvidence { ENGLISH, UNKNOWN, OTHER }

internal fun audioEvidence(tracks: List<Pair<String?, String?>>): AudioEvidence {
    var unknown = tracks.isEmpty()
    for ((tag, label) in tracks) {
        val language = languageCode(tag.orEmpty()).ifEmpty {
            label.orEmpty().trim().lowercase().substringBefore(" ").substringBefore("(")
        }
        when (language) {
            "en", "eng", "english" -> return AudioEvidence.ENGLISH
            "italiano", "italian", "spanish", "español", "french", "german", "japanese" -> Unit
            else -> if (language.length !in 2..3 || language.any { it !in 'a'..'z' } ||
                language in listOf("und", "mul", "zxx")) unknown = true
        }
    }
    return if (unknown) AudioEvidence.UNKNOWN else AudioEvidence.OTHER
}

internal val selectionOrder = compareBy<Video.Server>(
    { it.candidate?.audio ?: AudioEvidence.UNKNOWN },
    { it.candidate?.order }, { it.candidate?.representation }
)
