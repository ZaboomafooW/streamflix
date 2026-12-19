package com.streamflixreborn.streamflix.providers

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.streamflixreborn.streamflix.StreamFlixApp
import com.streamflixreborn.streamflix.adapters.AppAdapter
import com.streamflixreborn.streamflix.models.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query

/** Uses the documented search, episode, edition and native HLS interfaces. */
object AnimePaheProvider : Provider {
    override val name = "AnimePahe"
    override val language = "en"
    override val baseUrl = "https://myapi-psi-wheat.vercel.app/"
    override val logo = "https://animepahe.ru/favicon.ico"

    private interface Api {
        @GET("latest") suspend fun latest(@Query("page") page: Int): String
        @GET("search") suspend fun search(@Query("q") title: String): String
        @GET("episodes") suspend fun episodes(@Query("session") show: String): String
        @GET("sources") suspend fun sources(@Query("anime_session") show: String, @Query("episode_session") episode: String): String
        @GET("m3u8") suspend fun media(@Query("url") url: String): String
    }

    private val api by lazy {
        Retrofit.Builder().baseUrl(baseUrl).addConverterFactory(ScalarsConverterFactory.create())
            .build().create(Api::class.java)
    }
    private val metadata by lazy { StreamFlixApp.instance.getSharedPreferences("animepahe_titles", 0) }
    private fun JsonObject.field(name: String) = get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
    private fun rows(body: String): List<JsonObject> {
        val json = JsonParser.parseString(body)
        val array = if (json.isJsonObject) json.asJsonObject.get("data") else json
        require(array != null && array.isJsonArray) { "Unexpected AnimePahe response" }
        return array.asJsonArray.filter { it.isJsonObject }.map { it.asJsonObject }
    }

    private fun titles(body: String): List<TvShow> {
        val edit = metadata.edit()
        val titles = rows(body).mapNotNull { row ->
            val session = row.field("anime_session") ?: row.field("session") ?: return@mapNotNull null
            val title = row.field("anime_title") ?: row.field("title") ?: return@mapNotNull null
            val poster = row.field("poster") ?: row.field("snapshot")
            val id = "pahe:$session"
            edit.putString(id, title).putString("$id/poster", poster)
            TvShow(id = id, title = title, poster = poster)
        }.distinctBy { it.id }
        edit.apply()
        return titles
    }

    override suspend fun getHome() = listOf(Category("Latest anime", getTvShows(1)))
    override suspend fun getTvShows(page: Int) = titles(api.latest(page))
    override suspend fun search(query: String, page: Int): List<AppAdapter.Item> =
        if (query.isBlank() || page != 1) emptyList() else titles(api.search(query.trim()))

    override suspend fun getTvShow(id: String): TvShow {
        val episodes = getEpisodesBySeason(id)
        return TvShow(id = id, title = metadata.getString(id, null) ?: name,
            poster = metadata.getString("$id/poster", null),
            seasons = listOf(Season(id = id, number = 1, title = "Episodes", episodes = episodes)))
    }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> =
        rows(api.episodes(seasonId.removePrefix("pahe:"))).mapNotNull { row ->
            val session = row.field("session") ?: return@mapNotNull null
            val number = (row.field("number") ?: row.field("episode"))?.toIntOrNull() ?: return@mapNotNull null
            Episode(id = "$seasonId|$session", number = number, title = row.field("title") ?: "Episode $number",
                poster = row.field("snapshot"))
        }.distinctBy { it.id }.sortedBy { it.number }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
        val parts = id.removePrefix("pahe:").split('|')
        require(parts.size == 2 && parts.none { it.isBlank() })
        return editions(api.sources(parts[0], parts[1]))
    }

    internal fun editions(body: String) = rows(body).mapNotNull { row ->
        val edition = when (row.field("audio")?.lowercase()) {
            "jpn" -> "Japanese · SUB"
            "eng" -> "English DUB"
            else -> return@mapNotNull null
        }
        val link = row.field("url")?.toHttpUrlOrNull()?.takeIf {
            it.isHttps && it.username.isEmpty() && it.password.isEmpty()
        } ?: return@mapNotNull null
        Video.Server("$edition|$link", "$name · $edition " + row.field("quality").orEmpty(), link.toString())
    }.distinctBy { it.id }

    internal fun playback(body: String): Video {
        val path = JsonParser.parseString(body).asJsonObject.field("proxy_url") ?: error("Missing AnimePahe HLS link")
        val origin = baseUrl.toHttpUrl()
        val link = origin.resolve(path) ?: error("Invalid AnimePahe HLS link")
        require(link.isHttps && link.host == origin.host && link.port == origin.port &&
            link.username.isEmpty() && link.password.isEmpty() && link.encodedPath == "/proxy" &&
            !link.queryParameter("url").isNullOrBlank())
        return Video(source = link.toString(), type = "application/x-mpegURL")
    }

    override suspend fun getVideo(server: Video.Server) = playback(api.media(server.src))
    override suspend fun getMovies(page: Int) = emptyList<Movie>()
    override suspend fun getMovie(id: String): Movie = error("AnimePahe uses episode listings")
    override suspend fun getGenre(id: String, page: Int): Genre = error("No genre index")
    override suspend fun getPeople(id: String, page: Int): People = error("No people index")
}
