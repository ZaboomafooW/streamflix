package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video.Type.Episode
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class EpisodeOwnershipTest {
    private val first = Episode("same", 1, null, null, null,
        Episode.TvShow("A", "A", null, null, null, null), Episode.Season(1, null))
    private val special = first.copy(season = Episode.Season(0, null))
    private val other = first.copy(tvShow = first.tvShow.copy(id = "B"))

    @Test fun seasonConversionPreservesExplicitIdentityWithoutStoredSeason() {
        assertEquals(0, EpisodeManager.resolveSeasonNumber(null, 0, 1))
        assertEquals(2, EpisodeManager.resolveSeasonNumber(null, 2, 1))
        assertEquals(3, EpisodeManager.resolveSeasonNumber(3, 2, 1))
        assertEquals(1, EpisodeManager.resolveSeasonNumber(null, null, 1))
    }

    @After fun reset() { EpisodeManager.clearEpisodes() }

    @Test fun staleAutoplayCannotAdvanceAnotherSeriesOrRepeatAMove() {
        EpisodeManager.addEpisodes(listOf(special, first, other))
        assertNull(EpisodeManager.moveFrom(other, true))
        assertSame(first, EpisodeManager.moveFrom(special, true))
        assertNull(EpisodeManager.moveFrom(special, true))
        assertNull(EpisodeManager.moveFrom(first, true))
        assertSame(special, EpisodeManager.moveFrom(first, false))
        assertEquals(0, EpisodeManager.currentIndex)
    }

    @Test fun availabilityAndDirectNavigationRejectForeignSeries() {
        EpisodeManager.addEpisodes(listOf(first, other))
        assertFalse(EpisodeManager.hasNextEpisode())
        assertNull(EpisodeManager.peekNextEpisode())
        assertNull(EpisodeManager.getNextEpisode())
        EpisodeManager.setCurrentEpisode(other)
        assertFalse(EpisodeManager.hasPreviousEpisode())
        assertNull(EpisodeManager.getPreviousEpisode())
        assertSame(other, EpisodeManager.getCurrentEpisode())
    }

    @Test fun queueLookupIncludesParentAndSeasonEvenWhenNativeIdsRepeat() {
        EpisodeManager.addEpisodes(listOf(special, first))
        assertTrue(EpisodeManager.listIsEmpty(other))
        assertTrue(EpisodeManager.listIsEmpty(first.copy(number = 2)))
        EpisodeManager.setCurrentEpisode(first)
        assertSame(first, EpisodeManager.getCurrentEpisode())
        EpisodeManager.setCurrentEpisode(other)
        assertSame(first, EpisodeManager.getCurrentEpisode())
    }
}
