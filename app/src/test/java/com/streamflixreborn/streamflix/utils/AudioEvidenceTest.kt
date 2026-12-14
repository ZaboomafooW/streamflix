package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioEvidenceTest {
    @Test fun confirmedEnglishOutranksUnknownAndItalianWithoutDroppingFallbacks() {
        fun source(order: Int, evidence: AudioEvidence) = Video.Server("$order", "stream").apply {
            candidate = PlaybackCandidate(order, 0, id).also { it.audio = evidence }
        }
        val choices = listOf(source(0, AudioEvidence.OTHER), source(1, AudioEvidence.UNKNOWN),
            source(3, AudioEvidence.ENGLISH), source(2, AudioEvidence.ENGLISH))
        assertEquals(listOf("2", "3", "1", "0"), choices.sortedWith(selectionOrder).map { it.id })
    }

    @Test fun englishBeatsItalianDefault() {
        assertEquals(AudioEvidence.ENGLISH, audioEvidence(listOf("ita" to null, "en-US" to null)))
        assertEquals(AudioEvidence.ENGLISH, audioEvidence(listOf("und" to "English (Stereo)")))
        assertEquals(AudioEvidence.OTHER, audioEvidence(listOf("it" to "English")))
        assertEquals(AudioEvidence.OTHER, audioEvidence(listOf(null to "Italiano")))
    }

    @Test fun unlabeledTracksAreNotEvidenceOfForeignAudio() {
        assertEquals(AudioEvidence.UNKNOWN, audioEvidence(emptyList()))
        assertEquals(AudioEvidence.UNKNOWN, audioEvidence(listOf("it" to null, null to "Stereo")))
    }
}
