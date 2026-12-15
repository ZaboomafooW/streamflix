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
    @Test fun regionalTagsUsePrimaryLanguageForDefaultRank() {
        assertEquals(0, automaticAudioRank(setOf("eng-US"), AudioEvidence.ENGLISH, listOf("en-GB", "it"), false))
        assertEquals(1, automaticAudioRank(setOf("en"), AudioEvidence.ENGLISH, listOf("ita", "en"), false))
    }
    @Test fun windowOnlyStartsOnceAndReleasesAtBoundary() {
        val window = AudioPreferenceWindow()
        window.observeFallback(1000)
        window.observeFallback(3500)
        assertEquals(1500L, window.remaining(3500))
        assertEquals(false, window.mayDispatch(4999, true, false, false, true))
        assertEquals(true, window.mayDispatch(4999, true, true, false, true))
        assertEquals(true, window.mayDispatch(4999, true, false, true, true))
        assertEquals(true, window.mayDispatch(5000, true, false, false, true))
        assertEquals(false, window.mayDispatch(5000, false, false, true, true))
        window.close()
        window.observeFallback(6000)
        assertEquals(0L, window.remaining(6000))
        assertEquals(true, window.mayDispatch(6000, true, false, false, true))
    }
    @Test fun graceDoesNotRestart() {
        assertEquals(4000L, preferenceWaitMs(5000, 1000))
        assertEquals(1500L, preferenceWaitMs(5000, 3500))
        assertEquals(0L, preferenceWaitMs(5000, 5000))
        assertEquals(0L, preferenceWaitMs(5000, 6000))
    }
}
