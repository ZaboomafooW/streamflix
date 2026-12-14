package com.streamflixreborn.streamflix.extractors

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.tanasi.retrofit_jsoup.converter.JsoupConverterFactory
import com.streamflixreborn.streamflix.models.Video
import org.jsoup.nodes.Document
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Url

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
        val (origin, id) = playerFrame(link, document)
        return DynamicStreamWishExtractor("$origin/").extract("$origin/e/$id", "$origin/")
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
internal fun playerFrame(link: String, document: Document): Pair<String, String> {
    val base = requireNotNull(link.toHttpUrlOrNull())
    val preferred = document.select("iframe#player_iframe")
    val frames = preferred.ifEmpty { document.select("iframe") }
    if (frames.isEmpty()) throw Exception("Can't retrieve iframe src")
    val candidates = frames.flatMap { frame ->
        listOf(frame.attr("data-src"), frame.attr("src"))
    }.mapNotNull { raw ->
        val url = base.resolve(raw.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null)
            ?: return@mapNotNull null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return@mapNotNull null
        val ids = url.queryParameterValues("id") +
            listOfNotNull(url.pathSegments.takeIf { it.size == 2 && it.first() == "e" }?.last())
        val id = ids.distinct().singleOrNull()?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) }
            ?: return@mapNotNull null
        url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/') to id
    }.distinct()
    if (candidates.isEmpty()) throw Exception("Can't retrieve 2Embed stream id")
    return candidates.singleOrNull() ?: throw IllegalArgumentException("Ambiguous player frames")
}
