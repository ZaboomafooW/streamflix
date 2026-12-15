package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun encodedQueryUrl(base: String, vararg fields: Pair<String, String>): String {
    val builder = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
    fields.forEach { (key, value) -> builder.addQueryParameter(key, value) }
    return builder.build().toString()
}

internal fun requiredSingleQuery(url: String, key: String): String {
    val values = url.toHttpUrlOrNull()?.queryParameterValues(key).orEmpty()
    return values.singleOrNull()?.takeIf { it.isNotBlank() } ?: throw UnsupportedProviderResponse()
}

internal fun numericServerIndex(url: String): Int =
    requiredSingleQuery(url, "sr").takeIf { it.matches(Regex("0|[1-9][0-9]*")) }?.toIntOrNull()
        ?.takeIf { it in 0..13 } ?: throw UnsupportedProviderResponse()

internal fun validRemoteMediaUrl(url: String): Boolean =
    url.toHttpUrlOrNull()?.let { it.isHttps && it.username.isEmpty() && it.password.isEmpty() } == true

internal fun mediaPathMime(url: String): String? = when (url.toHttpUrlOrNull()?.encodedPath?.substringAfterLast('.')?.lowercase()) {
    "m3u8" -> "application/x-mpegURL"
    "mp4", "m4v" -> "video/mp4"
    "mpd" -> "application/dash+xml"
    else -> null
}

internal fun titleSourceRequest(base: String, endpoint: String, type: Video.Type, language: String?): String {
    val fields = when (type) {
        is Video.Type.Movie -> listOf("title" to type.title, "mediaType" to "movie", "year" to type.releaseDate.substringBefore('-'),
            "tmdbId" to type.id, "imdbId" to type.imdbId.orEmpty())
        is Video.Type.Episode -> listOf("title" to type.tvShow.title, "mediaType" to "tv",
            "year" to type.tvShow.releaseDate.orEmpty().substringBefore('-'), "tmdbId" to type.tvShow.id,
            "imdbId" to type.tvShow.imdbId.orEmpty(), "episodeId" to type.number.toString(), "seasonId" to type.season.number.toString())
    } + listOfNotNull(language?.let { "language" to it })
    return encodedQueryUrl("$base/$endpoint/sources-with-title", *fields.toTypedArray())
}

internal fun configuredBaseUrl(raw: String): String {
    val url = raw.trim().toHttpUrlOrNull() ?: throw UnsupportedProviderResponse()
    if (!validRemoteMediaUrl(url.toString()) || url.query != null || url.fragment != null)
        throw UnsupportedProviderResponse()
    return url.toString().trimEnd('/') + "/"
}
