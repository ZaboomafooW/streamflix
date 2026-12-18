package com.streamflixreborn.streamflix.kids

import com.streamflixreborn.streamflix.StreamFlixApp
import org.json.JSONArray
import com.streamflixreborn.streamflix.utils.TMDb3
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal data class Shelf(val brand: String, val movie: Boolean, val field: String, val ids: Set<Int>) {
    val label = "$brand " + if (movie) "Movies" else "Shows"
}

internal data class KidTitle(val id: Int, val name: String, val poster: String?, val shelf: Shelf, val releaseDate: String, val genres: List<String> = emptyList(), val channels: List<String> = emptyList(),
                             val ratings: List<String> = emptyList(), val contentTags: Set<KidContentTag> = emptySet(),
                             val contentChecked: Boolean = false,
                             val contentFormat: KidContentFormat? = null) {
    val content get() = KidContentClassification.identify(shelf.movie, id, browseGenres = genres).let {
        KidContentClassification(contentFormat ?: it.format, contentTags + it.tags)
    }
    fun belongsTo(section: Shelf) = shelf == section || (shelf.movie == section.movie && section.brand in channels)
    val key = (if (shelf.movie) "movie" else "tv") + "/$id"
}

internal object KidCatalog {
    val homeGenres = listOf("Science & Learning", "Kindness & Friendship", "Adventure", "Comedy", "Fantasy", "Science Fiction", "Music & Musicals", "Mysteries")
    val newestFirst = compareByDescending<KidTitle> { it.releaseDate }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        .thenBy { it.key }

    // Editorial starting points, not a rating or playback guarantee.
    private val familyPicks = listOf(
        "tv/82728", "movie/862", "tv/2153", "movie/335797", "tv/35094", "movie/11544",
        "tv/72350", "movie/277834", "tv/656", "movie/269149", "tv/82456", "movie/9975",
        "tv/106009", "movie/508965", "tv/246", "movie/501929", "movie/10386", "movie/137106",
    )

    fun curatedPicks(visible: List<KidTitle>): List<KidTitle> {
        val byKey = visible.associateBy(KidTitle::key)
        return familyPicks.mapNotNull(byKey::get)
    }

    private fun tv(brand: String, vararg ids: Int) = Shelf(brand, false, "with_networks", ids.toSet())
    private fun films(brand: String, vararg ids: Int) = Shelf(brand, true, "with_companies", ids.toSet())
    private val favorites = tv("Family Favorites")
    private val familyMovies = films("Family Favorites")
    internal fun familyShelf(movie: Boolean): Shelf = if (movie) familyMovies else favorites
    private val pbs = tv("PBS KIDS", 122)
    private val specials = films("PBS KIDS")
    val homeShelves = listOf(pbs, specials)
    val shelves = listOf(pbs, specials, favorites, familyMovies,
        tv("Nickelodeon", 13, 35), films("Nickelodeon", 2348),
        tv("Disney", 54, 44, 281, 2739), films("Pixar", 3),
        Shelf("Pixar", false, "with_companies", setOf(3)),
        films("Disney", 2, 6125), tv("Paramount", 2076, 4330), films("Paramount", 4),
        Shelf("DreamWorks", false, "with_companies", setOf(521, 42141)), films("DreamWorks", 521),
        tv("Netflix", 213), films("Netflix", 127928),
        tv("HBO Max / Warner Bros.", 49, 3186, 6783, 8304), films("HBO Max / Warner Bros.", 174, 2785),
        tv("Peacock / Universal", 3353), films("Peacock / Universal", 33, 6704),
        tv("Prime Video", 1024), films("Prime Video", 20580),
        tv("Apple TV", 2552), films("Apple TV", 194232),
        tv("Hulu", 453), films("Hulu / 20th Century", 25),
        tv("Fox Kids", 2686),
        tv("Cartoon Network", 56),
        tv("Kids' WB"),
        tv("4Kids TV / FoxBox"),
        tv("The CW4Kids / Toonzai"),
        tv("Jetix", 2445),
        tv("ABC Kids / One Saturday Morning", 2854),
        tv("Disney XD", 44),
        tv("Disney Junior / Playhouse Disney", 281, 2991),
        tv("Nick Jr.", 35),
        tv("Nicktoons", 224),
        tv("Boomerang"),
        tv("Discovery Kids / The Hub", 22, 2630),
        tv("Sprout / Universal Kids"),
        tv("Qubo"),
        tv("CBeebies", 166),
        tv("CBBC", 15),
        tv("Teletoon", 83),
        tv("YTV", 46),
        tv("Treehouse TV", 216),
        tv("Cartoonito"),
        tv("Toonami"))

    private val bundled: List<KidTitle> by lazy {
        val json = StreamFlixApp.instance.assets.open("kidflix_catalog.json").bufferedReader().use { JSONArray(it.readText()) }
        (0 until json.length()).map { index ->
            val item = json.getJSONObject(index)
            fun strings(field: String) = item.optJSONArray(field)?.let { values -> (0 until values.length()).map { values.getString(it) } }.orEmpty()
            KidTitle(item.getInt("id"),item.getString("name"),item.optString("poster").takeIf { it.startsWith("/") },
                shelves.single { it.label == item.getString("shelf") }, item.optString("releaseDate"),
                strings("genres"), strings("channels"))
        } + KidTitle(62211, "Sonic Boom", null, shelves.single { it.brand == "Cartoon Network" },
            "2014-11-08", listOf("Comedy", "Adventure"), listOf("Boomerang"))
    }

    fun bundledKeys() = bundled.map { it.key }

    fun bundledShelf(key: String): Shelf? = bundled.firstOrNull { it.key == key }?.shelf

    private val additions = mapOf(
        "PBS KIDS" to listOf(
            "Curious George" to 2006,
            "Clifford the Big Red Dog" to 2000,
            "Dragon Tales" to 1999,
            "Martha Speaks" to 2008,
            "The Berenstain Bears" to 2003,
            "Fetch! with Ruff Ruffman" to 2006,
            "Between the Lions" to 2000,
            "Rosie's Rules" to 2022,
            "Pinkalicious & Peterrific" to 2018,
            "Let's Go Luna!" to 2018,
            "Xavier Riddle and the Secret Museum" to 2019,
            "Donkey Hodie" to 2021,
            "Lyla in the Loop" to 2024
        ),
        "Disney" to listOf(
            "Chip 'n Dale Rescue Rangers" to 1989,
            "TaleSpin" to 1990,
            "Darkwing Duck" to 1991,
            "Kim Possible" to 2002,
            "The Proud Family" to 2001,
            "Lilo & Stitch: The Series" to 2003,
            "Recess" to 1997,
            "Amphibia" to 2019,
            "Big City Greens" to 2018,
            "Elena of Avalor" to 2016,
            "Sofia the First" to 2013,
            "Doc McStuffins" to 2012,
            "The Lion Guard" to 2016
        ),
        "Nickelodeon" to listOf(
            "The Backyardigans" to 2004,
            "The Wonder Pets!" to 2006,
            "Bubble Guppies" to 2011,
            "Team Umizoomi" to 2010,
            "Go, Diego, Go!" to 2005,
            "Dora the Explorer" to 2000,
            "Hey Arnold!" to 1996,
            "Rugrats" to 1991,
            "The Wild Thornberrys" to 1998,
            "My Life as a Teenage Robot" to 2003
        ),
        "DreamWorks" to listOf(
            "Dragons: Race to the Edge" to 2015,
            "The Penguins of Madagascar" to 2008,
            "Kung Fu Panda: Legends of Awesomeness" to 2011,
            "The Mr. Peabody & Sherman Show" to 2015,
            "Dinotrux" to 2015,
            "Trolls: The Beat Goes On!" to 2018,
            "Spirit Riding Free" to 2017
        ),
        "Family Favorites" to listOf(
            "Octonauts" to 2010,
            "Hilda" to 2018,
            "Puffin Rock" to 2015,
            "Sarah & Duck" to 2013
        )
    )
    private val saved get() = StreamFlixApp.instance.getSharedPreferences("kidflix_catalog_v1", 0)
    private val resolved = java.util.concurrent.ConcurrentHashMap<String, KidTitle>()
    private var restored = false

    @Synchronized private fun restoreCatalog() {
        if (restored) return
        for ((key, value) in saved.all) {
            val fields = runCatching { JSONArray(value as String) }.getOrNull() ?: continue
            val shelf = shelves.firstOrNull { !it.movie && it.brand == fields.optString(3) } ?: continue
            resolved[key] = KidTitle(fields.getInt(0), fields.getString(1), fields.optString(2).ifBlank { null }, shelf, fields.optString(4))
        }
        restored = true
    }

    val catalog: List<KidTitle> get() {
        restoreCatalog()
        return (bundled + resolved.values.sortedBy { it.name } + KidDiscovery.titles()).groupBy { it.key }.values.map { matches ->
            val first = matches.last()
            if (matches.size == 1) first else first.copy(channels = matches.flatMap { it.channels + it.shelf.brand }.distinct())
        }.filterNot { KidDiscovery.excluded(it.key) || KidPolicy.hardExcluded(it.name) }
    }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val updates = kotlinx.coroutines.flow.MutableStateFlow<List<KidTitle>?>(null)
    val snapshot get() = updates.value
    private fun readSnapshot() = catalog.sortedWith(newestFirst)

    private var initialLoad: kotlinx.coroutines.Deferred<Unit>? = null
    @Synchronized fun loadCatalog(): kotlinx.coroutines.Deferred<Unit> {
        initialLoad?.takeUnless { it.isCancelled }?.let { return it }
        return scope.async { updates.value = readSnapshot() }.also { initialLoad = it }
    }

    private var refreshJob: kotlinx.coroutines.Job? = null
    @Synchronized fun refreshInBackground() {
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch {
            KidDiscovery.expandBackCatalog { updates.value = readSnapshot() }
            if (KidDiscovery.refresh()) updates.value = readSnapshot()
        }
    }

    suspend fun expand(shelf: Shelf, append: (KidTitle) -> Unit) {
        if (shelf.movie) return
        restoreCatalog()
        for ((name, year) in additions[shelf.brand].orEmpty()) {
            val key = "$name/$year"
            if (resolved[key]?.releaseDate?.isNotEmpty() == true || bundled.any { !it.shelf.movie && it.name.equals(name, true) && it.belongsTo(shelf) }) continue
            try {
                val match = TMDb3.Search.multi(name, false, "en", 1).results.filterIsInstance<TMDb3.Tv>()
                    .firstOrNull { !it.adult && it.name.filter(Char::isLetterOrDigit).equals(name.filter(Char::isLetterOrDigit), true)
                        && it.firstAirDate?.take(4) == year.toString() } ?: continue
                val info = TMDb3.TvSeries.details(match.id, listOf(TMDb3.Params.AppendToResponse.Tv.CONTENT_RATING), "en")
                if (info.adult || KidPolicy.hardExcluded(info.name)) continue
                val ratings = info.contentRatings?.results.orEmpty().filter { it.iso3166 == "US" }.map { it.rating }
                if (!KidPolicy.allowedRatings(ratings, false, pbs = shelf == pbs, favorite = shelf == favorites)) continue
                val item = KidTitle(info.id, info.name, info.posterPath, shelf, info.firstAirDate.orEmpty(),
                    ratings = ratings, contentTags = KidPolicy.tags(info.name, info.overview, info.productionCompanies.orEmpty()),
                    contentChecked = true)
                if (KidDiscovery.titleArt(item.key) == null) continue
                val existing = catalog.any { it.key == item.key }
                if (!existing || resolved.containsKey(key)) {
                    resolved[key] = item
                    saved.edit().putString(key, JSONArray(listOf(item.id, item.name, item.poster.orEmpty(), shelf.brand, item.releaseDate)).toString()).apply()
                    append(item)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: java.io.IOException) {
                return
            } catch (e: retrofit2.HttpException) {
                if (e.code() != 404) return
            }
        }
    }

    private val permits = Semaphore(5)

    data class Page(val titles: List<KidTitle>, val more: Boolean)

    suspend fun page(shelf: Shelf?, query: String, page: Int): Page {
        if (query.isBlank() && shelf != null && shelf.ids.isEmpty()) {
            return Page(catalog.filter { it.belongsTo(shelf) }, false)
        }
        val result = if (query.isNotBlank()) TMDb3.Search.multi(query, false, "en", page)
        else {
            requireNotNull(shelf)
            val date = if (shelf.movie) "primary_release_date" else "first_air_date"
            val params = mutableMapOf(shelf.field to shelf.ids.joinToString("|"), "page" to page.toString(),
                "include_adult" to "false", "language" to "en", "sort_by" to "$date.desc", "$date.lte" to java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()))
            if (shelf.movie) params["with_genres"] = "10751"
            if (shelf.brand in generalNetworks && !shelf.movie) params["with_genres"] = "10762|10751"
            if (shelf.movie) TMDb3.Discover.movie(params) else TMDb3.Discover.tv(params)
        }
        val titles = coroutineScope {
            result.results.map { item -> async { permits.withPermit { inspect(item, shelf) } } }.awaitAll()
        }.filterNotNull().filter { !KidDiscovery.excluded(it.key) && (shelf == null || it.belongsTo(shelf)) }
        return Page(titles.distinctBy { it.key }, page < result.totalPages && page < 500)
    }

    private suspend fun inspect(item: TMDb3.MultiItem, selection: Shelf?): KidTitle? = when (item) {
        is TMDb3.Movie -> movie(item.id, selection)
        is TMDb3.Tv -> show(item.id, selection)
        else -> null
    }

    private val generalNetworks = setOf("Disney", "Paramount", "Netflix", "HBO Max / Warner Bros.",
        "Peacock / Universal", "Prime Video", "Apple TV", "Hulu")

    suspend fun movie(id: Int, selection: Shelf?): KidTitle? {
        catalog.firstOrNull { it.shelf.movie && it.id == id && (selection == null || it.belongsTo(selection)) }?.let { return it }
        val info = TMDb3.Movies.details(id, listOf(TMDb3.Params.AppendToResponse.Movie.RELEASES_DATES), "en")
        val companies = info.productionCompanies.orEmpty()
        if (info.adult || info.video || info.genres.none { it.id == 10751 } ||
            KidPolicy.hardExcluded(info.title)) return null
        val shelf = trusted(true, companies.map { it.id }.toSet(), emptySet(), selection) ?: return null
        val ratings = info.releaseDates?.results.orEmpty().filter { it.iso3166 == "US" }
            .flatMap { it.releaseDates }.mapNotNull { it.certification }
        if (!KidPolicy.allowedRatings(ratings, true)) return null
        if (KidDiscovery.titleArt("movie/$id") == null) return null
        return KidTitle(id, info.title, info.posterPath, shelf, info.releaseDate.orEmpty(), ratings = ratings,
            contentTags = KidPolicy.tags(info.title, info.overview, companies), contentChecked = true)
    }

    private fun trusted(movie: Boolean, companies: Set<Int>, networks: Set<Int>, selection: Shelf?): Shelf? =
        (selection?.let { listOf(it) } ?: shelves).firstOrNull { shelf -> shelf.movie == movie && shelf.ids.any {
            it in (if (shelf.field == "with_companies") companies else networks)
        } }

    suspend fun show(id: Int, selection: Shelf? = null): KidTitle? {
        val info = TMDb3.TvSeries.details(id, listOf(TMDb3.Params.AppendToResponse.Tv.CONTENT_RATING), "en")
        val companies = info.productionCompanies.orEmpty()
        if (info.adult || KidPolicy.hardExcluded(info.name)) return null
        val approved = catalog.firstOrNull { !it.shelf.movie && it.id == id && (selection == null || it.belongsTo(selection)) }
        val shelf = approved?.shelf ?: trusted(false, companies.map { it.id }.toSet(), info.networks.map { it.id }.toSet(), selection) ?: return null
        if (approved == null && shelf.brand in generalNetworks && info.genres.none { it.id == 10751 || it.id == 10762 }) return null
        if (shelf != pbs && shelf != favorites && info.type != TMDb3.Tv.Type.SCRIPTED) return null
        val ratings = info.contentRatings?.results.orEmpty().filter { it.iso3166 == "US" }.map { it.rating }.filter { it.isNotBlank() }
        if (!KidPolicy.allowedRatings(ratings, movie = false, pbs = shelf == pbs, favorite = shelf == favorites)) return null
        if (KidDiscovery.titleArt("tv/$id") == null) return null
        return (approved ?: KidTitle(id, info.name, info.posterPath, shelf, info.firstAirDate.orEmpty())).copy(
            ratings = ratings, contentTags = KidPolicy.tags(info.name, info.overview, companies), contentChecked = true)
    }
}
