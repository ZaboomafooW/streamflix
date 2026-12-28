package com.streamflixreborn.streamflix.fragments.player

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.selectionId
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackRecoveryTest {
    private val first = Video.Server("1", "First", "url1")
    private val second = Video.Server("2", "Second", "url2")

    @Test fun fastPrimaryDoesNotStartBackup() = runTest {
        val calls = mutableListOf<String>()
        val result = resolveDirect(first, second, mutableSetOf()) {
            calls.add(it.id)
            delay(100)
            Video(it.src)
        }
        assertSame(first, result.first)
        assertEquals(listOf("1"), calls)
        assertEquals(100L, currentTime)
    }

    @Test fun slowPrimaryIsCancelledWithoutPenalizingIt() = runTest {
        val failures = mutableSetOf<String>()
        var cancelled = false
        val result = resolveDirect(first, second, failures) {
            if (it === first) try { awaitCancellation() } finally { cancelled = true }
            Video(it.src)
        }
        assertSame(second, result.first)
        assertTrue(cancelled)
        assertTrue(failures.isEmpty())
        assertEquals(1500L, currentTime)
    }

    @Test fun failedPrimaryReleasesBackupImmediately() = runTest {
        val failures = mutableSetOf<String>()
        val result = resolveDirect(first, second, failures) {
            if (it === first) throw java.io.IOException()
            Video(it.src)
        }
        assertEquals(0L, currentTime)
        assertSame(second, result.first)
        assertEquals(setOf(first.selectionId), failures)
    }

    @Test fun twoStalledLookupsHaveBoundedDeadlines() = runTest {
        val failures = mutableSetOf<String>()
        val result = runCatching { resolveDirect(first, second, failures) { awaitCancellation() } }
        assertTrue(result.exceptionOrNull() is java.io.IOException)
        assertEquals(setOf("1", "2"), failures)
        assertEquals(9500L, currentTime)
    }

    @Test fun sourcePreferenceIsScopedBySeriesAndAudio() {
        val episode = Video.Type.Episode("pilot", 1, "Pilot", null, null,
            Video.Type.Episode.TvShow("series", "Series", null, null, null, null),
            Video.Type.Episode.Season(1, null))
        val key = seriesMemoryKey("catalog", episode, "en")
        assertNotNull(key)
        assertEquals(key, seriesMemoryKey("catalog", episode.copy(id = "next", number = 2), "en"))
        assertNotEquals(key, seriesMemoryKey("catalog", episode, "ja"))
        assertNotEquals(key, seriesMemoryKey("catalog", episode.copy(tvShow = episode.tvShow.copy(id = "other")), "en"))
        assertNull(seriesMemoryKey("catalog", Video.Type.Movie("series", "Movie", "", "", null), "en"))
        val next = second.copy(id = "different", src = "new")
        assertSame(next, directChoice(listOf(first, next), second.seriesSource()))
    }

    @Test fun recoveryPreservesProgressAcrossPlayerResetAndAllowsRewind() {
        val position = RecoveryPosition()
        position.record(0, false, false)
        assertNull(position.millis)
        position.record(60_000, true, true)
        position.record(0, false, true)
        position.record(0, true, false)
        assertEquals(60_000L, position.millis)
        position.record(10_000, true, true)
        assertEquals(10_000L, position.millis)
    }
}
