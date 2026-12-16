package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Url

class PrimeSrcExtractor : Extractor() {

    override val name = "PrimeSrc"
    override val mainUrl = "https://primesrc.me"

    suspend fun servers(videoType: Video.Type): List<Video.Server> {
        val apiUrl = when (videoType) {
            is Video.Type.Episode -> "$mainUrl/api/v1/s?tmdb=${videoType.tvShow.id}&season=${videoType.season.number}&episode=${videoType.number}&type=tv"
            is Video.Type.Movie -> "$mainUrl/api/v1/s?tmdb=${videoType.id}&type=movie"
        }

        return try {
            val service = Service.build(mainUrl)
            val serversResponse = service.getServers(apiUrl)

            serversResponse.candidates(mainUrl)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PrimeSrc", "Server discovery failed (${e.javaClass.simpleName})")
            throw e
        }
    }

    suspend fun server(videoType: Video.Type): Video.Server {
        return servers(videoType).first()
    }

    override suspend fun extract(link: String): Video {
        val service = Service.build(mainUrl)

        val videoLink = service.getLink(link).link
            ?.takeIf { com.streamflixreborn.streamflix.utils.validRemoteMediaUrl(it) }
            ?: throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()

        return Extractor.extract(videoLink)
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
        suspend fun getServers(@Url url: String): ServersResponse

        @GET
        suspend fun getLink(@Url url: String): LinkResponse
    }

    data class ServersResponse(val servers: List<Server?>?) {
        fun candidates(origin: String): List<Video.Server> {
            val rows = servers ?: throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()
            val counts = mutableMapOf<String, Int>()
            val valid = rows.mapNotNull { row ->
                val name = row?.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val key = row.key?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val count = counts.getOrDefault(name, 0) + 1
                counts[name] = count
                val suffix = if (count > 1) " $count" else ""
                Video.Server("$name-$key (PrimeSrc)", "$name$suffix (PrimeSrc)",
                    com.streamflixreborn.streamflix.utils.encodedQueryUrl("$origin/api/v1/l", "key" to key))
            }
            if (rows.isNotEmpty() && valid.isEmpty()) throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()
            return valid
        }
    }

    data class Server(val name: String?, val key: String?)
    data class LinkResponse(val link: String?)
}
