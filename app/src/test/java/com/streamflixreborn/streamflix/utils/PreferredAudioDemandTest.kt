package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest

class PreferredAudioDemandTest {
    private fun server(track: TrackIntent, evidence: AudioEvidence) = Video.Server("id", "fixture").also {
        it.candidate = PlaybackCandidate(0, 0, "id").apply {
            resolved(monotonicMs())
            audio = evidence
            supportedAudioTracks = listOf(track)
            record(Outcome.PREPARED)
        }
    }

    @Test fun failedIdExclusionIsLeaseLocalAndReleaseStopsDemand() {
        val english = TrackIntent("en", "English", 0, 0, 2)
        val a = server(english, AudioEvidence.ENGLISH)
        val demand = PreferredAudioDemand(null)
        demand.add(1, null) { it !== a }
        demand.add(2, null)
        assertTrue(demand.needs(listOf(a)))
        demand.remove(1)
        assertFalse(demand.needs(listOf(a)))
        demand.remove(2)
        assertFalse(demand.needs(emptyList()))
    }

    @Test fun eachConsumerRetainsItsOwnDemand() {
        val italian = TrackIntent("it", "Italian", 0, 0, 2)
        val english = TrackIntent("en", "English", 0, 0, 2)
        val a = server(italian, AudioEvidence.OTHER)
        val b = server(english, AudioEvidence.ENGLISH)
        val demand = PreferredAudioDemand(null)
        assertTrue(demand.needs(listOf(a)))
        demand.add(1, italian)
        assertFalse(demand.needs(listOf(a)))
        demand.add(2, null)
        assertTrue(demand.needs(listOf(a)))
        assertFalse(demand.needs(listOf(a, b)))
        demand.update(2, italian)
        assertFalse(demand.needs(listOf(a)))
        demand.update(2, english)
        assertTrue(demand.needs(listOf(a)))
        b.candidate?.record(Outcome.FAILED)
        assertTrue(demand.needs(listOf(a, b)))
        demand.remove(2)
        assertFalse(demand.needs(listOf(a, b)))
    }

    @Test fun targetLossWakesCoverageBeforeUnrelatedWorkEnds() = runTest {
        val italian = TrackIntent("it", "Italian", 0, 0, 2)
        val a = server(italian, AudioEvidence.OTHER)
        val demand = PreferredAudioDemand(null)
        demand.add(1, italian)
        val pending = CompletableDeferred<Unit>()
        val wake = CompletableDeferred<Unit>()
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            demand.watchCoverage {
                if (demand.needs(listOf(a))) wake.complete(Unit)
            }
        }
        val primary = launch { pending.await(); demand.finishCoverage() }
        assertFalse(wake.isCompleted)
        a.candidate!!.record(Outcome.FAILED)
        demand.changed()
        withTimeout(100) { wake.await() }
        assertTrue(primary.isActive)
        pending.complete(Unit)
        watcher.join()
    }

    @Test fun lastPreferredCandidateFailureWakesCoverageDespitePlayableFallback() = runTest {
        val english = TrackIntent("en", "English", 0, 0, 2)
        val first = server(english, AudioEvidence.ENGLISH)
        val second = server(english, AudioEvidence.ENGLISH)
        val fallback = server(TrackIntent("it", "Italian", 0, 0, 2), AudioEvidence.OTHER)
        val candidates = listOf(first, second, fallback)
        val demand = PreferredAudioDemand(null)
        demand.add(1, english)
        val wake = CompletableDeferred<Unit>()
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            demand.watchCoverage {
                if (demand.needs(candidates)) wake.complete(Unit)
            }
        }
        try {
            first.candidate!!.record(Outcome.FAILED)
            demand.changed()
            yield()
            assertFalse(wake.isCompleted)
            second.candidate!!.record(Outcome.FAILED)
            demand.changed()
            withTimeout(100) { wake.await() }
            assertTrue(fallback.fresh())
            assertTrue(demand.needs(candidates))
            assertEquals(0L, testScheduler.currentTime)
        } finally {
            demand.finishCoverage()
            watcher.join()
        }
    }

    @Test fun manualUpdateWakesOnlyLiveDemandAndCancellationStopsWatcher() = runTest {
        val a = server(TrackIntent("en", "English", 0, 0, 2), AudioEvidence.ENGLISH)
        val demand = PreferredAudioDemand(null)
        demand.add(1, null)
        var wakes = 0
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            demand.watchCoverage { if (demand.needs(listOf(a))) wakes++ }
        }
        demand.update(1, TrackIntent("it", "Italian", 0, 0, 2))
        yield()
        assertEquals(1, wakes)
        demand.remove(1)
        demand.update(1, null)
        watcher.cancelAndJoin()
        demand.changed()
        assertEquals(1, wakes)
    }
}
