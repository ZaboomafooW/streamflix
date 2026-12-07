package com.streamflixreborn.streamflix.kids

import com.streamflixreborn.streamflix.StreamFlixApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.HttpURLConnection

internal object EpisodeArtwork {
    private val bundled by lazy {
        StreamFlixApp.instance.assets.open("kidflix_episode_art.json").bufferedReader().use { JSONObject(it.readText()) }
    }
    fun key(name: String?) = name.orEmpty().lowercase().filter(Char::isLetterOrDigit)
    fun image(show: Int, episode: String?) = bundled.optJSONObject(show.toString())?.optString(key(episode))?.takeIf { it.isNotBlank() }

    private suspend fun fetch(path: String): String {
        val request = okhttp3.Request.Builder().url("https://api.tvmaze.com/$path").build()
        val call = com.streamflixreborn.streamflix.utils.NetworkClient.default.newCall(request)
        call.timeout().timeout(12, java.util.concurrent.TimeUnit.SECONDS)
        return kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    continuation.resumeWith(Result.failure(e))
                }
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            if (!it.isSuccessful) throw java.io.IOException("Metadata unavailable")
                            it.body?.string() ?: throw java.io.IOException("Empty metadata")
                        }
                    })
                }
            })
        }
    }

    suspend fun lookup(tvdb: Int?, imdb: String?): Map<String, String> = withContext(Dispatchers.IO) {
        val query = tvdb?.let { "thetvdb=$it" } ?: imdb?.takeIf { it.matches(Regex("tt[0-9]+")) }?.let { "imdb=$it" }
            ?: return@withContext emptyMap()
        val cache = StreamFlixApp.instance.getSharedPreferences("kidflix_episode_images", 0)
        try {
            val cached = cache.getString(query, null)
            if (cached != null && System.currentTimeMillis() - cache.getLong("time/$query", 0L) in 0L..604800000L) {
                val json = JSONObject(cached)
                return@withContext json.keys().asSequence().associateWith { json.getString(it) }
            }
            val id = JSONObject(fetch("lookup/shows?$query")).getInt("id")
            val list = JSONArray(fetch("shows/$id/episodes"))
            val images = mutableMapOf<String, String>()
            for (index in 0 until list.length()) {
                val episode = list.getJSONObject(index)
                val url = episode.optJSONObject("image")?.optString("medium").orEmpty()
                val name = key(episode.optString("name"))
                if (name.isNotEmpty() && url.startsWith("https://")) images["${episode.getInt("season")}/${episode.optInt("number", -1)}/$name"] = url
            }
            val counts = images.values.groupingBy { it }.eachCount()
            val unique = images.filterValues { counts[it] == 1 }
            if (unique.isNotEmpty()) synchronized(this@EpisodeArtwork) {
                val edit = cache.edit()
                cache.all.filterKeys { it.startsWith("time/") && it != "time/$query" }.entries
                    .sortedByDescending { it.value as? Long ?: 0L }.drop(31)
                    .forEach { edit.remove(it.key).remove(it.key.removePrefix("time/")) }
                edit.putLong("time/$query", System.currentTimeMillis()).putString(query, JSONObject(unique).toString()).apply()
            }
            unique
        } catch (_: java.io.IOException) {
            emptyMap()
        } catch (_: org.json.JSONException) {
            emptyMap()
        }
    }
}
