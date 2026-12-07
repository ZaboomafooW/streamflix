package com.streamflixreborn.streamflix.utils

import org.junit.Assert.*
import org.junit.Test

class DiscoveryReuseTest {
    @Test fun overlappingRefreshJoinsActiveWork() {
        for (refresh in listOf(false, true)) {
            assertTrue(DiscoveryReuse.accept(refresh, false, false, true))
            assertFalse(DiscoveryReuse.accept(refresh, false, false, false))
            assertFalse(DiscoveryReuse.accept(refresh, false, true, true))
        }
        assertTrue(DiscoveryReuse.accept(false, true, true, false))
        assertFalse(DiscoveryReuse.accept(true, true, true, false))
    }
}
