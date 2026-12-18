package com.streamflixreborn.streamflix.utils

import org.junit.Assert.*
import org.junit.Test

class KidflixSubtitleFallbackTest {
    @Test fun englishAudioWinsThenOriginalWithEnglishCaptions() {
        val preferences = listOf("en", "it")
        fun rank(tag: String, audio: AudioEvidence, captions: Boolean) =
            kidflixAudioAndSubtitleRank(setOf(tag), audio, preferences, captions)
        assertTrue(rank("en-US", AudioEvidence.ENGLISH, false) < rank("it", AudioEvidence.OTHER, true))
        assertTrue(rank("it", AudioEvidence.OTHER, true) < rank("und", AudioEvidence.UNKNOWN, false))
        assertTrue(rank("it", AudioEvidence.OTHER, true) < rank("it", AudioEvidence.OTHER, false))
        assertEquals(rank("es", AudioEvidence.OTHER, false), rank("es", AudioEvidence.OTHER, true))
    }

    @Test fun acceptsFullEnglishCaptionEvidenceButNotConflictingOrRestrictedTracks() {
        assertTrue(isEnglishDialogueSubtitle("en-GB", null, false))
        assertTrue(isEnglishDialogueSubtitle(null, "English [SDH]", false))
        assertFalse(isEnglishDialogueSubtitle("es", "English", false))
        assertFalse(isEnglishDialogueSubtitle("en", "English Forced", false))
        assertFalse(isEnglishDialogueSubtitle(null, "English commentary", false))
        assertFalse(isEnglishDialogueSubtitle("en", null, true))
        assertFalse(isEnglishDialogueSubtitle(null, "Unknown", false))
    }
}
