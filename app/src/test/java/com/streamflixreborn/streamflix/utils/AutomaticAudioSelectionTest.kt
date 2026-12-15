package com.streamflixreborn.streamflix.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class AutomaticAudioSelectionTest {
    @Test fun ranksObservedAudioBeforeSourceHint() {
        val prefs = listOf("en", "it")
        assertEquals(0, automaticAudioRank(setOf("en"), AudioEvidence.ENGLISH, prefs, true))
        assertEquals(1, automaticAudioRank(emptySet(), AudioEvidence.UNKNOWN, prefs, true))
        assertEquals(2, automaticAudioRank(setOf("it"), AudioEvidence.OTHER, prefs, true))
        assertEquals(3, automaticAudioRank(setOf("fr"), AudioEvidence.OTHER, prefs, true))
        assertEquals(0, automaticAudioRank(setOf("it"), AudioEvidence.OTHER, listOf("it", "en"), false))
        assertEquals(1, automaticAudioRank(setOf("en"), AudioEvidence.ENGLISH, listOf("it", "en"), false))
    }
    @Test fun graceDoesNotRestart() {
        assertEquals(4000L, preferenceWaitMs(5000, 1000))
        assertEquals(1500L, preferenceWaitMs(5000, 3500))
        assertEquals(0L, preferenceWaitMs(5000, 5000))
        assertEquals(0L, preferenceWaitMs(5000, 6000))
    }
}
