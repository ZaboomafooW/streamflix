package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.fragments.player.withSubtitleChoice
import com.streamflixreborn.streamflix.models.Video
import org.junit.Assert.*
import org.junit.Test

class MetadataPolicyTest {
    @Test fun rejectShortsRemakesAndUnicodeCollisions() {
        fun score(query: String, title: String, year: Int = 2026) =
            TmdbUtils.scoreCandidate(listOf(title), query, 2026, year)
        assertEquals(0, score("Series", "Series Shorts"))
        assertEquals(0, score("Hexed", "Hexed", 1993))
        assertEquals(0, score("드라마", "영화"))
        assertEquals(0, score("!!!", "???"))
        assertTrue(score("드라마", "드라마") > 0)
        assertTrue(score("Spider-Man", "Spider Man") > 0)
        assertNull(TmdbUtils.titleYear("1984"))
        assertEquals(2026, TmdbUtils.titleYear("1984 (2026)"))
        assertNull(TmdbUtils.uniqueBest(listOf("a" to 2, "b" to 2)))
    }

    @Test fun cacheOnlyResolvedRatingsAndEvictLeastRecentlyUsed() {
        val cache = RatingCache(2)
        cache.remember("one", null)
        assertNull(cache.get("one"))
        cache.remember("one", 7)
        cache.remember("two", 10)
        assertEquals(7, cache.get("one"))
        cache.remember("three", 12)
        assertNull(cache.get("two"))
        assertEquals(7, cache.get("one"))
    }

    @Test fun disabledAndAmbiguousSubtitlesCannotLeakIntoNextSelection() {
        val tracks = listOf(Video.Subtitle("English SDH", "one", true), Video.Subtitle("English CC", "two"))
        val video = Video("fixture", tracks, useServerSubtitleSetting = true)
        val disabled = video.withSubtitleChoice("English CC", "en", true)
        assertTrue(disabled.subtitles.none { it.default })
        assertTrue(tracks.first().default)
        assertTrue(disabled.withSubtitleChoice("English", "en", false).subtitles.none { it.default })
        assertTrue(disabled.withSubtitleChoice("English CC", "en", false).subtitles.last().default)
        assertTrue(disabled.withSubtitleChoice("English CC", "es", false).subtitles.none { it.default })
    }
}
