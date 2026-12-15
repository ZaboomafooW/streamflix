package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video

internal enum class Outcome { DISCOVERED, RESOLVED, PREPARED, RENDERING, CONFIRMED, COMPLETED, FAILED, EXPIRED }

/** One resolution of one representation. Never shared across discovery keys or refreshes. */
internal class PlaybackCandidate(val order: Int, val representation: Int, val selectionId: String) {
    @Volatile var audio = AudioEvidence.UNKNOWN
    @Volatile var supportedAudioLanguages: Set<String> = emptySet()
    @Volatile var supportedAudioTracks: List<TrackIntent> = emptyList()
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

private data class RepresentationKey(
    val source: String, val type: String?, val headers: Map<String, String>?,
    val segmentToken: Video.SegmentToken?, val extraBuffering: Boolean, val useServerSubtitleSetting: Boolean
)

internal fun Video.representations(): List<Video> =
    (listOf(copy(alternateSources = emptyList())) + alternateSources)
        .groupBy { RepresentationKey(it.source, it.type, it.headers, it.segmentToken, it.extraBuffering, it.useServerSubtitleSetting) }
        .values.map { group ->
            group.first().copy(alternateSources = emptyList(),
                subtitles = group.fold(emptyList<Video.Subtitle>()) { acc, video -> mergeSubtitles(acc, video.subtitles) })
        }

internal val sourceOrder = compareBy<Video.Server>({ it.candidate?.order }, { it.candidate?.representation })

internal val selectionOrder = compareBy<Video.Server>(
    { it.candidate?.audio ?: AudioEvidence.UNKNOWN },
    { it.candidate?.order }, { it.candidate?.representation }
)

internal fun Video.Server.meetsPreferredAudio(intent: TrackIntent?): Boolean {
    if (!fresh()) return false
    val candidate = candidate ?: return false
    return if (intent == null) candidate.audio == AudioEvidence.ENGLISH
    else matchTrackIntent(intent, candidate.supportedAudioTracks) != null
}

/** A producer aggregates each owned lease without replacing another lease's target. */
internal class PreferredAudioDemand(private val speculativeIntent: TrackIntent?) {
    private val targets = mutableMapOf<Long, TrackIntent?>()

    @Synchronized fun add(id: Long, intent: TrackIntent?) { targets[id] = intent }
    @Synchronized fun remove(id: Long) { targets.remove(id) }
    fun needs(servers: List<Video.Server>): Boolean {
        val intents = synchronized(this) { targets.values.toList().ifEmpty { listOf(speculativeIntent) } }
        return intents.any { intent -> servers.none { it.meetsPreferredAudio(intent) } }
    }
}
