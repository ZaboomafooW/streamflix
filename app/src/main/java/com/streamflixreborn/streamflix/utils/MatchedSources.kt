package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.FilmyOnlineCcProvider
import com.streamflixreborn.streamflix.providers.SerienStreamProvider
import com.streamflixreborn.streamflix.providers.IptvProvider
import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.providers.RidomoviesProvider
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

    internal suspend fun lookup(provider: Provider, type: Video.Type): List<Video.Server> {
        val native = when (type) {
            is Video.Type.Movie -> {
                val year = type.releaseDate.take(4).toIntOrNull()
                val results = provider.search(type.title).filterIsInstance<Movie>()
                    .filter { it.id.isNotBlank() && normalized(it.title) == normalized(type.title) }
                val match = candidates(results) { Triple(it.id, it.imdbId, it.released?.get(Calendar.YEAR)) }.filter {
                    val movie = if (it.released == null && it.imdbId.isNullOrBlank()) provider.getMovie(it.id) else it
                    movie.id == it.id && matches(type.title, year, type.imdbId, movie.title, movie.released?.get(Calendar.YEAR), movie.imdbId)
                }.uniqueMatch() ?: return emptyList()
                type.copy(id = match.id)
            }
            is Video.Type.Episode -> {
                val target = type.tvShow
                val results = provider.search(target.title).filterIsInstance<TvShow>()
                    .filter { it.id.isNotBlank() && normalized(it.title) == normalized(target.title) }
                val show = candidates(results) { Triple(it.id, it.imdbId, it.released?.get(Calendar.YEAR)) }.mapNotNull { hit ->
                    val year = hit.released?.get(Calendar.YEAR)
                    val expectedYear = target.releaseDate?.take(4)?.toIntOrNull()
                    if (year != null && expectedYear != null && year != expectedYear) return@mapNotNull null
                    if (!hit.imdbId.isNullOrBlank() && !target.imdbId.isNullOrBlank() &&
                        hit.imdbId != target.imdbId) return@mapNotNull null
                    provider.getTvShow(hit.id).takeIf { detail ->
                        detail.id == hit.id &&
                            (hit.imdbId.isNullOrBlank() || detail.imdbId.isNullOrBlank() || hit.imdbId == detail.imdbId) &&
                            (year == null || detail.released == null || year == detail.released?.get(Calendar.YEAR))
                    }
                }
                    .filter { it.id.isNotBlank() && matches(target.title, target.releaseDate?.take(4)?.toIntOrNull(),
                        target.imdbId, it.title, it.released?.get(Calendar.YEAR), it.imdbId) }
                    .uniqueMatch() ?: return emptyList()
                val season = show.seasons.filter { it.number == type.season.number }.uniqueMatch()
                    ?.takeIf { it.numberIsExplicit } ?: return emptyList()
                if (season.episodes.isEmpty() && season.id.isBlank()) return emptyList()
                val episodes = season.episodes.ifEmpty { provider.getEpisodesBySeason(season.id) }
                val episode = episodes.filter { it.number == type.number && it.id.isNotBlank() }
                    .uniqueMatch()?.takeIf { it.numberIsExplicit } ?: return emptyList()
                val nativeTitle = normalized(episode.title.orEmpty())
                val canonicalTitle = normalized(type.title.orEmpty())
                if (nativeTitle.isNotEmpty() && canonicalTitle.isNotEmpty() && nativeTitle != canonicalTitle &&
                    !nativeTitle.matches(Regex("episode0*${type.number}"))) return emptyList()
                type.copy(id = episode.id, tvShow = target.copy(id = show.id))
            }
        }
        val id = when (native) {
            is Video.Type.Movie -> native.id
            is Video.Type.Episode -> native.id
        }
        return provider.getServers(id, native)
    }

    suspend fun discover(type: Video.Type, needed: () -> Boolean, failure: (Exception) -> Unit,
                         skipped: () -> Unit = {}, retryOnly: Set<Provider>? = null,
                         deferred: (Provider) -> Unit = {}, excluded: Set<Provider> = emptySet(),
                         publish: suspend (Provider, List<Video.Server>) -> Unit) {
        val candidates = Provider.providers.filter { (p, support) ->
            p !is TmdbProvider && p !is IptvProvider && p !== RidomoviesProvider && p !in excluded &&
                p !== FilmyOnlineCcProvider && p !== SerienStreamProvider &&
                (if (type is Video.Type.Movie) support.movies else support.tvShows)
        }.keys.filter { retryOnly == null || it in retryOnly }.sortedByDescending { it.language.startsWith("en") }
        // Retrying deferred coverage is part of the same discovery budget; no new
        // grace period or artificial delay. Only never-started lookups are resumed.
        if (retryOnly == null) delay(1500)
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
