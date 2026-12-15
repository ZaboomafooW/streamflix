package com.streamflixreborn.streamflix.utils

import org.junit.Assert.*
import org.junit.Test

class TrackIntentTest {
    private val saved = TrackIntent("eng_US", "English", 0, 0, 2)
    @Test fun compatibleUniqueTrackMayChangeLabel() {
        assertEquals(0, matchTrackIntent(saved, listOf(saved.copy(language = "en-US", label = "New"))))
        assertEquals(0, matchTrackIntent(saved, listOf(saved.copy(language = "en", label = "New"))))
    }
    @Test fun rolesAndAmbiguityAreNotGuessed() {
        assertNull(matchTrackIntent(saved, listOf(saved.copy(role = 1))))
        assertNull(matchTrackIntent(saved, listOf(saved.copy(forced = 2))))
        assertNull(matchTrackIntent(saved, listOf(saved, saved)))
        assertEquals(1, matchTrackIntent(saved, listOf(saved.copy(channels = 6), saved)))
        assertNull(matchTrackIntent(saved, listOf(saved.copy(language = "und"))))
    }

    @Test fun correctOnlyInferiorAutomaticDialogue() {
        val commentary = TrackIntent("en", "English", androidx.media3.common.C.ROLE_FLAG_COMMENTARY, 0, 2)
        val italian = TrackIntent("ita", "Italian", 0, 0, 2)
        val english = TrackIntent("en-US", "English", 0, 0, 2)
        val tracks = listOf(commentary, italian, english)
        assertEquals(2, ordinaryAudioCorrection(tracks, setOf(0), listOf("en", "it")))
        assertEquals(1, ordinaryAudioCorrection(tracks, setOf(2), listOf("it", "en")))
        assertNull(ordinaryAudioCorrection(tracks, setOf(2), listOf("en")))
        assertNull(ordinaryAudioCorrection(listOf(commentary), setOf(0), listOf("en")))
        assertNull(ordinaryAudioCorrection(tracks, emptySet(), listOf("it")))
    }
}
