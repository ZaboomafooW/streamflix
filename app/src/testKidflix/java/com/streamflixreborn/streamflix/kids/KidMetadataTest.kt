package com.streamflixreborn.streamflix.kids

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class KidMetadataTest {
    @Test fun missingOrStaleResultsDoNotAdvanceTheCursor() {
        assertThrows(IOException::class.java) { checkedPage(4, 3, 12, true) }
        assertThrows(IOException::class.java) { checkedPage(4, 4, -1, true) }
        assertThrows(IOException::class.java) { checkedPage(4, 4, 12, false) }
    }

    @Test fun emptyFinalAndCappedPagesStop() {
        assertEquals(0, checkedPage(1, 1, 0, true))
        assertEquals(0, checkedPage(10, 10, 10, true))
        assertEquals(0, checkedPage(500, 500, 1200, true))
        assertEquals(5, checkedPage(4, 4, 12, true))
    }
}
