package com.streamflixreborn.streamflix.kids

import org.junit.Assert.assertEquals
import org.junit.Test

class KidIntroClockTest {
    @Test fun firstDrawAndStallsCannotSkipAnimation() {
        val clock = KidIntroClock()
        assertEquals(0f, clock.advance(9000), 0f)
        assertEquals(.05f, clock.advance(15000), 0f)
        clock.pause()
        assertEquals(.05f, clock.advance(60000), 0f)
    }

    @Test fun completesAfterVisibleFramesAndStaysComplete() {
        val clock = KidIntroClock()
        for (i in 0..100) assertEquals(i / 100f, clock.advance(i * 16L), .00001f)
        assertEquals(1f, clock.advance(2000), 0f)
    }
}
