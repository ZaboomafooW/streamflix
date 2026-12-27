package com.streamflixreborn.streamflix.utils

import org.junit.Assert.*
import org.junit.Test
import com.streamflixreborn.streamflix.models.*
import com.streamflixreborn.streamflix.providers.Provider
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking

class MatchedSourcesTest {
    @Test fun kidflixRejectsInteractiveLookupsBeforeBrowserWork() {
        val blocked = runCatching { requireInteractiveProviderSupport("kidflix") }.exceptionOrNull()
        assertTrue(blocked is java.io.IOException)
        requireInteractiveProviderSupport("streamflix")
    }

    @Test fun matchedProviderReceivesItsOwnEpisodeId() = runBlocking {
        val series = TvShow(id = "local", title = "Danny Go!", imdbId = "tt123",
            seasons = listOf(Season(number = 1, episodes = listOf(Episode(id = "local-ep", number = 2, title = "Hello")))))
        val provider = Proxy.newProxyInstance(Provider::class.java.classLoader, arrayOf(Provider::class.java)) { _, method, args ->
            when (method.name) {
                "search" -> listOf(series)
                "getTvShow" -> series
                "getServers" -> {
                    assertEquals("local-ep", args[0])
                    val native = args[1] as Video.Type.Episode
                    assertEquals("local", native.tvShow.id)
                    assertEquals("local-ep", native.id)
                    listOf(Video.Server("fixture", "Fixture"))
                }
                else -> error(method.name)
            }
        } as Provider
        val type = Video.Type.Episode("tmdb-episode", 2, "Hello", null, null,
            Video.Type.Episode.TvShow("258124", "Danny Go!", null, null, "2019-08-21", "tt123"),
            Video.Type.Episode.Season(1, null))
        assertEquals("fixture", MatchedSources.lookup(provider, type).single().id)
        assertTrue(MatchedSources.lookup(provider, type.copy(title = null)).isEmpty())
        assertTrue(MatchedSources.lookup(provider, type.copy(number = 3)).isEmpty())
        assertTrue(MatchedSources.lookup(provider, type.copy(season = type.season.copy(number = 2))).isEmpty())
        assertTrue(MatchedSources.lookup(provider, type.copy(tvShow = type.tvShow.copy(imdbId = "tt999"))).isEmpty())
        val season = series.seasons.single()
        val episode = season.episodes.single()
        episode.numberIsExplicit = false
        assertTrue(MatchedSources.lookup(provider, type).isEmpty())
        assertFalse(episode.copy().numberIsExplicit)
        episode.numberIsExplicit = true
        season.numberIsExplicit = false
        assertTrue(MatchedSources.lookup(provider, type).isEmpty())
        assertFalse(season.copy().numberIsExplicit)
    }

    @Test fun explicitNumberingNeverGuessesFromListPosition() {
        assertEquals(1, explicitSourceNumber("Season 1", "season"))
        assertEquals(0, explicitSourceNumber("season 0", "season"))
        assertEquals(2, explicitSourceNumber("Episode 2: Hello", "episode"))
        assertEquals(0, explicitSourceNumber("Episode 0", "episode"))
        assertNull(explicitSourceNumber("Season 2 / 3", "season"))
        assertNull(explicitSourceNumber("2", "season"))
        assertNull(explicitSourceNumber("Episode 2-3", "episode"))
        assertNull(explicitSourceNumber("Episode 1 & 2", "episode"))
        assertNull(explicitSourceNumber("Episode 999999999999999", "episode"))
        assertNull(explicitSourceNumber("Episode 2", "unknown"))
    }

    @Test fun movieRemakesRequireMatchingIdentity() {
        assertFalse(MatchedSources.matches("Hexed", 2026, null, "Hexed", 1993, null))
        assertFalse(MatchedSources.matches("Hexed", 2026, "tt1", "Hexed", 2026, "tt2"))
        assertTrue(MatchedSources.matches("Hexed", 2026, null, "Hexed", 2026, null))
        assertFalse(MatchedSources.matches("Hexed", 2026, "tt1", "Hexed", 1993, "tt1"))
        assertFalse(MatchedSources.matches("Hexed", 2026, "62211", "Hexed", 2026, "62211"))
    }

    @Test fun punctuationIsOptionalButSeriesAndShortsAreDifferent() {
        assertTrue(MatchedSources.matches("Danny Go!", 2019, null, "Danny Go", 2019, null))
        assertFalse(MatchedSources.matches("Danny Go!", 2019, null, "Danny Go Shorts", 2019, null))
        assertFalse(MatchedSources.matches("Danny Go!", 2019, null, "Danny Go", null, null))
    }

    @Test fun multipleNativeIdsCannotWinByOrder() = runBlocking {
        val first = Movie("first", "Fixture", imdbId = "tt123")
        val second = Movie("second", "Fixture", imdbId = "tt123")
        var results = listOf(first, second)
        val provider = Proxy.newProxyInstance(Provider::class.java.classLoader, arrayOf(Provider::class.java)) { _, method, args ->
            when (method.name) {
                "search" -> results
                "getServers" -> {
                    assertEquals("first", (args[1] as Video.Type.Movie).id)
                    listOf(Video.Server("ok", "fixture"))
                }
                else -> error(method.name)
            }
        } as Provider
        val type = Video.Type.Movie("other", "Fixture", "2025", "", "tt123")
        assertTrue(runCatching { MatchedSources.lookup(provider, type) }.exceptionOrNull() is IllegalArgumentException)
        val conflicting = Movie("first", "Fixture", imdbId = "tt456")
        for (order in listOf(listOf(first, conflicting), listOf(conflicting, first))) {
            results = order
            assertTrue(runCatching { MatchedSources.lookup(provider, type) }.exceptionOrNull() is IllegalArgumentException)
        }
        results = listOf(first, first)
        assertEquals("ok", MatchedSources.lookup(provider, type).single().id)
    }
    @Test fun kidflixOriginalTitlesMatchWithoutGuessingEpisodeIdentity() = runBlocking {
        val local = TvShow(id = "native-show", title = "原作名", released = "2024-04-01",
            seasons = listOf(Season(number = 1, episodes = listOf(Episode(id = "native-episode", number = 2, title = "Return")))))
        val searches = mutableListOf<String>()
        var opened = 0
        val provider = Proxy.newProxyInstance(Provider::class.java.classLoader, arrayOf(Provider::class.java)) { _, method, args ->
            when (method.name) {
                "search" -> (args[0] as String).let { query ->
                    searches.add(query)
                    if (query == "原作名") listOf(local) else emptyList()
                }
                "getTvShow" -> local
                "getServers" -> {
                    assertEquals("native-episode", args[0])
                    opened++
                    listOf(Video.Server("ok", "Fixture"))
                }
                else -> error(method.name)
            }
        } as Provider
        val episode = Video.Type.Episode("episode", 2, "Return", null, null,
            Video.Type.Episode.TvShow("series", "English title", null, null, "2024-04-01", null, "原作名"),
            Video.Type.Episode.Season(1, null))
        assertEquals("ok", MatchedSources.lookup(provider, episode).single().id)
        assertEquals(listOf("English title", "原作名"), searches)
        assertTrue(MatchedSources.lookup(provider, episode.copy(number = 3)).isEmpty())
        assertTrue(MatchedSources.lookup(provider, episode.copy(title = "Different episode")).isEmpty())
        assertTrue(MatchedSources.lookup(provider, episode.copy(tvShow = episode.tvShow.copy(releaseDate = "2025-04-01"))).isEmpty())
        assertEquals(1, opened)
    }

    @Test fun kidflixExactImdbMatchesDifferentMovieTitleButNotConflictingIdentity() = runBlocking {
        var local = Movie(id = "native-movie", title = "A different local name", released = "2024-01-01", imdbId = "tt123")
        val provider = Proxy.newProxyInstance(Provider::class.java.classLoader, arrayOf(Provider::class.java)) { _, method, args ->
            when (method.name) {
                "search" -> listOf(local)
                "getServers" -> {
                    assertEquals("native-movie", args[0])
                    listOf(Video.Server("ok", "Fixture"))
                }
                else -> error(method.name)
            }
        } as Provider
        val movie = Video.Type.Movie("movie", "English title", "2024-01-01", "", "tt123", "Original title")
        assertEquals("ok", MatchedSources.lookup(provider, movie).single().id)
        assertTrue(MatchedSources.lookup(provider, movie.copy(originalTitle = null)).isEmpty())
        assertTrue(MatchedSources.lookup(provider, movie.copy(releaseDate = "2023-01-01")).isEmpty())
        local = local.copy(imdbId = "tt321")
        assertTrue(MatchedSources.lookup(provider, movie).isEmpty())
    }

    @Test fun englishCatalogRespectsLanguageAndMediaSupport() {
        val movie = Video.Type.Movie("1", "Movie", "", "", null)
        val episode = Video.Type.Episode("2", 1, "Pilot", null, null,
            Video.Type.Episode.TvShow("3", "Series", null, null, "2020", null),
            Video.Type.Episode.Season(1, null))
        assertTrue(MatchedSources.eligibleSource("en", true, false, movie))
        assertTrue(MatchedSources.eligibleSource("en-US", false, true, episode))
        assertFalse(MatchedSources.eligibleSource("de", true, true, episode))
        assertFalse(MatchedSources.eligibleSource("en", true, false, episode))
        assertFalse(MatchedSources.eligibleSource("en", false, true, movie))
    }

    @Test fun providerFailureDoesNotDiscardAnotherNativeMatch() = runBlocking {
        fun fixture(broken: Boolean) = Proxy.newProxyInstance(
            Provider::class.java.classLoader, arrayOf(Provider::class.java)
        ) { _, method, args ->
            when (method.name) {
                "search" -> {
                    if (broken) throw java.io.IOException()
                    listOf(Movie(id = "native", title = "Fixture", released = "2024-01-01"))
                }
                "getServers" -> {
                    assertEquals("native", args[0])
                    listOf(Video.Server("source", "Fixture"))
                }
                else -> error(method.name)
            }
        } as Provider
        val good = fixture(false)
        val movie = Video.Type.Movie("tmdb", "Fixture", "2024-01-01", "", null)
        var failures = 0
        var published = 0
        MatchedSources.discoverCandidates(listOf(fixture(true), good), movie, { true }, { failures++ }) { owner, batch ->
            assertSame(good, owner)
            assertEquals("source", batch.single().id)
            published++
        }
        assertEquals(1, failures)
        assertEquals(1, published)
    }
}
