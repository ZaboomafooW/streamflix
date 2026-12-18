package com.streamflixreborn.streamflix.providers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RidomoviesPlaybackIdentityTest {
    @Test fun acceptsTitleAndIndependentIdentity() {
        assertTrue(matchesRidoPlayback("A Film!", "2020", null, null, "A Film", "2020", null, null))
        assertTrue(matchesRidoPlayback("A Film", null, "tt123", null, "A Film", null, "tt123", null))
        assertTrue(matchesRidoPlayback("A Film", null, null, 12, "A Film", null, null, 12))
    }

    @Test fun rejectsTitleOnlyAndAnyContradictoryField() {
        assertFalse(matchesRidoPlayback("A Film", null, null, null, "A Film", null, null, null))
        assertFalse(matchesRidoPlayback("A Film", "2020", null, 12, "Other Film", "2020", null, 12))
        assertFalse(matchesRidoPlayback("A Film", "2020", null, 12, "A Film", "2021", null, 12))
        assertFalse(matchesRidoPlayback("A Film", "2020", "tt123", 12, "A Film", "2020", "tt321", 12))
        assertFalse(matchesRidoPlayback("A Film", "2020", null, 12, "A Film", "2020", null, 21))
    }
}
