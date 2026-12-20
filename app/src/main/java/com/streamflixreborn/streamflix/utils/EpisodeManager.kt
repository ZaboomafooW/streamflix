package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.database.AppDatabase
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import com.streamflixreborn.streamflix.models.Season
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.models.Video.Type.Episode

object EpisodeManager {
    @Volatile private var generation = 0L
    private fun Episode.sameEpisode(other: Episode) =
        tvShow.id == other.tvShow.id && id == other.id && number == other.number &&
            season.number == other.season.number

    internal fun resolveSeasonNumber(stored: Int?, explicit: Int?, requested: Int): Int =
        stored ?: explicit ?: requested

    private val episodes = mutableListOf<Episode>()
    @Volatile var currentIndex = 0
        private set

    @Synchronized fun addEpisodes(list: List<Episode>) {
        generation++
        episodes.clear()
        episodes.addAll(list)
        currentIndex = 0
    }

    private fun mergeEpisodes(list: List<Episode>) {
        if (list.isEmpty()) return

        val current = getCurrentEpisode() ?: return
        val merged = (episodes + list)
            .distinctBy { listOf(it.tvShow.id, it.id, it.season.number, it.number) }
            .sortedWith(compareBy({ it.season.number }, { it.number }))

        episodes.clear()
        episodes.addAll(merged)

        currentIndex = episodes.indexOfFirst { it.sameEpisode(current) }
    }

    suspend fun addEpisodesFromDb(type: Video.Type.Episode, database: AppDatabase) {
        val owner = generation
        val tvShowId = type.tvShow.id
        val seasonNumber = type.season.number
        var episodesFromDb = database.episodeDao().getByTvShowIdAndSeasonNumber(tvShowId, seasonNumber)
        val tvShowContext = database.tvShowDao().getById(tvShowId)?.let { storedTvShow ->
            TvShow(
                id = storedTvShow.id,
                title = storedTvShow.title,
                poster = storedTvShow.poster,
                banner = storedTvShow.banner,
                released = storedTvShow.released?.format("yyyy-MM-dd"),
                imdbId = storedTvShow.imdbId
            )
        } ?: TvShow(
            id = type.tvShow.id,
            title = type.tvShow.title,
            poster = type.tvShow.poster,
            banner = type.tvShow.banner,
            imdbId = type.tvShow.imdbId
        )
        val seasonContext = Season(id = "", number = seasonNumber, title = type.season.title).apply {
            tvShow = tvShowContext
        }
        val provider = UserPreferences.currentProvider
        if (provider != null) {
            try {
                val tvShow = SeriesGroups.details(provider, tvShowId)
                val season = tvShow.takeIf { it.id == tvShowId }?.seasons?.singleOrNull { it.number == seasonNumber }
                if (season != null) {
                    val fetchedEpisodes = provider.getEpisodesBySeason(season.id)
                    if (fetchedEpisodes.isNotEmpty()) {
                        fetchedEpisodes.forEach { episode ->
                            episode.tvShow = episode.tvShow ?: tvShow
                            episode.season = episode.season ?: season
                        }
                        database.episodeDao().insertAll(fetchedEpisodes)
                        episodesFromDb = fetchedEpisodes
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A cached season may still be available.
            }
        }

        if (episodesFromDb.isNotEmpty()) {
            episodesFromDb.forEach { episode ->
                episode.tvShow = episode.tvShow ?: tvShowContext
                episode.season = episode.season ?: seasonContext
            }
            val converted = convertToVideoTypeEpisodes(episodesFromDb, database, seasonNumber)
            currentCoroutineContext().ensureActive()
            synchronized(this) {
                if (owner == generation && converted.any { it.sameEpisode(type) }) {
                    addEpisodes(converted.filter { it.tvShow.id == tvShowId })
                    setCurrentEpisode(type)
                }
            }
        }
    }

    suspend fun ensureNextEpisodeAvailable(type: Video.Type.Episode, database: AppDatabase): Boolean {
        val owner = synchronized(this) {
            if (getCurrentEpisode()?.sameEpisode(type) != true) return false
            if (hasNextEpisode()) return true
            generation
        }
        val currentEpisode = type
        val provider = UserPreferences.currentProvider ?: return false
        val tvShowId = currentEpisode.tvShow.id
        val currentSeasonNumber = currentEpisode.season.number

        fun nextSeasonFrom(seasons: List<Season>): Season? =
            seasons
                .filter { season -> season.number > currentSeasonNumber }
                .sortedBy { season -> season.number }
                .firstOrNull()

        var nextSeason = nextSeasonFrom(database.seasonDao().getByTvShowId(tvShowId))

        if (nextSeason == null) {
            runCatching { SeriesGroups.details(provider, tvShowId) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
                ?.takeIf { it.id == tvShowId }
                ?.also { tvShow ->
                    database.tvShowDao().save(tvShow)
                    tvShow.seasons.forEach { season ->
                        season.tvShow = tvShow
                    }
                    database.seasonDao().insertAll(tvShow.seasons)
                    nextSeason = nextSeasonFrom(tvShow.seasons)
                }
        }

        val seasonToLoad = nextSeason ?: return false
        var nextSeasonEpisodes = database.episodeDao()
            .getByTvShowIdAndSeasonNumber(tvShowId, seasonToLoad.number)

        if (nextSeasonEpisodes.isEmpty() && seasonToLoad.id.isNotBlank()) {
            nextSeasonEpisodes = runCatching {
                provider.getEpisodesBySeason(seasonToLoad.id)
            }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList()).also { fetchedEpisodes ->
                if (fetchedEpisodes.isNotEmpty()) {
                    fetchedEpisodes.forEach { episode ->
                        episode.tvShow = episode.tvShow ?: seasonToLoad.tvShow
                        episode.season = episode.season ?: seasonToLoad
                    }
                    database.episodeDao().insertAll(fetchedEpisodes)
                }
            }
        }

        if (nextSeasonEpisodes.isEmpty()) return false

        nextSeasonEpisodes.forEach { episode ->
            episode.tvShow = episode.tvShow ?: seasonToLoad.tvShow
            episode.season = episode.season ?: seasonToLoad
        }

        val converted = convertToVideoTypeEpisodes(nextSeasonEpisodes, database, seasonToLoad.number)
        currentCoroutineContext().ensureActive()
        return synchronized(this) {
            if (owner != generation || getCurrentEpisode()?.sameEpisode(type) != true) return false
            mergeEpisodes(converted.filter { it.tvShow.id == tvShowId && it.season.number == seasonToLoad.number })
            hasNextEpisode()
        }
    }
    @Synchronized fun clearEpisodes(){
        generation++
        episodes.clear()
        currentIndex = 0
    }
    @Synchronized fun setCurrentEpisode(episode: Episode) {
        val index = episodes.indexOfFirst { it.sameEpisode(episode) }
        if (index >= 0) {
            currentIndex = index
        }
    }

    @Synchronized fun getCurrentEpisode(): Episode? =
        episodes.getOrNull(currentIndex)

    @Synchronized fun peekNextEpisode(): Episode? =
        episodes.getOrNull(currentIndex + 1)?.takeIf { next ->
            getCurrentEpisode()?.let { current ->
                next.tvShow.id == current.tvShow.id && !next.sameEpisode(current)
            } == true
        }

    @Synchronized
    internal fun moveFrom(expected: Episode, next: Boolean): Episode? {
        if (getCurrentEpisode()?.sameEpisode(expected) != true) return null
        val target = episodes.getOrNull(currentIndex + if (next) 1 else -1) ?: return null
        if (target.tvShow.id != expected.tvShow.id || target.sameEpisode(expected)) return null
        return if (next) getNextEpisode() else getPreviousEpisode()
    }

    @Synchronized fun getNextEpisode(): Episode? {
        if (hasNextEpisode()) {
            currentIndex++
            return episodes[currentIndex]
        }
        return null
    }
    @Synchronized fun getPreviousEpisode(): Episode? {
        if (hasPreviousEpisode()) {
            currentIndex--
            return episodes[currentIndex]
        }
        return null
    }
    @Synchronized fun hasPreviousEpisode(): Boolean {
        val current = getCurrentEpisode() ?: return false
        val previous = episodes.getOrNull(currentIndex - 1) ?: return false
        return previous.tvShow.id == current.tvShow.id && !previous.sameEpisode(current)
    }

    @Synchronized fun hasNextEpisode(): Boolean {
        return peekNextEpisode() != null
    }

    @Synchronized fun listIsEmpty(episode: Episode): Boolean{
        return episodes.isEmpty() || episodes.none { it.sameEpisode(episode) }
    }

    fun convertToVideoTypeEpisodes(episodes: List<com.streamflixreborn.streamflix.models.Episode>, database: AppDatabase, seasonNumber: Int): List<Episode> {
        val videoEpisodes = episodes.map { ep ->
            val seasonId = ep.season?.id ?: ""
            val tvShowId = ep.tvShow?.id ?: ""
            val seasonFromDb = database.seasonDao().getById(seasonId)
            val tvShowFromDb = database.tvShowDao().getById(tvShowId)
            val tvShowTitle = tvShowFromDb?.title?.takeUnless { it.isBlank() }
                ?: ep.tvShow?.title
                ?: ""
            Episode(
                id = ep.id,
                number = ep.number,
                title = ep.title,
                poster = ep.poster,
                overview = ep.overview,
                tvShow = Episode.TvShow(
                    id = tvShowId,
                    title = tvShowTitle,
                    poster = tvShowFromDb?.poster ?: ep.tvShow?.poster,
                    banner = tvShowFromDb?.banner ?: ep.tvShow?.banner,
                    releaseDate = tvShowFromDb?.released?.format("yyyy-MM-dd") ?: ep.tvShow?.released?.format("yyyy-MM-dd"),
                    imdbId = tvShowFromDb?.imdbId ?: ep.tvShow?.imdbId
                ),
                season = Episode.Season(
                    number = resolveSeasonNumber(seasonFromDb?.number, ep.season?.number, seasonNumber),
                    title = seasonFromDb?.title ?: ep.season?.title
                )
            )
        }
        return videoEpisodes
    }



}
