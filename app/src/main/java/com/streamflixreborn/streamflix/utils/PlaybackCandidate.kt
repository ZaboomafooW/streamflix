package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video

internal enum class Outcome { DISCOVERED, RESOLVED, PREPARED, RENDERING, CONFIRMED, COMPLETED, FAILED, EXPIRED }

/** One resolution of one representation. Never shared across discovery keys or refreshes. */
internal class PlaybackCandidate(val order: Int, val representation: Int, val selectionId: String,
                                 val affinityId: String = selectionId, val requestId: Long = 0L,
                                 val primary: Boolean = false) {
    @Volatile var audio = AudioEvidence.UNKNOWN
    @Volatile var hasEnglishSubtitles = false
    @Volatile var supportedAudioLanguages: Set<String> = emptySet()
    @Volatile var supportedAudioTracks: List<TrackIntent> = emptyList()
    @Volatile var outcome = Outcome.DISCOVERED
        private set
    private var resolvedAt = 0L
    @Volatile var preparedAtMs: Long? = null
        private set

    @Synchronized fun resolved(now: Long) {
        resolvedAt = now
        preparedAtMs = null
        outcome = Outcome.RESOLVED
    }

    @Synchronized fun record(value: Outcome, now: Long = monotonicMs()) {
        if (outcome == Outcome.FAILED || outcome == Outcome.EXPIRED) return
        if (value == Outcome.PREPARED && preparedAtMs == null) preparedAtMs = now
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

internal val Video.Server.selectionId: String get() = candidate?.selectionId ?: preparedSelectionId ?: id
internal val Video.Server.sourceAffinityId: String get() = candidate?.affinityId ?: resolver?.let { identity(it.name, id) } ?: identity(id)

/** Exact presentation identity is independent of representation list order. */
internal fun Video.presentationIdentity(): String = identity(source, type.orEmpty(),
    headers.orEmpty().toSortedMap().entries.joinToString("") { identity(it.key, it.value) },
    (segmentToken != null).toString(), segmentToken?.encodedQuery.orEmpty(),
    extraBuffering.toString(), useServerSubtitleSetting.toString())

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

internal val sourceOrder = compareBy<Video.Server>({ it.candidate?.order }, { it.candidate?.representation }, { it.selectionId })

internal val selectionOrder = compareBy<Video.Server>(
    { it.candidate?.audio ?: AudioEvidence.UNKNOWN },
    { it.candidate?.primary != true },
    { it.candidate?.order }, { it.candidate?.representation }, { it.selectionId }
)

/** A matching saved role/locale is always ahead of the edition's defaults. */
private fun PlaybackCandidate.savedAudioRank(intent: TrackIntent?): Int {
    if (intent == null) return Int.MAX_VALUE
    val track = supportedAudioTracks.getOrNull(matchTrackIntent(intent, supportedAudioTracks) ?: return Int.MAX_VALUE)
        ?: return Int.MAX_VALUE
    val locale = if (normalizedLanguageTag(track.language) == normalizedLanguageTag(intent.language)) 0 else 4
    val label = if (track.label.equals(intent.label, true)) 0 else 2
    val channels = if (track.channels == intent.channels) 0 else 1
    return locale + label + channels
}

internal fun Video.Server.meetsPreferredAudio(intent: TrackIntent?): Boolean {
    if (!fresh()) return false
    val candidate = candidate ?: return false
    return if (intent == null) candidate.audio == AudioEvidence.ENGLISH ||
        candidate.supportedAudioLanguages.any { languageCode(it) == "en" }
    else candidate.savedAudioRank(intent) != Int.MAX_VALUE
}

/** Single comparator used for initial selection and recovery; no stale fallback pool. */
internal fun bestAutomaticCandidate(
    options: List<Video.Server>, defaults: List<String>, kids: Boolean, preferLanguage: Boolean,
    intent: TrackIntent?, hint: String?, eligible: (Video.Server) -> Boolean
): Video.Server? = options.filter { eligible(it) && it.fresh() }.minWithOrNull(compareBy<Video.Server>(
    { it.candidate?.savedAudioRank(intent) ?: Int.MAX_VALUE },
    {
        val candidate = it.candidate
        val languages = candidate?.supportedAudioLanguages.orEmpty()
        val evidence = candidate?.audio ?: AudioEvidence.UNKNOWN
        when {
            !preferLanguage -> 0
            kids -> kidflixAudioAndSubtitleRank(languages, evidence, defaults, candidate?.hasEnglishSubtitles == true)
            else -> automaticAudioRank(languages, evidence, defaults, kids = false)
        }
    },
    { if (hint != null && (it.sourceAffinityId == hint || it.selectionId == hint)) 0 else 1 },
    { kids && it.candidate?.primary != true },
    { it.candidate?.order ?: Int.MAX_VALUE }, { it.candidate?.representation ?: Int.MAX_VALUE },
    { it.selectionId }
))

/** A producer aggregates each owned lease without replacing another lease's target. */
internal class PreferredAudioDemand(private val speculativeIntent: TrackIntent?) {
    private data class Target(val intent: TrackIntent?, val eligible: (Video.Server) -> Boolean)
    private val targets = mutableMapOf<Long, Target>()
    private var leased = false
    private val changes = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    fun changed() { changes.trySend(Unit) }

    // One consumer per session. The final signal covers target expiry while primary
    // lookups were active. Closing drains the pending signal without a polling job.
    fun finishCoverage() {
        changed()
        changes.close()
    }

    suspend fun watchCoverage(check: suspend () -> Unit) {
        for (signal in changes) check()
    }

    @Synchronized fun add(id: Long, intent: TrackIntent?, eligible: (Video.Server) -> Boolean = { true }) {
        leased = true
        targets[id] = Target(intent, eligible)
        changed()
    }

    @Synchronized fun update(id: Long, intent: TrackIntent?) {
        targets[id]?.let { targets[id] = it.copy(intent = intent); changed() }
    }

    @Synchronized fun remove(id: Long) { targets.remove(id) }

    fun needs(servers: List<Video.Server>): Boolean {
        val consumers = synchronized(this) {
            if (leased) targets.values.toList() else listOf(Target(speculativeIntent) { true })
        }
        return consumers.any { target ->
            servers.none { target.eligible(it) && it.meetsPreferredAudio(target.intent) }
        }
    }
}
