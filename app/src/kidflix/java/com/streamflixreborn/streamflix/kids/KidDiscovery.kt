package com.streamflixreborn.streamflix.kids

import android.content.Context
import com.streamflixreborn.streamflix.BuildConfig
import com.streamflixreborn.streamflix.StreamFlixApp
import com.streamflixreborn.streamflix.utils.TMDb3
import com.streamflixreborn.streamflix.utils.UserPreferences
import com.streamflixreborn.streamflix.utils.configuredKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Released family titles and their US availability are refreshed independently of playback. */
internal object KidDiscovery {
    private val prefs by lazy { StreamFlixApp.instance.getSharedPreferences("kidflix_discovery", Context.MODE_PRIVATE) }
    private val records by lazy {
        ConcurrentHashMap<String, JSONObject>().apply {
            for ((key, value) in prefs.all) {
                if (value is String && (key.startsWith("tv/") || key.startsWith("movie/"))) {
                    runCatching { JSONObject(value) }.getOrNull()?.takeIf { it.has("checkedAt") }?.let { put(key, it) }
                }
            }
        }
    }
    private val client = OkHttpClient()
    private val lock = Mutex()
    private val titleLocks = Array(32) { Mutex() }
    private val services = mapOf("disney plus" to "Disney+", "netflix" to "Netflix", "paramount" to "Paramount+",
        "amazon prime video" to "Prime Video", "peacock" to "Peacock", "hbo max" to "HBO Max",
        "pbs kids" to "PBS KIDS", "apple tv" to "Apple TV", "tubi" to "Tubi", "hulu" to "Hulu",
        "the roku channel" to "The Roku Channel")
    fun metadata(key: String): JSONObject? = records[key]
    fun refreshedApps(key: String): JSONArray? = records[key]?.optJSONArray("apps") ?: prefs.getString("providers/$key",null)?.let(::JSONArray)

    private val bundledArt by lazy {
        StreamFlixApp.instance.assets.open("kidflix_title_art.json").bufferedReader().use { JSONObject(it.readText()) }
    }

    fun artworkUrl(key: String, fallbackAllowed: Boolean = true): String? {
        val path = bundledArt.optString(key).ifEmpty { prefs.getString("titleArt/$key", null).orEmpty() }
        val fallback = records[key]?.let { listOf(it.optString("backdrop"), it.optString("poster")).firstOrNull { p -> p.startsWith("/") } }
        return when {
            fallbackAllowed && path.isEmpty() && fallback != null -> "https://image.tmdb.org/t/p/w780$fallback"
            path.startsWith("/") -> "https://image.tmdb.org/t/p/w780$path"
            path.startsWith("https://") -> path
            else -> null
        }
    }

    private suspend fun resolveArt(key: String): String? {
        artworkUrl(key, fallbackAllowed = false)?.let { return it }
        if (System.currentTimeMillis() < prefs.getLong("noTitleArt/$key", 0L)) return null
        val images = get("$key/images", mapOf("include_image_language" to "en")) ?: return null
        val path = images.objects("backdrops").firstOrNull {
            it.optString("iso_639_1") == "en" && it.optString("file_path").startsWith("/")
        }?.optString("file_path") ?: run {
            prefs.edit().putLong("noTitleArt/$key", System.currentTimeMillis() + 86400000L).apply()
            return null
        }
        prefs.edit().putString("titleArt/$key", path).apply()
        return "https://image.tmdb.org/t/p/w780$path"
    }

    private val artSlots = Semaphore(2)
    private val artLocks = Array(32) { Mutex() }
    suspend fun titleArt(key: String) = withContext(Dispatchers.IO) {
        artLocks[key.hashCode() and 31].withLock { artSlots.withPermit { resolveArt(key) } }
    }

    private fun JSONObject.objects(key: String): List<JSONObject> {
        val array = optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull(array::optJSONObject)
    }
    fun cachedTitle(key: String) = records[key]?.toTitle()
    fun titles(): List<KidTitle> = records.values.mapNotNull { it.toTitle() }

    private fun JSONObject.toTitle(): KidTitle? {
        val row = this
        val shelf = KidCatalog.shelves.firstOrNull { it.label == row.optString("shelf") } ?: return null
        val genres = row.optJSONArray("genres") ?: JSONArray()
        val channels = row.optJSONArray("channels") ?: JSONArray()
        return KidTitle(row.getInt("id"), row.getString("name"), row.optString("poster").takeIf { it.startsWith("/") },
            shelf, row.getString("date"), (0 until genres.length()).map(genres::getString),
            (0 until channels.length()).map(channels::getString),
            ratings = row.optJSONArray("usRatings")?.let { values -> (0 until values.length()).map(values::getString) }.orEmpty(),
            contentTags = row.optJSONArray("contentTags")?.let { values ->
                (0 until values.length()).mapNotNull { index -> KidContentTag.entries.firstOrNull { it.name == values.optString(index) } }.toSet()
            }.orEmpty(),
            contentChecked = row.has("usRatings"),
            contentFormat = KidContentFormat.entries.firstOrNull { it.name == row.optString("contentFormat") })
    }

    private suspend fun get(path: String, params: Map<String,String>): JSONObject? {
        val url = "https://api.themoviedb.org/3/$path".toHttpUrl().newBuilder()
        url.addQueryParameter("api_key", configuredKey(UserPreferences.tmdbApiKey, BuildConfig.TMDB_API_KEY))
        for ((key,value) in params) url.addQueryParameter(key,value)
        val body = client.newCall(Request.Builder().url(url.build()).build()).metadataBody() ?: return null
        val response = try { JSONObject(body) } catch (_: org.json.JSONException) {
            throw IOException("Malformed TMDb response")
        }
        if (!response.optBoolean("success", true)) throw IOException("TMDb rejected metadata request")
        return response
    }

    private fun JSONObject.nextPage(requested: Int) = checkedPage(
        requested, optInt("page", -1), optInt("total_pages", -1), optJSONArray("results") != null
    )

    private fun servicesFor(providers: JSONObject?): List<String> {
        val us = providers?.optJSONObject("results")?.optJSONObject("US")
        val apps = listOf("flatrate","ads","free").flatMap { us?.objects(it).orEmpty() }.map { it.optString("provider_name") }
            .map { provider -> services.entries.firstOrNull { provider.startsWith(it.key,true) }?.value ?: provider }.distinct().sorted()
        return apps
    }

    private val pbsSpecials = mapOf("Arthur\u0027s Perfect Christmas" to "2000", "Wild Kratts: A Creature Christmas" to "2015", "Curious George: A Halloween Boo Fest" to "2013")

    internal fun classify(movie: Boolean, id: Int, d: JSONObject): JSONObject? {
        val type = if (movie) "movie" else "tv"
        val ratingsField = if (movie) "release_dates" else "content_ratings"
        if (d.optInt("id", -1) != id || d.optJSONArray("genres") == null ||
            d.optJSONArray("production_companies") == null || (!movie && d.optJSONArray("networks") == null) ||
            d.optJSONObject(ratingsField)?.optJSONArray("results") == null
        ) throw IOException("Incomplete title metadata")
        val name = d.getString(if (movie) "title" else "name")
        val released = d.optString(if (movie) "release_date" else "first_air_date").takeIf { it.length == 10 }.orEmpty()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
        if (name.isBlank() || (released.length == 10 && released > today)) return null
        val companies = d.objects("production_companies").map { TMDb3.Company(it.getInt("id"), name = it.optString("name")) }
        val keywordField = if (movie) "keywords" else "results"
        val keywordData = d.optJSONObject("keywords") ?: throw IOException("Missing keywords")
        if (keywordData.optJSONArray(keywordField) == null) throw IOException("Incomplete keywords")
        val keywords = keywordData.objects(keywordField)
        if (d.optBoolean("adult") || d.optBoolean("video") || KidPolicy.hardExcluded(name)) return null
        val networks = d.objects("networks").map { it.getInt("id") }
        val memberships = KidCatalog.shelves.filter { shelf -> shelf.movie == movie &&
            shelf.ids.any { if (shelf.field == "with_companies") companies.any { c -> c.id == it } else it in networks } }
        val apps = servicesFor(d.optJSONObject("watch/providers"))
        val verifiedSpecial = pbsSpecials[name] == d.optString("release_date").take(4)
        val pbsMovie = movie && (verifiedSpecial || ("PBS KIDS" in apps && d.objects("genres").any { it.optInt("id") == 10751 }))
        val channels = if (pbsMovie) memberships + KidCatalog.shelves.first { it.movie && it.brand == "PBS KIDS" } else memberships
        val educator = !movie && KidPolicy.approvedEducator(id)
        val previous = KidCatalog.presentation("$type/$id")
        val shelf = channels.firstOrNull() ?: previous?.shelf ?: KidCatalog.familyShelf(movie)
        val genres = d.objects("genres").map { it.getInt("id") }.toSet()
        val keywordsText = keywords.map { it.optString("name") }
        val classification = KidContentClassification.identify(movie, id, genres, keywords = keywordsText)
        val tags = KidPolicy.tags(name, d.optString("overview"), companies, keywordsText,
            approvedCreator = !movie && KidPolicy.approvedEducator(id),
            producedAnimation = classification.format in setOf(KidContentFormat.ANIMATED_FEATURE, KidContentFormat.ANIMATED_SERIES))
        val usRatings = d.optJSONObject(ratingsField)?.objects("results").orEmpty().filter { it.optString("iso_3166_1") == "US" }
        val ratings = if (movie) usRatings.flatMap { it.objects("release_dates") }.map { it.optString("certification") }
            else usRatings.map { it.optString("rating") }
        // Only existing verified PBS membership/specials may use the PBS unrated exception.
        if (!KidPolicy.allowedRatings(ratings, movie, pbs = pbsMovie || channels.any { it.brand == "PBS KIDS" }, favorite = educator)) return null
        
        val categories = linkedSetOf<String>()
        if (educator || keywords.any { it.optString("name") in setOf("educational","science","mathematics") }) categories.add("Science & Learning")
        for ((genre, category) in mapOf(12 to "Adventure",10759 to "Adventure",35 to "Comedy",14 to "Fantasy",878 to "Science Fiction",10402 to "Music & Musicals",9648 to "Mysteries")) {
            if (genre in genres) categories.add(category)
        }
        categories.addAll(previous?.genres.orEmpty())
        val brands = channels.map { it.brand } + previous?.channels.orEmpty() + listOfNotNull(previous?.shelf?.brand)
        return JSONObject().put("id",id).put("name",name).put("date",released)
            .put("checkedAt", System.currentTimeMillis())
            .put("poster",d.optString("poster_path")).put("shelf",shelf.label)
            .put("channels",JSONArray(brands.distinct()))
            .put("usRatings", JSONArray(KidPolicy.knownRatings(ratings)))
            .put("contentFormat", classification.format.name)
            .put("contentTags", JSONArray((tags + classification.tags).map { it.name }))
            .put("genres",JSONArray(categories)).put("backdrop",d.optString("backdrop_path").takeIf { it.startsWith("/") }.orEmpty())
            .put("popularity",d.optDouble("popularity",0.0)).put("apps",JSONArray(apps))
    }

    private val permits = Semaphore(4)
    private val day = 86_400_000L

    // A cold-start cache of classified TMDb responses. It never sets the cursor
    // or limits the identities accepted from a live page.
    fun bootstrap() {
        val input = StreamFlixApp.instance.assets.open("kidflix_tmdb.json")
        val data = input.bufferedReader().use { JSONObject(it.readText()) }
        for (key in data.keys()) {
            if (records.containsKey(key) || excluded(key)) continue
            val entry = data.getJSONObject(key)
            if (entry.has("usRatings") && entry.has("contentTags")) records[key] = entry
        }
    }

    private suspend fun resolve(key: String): JSONObject? =
        titleLocks[Math.floorMod(key.hashCode(), titleLocks.size)].withLock { fetchTitle(key) }

    private suspend fun fetchTitle(key: String): JSONObject? = permits.withPermit {
        val now = System.currentTimeMillis()
        records[key]?.takeIf { now - it.optLong("checkedAt") in 0 until day }?.let { return@withPermit it }
        val movie = key.startsWith("movie/")
        val field = if (movie) "release_dates" else "content_ratings"
        val data = get(key, mapOf("language" to "en", "append_to_response" to "$field,watch/providers,keywords"))
        val approved = data?.let { classify(movie, key.substringAfter('/').toInt(), it) }
        if (approved == null) deny(key) else {
            records[key] = approved
            prefs.edit().putString(key, approved.toString()).remove("deniedV3/$key").apply()
        }
        approved
    }

    fun deny(key: String) {
        records.remove(key)
        prefs.edit().remove(key).putBoolean("deniedV3/$key", true).apply()
    }

    fun excluded(key: String) = key == "movie/427416" || prefs.getBoolean("deniedV3/$key", false)

    data class Feed(val path: String, val params: Map<String, String> = emptyMap())
    data class Page(val titles: List<KidTitle>, val next: Int)

    suspend fun page(feed: Feed, page: Int): Page = withContext(Dispatchers.IO) {
        val response = get(feed.path, feed.params + mapOf("language" to "en", "page" to page.toString()))
            ?: throw IOException("Missing catalog page")
        val next = response.nextPage(page)
        val keys = response.objects("results").mapNotNull { item ->
            val type = item.optString("media_type", feed.path.removePrefix("discover/").substringBefore('/'))
            val id = item.optInt("id")
            if (type !in listOf("movie", "tv") || item.optBoolean("adult") || id <= 0) null else "$type/$id"
        }
        Page(batch(keys), next)
    }

    suspend fun history(keys: List<String>) = withContext(Dispatchers.IO) {
        batch(keys.filter { it.matches(Regex("(tv|movie)/[1-9][0-9]*")) })
    }

    private suspend fun batch(keys: List<String>): List<KidTitle> = coroutineScope {
        keys.distinct().map { key ->
            async {
                try { resolve(key)?.toTitle() }
                catch (error: IOException) { records[key]?.toTitle() }
                catch (error: org.json.JSONException) { records[key]?.toTitle() }
            }
        }.awaitAll().filterNotNull()
    }

    fun popular(movie: Boolean) = Feed(if (movie) "movie/popular" else "tv/popular")

    // The same Home lanes as TMDb (en). Browse and Search request subsequent pages on demand.
    suspend fun refreshHome(publish: () -> Unit) = lock.withLock {
        if (System.currentTimeMillis() - prefs.getLong("homeV3", 0) < day) return@withLock
        batch(listOf("tv/282238", "tv/255552", "tv/258124"))
        publish()
        val feeds = buildList {
            for (page in 1..3) {
                add(popular(false) to page)
                add(popular(true) to page)
                add(Feed("trending/all/day") to page)
            }
            for (provider in listOf(8, 10, 337, 15, 350)) {
                add(Feed("discover/movie", mapOf("watch_region" to "US", "with_watch_providers" to "$provider")) to 1)
            }
            for (network in listOf(213, 1024, 2739, 453, 2552, 49)) {
                add(Feed("discover/tv", mapOf("with_networks" to "$network")) to 1)
            }
            add(Feed("discover/movie", mapOf("with_networks" to "49")) to 1)
            for (type in listOf("tv", "movie")) {
                add(Feed("discover/$type", mapOf("with_keywords" to "210024|222243")) to 1)
            }
        }
        for ((feed, number) in feeds) {
            try { page(feed, number) }
            catch (_: IOException) { return@withLock }
            catch (_: org.json.JSONException) { return@withLock }
            publish()
        }
        prefs.edit().putLong("homeV3", System.currentTimeMillis()).apply()
    }
}
