package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import org.junit.Assert.*
import org.junit.Test

class AutomaticCandidateRankingTest {
    private fun fixture(id: String, tag: String, evidence: AudioEvidence, order: Int, role: Int = 0,
                        affinity: String = id, preparedAt: Long = monotonicMs(), primary: Boolean = false): Video.Server =
        Video.Server("descriptor", "same display name", preparedSelectionId = id).also {
            it.candidate = PlaybackCandidate(order, 0, id, affinity, primary = primary).apply {
                resolved(preparedAt)
                audio = evidence
                supportedAudioLanguages = setOf(tag)
                supportedAudioTracks = listOf(TrackIntent(tag, "dialogue", role, 0, 2))
                record(Outcome.PREPARED, preparedAt)
            }
        }

    @Test fun languageBeatsPriorAffinityAndUnavailableSavedRoleUsesEditionDefault() {
        val en = fixture("en", "eng-US", AudioEvidence.ENGLISH, 2)
        val it = fixture("it", "it", AudioEvidence.OTHER, 1, affinity = "prior")
        val unavailable = TrackIntent("it", "commentary", 8, 0, 2)
        val pool = listOf(it, en)
        assertSame(en, bestAutomaticCandidate(pool, listOf("en", "it"), true, true, unavailable, "prior") { true })
        assertSame(it, bestAutomaticCandidate(pool, listOf("it", "en"), false, true, unavailable, "en") { true })
        assertSame(it, bestAutomaticCandidate(pool, listOf("en", "it"), true, true,
            TrackIntent("it", "dialogue", 0, 0, 2), "en") { true })
    }

    @Test fun exactSavedLocaleBeatsCompatibleRegionAndSourceOrder() {
        val british = fixture("gb", "en-GB", AudioEvidence.ENGLISH, 2)
        val american = fixture("us", "en-US", AudioEvidence.ENGLISH, 1)
        val saved = TrackIntent("en-GB", "dialogue", 0, 0, 2)
        assertSame(british, bestAutomaticCandidate(listOf(american, british), listOf("en"), true, true,
            saved, "us") { true })
    }

    @Test fun excludedFailedAndExpiredCandidatesCannotReenterRanking() {
        val en = fixture("en", "en", AudioEvidence.ENGLISH, 1)
        val it = fixture("it", "it", AudioEvidence.OTHER, 2)
        val expired = fixture("expired", "en", AudioEvidence.ENGLISH, 0, preparedAt = monotonicMs() - 60_001)
        val pool = listOf(expired, en, it)
        assertSame(it, bestAutomaticCandidate(pool, listOf("en", "it"), true, true, null, null) { it !== en })
        en.candidate?.record(Outcome.FAILED)
        assertSame(it, bestAutomaticCandidate(pool, listOf("en", "it"), true, true, null, null) { true })
        assertNull(bestAutomaticCandidate(listOf(expired, en), listOf("en"), true, true, null, null) { true })
    }

    @Test fun primaryKidflixSourceBreaksTiesButDoesNotOverrideAudioOrEligibility() {
        val regular = fixture("regular", "en", AudioEvidence.ENGLISH, 1)
        val primary = fixture("rido", "en", AudioEvidence.ENGLISH, 2, primary = true)
        val otherAudio = fixture("rido-it", "it", AudioEvidence.OTHER, 0, primary = true)

        assertSame(primary, bestAutomaticCandidate(listOf(regular, primary), listOf("en"), true, true,
            null, null) { true })
        assertSame(regular, bestAutomaticCandidate(listOf(regular, otherAudio), listOf("en"), true, true,
            null, null) { true })
        assertSame(regular, bestAutomaticCandidate(listOf(regular, primary), listOf("en"), true, true,
            null, null) { it !== primary })
        assertSame(regular, bestAutomaticCandidate(listOf(regular, primary), listOf("en"), false, true,
            null, null) { true })
    }

    @Test fun preparationTimestampIsNotMovedByLaterOutcome() {
        val candidate = PlaybackCandidate(1, 0, "fixture")
        candidate.resolved(100)
        candidate.record(Outcome.PREPARED, 200)
        candidate.record(Outcome.PREPARED, 300)
        assertEquals(200L, candidate.preparedAtMs)
        candidate.record(Outcome.CONFIRMED, 400)
        assertEquals(200L, candidate.preparedAtMs)
    }
}
