package com.streamflixreborn.streamflix.kids

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import com.streamflixreborn.streamflix.utils.ServerAvailability
import android.content.Context
import com.streamflixreborn.streamflix.database.AppDatabase
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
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

internal data class SearchResults(val titles: List<KidTitle>, val limit: Int = 48)

internal class KidFlixViewModel : androidx.lifecycle.ViewModel() {
    private val context get() = com.streamflixreborn.streamflix.StreamFlixApp.instance
    private val hidden get() = context.getSharedPreferences("kidflix_hidden", Context.MODE_PRIVATE)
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
        val catalog: List<KidTitle>,
        val tabs: Map<Pair<Boolean, String>, List<KidTitle>>,
        val letters: Map<Boolean, Map<String, List<KidTitle>>>,
        val highlights: List<KidTitle>,
        val genres: Map<String, List<KidTitle>>,
        val shelves: Map<Shelf, List<KidTitle>>,
        val channels: Map<String, List<KidTitle>>,
        val apps: Map<String, List<KidTitle>>
    )
    val modes = listOf("Featured", "Most Recent", "Most Popular", "Alphabetical")
    private fun preparePages() = viewModelScope.async(Dispatchers.Default, start = kotlinx.coroutines.CoroutineStart.LAZY) {
        KidCatalog.ready.await()
        val excluded = hidden.all.keys
        val titles = KidCatalog.snapshot.orEmpty().filterNot { it.key in excluded }
        val tabs = listOf(false, true).flatMap { movie ->
            val items = titles.filter { it.shelf.movie == movie }
            modes.map { mode -> (movie to mode) to sorted(items, mode) }
        }.toMap()
        val channels = linkedMapOf<String, MutableList<KidTitle>>()
        val services = sortedMapOf<String, MutableList<KidTitle>>()
        for (title in titles) {
            for (brand in (title.channels.map(::channelGroup) + channelName(title.shelf)).distinct())
                channels.getOrPut(brand) { mutableListOf() }.add(title)
            apps(title)?.let { names ->
                for (i in 0 until names.length()) services.getOrPut(names.getString(i)) { mutableListOf() }.add(title)
            }
        }
        val orderedChannels = KidCatalog.shelves.map(::channelName).distinct().sortedWith(
            compareByDescending<String> { it == "PBS KIDS" }.thenByDescending { channels[it]?.firstOrNull()?.releaseDate.orEmpty() }.thenBy { it })
        val letters = listOf(false, true).associateWith { tabs.getValue(it to "Alphabetical").groupBy(::titleInitial) }
        fun heroCandidates(movie: Boolean): List<KidTitle> {
            val featured = tabs.getValue(movie to "Featured")
            if (featured.size >= 10) return featured.take(10)
            val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            val recent = tabs.getValue(movie to "Most Recent").filter {
                it.releaseDate.length == 10 && it.releaseDate <= today && popularity(it) > 0
            }
            return (featured + recent).distinctBy { it.key }.take(10)
        }
        val movies = heroCandidates(true)
        val shows = heroCandidates(false)
        val highlights = movies.take(10).zip(shows.take(10)).flatMap { (movie, show) -> listOf(movie, show) }
        val prepared = BrowsePages(titles, tabs, letters, highlights,
            KidCatalog.homeGenres.associateWith { genre -> titles.filter { genre in it.genres } },
            KidCatalog.shelves.sortedByDescending { it.brand == "PBS KIDS" }.associateWith { shelf -> titles.filter { it.belongsTo(shelf) } },
            orderedChannels.associateWith { channels[it].orEmpty() }, services)
        prepareLogos(prepared)
        prepared
    }
    private var preparation = preparePages()
    var pages: BrowsePages? = null
        private set
    suspend fun awaitCatalog() { pages = preparation.await() }

    private val images = object : android.util.LruCache<String, android.graphics.Bitmap>(
        (Runtime.getRuntime().maxMemory() / 6).coerceAtMost(48L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.allocationByteCount
    }
    private val imageLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
    private val cardPixels get() = (context.resources.displayMetrics.widthPixels / 3.75)
        .toInt().coerceIn(320, 780)
    suspend fun loadImage(url: String): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        imageLocks.getOrPut(url) { kotlinx.coroutines.sync.Mutex() }.withLock {
            images.get(url) ?: decode(url, cardPixels)?.also { images.put(url, it) }
        }
    }
    var brandImages: Map<String, String> = emptyMap()
        private set
    fun image(url: String?) = url?.let(images::get)
    fun heroImage(title: KidTitle) = image(artwork(title.key)?.replace("/w780/", "/w1280/")) ?: image(artwork(title.key))

    private suspend fun prepareLogos(prepared: BrowsePages) = withContext(Dispatchers.IO) {
        val logos = context.assets.open("kidflix_brand_logos.json").bufferedReader().use { org.json.JSONObject(it.readText()) }
        brandImages = (prepared.channels.keys + prepared.apps.keys).mapNotNull { name ->
            logos.optString(name).takeIf { it.startsWith("/") }?.let { name to "https://image.tmdb.org/t/p/w300$it" }
        }.toMap()
    }

    suspend fun loadHero(title: KidTitle): android.graphics.Bitmap? {
        val url = artwork(title.key)?.replace("/w780/", "/w1280/") ?: return null
        return withContext(Dispatchers.IO) {
            images.get(url) ?: decode(url, 1280)?.also { images.put(url, it) }
        }
    }

    private var backgroundImages: Job? = null
    fun warmRemaining() {
        val prepared = pages ?: return
        if (backgroundImages != null) return
        backgroundImages = viewModelScope.launch(Dispatchers.IO) {
            val previews = (prepared.tabs.filterKeys { it.second == "Featured" }.values + prepared.tabs.values).flatMap { it.take(12) }.mapNotNull { artwork(it.key) }.distinct()
            visitImages(previews) { loadImage(it) }
            visitImages((brandImages.values + prepared.catalog.mapNotNull { artwork(it.key) }).distinct()) { artworkFile(it) }
        }
    }

    private suspend fun visitImages(urls: List<String>, load: suspend (String) -> Unit) = kotlinx.coroutines.coroutineScope {
        val next = java.util.concurrent.atomic.AtomicInteger()
        repeat(2) {
            launch {
                while (true) {
                    val url = urls.getOrNull(next.getAndIncrement()) ?: break
                    try { load(url) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Other titles can still be prepared offline. */ }
                }
            }
        }
    }

    private suspend fun decode(url: String, width: Int): android.graphics.Bitmap? {
        return try {
            val path = artworkFile(url).path
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(path, options)
            val longest = maxOf(options.outWidth, options.outHeight)
            if (longest <= 0) return null
            options.inJustDecodeBounds = false
            options.inSampleSize = Integer.highestOneBit((longest / width).coerceAtLeast(1))
            val bitmap = android.graphics.BitmapFactory.decodeFile(path, options) ?: return null
            val ratio = width.toFloat() / maxOf(bitmap.width, bitmap.height)
            if (ratio >= 1f) bitmap else android.graphics.Bitmap.createScaledBitmap(bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1), (bitmap.height * ratio).toInt().coerceAtLeast(1), true
            ).also { if (it !== bitmap) bitmap.recycle() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    private fun invalidatePages() {
        pages = null
        backgroundImages?.cancel()
        backgroundImages = null
        preparation.cancel()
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

    fun isHidden(key: String) = hidden.contains(key)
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
        collectionItems = items
    }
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
                    (selection == null || it.belongsTo(selection)) && it.name.contains(term, true)
                }
            }
            results.value = SearchResults(matches)
        }
    }
    fun nextResults() {
        results.value?.let { results.value = it.copy(limit = it.limit + 48) }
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

    private val artworkFiles = java.util.concurrent.ConcurrentHashMap<String, java.io.File>()
    fun cachedArtwork(url: String) = artworkFiles[url]
    suspend fun artworkFile(url: String) = cachedArtwork(url)
        ?: KidArtwork.localCopy(context, url).also { artworkFiles[url] = it }
    fun episodeImage(show: Int, episode: TMDb3.Episode) = EpisodeArtwork.image(show, episode.name)
    suspend fun episodeImages(tv: TMDb3.Tv.Detail, season: TMDb3.Season, episodes: List<TMDb3.Episode>): Map<Int, String?> {
        val images = EpisodeArtwork.lookup(tv.externalIds?.tvdbId, tv.externalIds?.imdbId)
        return episodes.associate { it.episodeNumber to images["${season.seasonNumber}/${EpisodeArtwork.key(it.name)}"] }
    }
    fun artwork(key: String) = KidDiscovery.artworkUrl(key)
    fun sorted(items: List<KidTitle>, mode: String): List<KidTitle> {
        val popular = compareByDescending<KidTitle>(::popularity).then(KidCatalog.newestFirst)
        return when (mode) {
            "Featured" -> {
                val format = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                val calendar = java.util.Calendar.getInstance()
                val today = format.format(calendar.time)
                calendar.add(java.util.Calendar.MONTH, -24)
                val start = format.format(calendar.time)
                items.filter { it.releaseDate.length == 10 && it.releaseDate in start..today && popularity(it) > 0 }
                    .sortedWith(popular).take(50)
            }
            "Most Popular" -> items.sortedWith(popular)
            "Alphabetical" -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            else -> items.sortedWith(KidCatalog.newestFirst)
        }
    }

    private val airedEpisodes get() = context.getSharedPreferences("kidflix_last_aired", Context.MODE_PRIVATE)

    private fun rememberLastAired(id: String, episodeId: Int) {
        airedEpisodes.edit().putInt(id, episodeId)
            .putLong("checked/$id", System.currentTimeMillis()).apply()
    }

    suspend fun watchRows(catalog: Map<String, KidTitle>): Pair<List<KidTitle>, List<KidTitle>> {
        val db = AppDatabase.getInstance(context)
        val movies = db.movieDao().getWatchingMovies().first().filter {
            !it.isWatched && (it.watchHistory?.lastPlaybackPositionMillis ?: 0L) > 0L
        }
        val episodes = withContext(Dispatchers.IO) { db.episodeDao().getPlaybackHistory() }
        val completed = mutableListOf<KidTitle>()
        for (movie in withContext(Dispatchers.IO) { db.movieDao().getAll() }.filter { it.isWatched }) {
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
        val repeats = sorted(completed.filterNot { hidden.contains(it.key) }, "Most Popular")
        return visible to repeats
    }
    fun select(title: KidTitle) {
        if (hidden.contains(title.key) || KidDiscovery.excluded(title.key) || KidPolicy.excluded(title.name, null, emptyList())) return
        selection?.cancel()
        selection = viewModelScope.launch {
            try {
                if (title.shelf.movie) {
                    val m = TMDb3.Movies.details(title.id, listOf(TMDb3.Params.AppendToResponse.Movie.RELEASES_DATES))
                    val db = AppDatabase.getInstance(context)
                    withContext(Dispatchers.IO) {
                        db.movieDao().save(Movie(id=m.id.toString(), title=m.title, overview=m.overview, released=m.releaseDate,
                            poster=m.posterPath?.w500, banner=m.backdropPath?.w500, imdbId=m.imdbId))
                    }
                    selected.value = KidDetail.Film(title, m)
                } else {
                    val tv = TMDb3.TvSeries.details(title.id, listOf(TMDb3.Params.AppendToResponse.Tv.EXTERNAL_IDS, TMDb3.Params.AppendToResponse.Tv.CONTENT_RATING))
                    val db = AppDatabase.getInstance(context)
                    withContext(Dispatchers.IO) {
                        db.tvShowDao().save(TvShow(id=tv.id.toString(), title=tv.name, overview=tv.overview, released=tv.firstAirDate,
                            poster=tv.posterPath?.w500, banner=tv.backdropPath?.w500, imdbId=tv.externalIds?.imdbId))
                    }
                    tv.lastEpisodeToAir?.let { latest -> rememberLastAired(tv.id.toString(), latest.id) }
                    seasonNumber = 0
                    selected.value = KidDetail.Series(title, tv)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { selected.value = KidDetail.Failed }
        }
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
        return seasons[key] ?: TMDb3.TvSeasons.details(tvId, season.seasonNumber)
            .episodes.orEmpty().sortedBy { it.episodeNumber }.also { seasons[key] = it }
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
    suspend fun preferredServer(title: KidTitle, type: Video.Type): String? {
        val provider = requireNotNull(UserPreferences.currentProvider)
        val id = if (type is Video.Type.Episode) type.id else title.id.toString()
        val discovery = ServerAvailability.prefetch(provider, id, type, refresh = true)
        val first = discovery.first { it.finished || it.servers.isNotEmpty() }
        val server = if (type is Video.Type.Episode && type.tvShow.id in setOf("888", "10926")) {
            // Give the English edition time to buffer if a dubbed source answers first.
            val result = withTimeoutOrNull(15_000L) {
                discovery.first { it.finished || it.servers.any { s -> s.name == "Internet Archive (English)" } }
            } ?: discovery.value
            result.servers.firstOrNull { it.name == "Internet Archive (English)" }
                ?: result.servers.firstOrNull()
        } else first.servers.firstOrNull()
        return server?.name
    }
}
