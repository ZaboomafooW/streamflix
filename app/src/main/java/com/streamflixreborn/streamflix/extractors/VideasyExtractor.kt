package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import androidx.media3.common.MimeTypes
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class VideasyExtractor : Extractor() {
    override val name = "Videasy"
    override val mainUrl = "https://api.speedracelight.com"

    data class ServerConfig(
        val name: String,
        val endpoint: String,
        val movieOnly: Boolean = false
    )

    private val englishServers = listOf(
        ServerConfig("Yoru", "cdn"),
        ServerConfig("Cypher", "downloader2"),
        ServerConfig("Breach", "m4uhd"),
        ServerConfig("Neon", "vsrc"),
        ServerConfig("Vyse", "hdmovie")
    )

    fun servers(videoType: Video.Type, language: String): List<Video.Server> {
        return when (language) {
            "en" -> {
                englishServers.mapNotNull { config ->
                    if (config.movieOnly && videoType !is Video.Type.Movie) return@mapNotNull null
                    
                    val url = sourceRequest(config.endpoint, videoType)

                    Video.Server(
                        id = "${config.name} (Videasy)",
                        name = "${config.name} (Videasy)",
                        src = url
                    )
                }
            }
            else -> {
                val serverName = when (language) {
                    "de" -> "Killjoy (Videasy)"
                    else -> return emptyList()
                }
                
                val videasyLang = when (language) {
                    "de" -> "german"
                    else -> return emptyList()
                }

                val endpoint = "meine"

                val url = sourceRequest(endpoint, videoType, videasyLang)

                listOf(Video.Server(
                    id = serverName,
                    name = serverName,
                    src = url
                ))
            }
        }
    }

    private fun sourceRequest(endpoint: String, type: Video.Type, language: String? = null): String =
        com.streamflixreborn.streamflix.utils.titleSourceRequest(mainUrl, endpoint, type, language)

    fun server(videoType: Video.Type, language: String): Video.Server? {
        return servers(videoType, language).firstOrNull()
    }

    override suspend fun extract(link: String): Video {
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build()

        // 1. Get encrypted data from api.speedracelight.com
        val request = Request.Builder()
            .url(link)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36")
            .build()
        
        val encData = com.streamflixreborn.streamflix.utils.readMetadata(client.newCall(request)).text
            .takeIf { it.isNotBlank() } ?: throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()

        // 2. Extract tmdbId from link to use it for decryption
        val tmdbId = com.streamflixreborn.streamflix.utils.requiredSingleQuery(link, "tmdbId")

        // 3. Post to decryption API
        val json = JSONObject()
        json.put("text", encData)
        json.put("id", tmdbId)

        val body = json.toString().toRequestBody("application/json".toMediaType())
        val decRequest = Request.Builder()
            .url("https://enc-dec.app/api/dec-videasy")
            .post(body)
            .build()
        
        val decBody = com.streamflixreborn.streamflix.utils.readMetadata(client.newCall(decRequest)).text
        val decJson = JSONObject(decBody)
        val result = decJson.optString("result")

        // 4. Parse result (JSON string containing sources)
        val resultJson = JSONObject(result)
        val sources = resultJson.optJSONArray("sources")
        val subtitles = mutableListOf<Video.Subtitle>()
        
        val tracks = resultJson.optJSONArray("subtitles")
        if (tracks != null) {
            for (i in 0 until tracks.length()) {
                val track = tracks.getJSONObject(i)
                val label = track.optString("lang", "Unknown")
                val url = track.optString("url")
                if (url.isNotEmpty()) {
                    subtitles.add(Video.Subtitle(
                        label = label,
                        file = url
                    ))
                }
            }
        }

        val presentations = (0 until (sources?.length() ?: 0)).mapNotNull { index ->
            val source = sources?.optJSONObject(index)?.optString("url").orEmpty()
            if (!com.streamflixreborn.streamflix.utils.validRemoteMediaUrl(source)) return@mapNotNull null
            Video(source = source, type = com.streamflixreborn.streamflix.utils.mediaPathMime(source),
                subtitles = subtitles, headers = mapOf("Referer" to "https://player.videasy.net/"))
        }.distinctBy { it.source }
        presentations.firstOrNull()?.let { return it.copy(alternateSources = presentations.drop(1)) }

        throw Exception("No video source found")
    }
}
