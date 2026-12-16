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
            seasons = listOf(Season(number = 1, episodes = listOf(Episode(id = "local-ep", number = 2)))))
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
        val type = Video.Type.Episode("tmdb-episode", 2, null, null, null,
            Video.Type.Episode.TvShow("258124", "Danny Go!", null, null, "2019-08-21", "tt123"),
            Video.Type.Episode.Season(1, null))
        assertEquals("fixture", MatchedSources.lookup(provider, type).single().id)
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
}
