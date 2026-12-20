package com.streamflixreborn.streamflix.utils

import org.junit.Assert.*
import com.streamflixreborn.streamflix.models.Video
import org.junit.Test

class SeriesGroupsTest {
    private fun groups(vararg titles: String) = SeriesNames.candidates(titles.mapIndexedNotNull { i, title ->
        SeriesNames.parse("id$i", title, null)
    })

    @Test fun displayedSeasonRoutesToItsOwnProviderShowAndEpisode() {
        val parts = groups("Example", "Example Season 2").single()
        val group = SeriesGroups.Group(parts.map { SeriesGroups.Member(it, "season/" + it.id, 1, null) })
        assertEquals(listOf("season/id0", "season/id1"), group.displaySeasons().map { it.id })
        assertEquals(listOf(1, 2), group.displaySeasons().map { it.number })
        val display = Video.Type.Episode("episode-35", 4, "Four", null, null,
            Video.Type.Episode.TvShow("id0", "Example", null, null, null, null),
            Video.Type.Episode.Season(2, "Season 2"))
        val native = group.native(display)
        assertEquals("id1", native.tvShow.id)
        assertEquals("episode-35", native.id)
        assertEquals(4, native.number)
        assertEquals(1, native.season.number)
        assertEquals(2, display.season.number)
        assertSame(native, group.native(native))
    }

    @Test fun numberedAnimeRequiresTmdbSeasons() {
        val parts = groups("My Hero Academia 2", "My Hero Academia 1", "My Hero Academia 3").single()
        assertEquals("My Hero Academia", parts.first().base)
        assertEquals(listOf("id1", "id0", "id2"), parts.map { it.id })
        assertFalse(SeriesNames.matches(parts, null))
        assertFalse(SeriesNames.matches(parts, mapOf(1 to 2016, 2 to 2017)))
        assertTrue(SeriesNames.matches(parts, mapOf(1 to 2016, 2 to 2017, 3 to 2018)))
    }

    @Test fun finalSeasonNeedsUniqueTmdbYearAndSpinOffStaysIndependent() {
        val candidates = groups("My Hero Academia", "My Hero Academia Season 2", "My Hero Academia FINAL SEASON",
            "My Hero Academia: Vigilantes", "My Hero Academia: Vigilantes Season 2", "My Hero Academia Season 5 OVA")
        assertEquals(2, candidates.size)
        val main = candidates.first().map { if (it.number == Int.MAX_VALUE) it.copy(year = 2025) else it }
        assertEquals(listOf(1,2), SeriesNames.resolve(main, null).map { it.number })
        assertEquals(listOf(1,2,8), SeriesNames.resolve(main, mapOf(1 to 2016, 2 to 2017, 8 to 2025)).map { it.number })
        assertEquals(2, SeriesNames.resolve(main, mapOf(1 to 2016, 2 to 2017, 7 to 2025, 8 to 2025)).size)
    }

    @Test fun explicitVariantsSortNumericallyAndKeepGaps() {
        val parts = groups("Example S10", "Example", "Example: Season 3", "Example 2nd Season").single()
        assertEquals(listOf(1,2,3,10), parts.map { it.number })
        assertTrue(SeriesNames.matches(parts, null))
    }

    @Test fun avoidFranchisesRemakesAndExtras() {
        assertTrue(groups("Naruto", "Naruto Shippuden", "Naruto Movie 2", "Dragon Ball", "Dragon Ball Z",
            "Fullmetal Alchemist", "Fullmetal Alchemist: Brotherhood", "Example Season 2", "Example S3").isEmpty())
        assertTrue(groups("Example", "Example Season 1", "Example S2").isEmpty())
        assertTrue(groups("Example", "Example Season 2", "Example S02").isEmpty())
    }

    @Test fun bareSequelAfterUnnumberedFirstRequiresDateAgreement() {
        val parts = groups("Example", "Example 2").single()
        val years = mapOf(1 to 2016, 2 to 2017)
        assertFalse(SeriesNames.matches(parts, years))
        assertTrue(SeriesNames.matches(listOf(parts.first(), parts.last().copy(year = 2017)), years))
        assertFalse(SeriesNames.matches(listOf(parts.first(), parts.last().copy(year = 2020)), years))
    }
}
