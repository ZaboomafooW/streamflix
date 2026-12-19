package com.streamflixreborn.streamflix.kids

import org.junit.Assert.assertEquals
import org.junit.Test

class KidHistoryDismissalsTest {
    @Test fun watchlistPreservesMovieAndTvIdentityAndSkipsHiddenTitlesWithoutDeletingThem() {
        val saved = mapOf("tv/42" to 1L, "movie/42" to 3L, "movie/7" to 2L)
        assertEquals(listOf("movie/42", "tv/42"), orderedWatchlist(saved) { it.takeUnless { key -> key == "movie/7" } })
        assertEquals(listOf("movie/42", "movie/7", "tv/42"), orderedWatchlist(saved) { it })
        assertEquals(listOf("movie/7", "tv/42"), orderedWatchlist(saved - "movie/42") { it })
    }

    private val continueWatching = KidHistoryRow.CONTINUE_WATCHING
    private val watchAgain = KidHistoryRow.WATCH_AGAIN
    private val backing = mutableMapOf<String, String>()
    private fun store() = KidHistoryDismissals({ backing.toMap() }) { key, title ->
        if (title == null) backing.remove(key) else backing[key] = title
    }

    @Test fun dismissalSurvivesReloadAndDoesNotAlterHistoryOrTheOtherRow() {
        val ranked = listOf("tv/42", "movie/42", "tv/7")
        store().dismiss(continueWatching, "tv/42", "A Show")
        val reloaded = store()
        assertEquals(listOf("movie/42", "tv/7"), reloaded.visible(continueWatching, ranked) { it })
        assertEquals(ranked, reloaded.visible(watchAgain, ranked) { it })
        assertEquals(mapOf("tv/42" to "A Show"), reloaded.dismissed(continueWatching))
        assertEquals(listOf("tv/42", "movie/42", "tv/7"), ranked)
    }

    @Test fun restoringOneRowKeepsTheOtherDismissalAndRankOrder() {
        val ranked = listOf("tv/7", "tv/42", "tv/23")
        val membership = KidHistoryRow.entries.associateWith { ranked.toSet() }
        val dismissals = store()
        dismissals.dismiss(continueWatching, "tv/42", "A Show")
        dismissals.dismiss(watchAgain, "tv/42", "A Show")
        assertEquals(emptySet<KidHistoryRow>(), dismissals.rowsFor("tv/42", membership))

        dismissals.restore(continueWatching, "tv/42")
        assertEquals(setOf(continueWatching), dismissals.rowsFor("tv/42", membership))
        assertEquals(ranked, dismissals.visible(continueWatching, ranked) { it })
        assertEquals(listOf("tv/7", "tv/23"), dismissals.visible(watchAgain, ranked) { it })
        assertEquals(emptySet<KidHistoryRow>(), dismissals.rowsFor("movie/42", membership))
    }
}
