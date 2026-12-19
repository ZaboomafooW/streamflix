package com.streamflixreborn.streamflix.kids

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import android.content.Context
import com.streamflixreborn.streamflix.database.AppDatabase
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.TvShow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.streamflixreborn.streamflix.utils.TMDb3
import com.streamflixreborn.streamflix.utils.TMDb3.w500
import com.streamflixreborn.streamflix.utils.UserPreferences
import kotlinx.coroutines.CancellationException
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal enum class Destination(val caption: String) {
    SEARCH("Search"), HOME("Home"), SHOWS("TV Shows"), MOVIES("Movies"), CHANNELS("Channels"), APPS("Apps"), SETTINGS("Settings")
}

internal sealed interface KidDetail {
    data class Film(val title: KidTitle, val movie: TMDb3.Movie.Detail) : KidDetail
    data class Series(val title: KidTitle, val show: TMDb3.Tv.Detail) : KidDetail
    object Failed : KidDetail
}

internal data class SearchResults(val titles: List<KidTitle>)

internal class KidFlixViewModel : androidx.lifecycle.ViewModel() {
    val launchIntro = KidLaunchIntro()
    private val context get() = com.streamflixreborn.streamflix.StreamFlixApp.instance
    private val hidden get() = context.getSharedPreferences("kidflix_hidden", Context.MODE_PRIVATE)
    private val contentPreferences get() = context.getSharedPreferences("kidflix_content_filters", Context.MODE_PRIVATE)
    fun contentFilters(): KidContentFilters = KidContentFilters(
        allowedRatings = contentPreferences.getStringSet("ratings", null)?.toSet() ?: KidContentFilters.ratingChoices.toSet(),
        hiddenTags = KidContentFilters.restoreHiddenTags(contentPreferences.getStringSet("hiddenTypes", null)).let {
            if (contentPreferences.getBoolean("policyV3", false)) it
            else (it - KidContentTag.TOY_ADAPTATION - KidContentTag.MOCKBUSTER) + KidContentTag.ANIME
        },
        allowApprovedUnrated = contentPreferences.getBoolean("approvedUnrated", true),
        hiddenFormats = contentPreferences.getStringSet("hiddenFormats", null)?.let { saved ->
            KidContentFormat.entries.filter { it.name in saved }.toSet()
        }.orEmpty()
    )

    fun saveContentFilters(filters: KidContentFilters) {
        contentPreferences.edit().putBoolean("policyV3", true).putStringSet("ratings", filters.allowedRatings)
            .putStringSet("hiddenTypes", filters.hiddenTags.map { it.name }.toSet())
            .putStringSet("hiddenFormats", filters.hiddenFormats.map { it.name }.toSet())
            .putBoolean("approvedUnrated", filters.allowApprovedUnrated).apply()
        closeDetail()
        invalidatePages()
    }

    private fun approvedUnrated(title: KidTitle) = title.shelf.brand == "PBS KIDS" ||
        (!title.shelf.movie && KidPolicy.approvedEducator(title.id))

    fun contentOf(title: KidTitle): KidContentClassification {
        val automatic = automaticContent(title)
        val manualFormat = contentPreferences.getString("format/${title.key}", null)
        val additions = contentPreferences.getStringSet("addTags/${title.key}", null).orEmpty()
        val removals = contentPreferences.getStringSet("removeTags/${title.key}", null).orEmpty()
        return KidContentClassification(
            KidContentFormat.entries.firstOrNull { it.name == manualFormat } ?: automatic.format,
            KidContentTag.entries.filter { (it in automatic.tags || it.name in additions) && it.name !in removals }.toSet()
        )
    }

    private fun automaticContent(title: KidTitle): KidContentClassification {
        val classification = title.content
        return classification.copy(tags = classification.tags + KidPolicy.tags(title.name, null, emptyList(),
            approvedCreator = !title.shelf.movie && KidPolicy.approvedEducator(title.id)))
    }

    fun findTitleForTagEdit(query: String): List<KidTitle> = KidCatalog.snapshot.orEmpty().asSequence()
        .filter { it.name.contains(query, true) }
        .sortedWith(compareBy<KidTitle> { it.name.lowercase(java.util.Locale.ROOT) }.thenBy { it.releaseDate })
        .take(40).toList()

    fun saveTitleTagEdit(title: KidTitle, format: KidContentFormat?, tags: Set<KidContentTag>?) {
        val key = title.key
        val edit = contentPreferences.edit()
        if (format == null) edit.remove("format/$key") else edit.putString("format/$key", format.name)
        if (tags == null) {
            edit.remove("addTags/$key").remove("removeTags/$key")
        } else {
            val automatic = automaticContent(title).tags
            val additions = contentPreferences.getStringSet("addTags/$key", null).orEmpty()
            val removals = contentPreferences.getStringSet("removeTags/$key", null).orEmpty()
            val before = contentOf(title).tags
            // Preserve prior explicit corrections; only change tags toggled in this edit.
            val add = KidContentTag.entries.filter { it in tags && (it.name in additions || it !in before || it !in automatic) }
            val remove = KidContentTag.entries.filter { it !in tags && (it.name in removals || it in before) }
            edit.putStringSet("addTags/$key", add.map { it.name }.toSet())
                .putStringSet("removeTags/$key", remove.map { it.name }.toSet())
        }
        edit.apply()
        closeDetail()
        invalidatePages()
    }

    private fun isVisible(title: KidTitle, filters: KidContentFilters = contentFilters()): Boolean {
        if (!title.contentChecked || isHidden(title.key) || KidPolicy.hardExcluded(title.name)) return false
        val content = contentOf(title)
        return filters.permits(title.ratings, content.tags, approvedUnrated(title), title.contentChecked, content.format)
    }

    fun canPlay(title: KidTitle) = title.contentChecked && isVisible(title)

    private fun hasPriorTypeEvidence(title: KidTitle): Boolean {
        val filters = contentFilters()
        return title.contentFormat != null || (filters.hiddenFormats.isEmpty() && filters.hiddenTags.none { it.allowedByDefault })
    }

    var destination = Destination.HOME
        private set
    var sort = "Featured"
    var channel: String? = null
    var channelMovies = false
    var collection: String? = null
        private set
    var collectionItems = emptyList<KidTitle>()
        private set
    var seasonNumber = 0
    var shelf: Shelf? = null
        private set
    var query = ""
        private set
    private val results = androidx.lifecycle.MutableLiveData(SearchResults(emptyList()))
    val searchResults: androidx.lifecycle.LiveData<SearchResults> get() = results
    private val selected = androidx.lifecycle.MutableLiveData<KidDetail?>()
    val detail: androidx.lifecycle.LiveData<KidDetail?> get() = selected
    private var selection: Job? = null
    private val seasons = mutableMapOf<Pair<Int, Int>, List<TMDb3.Episode>>()
    val canGoBack get() = shelf != null || query.isNotBlank() || channel != null || collection != null
    data class BrowsePages(
        val source: List<KidTitle>,
        val catalog: List<KidTitle>,
        val tabs: Map<Pair<Boolean, String>, kotlinx.coroutines.Deferred<List<KidTitle>>>,
        val highlights: List<KidTitle>,
        val genres: Map<String, List<KidTitle>>,
        val shelves: Map<Shelf, List<KidTitle>>,
        val brands: kotlinx.coroutines.Deferred<Brands>
    )
    data class Brands(val channels: Map<String, List<KidTitle>>, val apps: Map<String, List<KidTitle>>, val images: Map<String, String>)
    val modes = listOf("Featured", "Most Recent", "Most Popular", "Alphabetical")
    private var pageOwner = kotlinx.coroutines.SupervisorJob(viewModelScope.coroutineContext[kotlinx.coroutines.Job])
    private fun preparePages() = viewModelScope.async(Dispatchers.Default + pageOwner, start = kotlinx.coroutines.CoroutineStart.LAZY) {
        val started = android.os.SystemClock.elapsedRealtime()
        KidCatalog.loadCatalog().await()
        KidCatalog.refreshInBackground()
        val filters = contentFilters()
        val source = KidCatalog.snapshot.orEmpty()
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val titles = source.filterNot { !isVisible(it, filters) ||
            (it.releaseDate.length == 10 && it.releaseDate > today) }
        // Filtering a single stable ranking preserves the order in every section.
        val featured = sorted(titles, "Featured")
        val tabs = listOf(false, true).flatMap { movie ->
            val items = featured.filter { it.shelf.movie == movie }
            modes.map { mode -> (movie to mode) to viewModelScope.async(Dispatchers.Default + pageOwner, start = kotlinx.coroutines.CoroutineStart.LAZY) { if (mode == "Featured") items else sorted(items, mode) } }
        }.toMap()
        val brands = viewModelScope.async(Dispatchers.Default + pageOwner, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val channels = linkedMapOf<String, MutableList<KidTitle>>()
            val services = listOf("Netflix", "Prime Video", "HBO Max", "Disney+", "Peacock", "PBS KIDS")
                .associateWith { mutableListOf<KidTitle>() }
            for (title in titles) {
                for (brand in (title.channels.map(::channelGroup) + channelName(title.shelf)).distinct())
                    channels.getOrPut(brand) { mutableListOf() }.add(title)
                apps(title)?.let { names ->
                    for (i in 0 until names.length()) services[names.getString(i)]?.add(title)
                }
            }
            val orderedChannels = KidCatalog.shelves.map(::channelName).distinct().sortedWith(
                compareByDescending<String> { it == "PBS KIDS" }.thenByDescending { channels[it]?.firstOrNull()?.releaseDate.orEmpty() }.thenBy { it })
            Brands(orderedChannels.associateWith { channels[it].orEmpty() }, services.filterValues { it.isNotEmpty() }, readLogos())
        }
        val highlights = FeaturedTitles.carousel(tabs.getValue(true to "Featured").await(), tabs.getValue(false to "Featured").await())
        withContext(Dispatchers.IO) {
            KidArtwork.indexExistingFiles(context, titles.mapNotNull { artwork(it) } + highlights.mapNotNull(::heroUrl))
        }
        val genres = KidCatalog.homeGenres.associateWith { genre ->
            featured.filter { genre in it.genres }
        }
        val prepared = BrowsePages(source, featured, tabs, highlights,
            genres,
            KidCatalog.homeShelves.associateWith { shelf -> featured.filter { it.belongsTo(shelf) } },
            brands)
        android.util.Log.i("KidFlixPerf", "Prepared ${titles.size} catalog titles in ${android.os.SystemClock.elapsedRealtime() - started} ms")
        prepared
    }
    private var preparation = preparePages()
    var pages: BrowsePages? = null
        private set
    fun hasNewCatalog(): Boolean {
        val latest = KidCatalog.snapshot ?: return false
        val visible = pages ?: return false
        return visible.source !== latest
    }

    suspend fun awaitCatalog() {
        // Adopt background results on navigation rather than moving focus on a live screen.
        if (hasNewCatalog() && preparation.isCompleted) invalidatePages(keepVisible = true)
        pages = preparation.await()
    }

    private fun readLogos(): Map<String, String> {
        val logos = context.assets.open("kidflix_brand_logos.json").bufferedReader().use { org.json.JSONObject(it.readText()) }
        if (!logos.has("Peacock")) logos.put("Peacock", logos.optString("Peacock Premium"))
        return logos.keys().asSequence().mapNotNull { name ->
            logos.optString(name).takeIf { it.startsWith("/") }?.let { name to "https://image.tmdb.org/t/p/w300$it" }
        }.toMap()
    }

    fun heroUrl(title: KidTitle) = artwork(title)?.replace("/w780/", "/w1280/")

    suspend fun prepareCards(titles: List<KidTitle>) {
        visitImages(titles.mapNotNull { artwork(it) }.distinct()) { KidArtwork.prepare(context, it) }
    }

    private var backgroundImages: Job? = null
    fun warmRemaining(watching: List<KidTitle>, repeats: List<KidTitle>, visible: List<KidTitle>, pageSize: Int) {
        val prepared = pages ?: return
        if (backgroundImages?.isActive == true) return
        backgroundImages = viewModelScope.launch(Dispatchers.IO) {
            prepareCards(watching)
            prepareCards(repeats)
            prepareCards(visible)
            visitImages(prepared.highlights.drop(1).mapNotNull(::heroUrl)) { KidArtwork.prepare(context, it, true) }
            val home = listOf(repeats, prepared.catalog) + prepared.genres.values + prepared.shelves.values
            val warm = home.flatMap { row -> row.take(20).mapNotNull { artwork(it) } }.distinct()
            prepareFiles(warm.take(pageSize))
            for (movie in listOf(false, true)) prepareCards(prepared.tabs.getValue(movie to "Featured").await().take(pageSize))
            val brands = prepared.brands.await()
            visitImages((brands.channels.keys.take(pageSize) + brands.apps.keys.take(pageSize))
                .mapNotNull(brands.images::get).distinct()) { KidArtwork.prepare(context, it) }
            prepareFiles(warm.drop(pageSize))
            for (tab in prepared.tabs.values) prepareCards(tab.await().take(pageSize))
            // A larger back catalog must not turn startup into a full artwork download.
            prepareFiles(brands.images.values + prepared.catalog.take(120).mapNotNull { artwork(it) })
        }
    }

    private suspend fun prepareFiles(urls: List<String>) {
        val glide = com.bumptech.glide.Glide.with(context)
        visitImages(urls.distinct()) { url ->
            if (KidArtwork.source(url) is java.io.File) return@visitImages
            val target = glide.downloadOnly().load(url).priority(com.bumptech.glide.Priority.LOW).submit()
            try {
                kotlinx.coroutines.runInterruptible { target.get() }
            } finally {
                glide.clear(target)
            }
        }
    }

    private suspend fun visitImages(urls: List<String>, load: suspend (String) -> Unit) = kotlinx.coroutines.coroutineScope {
        val next = java.util.concurrent.atomic.AtomicInteger()
        repeat(2) {
            launch {
                while (true) {
                    val url = urls.getOrNull(next.getAndIncrement()) ?: break
                    try {
                        if (kotlinx.coroutines.withTimeoutOrNull(6000L) { load(url); true } == null)
                            android.util.Log.w("KidFlix", "Artwork prefetch timed out")
                    }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Other titles can still be prepared offline. */ }
                }
            }
        }
    }

    fun retryCatalog() = invalidatePages()

    private fun invalidatePages(keepVisible: Boolean = false) {
        pages?.tabs?.values?.forEach { it.cancel() }
        pages?.brands?.cancel()
        if (!keepVisible) pages = null
        backgroundImages?.cancel()
        backgroundImages = null
        pageOwner.cancel()
        pageOwner = kotlinx.coroutines.SupervisorJob(viewModelScope.coroutineContext[kotlinx.coroutines.Job])
        preparation = preparePages()
    }
    fun catalog() = pages?.catalog.orEmpty()
    private fun channelName(shelf: Shelf) = channelGroup(shelf.brand)
    private fun channelGroup(brand: String) = when (brand) {
        "Fox Kids", "4Kids TV / FoxBox", "The CW4Kids / Toonzai" -> "Fox Kids / 4Kids TV"
        "Disney", "Disney Junior / Playhouse Disney", "Disney XD", "Jetix", "ABC Kids / One Saturday Morning" -> "Disney"
        "Nickelodeon", "Nick Jr.", "Nicktoons" -> "Nickelodeon"
        "Cartoon Network", "Boomerang", "Cartoonito", "Toonami" -> "Cartoon Network"
        "CBeebies", "CBBC" -> "BBC Kids"
        "Hulu / 20th Century", "Hulu" -> "Disney"
        "PBS KIDS" -> "PBS KIDS"
        "Pixar" -> "Disney"
        "Paramount" -> "Nickelodeon"
        "Kids' WB", "HBO Max / Warner Bros." -> "Cartoon Network"
        "DreamWorks", "Peacock / Universal", "Sprout / Universal Kids" -> "Universal / DreamWorks"
        "YTV", "Teletoon" -> "Fox Kids / 4Kids TV"
        "Discovery Kids / The Hub" -> "Discovery Kids"
        "Netflix" -> "Netflix"
        else -> "Family Favorites"
    }

    fun titleInitial(title: KidTitle): String {
        val first = title.name.trimStart().firstOrNull()?.uppercaseChar()
        return if (first != null && first in 'A'..'Z') first.toString() else "#"
    }

    fun isHidden(key: String) = hidden.contains(key) || KidDiscovery.excluded(key)
    fun hiddenTitles() = hidden.all.entries.sortedBy { it.value.toString() }
    fun hide(title: KidTitle) { hidden.edit().putString(title.key, title.name).apply(); invalidatePages() }
    fun restore(key: String) { hidden.edit().remove(key).apply(); invalidatePages() }
    fun setApiKey(key: String) { UserPreferences.tmdbApiKey = key.trim() }

    fun navigate(entry: Destination) {
        closeDetail()
        channel = null
        resetBrowse()
        destination = entry
        sort = "Featured"
    }
    private var searchJob: Job? = null
    fun resetBrowse() {
        searchJob?.cancel()
        shelf = null
        query = ""
        collection = null
        collectionItems = emptyList()
    }
    fun openCollection(name: String, items: List<KidTitle>) {
        collection = name
        val filters = contentFilters()
        collectionItems = items.filter { isVisible(it, filters) }
    }
    fun restoreQuery(term: String) { query = term }
    fun search(selection: Shelf?, term: String) {
        shelf = selection
        query = term
        searchJob?.cancel()
        if (selection == null && term.length < 3) {
            results.value = SearchResults(emptyList())
            return
        }
        searchJob = viewModelScope.launch {
            val snapshot = pages ?: preparation.await()
            val matches = withContext(Dispatchers.Default) {
                snapshot.catalog.filter {
                    !isHidden(it.key) && (selection == null || it.belongsTo(selection)) &&
                        (it.name.contains(term, true) || (term.equals("Miss Rachel", true) &&
                            it.key in setOf("tv/282238", "tv/255552")))
                }
            }
            results.value = SearchResults(matches)
        }
    }
    suspend fun loadPage(feed: KidDiscovery.Feed, page: Int): KidDiscovery.Page {
        val result = KidDiscovery.page(feed, page)
        if (result.titles.isNotEmpty()) withContext(Dispatchers.Default) { KidCatalog.publish() }
        val filters = contentFilters()
        return result.copy(titles = result.titles.filter { isVisible(it, filters) })
    }

    private val metadata by lazy {
        com.streamflixreborn.streamflix.StreamFlixApp.instance.assets.open("kidflix_browse.json").bufferedReader().use { org.json.JSONObject(it.readText()) }
    }
    private fun browseInfo(t: KidTitle) = KidDiscovery.metadata(t.key) ?: metadata.optJSONObject(t.key)
    private fun popularity(t: KidTitle) = browseInfo(t)?.optDouble("popularity", 0.0) ?: 0.0
    fun apps(title: KidTitle) = KidDiscovery.refreshedApps(title.key) ?: browseInfo(title)?.optJSONArray("apps")
    fun rating(movie: TMDb3.Movie.Detail): String {
        val releases = movie.releaseDates?.results.orEmpty().filter { it.iso3166 == "US" }
            .flatMap { it.releaseDates }.filter { !it.certification.isNullOrBlank() }
        return (releases.firstOrNull { it.type == TMDb3.Movie.ReleaseType.THEATRICAL }
            ?: releases.firstOrNull())?.certification ?: "US rating unavailable"
    }
    fun availableSeasons(tv: TMDb3.Tv.Detail) = tv.seasons.filter { it.seasonNumber > 0 }.sortedBy { it.seasonNumber }
    fun rating(tv: TMDb3.Tv.Detail) = tv.contentRatings?.results.orEmpty()
            .firstOrNull { it.iso3166 == "US" && it.rating.isNotBlank() }?.rating ?: "US rating unavailable"

    fun episodeImage(show: Int, episode: TMDb3.Episode) = EpisodeArtwork.image(show, episode.name)
    suspend fun episodeImages(tv: TMDb3.Tv.Detail, season: TMDb3.Season, episodes: List<TMDb3.Episode>): Map<Int, String?> {
        val images = EpisodeArtwork.lookup(tv.externalIds?.tvdbId, tv.externalIds?.imdbId)
        return episodes.associate { it.episodeNumber to images["${season.seasonNumber}/${it.episodeNumber}/${EpisodeArtwork.key(it.name)}"] }
    }
    private fun imagePath(path: String?) = path?.takeIf { it.startsWith("/") }?.let {
        "https://image.tmdb.org/t/p/w780$it"
    }

    private fun artwork(title: KidTitle) = KidDiscovery.artworkUrl(title.key)
        ?: imagePath(browseInfo(title)?.optString("backdrop"))
        ?: imagePath(metadata.optJSONObject(title.key)?.optString("backdrop"))
        ?: imagePath(title.poster)

    fun detailBackdrop(title: KidTitle): String? =
        imagePath(browseInfo(title)?.optString("backdrop"))
            ?.replace("/w780/", "/w1280/")

    fun artworkChoices(title: KidTitle, hero: Boolean): List<String> {
        val paths = listOfNotNull(
            KidDiscovery.artworkUrl(title.key),
            imagePath(browseInfo(title)?.optString("backdrop")),
            imagePath(metadata.optJSONObject(title.key)?.optString("backdrop")),
            imagePath(title.poster)
        ).distinct()
        return if (hero) paths.map { it.replace("/w780/", "/w1280/") } else paths
    }
    fun sorted(items: List<KidTitle>, mode: String): List<KidTitle> {
        val popular = compareByDescending<KidTitle>(::popularity).then(KidCatalog.newestFirst)
        return when (mode) {
            "Featured" -> {
                val format = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                val calendar = java.util.Calendar.getInstance()
                val today = format.format(calendar.time)
                calendar.add(java.util.Calendar.MONTH, -24)
                val start = format.format(calendar.time)
                FeaturedTitles.rank(items, start, today, ::popularity)
            }
            "Most Popular" -> items.sortedWith(popular)
            "Alphabetical" -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            else -> items.sortedWith(KidCatalog.newestFirst)
        }
    }

    private val historyPreferences by lazy { context.getSharedPreferences("kidflix_history_dismissals", Context.MODE_PRIVATE) }
    private val historyDismissals = KidHistoryDismissals(
        read = { historyPreferences.all },
        write = { key, title ->
            val edit = historyPreferences.edit()
            if (title == null) edit.remove(key) else edit.putString(key, title)
            edit.apply()
        }
    )
    @Volatile private var historyMembership: Map<KidHistoryRow, Set<String>> = emptyMap()

    fun dismissHistoryTitle(title: KidTitle, row: KidHistoryRow) =
        historyDismissals.dismiss(row, title.key, title.name)

    fun restoreHistoryTitle(key: String, row: KidHistoryRow) = historyDismissals.restore(row, key)

    fun dismissedHistoryTitles(row: KidHistoryRow): Map<String, String> = historyDismissals.dismissed(row)

    fun historyRowsForTitle(key: String): Set<KidHistoryRow> = historyDismissals.rowsFor(key, historyMembership)

    private val airedEpisodes get() = context.getSharedPreferences("kidflix_last_aired", Context.MODE_PRIVATE)

    private fun rememberLastAired(id: String, episodeId: Int) {
        airedEpisodes.edit().putInt(id, episodeId)
            .putLong("checked/$id", System.currentTimeMillis()).apply()
    }

    private val watchlist by lazy { context.getSharedPreferences("kidflix_watchlist", Context.MODE_PRIVATE) }
    fun saved(key: String) = watchlist.contains(key)
    fun setSaved(key: String, saved: Boolean) {
        val edit = watchlist.edit()
        if (saved) edit.putLong(key, System.currentTimeMillis()) else edit.remove(key)
        edit.apply()
    }

    fun watchlistTitles(current: Map<String, KidTitle>): List<KidTitle> {
        val filters = contentFilters()
        return orderedWatchlist(watchlist.all) { key ->
            (current[key] ?: KidDiscovery.cachedTitle(key))?.takeIf { isVisible(it, filters) }
        }
    }

    suspend fun watchRows(current: Map<String, KidTitle>): Pair<List<KidTitle>, List<KidTitle>> {
        val db = AppDatabase.getInstance(context)
        val movies = db.movieDao().getWatchingMovies().first().filter {
            !it.isWatched && (it.watchHistory?.lastPlaybackPositionMillis ?: 0L) > 0L
        }
        val episodes = withContext(Dispatchers.IO) { db.episodeDao().getPlaybackHistory() }
        val watched = withContext(Dispatchers.IO) { db.movieDao().getAll() }.filter { it.isWatched }
        // Recently watched items may be far beyond the current popular-feed cursor.
        val keys = ((movies + watched).map { "movie/${it.id}" } +
            episodes.mapNotNull { it.tvShow?.id?.let { id -> "tv/$id" } }).distinct()
            .filterNot { current.containsKey(it) || hidden.contains(it) }
        val recovered = withTimeoutOrNull(3000L) { KidDiscovery.history(keys) }.orEmpty()
        val catalog = current + recovered.filter { isVisible(it) }.associateBy(KidTitle::key)
        val completed = mutableListOf<KidTitle>()
        for (movie in watched) {
            if (hidden.contains("movie/${movie.id}")) continue
            val title = catalog["movie/${movie.id}"]
            if (title != null) completed.add(title)
        }
        val watching = mutableListOf<Pair<KidTitle, Long>>()
        for (movie in movies) {
            val title = catalog["movie/${movie.id}"]
            if (title != null) watching.add(title to (movie.watchHistory?.lastEngagementTimeUtcMillis ?: 0L))
        }
        for ((id, history) in episodes.groupBy { it.tvShow?.id }) {
            if (id == null || hidden.contains("tv/$id")) continue
            val title = catalog["tv/$id"]
            if (title == null) continue
            val lastPlayed = history.maxOf { maxOf(it.watchHistory?.lastEngagementTimeUtcMillis ?: 0L, it.watchedDate?.timeInMillis ?: 0L) }
            if (history.any { !it.isWatched && it.watchHistory != null }) {
                watching.add(title to lastPlayed)
                continue
            }
            val latest = airedEpisodes.getInt(id, 0)
            if (latest != 0 && history.none { it.id == latest.toString() && it.isWatched }) watching.add(title to lastPlayed)
            else if (latest != 0) completed.add(title)
        }
        val visible = watching.sortedByDescending { it.second }.map { it.first }.filterNot { hidden.contains(it.key) }
        val repeats = sorted(completed.filterNot { hidden.contains(it.key) }, "Featured")
        historyMembership = mapOf(
            KidHistoryRow.CONTINUE_WATCHING to visible.mapTo(mutableSetOf(), KidTitle::key),
            KidHistoryRow.WATCH_AGAIN to repeats.mapTo(mutableSetOf(), KidTitle::key)
        )
        return historyDismissals.visible(KidHistoryRow.CONTINUE_WATCHING, visible, KidTitle::key) to
            historyDismissals.visible(KidHistoryRow.WATCH_AGAIN, repeats, KidTitle::key)
    }
    fun select(title: KidTitle): Boolean {
        if (!isVisible(title)) return false
        selection?.cancel()
        selection = viewModelScope.launch {
            try {
                if (title.shelf.movie) {
                    val m = kotlinx.coroutines.withTimeout(20000L) { TMDb3.Movies.details(title.id, listOf(TMDb3.Params.AppendToResponse.Movie.RELEASES_DATES, TMDb3.Params.AppendToResponse.Movie.KEYWORDS)) }
                    if (m.id != title.id || isHidden(title.key) || KidDiscovery.excluded(title.key)) error("Unavailable title")
                    val ratings = m.releaseDates?.results.orEmpty().filter { it.iso3166 == "US" }.flatMap { it.releaseDates }.mapNotNull { it.certification }
                    if (m.adult || m.video || KidPolicy.hardExcluded(m.title) ||
                        !KidPolicy.allowedRatings(ratings, title.shelf.movie, title.shelf.brand == "PBS KIDS", false)) {
                        KidDiscovery.deny(title.key)
                        invalidatePages()
                        error("Ineligible title")
                    }
                    val keywords = m.keywordResults?.keywords.orEmpty().map { it.name }
                    val classified = KidContentClassification.identify(true, m.id, m.genres.map { it.id }.toSet(), title.genres, keywords)
                    val tags = title.contentTags + classified.tags + KidPolicy.tags(m.title, m.overview, m.productionCompanies.orEmpty(), keywords,
                        producedAnimation = classified.format == KidContentFormat.ANIMATED_FEATURE)
                    val current = title.copy(ratings = ratings, contentTags = tags, contentChecked = true, contentFormat = classified.format)
                    if (!canPlay(current) || (m.keywordResults == null && !hasPriorTypeEvidence(title))) error("Filtered title")
                    val db = AppDatabase.getInstance(context)
                    withContext(Dispatchers.IO) {
                        db.movieDao().save(Movie(id=m.id.toString(), title=m.title, overview=m.overview, released=m.releaseDate,
                            poster=m.posterPath?.w500, banner=m.backdropPath?.w500, imdbId=m.imdbId))
                    }
                    selected.value = KidDetail.Film(current, m)
                } else {
                    val tv = kotlinx.coroutines.withTimeout(20000L) { TMDb3.TvSeries.details(title.id, listOf(TMDb3.Params.AppendToResponse.Tv.EXTERNAL_IDS, TMDb3.Params.AppendToResponse.Tv.CONTENT_RATING, TMDb3.Params.AppendToResponse.Tv.KEYWORDS)) }
                    if (tv.id != title.id || isHidden(title.key) || KidDiscovery.excluded(title.key)) error("Unavailable title")
                    val ratings = tv.contentRatings?.results.orEmpty().filter { it.iso3166 == "US" }.map { it.rating }
                    if (tv.adult || KidPolicy.hardExcluded(tv.name) ||
                        !KidPolicy.allowedRatings(ratings, title.shelf.movie, title.shelf.brand == "PBS KIDS", KidPolicy.approvedEducator(tv.id))) {
                        KidDiscovery.deny(title.key)
                        invalidatePages()
                        error("Ineligible title")
                    }
                    val keywords = tv.keywordResults?.results.orEmpty().map { it.name }
                    val classified = KidContentClassification.identify(false, tv.id, tv.genres.map { it.id }.toSet(), title.genres, keywords)
                    val tags = title.contentTags + classified.tags + KidPolicy.tags(tv.name, tv.overview, tv.productionCompanies.orEmpty(),
                        keywords, approvedCreator = KidPolicy.approvedEducator(tv.id),
                        producedAnimation = classified.format == KidContentFormat.ANIMATED_SERIES)
                    val current = title.copy(ratings = ratings, contentTags = tags, contentChecked = true, contentFormat = classified.format)
                    if (!canPlay(current) || (tv.keywordResults == null && !hasPriorTypeEvidence(title))) error("Filtered title")
                    val db = AppDatabase.getInstance(context)
                    withContext(Dispatchers.IO) {
                        db.tvShowDao().save(TvShow(id=tv.id.toString(), title=tv.name, overview=tv.overview, released=tv.firstAirDate,
                            poster=tv.posterPath?.w500, banner=tv.backdropPath?.w500, imdbId=tv.externalIds?.imdbId))
                    }
                    tv.lastEpisodeToAir?.let { latest -> rememberLastAired(tv.id.toString(), latest.id) }
                    seasonNumber = 0
                    selected.value = KidDetail.Series(current, tv)
                }
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) { selected.value = KidDetail.Failed }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { selected.value = KidDetail.Failed }
        }
        return true
    }
    fun closeDetail() {
        selection?.cancel()
        selected.value = null
        seasons.clear()
    }

    suspend fun hasProgress(id: String) = withContext(Dispatchers.IO) {
        (AppDatabase.getInstance(context).movieDao().getById(id)?.watchHistory?.lastPlaybackPositionMillis ?: 0L) > 0L
    }

    suspend fun episodesFor(tvId: Int, season: TMDb3.Season): List<TMDb3.Episode> {
        val key = tvId to season.seasonNumber
        val all = seasons[key] ?: TMDb3.TvSeasons.details(tvId, season.seasonNumber)
            .episodes.orEmpty().sortedBy { it.episodeNumber }.also { seasons[key] = it }
        return all
    }

    data class EpisodeChoice(val season: TMDb3.Season, val episode: TMDb3.Episode, val button: String, val remaining: Long)
    suspend fun episodeChoice(tv: TMDb3.Tv.Detail, available: List<TMDb3.Season>): EpisodeChoice? {
        val db = AppDatabase.getInstance(context)
        val (lastId, history) = withContext(Dispatchers.IO) {
            db.tvShowDao().getById(tv.id.toString())?.lastPlayedEpisodeId to
                db.episodeDao().getByTvShowId(tv.id.toString()).associateBy { it.id }
        }
        val anchor = history[lastId] ?: history.values.maxByOrNull {
            maxOf(it.watchHistory?.lastEngagementTimeUtcMillis ?: 0L, it.watchedDate?.timeInMillis ?: 0L)
        }?.takeIf { it.isWatched || it.watchHistory != null }
        var passedAnchor = anchor == null
        var first: Pair<TMDb3.Season, TMDb3.Episode>? = null
        var target: Pair<TMDb3.Season, TMDb3.Episode>? = null
        for (season in available) {
            for (episode in episodesFor(tv.id, season)) {
                if (first == null) first = season to episode
                if (episode.id.toString() == anchor?.id) passedAnchor = true
                if (passedAnchor && history[episode.id.toString()]?.isWatched != true) {
                    target = season to episode
                    break
                }
            }
            if (target != null) break
        }
        val choice = target ?: first
        if (choice == null) return null
        val (season, episode) = choice
        val progress = history[episode.id.toString()]?.watchHistory
        val resume = (progress?.lastPlaybackPositionMillis ?: 0L) > 0 && target != null
        val remaining = (progress?.durationMillis ?: 0L) - (progress?.lastPlaybackPositionMillis ?: 0L)
        val button = when {
            resume -> "Continue"
            target == null -> "Watch again"
            anchor != null -> "Play next episode"
            else -> "Play first episode"
        }
        return EpisodeChoice(season, episode, button, if (resume) remaining else 0L)
    }
}

internal fun <T : Any> orderedWatchlist(saved: Map<String, *>, visible: (String) -> T?): List<T> =
    saved.entries.sortedByDescending { it.value as? Long }.mapNotNull { visible(it.key) }
