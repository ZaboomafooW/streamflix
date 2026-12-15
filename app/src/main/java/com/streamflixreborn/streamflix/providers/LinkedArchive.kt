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
        if (Regex("""(?i)^[ ._-]*(?:e[0-9]|[-+&,/][ ]*(?:e)?[0-9])""").containsMatchIn(stem.substring(code.range.last + 1))) return false
        return code.groupValues[1].toInt() == season && code.groupValues[2].toInt() == episode
    }

    internal fun matchingFile(record: JsonObject, item: String, type: Video.Type): String? {
        fun JsonObject.field(name: String) = get(name)?.takeIf { it.isJsonPrimitive }?.asString
        fun JsonObject.restricted() = listOf("private", "access-restricted-item", "is_dark").any {
            has(it) && field(it)?.lowercase() !in setOf("false", "0")
        }
        val metadata = record.get("metadata")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        if (metadata.field("identifier") != item || metadata.field("mediatype") != "movies" ||
            metadata.restricted() || record.restricted()) return null
        // A Wikidata claim alone establishes neither file ownership nor permission.
        val license = metadata.field("licenseurl")?.trimEnd('/') ?: return null
        if (!Regex("""https?://creativecommons\.org/(?:publicdomain/(?:zero|mark)/1\.0|licenses/by(?:-sa)?/[1-4]\.0)""")
                .matches(license)) return null
        val title = when (type) {
            is Video.Type.Movie -> type.title
            is Video.Type.Episode -> type.tvShow.title
        }
        val year = when (type) {
            is Video.Type.Movie -> type.releaseDate
            is Video.Type.Episode -> type.tvShow.releaseDate
        }?.take(4)?.takeIf { it.matches(Regex("[0-9]{4}")) } ?: return null
        if (key(title).isEmpty()) return null
        val names = setOf(key(title), key(title + year))
        val recordTitle = key(metadata.field("title") ?: return null)
        val date = metadata.field("date")?.take(4)
        if (recordTitle !in names || (date != null && date != year) ||
            (date == null && recordTitle != key(title + year))) return null
        val files = record.get("files")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        return files.mapNotNull { row ->
            val file = row.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val name = file.field("name") ?: return@mapNotNull null
            if (file.restricted() || !name.endsWith(".mp4", true) ||
                name.any { it.isISOControl() || it == '\\' } ||
                name.split('/').any { it in setOf("", ".", "..") }) return@mapNotNull null
            val stem = name.substringAfterLast('/').dropLast(4).removeSuffix(".ia")
            when (type) {
                is Video.Type.Movie -> name.takeIf { key(stem) in names }
                is Video.Type.Episode -> {
                    if (!exactEpisode(stem, type.season.number, type.number)) return@mapNotNull null
                    val code = episodeCode.find(stem) ?: return@mapNotNull null
                    val suffix = key(stem.substring(code.range.last + 1))
                    name.takeIf { key(stem.take(code.range.first)) in names &&
                        suffix.isNotEmpty() && suffix == key(type.title.orEmpty()) }
                }
            }
        }.singleOrNull()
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
        return buildList<Video.Server> {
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
                val file = matchingFile(record, item, type) ?: continue
                val url = "https://archive.org/download/$item/${Uri.encode(file, "/")}"
                add(Video.Server(url, "Internet Archive ($item)", url).apply {
                    video = Video(source = url, type = MimeTypes.VIDEO_MP4)
                })
            }
        }.singleOrNull()?.let(::listOf).orEmpty()
    }
}
