package com.streamflixreborn.streamflix.kids

import android.content.Context
import com.streamflixreborn.streamflix.BuildConfig
import com.streamflixreborn.streamflix.StreamFlixApp
import com.streamflixreborn.streamflix.utils.TMDb3
import com.streamflixreborn.streamflix.utils.UserPreferences
import com.streamflixreborn.streamflix.utils.configuredKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Released family titles and their US availability are refreshed independently of playback. */
internal object KidDiscovery {
    private val prefs by lazy { StreamFlixApp.instance.getSharedPreferences("kidflix_discovery", Context.MODE_PRIVATE) }
    private val records by lazy {
        ConcurrentHashMap<String, JSONObject>().apply {
            for ((key, value) in prefs.all) {
                if (value is String && (key.startsWith("tv/") || key.startsWith("movie/"))) {
                    runCatching { JSONObject(value) }.getOrNull()?.let { put(key, it) }
                }
            }
        }
    }
    private val client = OkHttpClient()
    private val lock = Mutex()
    private val services = mapOf("disney plus" to "Disney+", "netflix" to "Netflix", "paramount" to "Paramount+",
        "amazon prime video" to "Prime Video", "peacock" to "Peacock", "hbo max" to "HBO Max",
        "pbs kids" to "PBS KIDS", "apple tv" to "Apple TV", "tubi" to "Tubi", "hulu" to "Hulu",
        "the roku channel" to "The Roku Channel")
    fun metadata(key: String): JSONObject? = records[key]
    fun refreshedApps(key: String): JSONArray? = prefs.getString("providers/$key",null)?.let(::JSONArray)

    private val bundledArt by lazy {
        StreamFlixApp.instance.assets.open("kidflix_title_art.json").bufferedReader().use { JSONObject(it.readText()) }
    }

    fun artworkUrl(key: String): String? {
        val path = bundledArt.optString(key).ifEmpty { prefs.getString("titleArt/$key", null).orEmpty() }
        val fallback = records[key]?.let { listOf(it.optString("backdrop"), it.optString("poster")).firstOrNull { p -> p.startsWith("/") } }
        return when {
            path.isEmpty() && fallback != null -> "https://image.tmdb.org/t/p/w780$fallback"
            path.startsWith("/") -> "https://image.tmdb.org/t/p/w780$path"
            path.startsWith("https://") -> path
            else -> null
        }
    }

    private suspend fun resolveArt(key: String): String? {
        artworkUrl(key)?.let { return it }
        val images = get("$key/images", mapOf("include_image_language" to "en")) ?: return null
        val path = images.objects("backdrops").firstOrNull {
            it.optString("iso_639_1") == "en" && it.optString("file_path").startsWith("/")
        }?.optString("file_path") ?: return null
        prefs.edit().putString("titleArt/$key", path).apply()
        return "https://image.tmdb.org/t/p/w780$path"
    }

    suspend fun titleArt(key: String) = withContext(Dispatchers.IO) { resolveArt(key) }

    private suspend fun refreshProviders(keys: List<String>) {
        if (keys.isEmpty()) return
        var index = prefs.getInt("providerCursor",0) % keys.size
        repeat(minOf(24, keys.size)) {
            val key = keys[index]
            val response = get("$key/watch/providers", emptyMap())
            if (response?.optJSONObject("results") == null) throw IOException("Missing provider results")
            index = (index + 1) % keys.size
            prefs.edit().putString("providers/$key",JSONArray(servicesFor(response)).toString())
                .putInt("providerCursor",index).apply()
        }
    }

    private fun JSONObject.objects(key: String): List<JSONObject> {
        val array = optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull(array::optJSONObject)
    }
    fun titles(): List<KidTitle> = records.values.mapNotNull { row ->
        val shelf = KidCatalog.shelves.firstOrNull { it.label == row.optString("shelf") } ?: return@mapNotNull null
        val genres = row.optJSONArray("genres") ?: JSONArray()
        val channels = row.optJSONArray("channels") ?: JSONArray()
        KidTitle(row.getInt("id"), row.getString("name"), row.optString("poster").takeIf { it.startsWith("/") },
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

    private suspend fun inspect(movie: Boolean, id: Int, selectedShelf: Shelf? = null,
                                expected: CatalogSeed? = null): JSONObject? {
        val type = if (movie) "movie" else "tv"
        val ratingsField = if (movie) "release_dates" else "content_ratings"
        val d = get("$type/$id", mapOf("append_to_response" to "$ratingsField,watch/providers,keywords")) ?: return null
        if (d.optInt("id", -1) != id || d.optJSONArray("genres") == null ||
            d.optJSONArray("production_companies") == null || (!movie && d.optJSONArray("networks") == null) ||
            d.optJSONObject(ratingsField)?.optJSONArray("results") == null
        ) throw IOException("Incomplete title metadata")
        val name = d.getString(if (movie) "title" else "name")
        val released = d.optString(if (movie) "release_date" else "first_air_date")
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
        if (name.isBlank() || !released.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) || released > today) return null
        if (expected != null && expected.match(listOf(CatalogHit(id, name, released))) != id) return null
        val companies = d.objects("production_companies").map { TMDb3.Company(it.getInt("id"), name = it.optString("name")) }
        val keywords = d.optJSONObject("keywords")?.objects(if (movie) "keywords" else "results").orEmpty()
        if (d.optBoolean("adult") || d.optBoolean("video") || KidPolicy.hardExcluded(name)) return null
        val networks = d.objects("networks").map { it.getInt("id") }
        val memberships = KidCatalog.shelves.filter { shelf -> shelf.movie == movie &&
            shelf.ids.any { if (shelf.field == "with_companies") companies.any { c -> c.id == it } else it in networks } }
        val apps = servicesFor(d.optJSONObject("watch/providers"))
        val verifiedSpecial = pbsSpecials[name] == d.optString("release_date").take(4)
        val pbsMovie = movie && (verifiedSpecial || ("PBS KIDS" in apps && d.objects("genres").any { it.optInt("id") == 10751 }))
        val channels = if (pbsMovie) memberships + KidCatalog.shelves.first { it.movie && it.brand == "PBS KIDS" } else memberships
        val rachel = !movie && KidPolicy.approvedEducator(id)
        val savedSelection = records["$type/$id"]?.optString("catalogSelection")
        val curated = selectedShelf ?: KidCatalog.shelves.firstOrNull { it.movie == movie && it.label == savedSelection }
        val bundledShelf = KidCatalog.bundledShelf("$type/$id")
        val shelf = curated ?: channels.firstOrNull() ?: bundledShelf ?: KidCatalog.familyShelf(movie)
        val genres = d.objects("genres").map { it.getInt("id") }.toSet()
        val keywordsText = keywords.map { it.optString("name") }
        val classification = KidContentClassification.identify(movie, id, genres, keywords = keywordsText)
        val tags = KidPolicy.tags(name, d.optString("overview"), companies, keywordsText,
            approvedCreator = !movie && KidPolicy.approvedEducator(id),
            producedAnimation = classification.format in setOf(KidContentFormat.ANIMATED_FEATURE, KidContentFormat.ANIMATED_SERIES))
        val trustedAnimation = memberships.any { it.brand in animationBrands }
        if (!rachel && shelf.brand != "PBS KIDS" && !familyAudience(
                genres, channels.isNotEmpty() || bundledShelf != null, trustedAnimation,
                d.optInt("vote_count", 0), curated != null
            )) return null
        val usRatings = d.optJSONObject(ratingsField)?.objects("results").orEmpty().filter { it.optString("iso_3166_1") == "US" }
        val ratings = if (movie) usRatings.flatMap { it.objects("release_dates") }.map { it.optString("certification") }
            else usRatings.map { it.optString("rating") }
        // Only existing verified PBS membership/specials may use the PBS unrated exception.
        if (!KidPolicy.allowedRatings(ratings, movie, pbs = pbsMovie || channels.any { it.brand == "PBS KIDS" }, favorite = rachel)) return null
        
        val categories = mutableListOf<String>()
        if (rachel || keywords.any { it.optString("name") in setOf("educational","science","mathematics") }) categories.add("Science & Learning")
        for ((genre, category) in mapOf(12 to "Adventure",10759 to "Adventure",35 to "Comedy",14 to "Fantasy",878 to "Science Fiction",10402 to "Music & Musicals",9648 to "Mysteries")) {
            if (genre in genres) categories.add(category)
        }
        return JSONObject().put("id",id).put("name",name).put("date",released)
            .put("catalogSelection", curated?.label.orEmpty())
            .put("poster",d.optString("poster_path")).put("shelf",shelf.label)
            .put("channels",JSONArray((channels.map { it.brand } + listOfNotNull(curated?.brand)).distinct()))
            .put("usRatings", JSONArray(KidPolicy.knownRatings(ratings)))
            .put("contentFormat", classification.format.name)
            .put("contentTags", JSONArray((tags + classification.tags).map { it.name }))
            .put("genres",JSONArray(categories)).put("backdrop",d.optString("backdrop_path").takeIf { it.startsWith("/") }.orEmpty())
            .put("popularity",d.optDouble("popularity",0.0)).put("apps",JSONArray(apps))
    }

    /** Resume older catalog pages in bounded batches after the first screen is ready. */
    suspend fun expandBackCatalog(publish: () -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            val prefix = "catalogExpansion/1/"
            val seen = mutableSetOf<String>()
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
            suspend fun add(movie: Boolean, id: Int, shelf: Shelf? = null, seed: CatalogSeed? = null): Boolean {
                if (id <= 0) return false
                val key = (if (movie) "movie/" else "tv/") + id
                if (shelf == null && (records.containsKey(key) || !seen.add(key))) return false
                if (shelf != null && records[key]?.optString("catalogSelection") == shelf.label) return false
                val record = inspect(movie, id, shelf, seed)
                if (record == null) return false
                records[key] = record
                prefs.edit().putString(key, record.toString()).remove("excluded/$key").apply()
                return true
            }

            // Reclassify cached titles and legacy denials in small batches. Never remove
            // a legacy denial without evaluating current metadata; parent-hidden titles
            // live in a separate store and are never changed here.
            val bundledKeys = KidCatalog.bundledKeys().toSet()
            val oldDenied = prefs.all.keys.asSequence().filter { it.startsWith("excluded/") }
                .map { it.removePrefix("excluded/") }.sorted().toList()
            val unclassified = records.filterValues { !it.has("contentFormat") }.keys.sorted()
            val policyKeys = listOf(bundledKeys.sorted().iterator(), unclassified.iterator(), oldDenied.iterator())
            val rotatingKeys = sequence {
                while (policyKeys.any { it.hasNext() }) {
                    for (lane in policyKeys) if (lane.hasNext()) yield(lane.next())
                }
            }.distinct()
            var policyChanged = false
            for (key in rotatingKeys.filterNot { prefs.getBoolean("contentPolicyCheckedV2/$it", false) }.take(12)) {
                currentCoroutineContext().ensureActive()
                val id = key.substringAfter('/').toIntOrNull() ?: continue
                val movie = key.startsWith("movie/")
                val entry = try { inspect(movie, id, KidCatalog.bundledShelf(key)) }
                    catch (_: IOException) { break }
                    catch (_: org.json.JSONException) { break }
                val edit = prefs.edit().putBoolean("contentPolicyCheckedV2/$key", true)
                if (entry != null) {
                    records[key] = entry
                    edit.putString(key, entry.toString()).remove("excluded/$key")
                } else {
                    records.remove(key)
                    edit.remove(key).putBoolean("excluded/$key", true)
                }
                edit.apply()
                policyChanged = true
            }
            if (policyChanged) publish()

            // Explicit requests and representative favorites populate alongside discovery,
            // not instead of it. Titles that don't match the right year are never guessed.
            var changed = false
            try {
                var index = prefs.getInt(prefix + "seed", 0)
                repeat(18) {
                    val seed = expansionSeeds.getOrNull(index) ?: return@repeat
                    currentCoroutineContext().ensureActive()
                    val type = if (seed.movie) "movie" else "tv"
                    val date = if (seed.movie) "release_date" else "first_air_date"
                    val field = if (seed.movie) "primary_release_year" else "first_air_date_year"
                    val matched = get("search/$type", mapOf("query" to seed.aliases.first(),
                        field to seed.year.toString(), "include_adult" to "false", "language" to "en-US"))
                        ?: throw IOException("Missing catalog seed search")
                    if (matched.optJSONArray("results") == null) throw IOException("Incomplete catalog seed search")
                    val id = seed.match(matched.objects("results").filterNot { it.optBoolean("adult") }.map {
                        CatalogHit(it.optInt("id"), it.optString(if (seed.movie) "title" else "name"), it.optString(date))
                    })
                    if (id != null) {
                        val shelf = KidCatalog.shelves.firstOrNull { it.movie == seed.movie && it.brand == seed.brand }
                            ?: KidCatalog.familyShelf(seed.movie)
                        changed = add(seed.movie, id, shelf, seed) || changed
                    }
                    prefs.edit().putInt(prefix + "seed", ++index).apply()
                }
            } catch (_: org.json.JSONException) {
                // Leave the seed cursor at the last completed item.
            } catch (_: IOException) {
                // A temporary transport error must not change catalog eligibility.
            }
            if (changed) publish()

            fun animationFilter(movie: Boolean): Pair<String, String> {
                val field = if (movie) "with_companies" else "with_networks"
                return field to KidCatalog.shelves.filter {
                    it.movie == movie && it.field == field && it.brand in animationBrands
                }.flatMap { it.ids }.distinct().joinToString("|")
            }

            // Round robin so family, legacy cartoon, and studio lanes all make progress.
            val lanes = listOf(
                Triple("tv-family", false, mapOf("with_genres" to "10751|10762")),
                Triple("movie-family", true, mapOf("with_genres" to "10751")),
                Triple("tv-animation", false, mapOf("with_genres" to "16", animationFilter(false))),
                Triple("movie-animation", true, mapOf("with_genres" to "16", animationFilter(true)))
            )
            repeat(8) {
                currentCoroutineContext().ensureActive()
                val index = prefs.getInt(prefix + "lane", 0) % lanes.size
                val (name, movie, filters) = lanes[index]
                prefs.edit().putInt(prefix + "lane", (index + 1) % lanes.size).apply()
                val key = prefix + name
                val newestDecade = today.take(4).toInt() / 10 * 10
                val decade = prefs.getInt("$key/decade", newestDecade)
                val page = prefs.getInt(key, 1)
                if (decade < 1900 || filters.values.any(String::isBlank)) return@repeat
                val type = if (movie) "movie" else "tv"
                val date = if (movie) "primary_release_date" else "first_air_date"
                var pageChanged = false
                try {
                    val end = minOf(today, "${decade + 9}-12-31")
                    val response = get("discover/$type", filters + mapOf("include_adult" to "false",
                        "language" to "en-US", "$date.gte" to "$decade-01-01", "$date.lte" to end,
                        "sort_by" to "popularity.desc",
                        "page" to page.toString())) ?: throw IOException("Missing historical catalog page")
                    val next = response.nextPage(page)
                    for (hit in response.objects("results")) {
                        currentCoroutineContext().ensureActive()
                        pageChanged = add(movie, hit.getInt("id")) || pageChanged
                    }
                    // Separate decades prevent the API's 500-page cap from hiding older titles.
                    val progress = prefs.edit().putInt(key, if (next == 0) 1 else next)
                    if (next == 0) progress.putInt("$key/decade", decade - 10)
                    progress.apply()
                } catch (_: org.json.JSONException) {
                    // Resume this lane from the same page.
                } catch (_: IOException) {
                    if (pageChanged) publish()
                    return@withLock
                }
                if (pageChanged) publish()
            }
        }
    }

    suspend fun livePage(movie: Boolean, mode: String, page: Int): Boolean = withContext(Dispatchers.IO) {
        val type = if (movie) "movie" else "tv"
        val date = if (movie) "primary_release_date" else "first_air_date"
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
        val order = when (mode) {
            "Most Recent" -> "$date.desc"
            "Alphabetical" -> if (movie) "title.asc" else "name.asc"
            else -> "popularity.desc"
        }
        val params = mutableMapOf("include_adult" to "false", "language" to "en",
            "with_genres" to if (movie) "10751" else "10751|10762",
            "$date.lte" to today, "sort_by" to order, "page" to page.toString())
        if (mode == "Featured") {
            val start = Calendar.getInstance().apply { add(Calendar.MONTH, -24) }
            params["$date.gte"] = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(start.time)
        }
        val result = get("discover/$type", params) ?: throw IOException("Missing catalog page")
        val next = result.nextPage(page)
        for (item in result.objects("results")) {
            currentCoroutineContext().ensureActive()
            val id = item.getInt("id")
            val key = "$type/$id"
            val approved = inspect(movie, id)
            if (approved == null) {
                records.remove(key)
                prefs.edit().remove(key).putBoolean("excluded/$key", true).apply()
            } else {
                records[key] = approved
                prefs.edit().putString(key, approved.toString()).remove("excluded/$key").apply()
            }
        }
        next != 0
    }

    fun deny(key: String) { records.remove(key); prefs.edit().remove(key).putBoolean("excluded/$key", true).apply() }
    // 427416 is a different live-action short called Sing, not the animated feature (335797).
    fun excluded(key: String) = key == "movie/427416" || prefs.getBoolean("excluded/$key", false)

    suspend fun refresh(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val now = System.currentTimeMillis()
            if (now - prefs.getLong("completed",0) < 86_400_000L) return@withLock false
            val format = SimpleDateFormat("yyyy-MM-dd",Locale.US)
            val end = prefs.getString("end",null) ?: format.format(now)
            val start = prefs.getString("start",null) ?: Calendar.getInstance().apply {
                timeInMillis = prefs.getLong("completed",now)
                add(Calendar.DAY_OF_YEAR, if (prefs.contains("completed")) -7 else -30)
            }.let { format.format(it.time) }
            prefs.edit().putString("start",start).putString("end",end).apply()
            var changed = false
            suspend fun save(movie: Boolean, id: Int) {
                val key = (if (movie) "movie/" else "tv/") + id
                val entry = inspect(movie,id)
                if (entry != null) {
                    records[key] = entry
                    prefs.edit().putString(key,entry.toString()).remove("excluded/$key").apply()
                    changed = true
                } else if (records.remove(key) != null) {
                    prefs.edit().remove(key).apply()
                    changed = true
                }
            }
            try {
                if (!prefs.getBoolean("pbsSpecialsResolved", false)) {
                    var complete = true
                    for ((title, year) in pbsSpecials) {
                        val match = get("search/movie", mapOf("query" to title, "primary_release_year" to year,
                            "include_adult" to "false"))?.objects("results")?.singleOrNull {
                            it.optString("title") == title && it.optString("release_date").startsWith("$year-")
                        }
                        if (match == null) complete = false else save(true, match.getInt("id"))
                    }
                    if (complete) prefs.edit().putBoolean("pbsSpecialsResolved", true).apply()
                }
                val list = get("watch/providers/movie", mapOf("watch_region" to "US"))
                if (list?.optJSONArray("results") == null) throw IOException("Missing provider list")
                val providers = list.objects("results")
                    .filter { it.optString("provider_name").lowercase(Locale.US) in setOf("pbs kids", "pbs kids amazon channel") }
                    .joinToString("|") { it.getInt("provider_id").toString() }
                if (providers.isNotEmpty()) {
                    val page = prefs.getInt("pbsMoviePage", 1)
                    val found = get("discover/movie", mapOf("watch_region" to "US", "with_watch_providers" to providers,
                        "with_genres" to "10751", "include_adult" to "false", "page" to page.toString(),
                        "primary_release_date.lte" to format.format(now)))
                        ?: throw IOException("Missing PBS page")
                    val next = found.nextPage(page)
                    for (item in found.objects("results")) {
                        currentCoroutineContext().ensureActive()
                        save(true, item.getInt("id"))
                    }
                    prefs.edit().putInt("pbsMoviePage", next.coerceAtLeast(1)).apply()
                }
                for (id in listOf(62211,258124,282238,255552)) save(false,id)
                for (movie in listOf(false,true)) {
                    val type = if (movie) "movie" else "tv"
                    val field = if (movie) "primary_release_date" else "first_air_date"
                    var page = prefs.getInt("page/$type",1)
                    while (page > 0) {
                        currentCoroutineContext().ensureActive()
                        val results = get("discover/$type", mapOf("with_genres" to if (movie) "10751" else "10751|10762",
                            "$field.gte" to start,"$field.lte" to end,"sort_by" to "$field.asc",
                            "include_adult" to "false","page" to page.toString())) ?: throw IOException("Missing discovery page")
                        val next = results.nextPage(page)
                        for (item in results.objects("results")) {
                            currentCoroutineContext().ensureActive()
                            save(movie,item.getInt("id"))
                        }
                        page = next
                        prefs.edit().putInt("page/$type",page).apply()
                    }
                }
                refreshProviders(KidCatalog.catalog.map { it.key }.distinct().sorted())
                prefs.edit().remove("start").remove("end").remove("page/tv").remove("page/movie").putLong("completed",now).apply()
            } catch (_: org.json.JSONException) {
                // Retry the page if TMDb supplies an incomplete response.
            } catch (_: IOException) {
                // Keep the last complete page so an interrupted refresh can resume.
            }
            changed
        }
    }
}
