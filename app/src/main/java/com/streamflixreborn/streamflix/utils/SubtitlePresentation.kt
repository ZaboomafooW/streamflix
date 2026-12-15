package com.streamflixreborn.streamflix.utils

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import com.streamflixreborn.streamflix.models.Video
import androidx.core.net.toUri
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun remoteSubtitle(base: String, label: String?, path: String?, default: Boolean = false): Video.Subtitle? {
    val file = base.toHttpUrlOrNull()?.mediaReference(path.orEmpty()) ?: return null
    return Video.Subtitle(label?.takeIf { it.isNotBlank() } ?: "Unknown", file, default)
}

/** Keep request contexts separate at the representation level. Merge only equal text identities here. */
internal fun mergeSubtitles(first: List<Video.Subtitle>, second: List<Video.Subtitle>): List<Video.Subtitle> =
    (first + second).filter { it.file.isNotBlank() }.groupBy {
        listOf(it.file, it.label, it.language, it.mimeType, it.roleFlags, it.forced)
    }.values.map { group ->
        group.first().copy(default = group.any { it.default }, initialDefault = group.any { it.initialDefault })
    }

internal fun subtitleConfiguration(subtitle: Video.Subtitle): MediaItem.SubtitleConfiguration =
    MediaItem.SubtitleConfiguration.Builder(subtitle.file.toUri())
        .setMimeType(subtitle.mimeType ?: subtitle.file.toSubtitleMimeType())
        .setLabel(subtitle.label)
        .setLanguage(subtitle.language?.let(::normalizedLanguageTag)?.takeIf { it.isNotEmpty() })
        .setRoleFlags(subtitle.roleFlags)
        .setSelectionFlags((if (subtitle.default) C.SELECTION_FLAG_DEFAULT else 0) or
            (if (subtitle.forced) C.SELECTION_FLAG_FORCED else 0))
        .build()
