package com.streamflixreborn.streamflix.extractors

import android.util.Base64
import androidx.media3.common.MimeTypes
import com.streamflixreborn.streamflix.extractors.PlayerMetadata.stage
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup

internal fun vixLanguage(url: HttpUrl, fallback: () -> String): String {
    val languages = url.queryParameterValues("lang")
    if (languages.isEmpty()) return languageCode(fallback()).ifBlank { "en" }
    return languages.singleOrNull()?.takeIf {
        it.matches(Regex("[A-Za-z]{2,3}([-_][A-Za-z0-9]{1,8})*")) && languageCode(it).isNotEmpty()
    } ?: throw UnsupportedProviderResponse()
}

class VixSrcExtractor : Extractor() {
    override val name = "VixSrc"
    override val mainUrl = "https://vixsrc.to"

    fun server(videoType: Video.Type, language: String = "en"): Video.Server {
        val path = when (videoType) {
            is Video.Type.Movie -> "movie/${videoType.id}"
            is Video.Type.Episode -> "tv/${videoType.tvShow.id}/${videoType.season.number}/${videoType.number}"
        }
        return Video.Server(id = name, name = name,
            src = encodedQueryUrl("$mainUrl/api/$path", "lang" to languageCode(language).ifBlank { "en" }))
    }

    override suspend fun extract(link: String): Video {
        val origin = mainUrl.toHttpUrl()
        val input = sameHttpsOrigin(origin, link)
        val language = vixLanguage(input) { UserPreferences.currentProvider?.language ?: "en" }
        val path = input.encodedPath.removePrefix("/api/").trim('/')
        if (!Regex("""movie/\d+|tv/\d+/\d+/\d+""").matches(path)) throw UnsupportedProviderResponse()
        val api = input.newBuilder().encodedPath("/api/$path").setQueryParameter("lang", language).build()
        val headers = mapOf(
            "Accept-Language" to when (languageCode(language)) {
                "en" -> "en-US,en;q=0.9"
                "it" -> "it-IT,it;q=0.9,en;q=0.7"
                else -> "$language,en;q=0.7"
            },
            "Referer" to mainUrl,
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        )
        val xhr = headers + ("X-Requested-With" to "XMLHttpRequest")
        return refreshExpiredVix {
            val target = stage("VixSrc API") {
                val body = PlayerMetadata.get(api, xhr + ("Accept" to "application/json, text/plain, */*"))
                val url = sameHttpsOrigin(origin, PlayerMetadata.source(body.text))
                if (path.startsWith("tv/127635/")) {
                    val title = url.queryParameter("t")?.let {
                        Base64.decode(it, Base64.DEFAULT).toString(Charsets.UTF_8)
                    }
                    if (title?.contains("Meet Spidey", ignoreCase = true) == true)
                        throw UnsupportedProviderResponse()
                }
                url
            }
            mediaPathMime(target.toString())?.let {
                return@refreshExpiredVix Video(target.toString(), headers = headers, type = it)
            }
            val page = stage("VixSrc embed") { PlayerMetadata.get(target, xhr) }
            val doc = Jsoup.parse(page.text, page.url.toString())
            htmlMedia(doc, page.url.toString())?.let { return@refreshExpiredVix it }
            val playlist = stage("VixSrc player config") {
                vixPlaylist(origin, doc.select("script").map { it.data() }, language)
            }
            val playback = headers + ("Referer" to page.url.toString())
            stage("VixSrc HLS") {
                val response = PlayerMetadata.get(playlist, playback)
                val adjusted = vixMaster(response, language)
                val source = if (adjusted == null) response.url.toString() else
                    "data:application/vnd.apple.mpegurl;base64," +
                        Base64.encodeToString(adjusted.toByteArray(), Base64.NO_WRAP)
                Video(source, headers = playback, type = MimeTypes.APPLICATION_M3U8)
            }
        }
    }
}

internal suspend fun refreshExpiredVix(resolve: suspend () -> Video): Video = try {
    resolve()
} catch (failure: MetadataHttpFailure) {
    if (failure.status != 410) throw failure
    resolve()
}

internal fun vixPlaylist(origin: HttpUrl, scripts: List<String>, language: String): HttpUrl {
    // Limit each field to its own assignment, even when config is split between scripts.
    fun assignment(key: String): String {
        val pattern = Regex("""\bwindow\.\Q$key\E\s*=\s*\{""")
        return scripts.asSequence().flatMap { script ->
            pattern.findAll(script).map { script.substring(it.range.last + 1).substringBefore("window.") }
        }.singleOrNull() ?: throw UnsupportedProviderResponse()
    }
    fun field(block: String, name: String): String? {
        val pattern = Regex("""(?:^|[,{])\s*['"]?$name['"]?\s*:\s*(?:['"]([^'"\r\n]+)['"]|(\d+))""")
        val matches = pattern.findAll(block).take(2).toList()
        if (matches.size > 1) throw UnsupportedProviderResponse()
        return matches.firstOrNull()?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
    }
    val id = field(assignment("video").substringBefore('}'), "id")
        ?.takeIf { it.matches(Regex("[0-9]+")) } ?: throw UnsupportedProviderResponse()
    val master = assignment("masterPlaylist")
    val path = "/playlist/$id"
    val advertised = field(master, "url")?.replace("\\/", "/")
    val url = sameHttpsOrigin(origin, advertised ?: path)
    if (url.encodedPath.trimEnd('/') != path) throw UnsupportedProviderResponse()
    val result = url.newBuilder()
    for (key in listOf("token", "expires")) {
        val value = field(master, key) ?: url.queryParameter(key) ?: throw UnsupportedProviderResponse()
        if (value.isBlank()) throw UnsupportedProviderResponse()
        result.setQueryParameter(key, value)
    }
    if (scripts.any { Regex("""\bwindow\.canPlayFHD\s*=\s*true\b""").containsMatchIn(it) })
        result.setQueryParameter("h", "1")
    return result.setQueryParameter("lang", language).build()
}

// A media playlist needs its network URL for reloads. Only inline a changed multivariant master.
internal fun vixMaster(response: MetadataText, language: String): String? {
    val lines = response.text.removePrefix("\uFEFF").trim().lines()
    if (lines.first() != "#EXTM3U") throw UnsupportedProviderResponse()
    if (lines.none { it.startsWith("#EXT-X-STREAM-INF:") }) {
        if (lines.none { it.startsWith("#EXTINF:") || it.startsWith("#EXT-X-TARGETDURATION:") })
            throw UnsupportedProviderResponse()
        return null
    }
    if (lines.any { it.startsWith("#EXT-X-DEFINE:") || it.startsWith("#EXT-X-CONTENT-STEERING:") }) return null
    val preferred = HlsAudioPreference.forcedSubtitles(HlsAudioPreference.prefer(lines, language), language)
    if (preferred == lines) return null
    fun absolute(value: String) = response.url.mediaReference(value) ?: throw UnsupportedProviderResponse()
    val uri = Regex("""\bURI="([^"]+)"""")
    return preferred.joinToString("\n") { line ->
        when {
            line.isBlank() -> line
            !line.startsWith("#") -> absolute(line.trim())
            else -> uri.replace(line) { match ->
                val value = match.groupValues[1]
                if (value.startsWith("data:")) match.value else "URI=\"${absolute(value)}\""
            }
        }
    }
}
