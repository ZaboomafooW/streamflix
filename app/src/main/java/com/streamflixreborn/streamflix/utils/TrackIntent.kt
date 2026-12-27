package com.streamflixreborn.streamflix.utils

internal data class TrackIntent(val language: String, val label: String, val role: Int, val forced: Int, val channels: Int)

/** Only a unique compatible match may restore a saved choice. Never infer a language from a label. */
internal fun matchTrackIntent(saved: TrackIntent, tracks: List<TrackIntent>): Int? {
    val wanted = normalizedLanguageTag(saved.language)
    val compatible = tracks.indices.filter { index ->
        val track = tracks[index]
        val tag = normalizedLanguageTag(track.language)
        track.role == saved.role && track.forced == saved.forced &&
            if (wanted.isNotEmpty()) tag.isNotEmpty() && languageCode(tag) == languageCode(wanted)
            else saved.label.isNotBlank() && track.language.equals(saved.language, true) &&
                track.label.equals(saved.label, true)
    }
    val exactTag = compatible.filter { normalizedLanguageTag(tracks[it].language) == wanted }
    val pool = exactTag.ifEmpty { compatible }
    val exactLabel = pool.filter { tracks[it].label.equals(saved.label, true) }
    val exactChannels = exactLabel.filter { tracks[it].channels == saved.channels }
    return exactChannels.singleOrNull() ?: exactLabel.singleOrNull()
        ?: pool.filter { tracks[it].channels == saved.channels }.singleOrNull()
        ?: pool.singleOrNull()
}

/** A single in-item correction before the first frame. Keep the renderer's
 * choice on ties and leave all explicit roles available for manual selection. */
internal fun ordinaryAudioCorrection(tracks: List<TrackIntent>, selected: Set<Int>,
                                     languages: List<String>): Int? {
    if (selected.isEmpty()) return null
    val order = languages.map(::languageCode).filter(String::isNotBlank).distinct()
    val accessibility = androidx.media3.common.C.ROLE_FLAG_DESCRIBES_VIDEO or
        androidx.media3.common.C.ROLE_FLAG_COMMENTARY
    fun rank(index: Int): Int {
        val track = tracks[index]
        if (track.role and accessibility != 0) return Int.MAX_VALUE
        return order.indexOf(languageCode(track.language)).takeIf { it >= 0 } ?: order.size
    }
    val best = tracks.indices.minByOrNull(::rank) ?: return null
    return best.takeIf { rank(it) < selected.minOf(::rank) }
}

/** Check every supported dialogue track, including tracks not selected by default. */
internal fun dialogueLanguages(tracks: List<TrackIntent>): Set<String> {
    val extras = androidx.media3.common.C.ROLE_FLAG_COMMENTARY or
        androidx.media3.common.C.ROLE_FLAG_DESCRIBES_VIDEO
    return tracks.asSequence().filter { it.role and extras == 0 }
        .map { languageCode(it.language) }.filter(String::isNotBlank).toSet()
}
