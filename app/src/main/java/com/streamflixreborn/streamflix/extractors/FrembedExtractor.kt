package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.DnsResolver
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query
import retrofit2.http.Url
import java.util.concurrent.TimeUnit
import kotlin.text.replaceFirstChar
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.streamflixreborn.streamflix.providers.FrembedProvider
import com.streamflixreborn.streamflix.utils.UserPreferences

class FrembedExtractor (var newUrl: String = "") : Extractor() {

    override val name = "Frembed"
    val defaultUrl = "https://frembed.casa"
    override var mainUrl = newUrl.ifBlank { defaultUrl }

    data class listLinks (
        val link1: String?=null,
        val link2: String?=null,
        val link3: String?=null,
        val link4: String?=null,
        val link5: String?=null,
        val link6: String?=null,
        val link7: String?=null,
        val link1vostfr: String?=null,
        val link2vostfr: String?=null,
        val link3vostfr: String?=null,
        val link4vostfr: String?=null,
        val link5vostfr: String?=null,
        val link6vostfr: String?=null,
        val link7vostfr: String?=null,
        val link1vo: String?=null,
        val link2vo: String?=null,
        val link3vo: String?=null,
        val link4vo: String?=null,
        val link5vo: String?=null,
        val link6vo: String?=null,
        val link7vo: String?=null,
    )

    private fun getExtractorName(url: String): String {
        return url.substringAfter("://")
            .substringBefore("/")
            .substringBefore(".")
            .replace("crystaltreatmenteast", "voe")
            .replace("lauradaydo", "voe")
            .replace("lancewhosedifficult", "voe")
            .replace("dianaavoidthey", "voe")
            .replace("jefferycontrolmodel", "voe")
            .replace("richardquestionbuilding", "voe")
            .replace("juliewomanwish", "voe")
            .replace("myvidplay", "dood")
            .replace("playmogo", "dood")
            .replaceFirstChar { it.uppercase() }
    }

    fun listLinks.toServers(): List<Video.Server> {
        return listOf(link1, link2, link3, link4, link5, link6, link7,
                                         link1vostfr, link2vostfr, link3vostfr, link4vostfr, link5vostfr, link6vostfr, link7vostfr,
                                         link1vo, link2vo, link3vo, link4vo, link5vo, link6vo, link7vo)
            .mapIndexedNotNull { index, data ->
                if (data.isNullOrEmpty()) return@mapIndexedNotNull null
                val lang = when { index < 7 -> "French"
                                  index < 14 -> "VOSTFR"
                                  else -> "VO" }
                val resolved = mainUrl.toHttpUrlOrNull()?.resolve(data) ?: return@mapIndexedNotNull null
                val url = resolved.toString()
                if (!com.streamflixreborn.streamflix.utils.validRemoteMediaUrl(url)) return@mapIndexedNotNull null
                Video.Server(id = "link$index", name = "${getExtractorName(url)} ($lang)", src = url)
            }
    }

    private interface Service {
        companion object {
            private const val USER_AGENT =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/91.0.4472.124 Safari/537.36"

            fun build(baseUrl: String): Service {
                val clientBuilder = OkHttpClient.Builder()
                    .readTimeout(30, TimeUnit.SECONDS)
                    .connectTimeout(30, TimeUnit.SECONDS)
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .addNetworkInterceptor { chain ->
                        val request = chain.request()
                        val url = request.url
                        val referer = "${url.scheme}://${url.host}/"
                        val newRequest = request.newBuilder()
                            .header("Referer", referer)
                            .build()
                        chain.proceed(newRequest)
                    }

                return Retrofit.Builder()
                    .baseUrl(baseUrl)
                    .addConverterFactory( GsonConverterFactory.create())
                    .client(clientBuilder.dns(DnsResolver.doh).build())
                    .build()
                    .create(Service::class.java)
            }
        }

        @GET("api/films")
        suspend fun getMovieLinks(
            @Query("id") id: String,
            @Query("idType") idType: String = "tmdb",
            @Header("User-Agent") userAgent: String = USER_AGENT,
            @Header("Content-Type") contentType: String = "application/json"
        ): listLinks

        @GET("api/series")
        suspend fun getTvShowLinks(
            @Query("id") id: String,
            @Query("sa") sa: Int,
            @Query("epi") epi: Int,
            @Query("idType") idType: String = "tmdb",
            @Header("User-Agent") userAgent: String = USER_AGENT,
            @Header("Content-Type") contentType: String = "application/json"
        ): listLinks

        @GET
        suspend fun getStreamLinks(
            @Url url: String,
            @Header("User-Agent") userAgent: String = USER_AGENT
        ): Response<listLinks>
    }

    private val service by lazy { Service.build(com.streamflixreborn.streamflix.utils.configuredBaseUrl(mainUrl)) }

    override suspend fun extract(link: String): Video {
        throw Exception("None")
    }

    suspend fun servers(videoType: Video.Type): List<Video.Server> {
        val base = mainUrl.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
            ?: throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()
        // Configured origin owns metadata. A response cannot change or persist that origin.
        val ret = when(videoType) {
            is Video.Type.Movie -> service.getMovieLinks(videoType.id)
            is Video.Type.Episode -> service.getTvShowLinks(videoType.tvShow.id, videoType.season.number, videoType.number)
        }
        val initialServers = ret.toServers()
        return coroutineScope {
            initialServers.map { server ->
                async(Dispatchers.IO) {
                    val from = server.src.toHttpUrlOrNull() ?: return@async server
                    if (from.host != base.host || from.port != base.port || from.scheme != base.scheme) return@async server
                    try {
                        val response = service.getStreamLinks(server.src)
                        val location = response.headers()["Location"]
                        response.errorBody()?.close()
                        if (response.code() !in 300..399 || location.isNullOrBlank()) return@async server
                        val target = from.resolve(location)?.toString()
                            ?.takeIf { com.streamflixreborn.streamflix.utils.validRemoteMediaUrl(it) }
                            ?: return@async server
                        if (target == server.src) return@async server
                        val lang = server.name.substringAfter(" (").substringBefore(")")
                        server.copy(name = "${getExtractorName(target)} ($lang)", src = target)
                    } catch (cancel: kotlinx.coroutines.CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        Log.w("FrembedExtractor", "Optional redirect lookup failed (${e.javaClass.simpleName})")
                        server
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun server(videoType: Video.Type): Video.Server {
        return this.servers(videoType).first()
    }
}