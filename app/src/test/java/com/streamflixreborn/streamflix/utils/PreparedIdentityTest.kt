package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import org.junit.Assert.*
import org.junit.Test

class PreparedIdentityTest {
    @Test fun differentVariantsAreNotEqualDescriptorsInStateFlow() {
        val server = Video.Server("descriptor", "same name")
        val first = server.copy(preparedSelectionId = "first")
        val second = server.copy(preparedSelectionId = "second")
        assertNotEquals(first, second)
        assertEquals("first", first.selectionId)
        assertEquals("second", second.selectionId)
    }

    @Test fun presentationIdentityIsIndependentOfOrderAndIncludesContext() {
        val a = Video("https://fixture.invalid/a", headers = linkedMapOf("A" to "1", "B" to "2"))
        val b = Video("https://fixture.invalid/b")
        val original = listOf(a, b).associate { it.source to it.presentationIdentity() }
        val reversed = listOf(b, a).associate { it.source to it.presentationIdentity() }
        assertEquals(original, reversed)
        assertEquals(a.presentationIdentity(), a.copy(headers = linkedMapOf("B" to "2", "A" to "1")).presentationIdentity())
        assertNotEquals(a.presentationIdentity(), a.copy(headers = mapOf("A" to "different")).presentationIdentity())
        assertNotEquals(a.presentationIdentity(), a.copy(segmentToken = Video.SegmentToken("fixture")).presentationIdentity())
    }

    @Test fun expiryAndFailureAreNotReusable() {
        val candidate = PlaybackCandidate(1, 0, "fixture")
        candidate.resolved(100)
        candidate.record(Outcome.PREPARED)
        assertTrue(candidate.reusable(60_099))
        assertFalse(candidate.reusable(60_100))
        candidate.record(Outcome.PREPARED)
        assertFalse(candidate.reusable(60_101))
        val failed = PlaybackCandidate(2, 0, "failed")
        failed.resolved(100)
        failed.record(Outcome.PREPARED)
        failed.record(Outcome.FAILED)
        assertFalse(failed.reusable(101))
    }
}
