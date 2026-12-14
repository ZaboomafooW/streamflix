package com.streamflixreborn.streamflix.providers

import android.net.Uri
import androidx.media3.common.MimeTypes
import com.google.gson.JsonObject
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.TMDb3
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Url

internal object LinkedArchive {
    private interface Service {
        @GET
        suspend fun json(@Url url: String): JsonObject
    }

    private val service = Retrofit.Builder().baseUrl("https://archive.org/")
        .addConverterFactory(GsonConverterFactory.create()).build().create(Service::class.java)
    private val episodeCode = Regex("""(?i)(?<![a-z0-9])s(\d{1,2})[ ._-]*e(\d{1,3})(?!\d)""")
    private fun key(text: String) = text.lowercase().filter(Char::isLetterOrDigit)

    internal fun exactEpisode(stem: String, season: Int, episode: Int): Boolean {
        val code = episodeCode.findAll(stem).singleOrNull() ?: return false
        if (Regex("""(?i)^[ ._-]*(?:e[0-9]|-[ ]*[0-9])""").containsMatchIn(stem.substring(code.range.last + 1))) return false
        return code.groupValues[1].toInt() == season && code.groupValues[2].toInt() == episode
    }

    suspend fun servers(type: Video.Type): List<Video.Server> {
        val entity = TMDb3.cachedEntity(type) ?: when (type) {
            is Video.Type.Movie -> TMDb3.Movies.details(type.id.toIntOrNull() ?: return emptyList(),
                listOf(TMDb3.Params.AppendToResponse.Movie.EXTERNAL_IDS)).externalIds?.wikidata
            is Video.Type.Episode -> TMDb3.TvSeries.details(type.tvShow.id.toIntOrNull() ?: return emptyList(),
                listOf(TMDb3.Params.AppendToResponse.Tv.EXTERNAL_IDS)).externalIds?.wikidata
        } ?: return emptyList()
        if (!entity.matches(Regex("Q[0-9]+"))) return emptyList()
        val claims = service.json("https://www.wikidata.org/wiki/Special:EntityData/$entity.json")
            .getAsJsonObject("entities")?.getAsJsonObject(entity)?.getAsJsonObject("claims")
            ?.getAsJsonArray("P724") ?: return emptyList()
        val seen = mutableSetOf<String>()
        return buildList {
            for (claim in claims) {
                val statement = claim.asJsonObject
                if (statement.get("rank")?.asString == "deprecated") continue
                val item = statement.getAsJsonObject("mainsnak")?.getAsJsonObject("datavalue")
                    ?.get("value")?.asString ?: continue
                if (!item.matches(Regex("[A-Za-z0-9_.-]+"))) continue
                if (item == "." || item == ".." || !seen.add(item)) continue
                if (seen.size > 5) break
                val record = try { service.json("metadata/$item") }
                    catch (e: retrofit2.HttpException) { if (e.code() == 404 || e.code() == 410) continue else throw e }
                if (record.getAsJsonObject("metadata")?.get("mediatype")?.asString != "movies") continue
                for (entry in record.getAsJsonArray("files") ?: continue) {
                    val file = entry.asJsonObject.get("name")?.asString ?: continue
                    if (!file.endsWith(".mp4", true)) continue
                    val stem = file.substringAfterLast('/').dropLast(4).removeSuffix(".ia")
                    val match = when (type) {
                        is Video.Type.Movie -> key(stem) in setOf(key(type.title), key(type.title + type.releaseDate.take(4)))
                        is Video.Type.Episode -> exactEpisode(stem, type.season.number, type.number)
                    }
                    if (match) {
                        val url = "https://archive.org/download/$item/${Uri.encode(file, "/")}"
                        add(Video.Server(url, "Internet Archive ($item)", url).apply {
                            video = Video(source = url, type = MimeTypes.VIDEO_MP4)
                        })
                        break
                    }
                }
            }
        }
    }
}
