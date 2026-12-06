package com.streamflixreborn.streamflix.extractors

import android.net.Uri
import com.tanasi.retrofit_jsoup.converter.JsoupConverterFactory
import com.streamflixreborn.streamflix.models.Video
import org.jsoup.nodes.Document
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Url
import java.net.URI

class TwoEmbedExtractor : Extractor() {

    override val name = "2Embed"
    override val mainUrl = "https://www.2embed.cc"

    fun server(videoType: Video.Type): Video.Server {
        return Video.Server(
            id = name,
            name = name,
            src = when (videoType) {
                is Video.Type.Episode -> "$mainUrl/embedtv/${videoType.tvShow.id}&s=${videoType.season.number}&e=${videoType.number}"
                is Video.Type.Movie -> "$mainUrl/embed/${videoType.id}"
            },
        )
    }

    override suspend fun extract(link: String): Video {
        try {
            return extractPlayer(link)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val stage = failureStage(error) ?: throw error
            android.util.Log.w("ServerAvailability", "2Embed: $stage missing, retrying once")
        }
        return try {
            extractPlayer(link)
        } catch (error: Exception) {
            failureStage(error)?.let { android.util.Log.w("ServerAvailability", "2Embed: $it missing on retry") }
            throw error
        }
    }

    private fun failureStage(error: Exception): String? = when (error.message) {
        "Can't retrieve iframe src" -> "player frame"
        "Can't retrieve 2Embed stream id" -> "stream ID"
        "Can't retrieve 2Embed stream host" -> "stream host"
        "Can't retrieve stream playlist" -> "playlist"
        "Can't retrieve m3u8" -> "media manifest"
        else -> null
    }

    private suspend fun extractPlayer(link: String): Video {
        val document = Service.build(mainUrl).get(link)
        val frames = document.select("iframe").sortedByDescending { it.id() == "player_iframe" }
        val sources = frames.flatMap { listOf(it.attr("data-src"), it.attr("src")) }
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (sources.isEmpty()) throw Exception("Can't retrieve iframe src")

        // Skip empty, placeholder and unrelated frames before selecting the player.
        val (iframeUri, id) = sources.firstNotNullOfOrNull { src ->
            val uri = try {
                Uri.parse(resolveUrl(link, src))
            } catch (_: IllegalArgumentException) {
                return@firstNotNullOfOrNull null
            }
            if (uri.scheme !in listOf("https", "http") || uri.host.isNullOrBlank()) return@firstNotNullOfOrNull null
            val streamId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                ?: uri.pathSegments.takeIf { it.size == 2 && it.first() == "e" }?.last()
                ?: return@firstNotNullOfOrNull null
            uri to streamId
        } ?: throw Exception("Can't retrieve 2Embed stream id")

        val scheme = iframeUri.scheme ?: "https"
        val host = iframeUri.host ?: throw Exception("Can't retrieve 2Embed stream host")
        val origin = "$scheme://$host"
        val finalUrl = "$origin/e/$id"

        return DynamicStreamWishExtractor("$origin/").extract(finalUrl, "$origin/")
    }

    private fun resolveUrl(baseUrl: String, url: String): String {
        if (url.startsWith("//")) {
            val scheme = Uri.parse(baseUrl).scheme ?: "https"
            return "$scheme:$url"
        }
        return URI(baseUrl).resolve(url).toString()
    }

    private class DynamicStreamWishExtractor(
        override val mainUrl: String,
    ) : StreamWishExtractor() {
        override val name = "2Embed StreamWish"
        override val readRenderedPlayer = true

        suspend fun extract(link: String, referer: String): Video {
            this.referer = referer
            return extract(link)
        }
    }

    private interface Service {

        companion object {
            fun build(baseUrl: String): Service {
                val retrofit = Retrofit.Builder()
                    .baseUrl(baseUrl)
                    .addConverterFactory(JsoupConverterFactory.create())
                    .build()

                return retrofit.create(Service::class.java)
            }
        }

        @GET
        suspend fun get(@Url url: String): Document
    }
}