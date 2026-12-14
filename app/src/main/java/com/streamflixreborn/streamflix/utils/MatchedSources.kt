package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.FilmyOnlineCcProvider
import com.streamflixreborn.streamflix.providers.SerienStreamProvider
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
        if (!imdb.isNullOrBlank() && !external.isNullOrBlank()) return imdb == external
        return year != null && year == date && normalized(title).isNotEmpty() && normalized(title) == normalized(candidate)
    }

    internal suspend fun lookup(provider: Provider, type: Video.Type): List<Video.Server> {
        val id = when (type) {
            is Video.Type.Movie -> {
                val year = type.releaseDate.take(4).toIntOrNull()
                val match = provider.search(type.title).filterIsInstance<Movie>()
                    .filter { normalized(it.title) == normalized(type.title) }
                    .take(2).firstOrNull {
                        val movie = if (it.released == null && it.imdbId.isNullOrBlank()) provider.getMovie(it.id) else it
                        matches(type.title, year, type.imdbId, movie.title, movie.released?.get(Calendar.YEAR), movie.imdbId)
                    } ?: return emptyList()
                match.id
            }
            is Video.Type.Episode -> {
                val target = type.tvShow
                val show = provider.search(target.title).filterIsInstance<TvShow>()
                    .filter { normalized(it.title) == normalized(target.title) }
                    .take(2).map { it.id }
                    .firstNotNullOfOrNull { id ->
                        val full = provider.getTvShow(id)
                        full.takeIf { matches(target.title, target.releaseDate?.take(4)?.toIntOrNull(),
                            target.imdbId, it.title, it.released?.get(Calendar.YEAR), it.imdbId) }
                    } ?: return emptyList()
                val season = show.seasons.singleOrNull { it.number == type.season.number } ?: return emptyList()
                val episodes = season.episodes.ifEmpty { provider.getEpisodesBySeason(season.id) }
                episodes.singleOrNull { it.number == type.number }?.id ?: return emptyList()
            }
        }
        return provider.getServers(id, type)
    }

    suspend fun discover(type: Video.Type, needed: () -> Boolean, publish: suspend (Provider, List<Video.Server>) -> Unit) {
        delay(1500)
        if (!needed()) return
        val candidates = Provider.providers.filter { (p, support) ->
            p !is TmdbProvider && p !is IptvProvider &&
                p !== FilmyOnlineCcProvider && p !== SerienStreamProvider &&
                (if (type is Video.Type.Movie) support.movies else support.tvShows)
        }.keys.sortedByDescending { it.language.startsWith("en") }
        withTimeoutOrNull(35000L) {
            coroutineScope {
                for (provider in candidates) launch {
                    permits.withPermit {
                        if (!needed()) return@withPermit
                        val servers = try {
                            withTimeoutOrNull(7000L) { lookup(provider, type) }
                        } catch (e: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            null
                        } catch (_: Exception) { null }
                        if (!servers.isNullOrEmpty()) publish(provider, servers)
                    }
                }
            }
        }
    }
}
