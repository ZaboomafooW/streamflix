package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.IptvProvider
import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.providers.TmdbProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Calendar

internal object MatchedSources {
    private val permits = Semaphore(3)
    private fun normalized(value: String) = value.lowercase().filter(Char::isLetterOrDigit)

    internal fun matches(title: String, year: Int?, imdb: String?, candidate: String, date: Int?, external: String?): Boolean {
        return matchesWorkIdentity(title, year, imdb, candidate, date, external)
    }

    // Never decide a tie by search order, or issue unbounded detail requests.
    private fun <T> candidates(items: List<T>, identity: (T) -> Triple<String, String?, Int?>): List<T> {
        val unique = items.distinctBy(identity)
        require(unique.distinctBy { identity(it).first }.size == unique.size) {
            "Conflicting identity for a single provider result"
        }
        require(unique.size <= 2) { "Ambiguous provider search" }
        return unique
    }

    private fun <T> List<T>.uniqueMatch(): T? {
        require(size <= 1) { "Ambiguous provider identity" }
        return singleOrNull()
    }

    private fun titleQueries(title: String, originalTitle: String?): List<String> =
        listOfNotNull(title, originalTitle?.trim())
            .filter { normalized(it).isNotEmpty() }.distinctBy(::normalized)

    private fun mayMatch(titles: List<String>, candidate: String, imdb: String?, external: String?): Boolean =
        titles.any { normalized(it) == normalized(candidate) } ||
            (imdb != null && imdb == external && imdb.matches(Regex("tt[0-9]+")))

    private suspend fun <T> searchTitles(titles: List<String>, match: suspend (String) -> T?): T? {
        for (query in titles) match(query)?.let { return it }
        return null
    }

    internal suspend fun lookup(provider: Provider, type: Video.Type): List<Video.Server> {
        val native = when (type) {
            is Video.Type.Movie -> {
                val year = type.releaseDate.take(4).toIntOrNull()
                val titles = titleQueries(type.title, type.originalTitle)
                val aliasId = if (type.originalTitle != null) type.imdbId else null
                val match = searchTitles(titles) { query ->
                    val results = provider.search(query).filterIsInstance<Movie>().filter {
                        it.id.isNotBlank() && mayMatch(titles, it.title, aliasId, it.imdbId)
                    }
                    candidates(results) { Triple(it.id, it.imdbId, it.released?.get(Calendar.YEAR)) }.filter { hit ->
                        val movie = if (hit.released == null && hit.imdbId.isNullOrBlank()) provider.getMovie(hit.id) else hit
                        movie.id == hit.id && titles.any { matches(it, year, type.imdbId, movie.title,
                            movie.released?.get(Calendar.YEAR), movie.imdbId) }
                    }.uniqueMatch()
                } ?: return emptyList()
                type.copy(id = match.id)
            }
            is Video.Type.Episode -> {
                val target = type.tvShow
                val expectedYear = target.releaseDate?.take(4)?.toIntOrNull()
                val titles = titleQueries(target.title, target.originalTitle)
                val aliasId = if (target.originalTitle != null) target.imdbId else null
                val show = searchTitles(titles) { query ->
                    val results = provider.search(query).filterIsInstance<TvShow>().filter {
                        it.id.isNotBlank() && mayMatch(titles, it.title, aliasId, it.imdbId)
                    }
                    candidates(results) { Triple(it.id, it.imdbId, it.released?.get(Calendar.YEAR)) }.mapNotNull { hit ->
                        val year = hit.released?.get(Calendar.YEAR)
                        if (year != null && expectedYear != null && year != expectedYear) return@mapNotNull null
                        if (!hit.imdbId.isNullOrBlank() && !target.imdbId.isNullOrBlank() &&
                            hit.imdbId != target.imdbId) return@mapNotNull null
                        provider.getTvShow(hit.id).takeIf { detail ->
                            detail.id == hit.id &&
                                (hit.imdbId.isNullOrBlank() || detail.imdbId.isNullOrBlank() || hit.imdbId == detail.imdbId) &&
                                (year == null || detail.released == null || year == detail.released?.get(Calendar.YEAR))
                        }
                    }.filter { detail ->
                        detail.id.isNotBlank() && titles.any { matches(it, expectedYear, target.imdbId, detail.title,
                            detail.released?.get(Calendar.YEAR), detail.imdbId) }
                    }.uniqueMatch()
                } ?: return emptyList()
                val season = show.seasons.filter { it.number == type.season.number }.uniqueMatch()
                    ?.takeIf { it.numberIsExplicit } ?: return emptyList()
                if (season.episodes.isEmpty() && season.id.isBlank()) return emptyList()
                val episodes = season.episodes.ifEmpty { provider.getEpisodesBySeason(season.id) }
                val episode = episodes.filter { it.number == type.number && it.id.isNotBlank() }
                    .uniqueMatch()?.takeIf { it.numberIsExplicit } ?: return emptyList()
                val nativeTitle = normalized(episode.title.orEmpty())
                val canonicalTitle = normalized(type.title.orEmpty())
                if (nativeTitle.isEmpty() || nativeTitle != canonicalTitle ||
                    nativeTitle.matches(Regex("(episode|ep|e)?0*${type.number}"))) return emptyList()
                type.copy(id = episode.id, tvShow = target.copy(id = show.id))
            }
        }
        val id = when (native) {
            is Video.Type.Movie -> native.id
            is Video.Type.Episode -> native.id
        }
        return provider.getServers(id, native)
    }

    internal fun eligibleSource(language: String, movies: Boolean, shows: Boolean, type: Video.Type) =
        language.substringBefore('-').equals("en", ignoreCase = true) &&
            (if (type is Video.Type.Movie) movies else shows)

    suspend fun discover(type: Video.Type, needed: () -> Boolean, failure: (Exception) -> Unit,
                         skipped: () -> Unit = {}, retryOnly: Set<Provider>? = null,
                         deferred: (Provider) -> Unit = {}, excluded: Set<Provider> = emptySet(),
                         publish: suspend (Provider, List<Video.Server>) -> Unit) {
        val candidates = Provider.providers.filter { (p, support) ->
            p !is TmdbProvider && p !is IptvProvider && p !in excluded &&
                eligibleSource(p.language, support.movies, support.tvShows, type)
        }.keys.filter { retryOnly == null || it in retryOnly }
        discoverCandidates(candidates, type, needed, failure, skipped, deferred, publish)
    }

    internal suspend fun discoverCandidates(
        candidates: List<Provider>, type: Video.Type, needed: () -> Boolean, failure: (Exception) -> Unit,
        skipped: () -> Unit = {}, deferred: (Provider) -> Unit = {},
        publish: suspend (Provider, List<Video.Server>) -> Unit
    ) {
        if (!needed()) {
            if (candidates.isNotEmpty()) skipped()
            candidates.forEach(deferred)
            return
        }
        withTimeoutOrNull(35000L) {
            coroutineScope {
                for (provider in candidates) launch {
                    permits.withPermit {
                        if (!needed()) {
                            skipped()
                            deferred(provider)
                            return@withPermit
                        }
                        val servers = try {
                            withTimeoutOrNull(7000L) { lookup(provider, type) } ?: throw java.net.SocketTimeoutException()
                        } catch (e: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            failure(e)
                            null
                        } catch (e: Exception) {
                            failure(e)
                            null
                        }
                        if (!servers.isNullOrEmpty()) publish(provider, servers)
                    }
                }
            }
        } ?: failure(java.net.SocketTimeoutException())
    }
}
