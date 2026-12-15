package com.streamflixreborn.streamflix.utils

import androidx.media3.common.C
import com.streamflixreborn.streamflix.models.Video
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document

internal fun HttpUrl.mediaReference(value: String): String? =
    value.trim().takeIf { it.isNotEmpty() && !it.startsWith('#') }
        ?.let(::resolve)?.toString()?.takeIf(::validRemoteMediaUrl)

internal fun htmlMedia(document: Document, finalUrl: String): Video? {
    val base = finalUrl.toHttpUrlOrNull()?.takeIf { validRemoteMediaUrl(finalUrl) } ?: return null
    val videos = document.select("video").mapNotNull { element ->
        val captions = element.select("track[src]").mapNotNull caption@{ track ->
            val kind = track.attr("kind").lowercase()
            if (kind !in setOf("", "subtitles", "captions")) return@caption null
            val uri = base.mediaReference(track.attr("src")) ?: return@caption null
            val language = normalizedLanguageTag(track.attr("srclang")).ifEmpty { null }
            Video.Subtitle(track.attr("label").ifBlank { language ?: "Unknown" }, uri,
                default = track.hasAttr("default"), initialDefault = track.hasAttr("default"),
                language = language, mimeType = if (subtitleExtension(uri) in setOf("srt","ssa","ass","xml","ttml"))
                    uri.toSubtitleMimeType() else "text/vtt",
                roleFlags = if (kind == "captions") C.ROLE_FLAG_CAPTION else C.ROLE_FLAG_SUBTITLE)
        }
        val sources = (listOf(element) + element.select("source[src]")).mapNotNull source@{ tag ->
            val uri = base.mediaReference(tag.attr("src")) ?: return@source null
            val pathType = mediaPathMime(uri)
            val declared = when (tag.attr("type").substringBefore(';').trim().lowercase()) {
                "" -> null
                "video/mp4" -> "video/mp4"
                "application/dash+xml" -> "application/dash+xml"
                "application/vnd.apple.mpegurl", "application/x-mpegurl" -> "application/x-mpegURL"
                else -> return@source null
            }
            if (pathType != null && declared != null && declared != pathType) return@source null
            val mime = declared ?: pathType ?: return@source null
            Video(uri, captions, mapOf("Referer" to finalUrl), mime)
        }.distinctBy { it.presentationIdentity() }
        sources.firstOrNull()?.copy(alternateSources = sources.drop(1))
    }
    if (videos.size > 1) throw UnsupportedProviderResponse()
    return videos.singleOrNull()
}
