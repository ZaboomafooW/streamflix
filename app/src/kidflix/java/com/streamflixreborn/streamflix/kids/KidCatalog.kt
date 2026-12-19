package com.streamflixreborn.streamflix.kids

import com.streamflixreborn.streamflix.StreamFlixApp
import org.json.JSONArray
import kotlinx.coroutines.launch
import kotlinx.coroutines.async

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

    // Legacy shelf labels decorate a verified identity only.
    private val presentationByKey by lazy { bundled.associateBy(KidTitle::key) }
    fun presentation(key: String) = presentationByKey[key]

    val catalog: List<KidTitle> get() = KidDiscovery.titles()

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val updates = kotlinx.coroutines.flow.MutableStateFlow<List<KidTitle>?>(null)
    val snapshot get() = updates.value
    private fun readSnapshot() = catalog.sortedWith(newestFirst)

    private var initialLoad: kotlinx.coroutines.Deferred<Unit>? = null
    @Synchronized fun loadCatalog(): kotlinx.coroutines.Deferred<Unit> {
        initialLoad?.takeUnless { it.isCancelled }?.let { return it }
        return scope.async { KidDiscovery.bootstrap(); publish() }.also { initialLoad = it }
    }

    private var refreshJob: kotlinx.coroutines.Job? = null
    @Synchronized fun refreshInBackground() {
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch {
            KidDiscovery.refreshHome(::publish)
        }
    }

    @Synchronized fun publish() {
        updates.value = readSnapshot()
    }
}
