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
}
