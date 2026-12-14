package com.streamflixreborn.streamflix.kids

import org.junit.Assert.*
import org.junit.Test

class HomeNavigationTest {
    @Test fun moreDoesNotPropagateAcrossShelves() {
        val science = ShelfCursor()
        val pbs = ShelfCursor()
        val movies = ShelfCursor()
        science.remember(20, 630)
        assertEquals(0, pbs.target(21))
        pbs.remember(6)
        assertEquals(0, movies.target(9))
        assertEquals(6, pbs.target(21))
        assertEquals(20, science.target(21))
        assertEquals(630, science.offset)
        assertEquals(0, movies.offset)
    }

    @Test fun invalidHolderAndShortListsAreSafe() {
        val cursor = ShelfCursor()
        cursor.remember(20)
        cursor.remember(-1)
        assertEquals(-1, cursor.target(0))
        assertEquals(0, cursor.target(1))
        assertEquals(8, cursor.target(9))
        assertEquals(20, cursor.target(21))
    }

    @Test fun heldRemoteDoesNotReplayBacklogAfterStall() {
        val gate = HomeRepeatGate()
        assertTrue(gate.accept(0, 1000))
        assertTrue(gate.accept(1, 1600))
        for (i in 2..10) assertFalse(gate.accept(i, 1600L + i))
        assertTrue(gate.accept(11, 1720))
        assertTrue(gate.accept(0, 1730))
        assertTrue(gate.accept(0, 1740))
    }

    @Test fun revealIncludesHeadingAndOnlyScrollsAsFarAsNeeded() {
        assertEquals(-45, rowScrollDelta(-45, 150, 540))
        assertEquals(55, rowScrollDelta(400, 595, 540))
        assertEquals(0, rowScrollDelta(345, 540, 540))
    }
}
