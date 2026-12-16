package com.streamflixreborn.streamflix.utils

import android.net.Uri
import androidx.core.net.toUri
import com.google.gson.annotations.SerializedName
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query

object SubDL {

    private const val URL = "https://api.subdl.com/api/v1/"
    private const val DOWNLOAD_BASE_URL = "https://dl.subdl.com"

    private val service = Service.build()

    suspend fun download(subtitle: Subtitle): Uri {
        val path = subtitle.url ?: throw java.io.IOException("Missing subtitle path")
        require(path.startsWith("/") && !path.startsWith("//") && '\\' !in path)
        val uri = java.net.URI(path)
        require(!uri.isAbsolute && uri.rawAuthority == null && uri.rawPath.isNotBlank())
        return SubtitleFiles.download("$DOWNLOAD_BASE_URL$path").toUri()
    }

    suspend fun search(
        filmName: String? = null,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        type: String? = null,
        subsPerPage: Int = 30,
        imdbId: String? = null,
        year: Int? = null,
    ): List<Subtitle> {
        val key = configuredKey(UserPreferences.subdlApiKey)
        val id = imdbId?.takeIf { it.matches(Regex("tt[0-9]+")) }
        val response = service.search(
            apiKey = key,
            filmName = filmName.takeIf { id == null },
            imdbId = id,
            year = year.takeIf { id == null },
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            fullSeason = if (episodeNumber != null) 0 else null,
            type = type,
            subsPerPage = subsPerPage.coerceIn(1, 30)
        )
        return response.checked(id, year, type, seasonNumber, episodeNumber)
    }

    private interface Service {

        companion object {
            fun build(): Service {
                val client = OkHttpClient.Builder()
                    // The v1 key is sent in the query. Never follow a metadata redirect with it.
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
                    .addInterceptor { chain ->
                        val requestBuilder = chain.request().newBuilder()
                            .addHeader("Accept", "application/json")

                        chain.proceed(requestBuilder.build())
                    }
                    .build()

                val retrofit = Retrofit.Builder()
                    .baseUrl(URL)
                    .client(client)
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()

                return retrofit.create(Service::class.java)
            }
        }

        @GET("subtitles")
        suspend fun search(
            @Query("api_key") apiKey: String,
            @Query("imdb_id") imdbId: String?,
            @Query("year") year: Int?,
            @Query("full_season") fullSeason: Int?,
            @Query("film_name") filmName: String? = null,
            @Query("season_number") seasonNumber: Int? = null,
            @Query("episode_number") episodeNumber: Int? = null,
            @Query("type") type: String? = null,
            @Query("subs_per_page") subsPerPage: Int? = null,
        ): SearchResponse
    }

    data class SearchResponse(
        @SerializedName("results") val results: List<Identity>? = null,
        @SerializedName("status") val status: Boolean = false,
        @SerializedName("subtitles") val subtitles: List<Subtitle>? = null,
        @SerializedName("error") val error: String? = null
    )

    data class Identity(
        @SerializedName("imdb_id") val imdb: String? = null,
        @SerializedName("type") val type: String? = null,
        @SerializedName("year") val year: Int? = null,
    )

    data class Subtitle(
        @SerializedName("season") val season: Int? = null,
        @SerializedName("episode") val episode: Int? = null,
        @SerializedName("episode_from") val first: Int? = null,
        @SerializedName("episode_end") val last: Int? = null,
        @SerializedName("full_season") val pack: Boolean = false,
        @SerializedName("hi") val hearingImpaired: Boolean = false,
        @SerializedName("fps") val fps: String? = null,
        @SerializedName("release_name") val releaseName: String? = null,
        @SerializedName("name") val name: String? = null,
        @SerializedName("lang") val lang: String? = null,
        @SerializedName("language") val language: String? = null,
        @SerializedName("url") val url: String? = null,
    )
}

internal fun SubDL.SearchResponse.checked(
    id: String?, year: Int?, type: String?, season: Int?, episode: Int?
): List<SubDL.Subtitle> {
    if (!status) throw java.io.IOException("SubDL rejected search")
    val rows = subtitles ?: throw com.google.gson.JsonParseException("Missing subtitles")
    if (rows.isEmpty()) return emptyList()
    val item = results?.singleOrNull() ?: throw IllegalArgumentException("Ambiguous subtitle title")
    if (type != null && item.type != type) return emptyList()
    if (id != null && item.imdb != id) return emptyList()
    if (year != null && (id == null || item.year != null) && item.year != year) return emptyList()
    return rows.filter { row ->
        !row.url.isNullOrBlank() && !row.pack &&
            if (episode == null) listOf(row.season, row.episode, row.first, row.last).all { it == null || it == 0 }
            else row.season == season && row.episode == episode &&
                (row.first ?: episode) == episode && (row.last ?: episode) == episode
    }
}
