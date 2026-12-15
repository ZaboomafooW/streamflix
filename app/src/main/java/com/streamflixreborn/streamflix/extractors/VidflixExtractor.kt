package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.remoteSubtitle
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.Url

class VidflixExtractor : Extractor() {

    override val name = "Vidflix"
    override val mainUrl = "https://vidflix.club"

    fun server(videoType: Video.Type): Video.Server {
        return Video.Server(
            id = name,
            name = name,
            src = when (videoType) {
                is Video.Type.Episode -> "$mainUrl/api/tv/${videoType.tvShow.id}/${videoType.season.number}/${videoType.number}"
                is Video.Type.Movie -> "$mainUrl/api/movie/${videoType.id}"
            },
        )
    }

    override suspend fun extract(link: String): Video {
        val service = Service.build(mainUrl)
        val referer = link.replace("/api/", "/")

        val response = service.getVideoData(link, referer = referer)
        val videoUrl = response.video_url?.takeIf { com.streamflixreborn.streamflix.utils.validRemoteMediaUrl(it) }
            ?: throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()
        
        // Delegate to RpmvidExtractor as requested
        val child = RpmvidExtractor().extract(videoUrl)
        return child.copy(subtitles = com.streamflixreborn.streamflix.utils.mergeSubtitles(
            child.subtitles, response.subtitles.orEmpty().filterNotNull().mapNotNull { remoteSubtitle(link, it.label, it.url, it.default) }
        ))
    }

    private interface Service {
        companion object {
            fun build(baseUrl: String): Service {
                val client = OkHttpClient.Builder().build()
                val retrofit = Retrofit.Builder()
                    .baseUrl(baseUrl)
                    .client(client)
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()
                return retrofit.create(Service::class.java)
            }
        }

        @GET
        suspend fun getVideoData(
            @Url url: String,
            @Header("Referer") referer: String
        ): Response
    }

    data class Response(
        val video_url: String?,
        val subtitles: List<Subtitle?>? = null
    )

    data class Subtitle(
        val label: String?,
        val url: String?,
        val default: Boolean = false
    )
}
