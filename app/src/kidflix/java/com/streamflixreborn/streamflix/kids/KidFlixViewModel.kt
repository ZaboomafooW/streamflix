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
    val catalogReady get() = KidCatalog.snapshot != null
    suspend fun awaitCatalog() { KidCatalog.ready.await() }
    fun catalog() = KidCatalog.snapshot.orEmpty().filterNot { isHidden(it.key) }
    fun isHidden(key: String) = hidden.contains(key)
    fun hiddenTitles() = hidden.all.entries.sortedBy { it.value.toString() }
    fun hide(title: KidTitle) { hidden.edit().putString(title.key, title.name).apply() }
    fun restore(key: String) { hidden.edit().remove(key).apply() }
    fun setApiKey(key: String) { UserPreferences.tmdbApiKey = key.trim() }

    fun navigate(entry: Destination) {
        closeDetail()
        channel = null
        resetBrowse()
        destination = entry
        sort = "Featured"
    }
    fun resetBrowse() {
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
        val matches = if (selection == null && term.length < 3) emptyList() else catalog().filter {
            (selection == null || it.belongsTo(selection)) && it.name.contains(term, true)
        }
        results.value = SearchResults(matches)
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
