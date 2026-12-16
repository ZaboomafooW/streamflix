package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import org.junit.Assert.assertEquals
import org.junit.Test
import androidx.media3.common.C

class AudioEvidenceTest {
    @Test fun unsupportedIsDistinctFromUnobservedOrExceedingCapabilities() {
        assertEquals(false, definitivelyUnsupportedAudio(emptyList(), false))
        assertEquals(true, definitivelyUnsupportedAudio(emptyList(), true))
        assertEquals(true, definitivelyUnsupportedAudio(listOf(C.FORMAT_UNSUPPORTED_SUBTYPE, C.FORMAT_UNSUPPORTED_DRM), false))
        assertEquals(false, definitivelyUnsupportedAudio(listOf(C.FORMAT_EXCEEDS_CAPABILITIES), true))
        assertEquals(false, definitivelyUnsupportedAudio(listOf(C.FORMAT_UNSUPPORTED_TYPE, C.FORMAT_HANDLED), true))
    }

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
        assertEquals(AudioEvidence.UNKNOWN, audioEvidence(listOf("und" to "English (Stereo)")))
        assertEquals(AudioEvidence.OTHER, audioEvidence(listOf("it" to "English")))
        assertEquals(AudioEvidence.UNKNOWN, audioEvidence(listOf(null to "Italiano")))
    }

    @Test fun validatedLanguageTagsPreserveRegionAndScript() {
        val cases = mapOf("EN_us" to "en-US", "eng_GB" to "en-GB", "ita" to "it",
            "kor" to "ko", "zh-Hant-TW" to "zh-Hant-TW", "fre" to "fr", "und" to "",
            "mul" to "", "zxx" to "", "AAC" to "", "zz" to "", "English" to "",
            "en--US" to "", "en/it" to "", "" to "")
        cases.forEach { (input, expected) -> assertEquals(input, expected, normalizedLanguageTag(input)) }
    }

    @Test fun metadataCannotBeReplacedByDisplayLabels() {
        assertEquals(AudioEvidence.UNKNOWN, audioEvidence(listOf("aac" to "English")))
        assertEquals(AudioEvidence.UNKNOWN, audioEvidence(listOf("en--US" to null)))
        assertEquals(AudioEvidence.OTHER, audioEvidence(listOf("kor" to null)))
        assertEquals(AudioEvidence.ENGLISH, audioEvidence(listOf("eng" to "Italian")))
    }

    @Test fun unlabeledTracksAreNotEvidenceOfForeignAudio() {
        assertEquals(AudioEvidence.UNKNOWN, audioEvidence(emptyList()))
        assertEquals(AudioEvidence.UNKNOWN, audioEvidence(listOf("it" to null, null to "Stereo")))
    }
}
