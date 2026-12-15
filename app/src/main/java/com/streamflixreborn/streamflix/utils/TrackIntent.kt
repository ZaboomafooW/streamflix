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
