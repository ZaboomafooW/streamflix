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
    }

    @Test fun movieRemakesRequireMatchingIdentity() {
        assertFalse(MatchedSources.matches("Hexed", 2026, null, "Hexed", 1993, null))
        assertFalse(MatchedSources.matches("Hexed", 2026, "tt1", "Hexed", 2026, "tt2"))
        assertTrue(MatchedSources.matches("Hexed", 2026, null, "Hexed", 2026, null))
    }

    @Test fun punctuationIsOptionalButSeriesAndShortsAreDifferent() {
        assertTrue(MatchedSources.matches("Danny Go!", 2019, null, "Danny Go", 2019, null))
        assertFalse(MatchedSources.matches("Danny Go!", 2019, null, "Danny Go Shorts", 2019, null))
        assertFalse(MatchedSources.matches("Danny Go!", 2019, null, "Danny Go", null, null))
    }
}
