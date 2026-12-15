package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import org.junit.Assert.*
import org.junit.Test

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
}
