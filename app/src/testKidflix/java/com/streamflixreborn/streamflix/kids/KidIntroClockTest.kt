package com.streamflixreborn.streamflix.kids

import org.junit.Assert.assertEquals
import org.junit.Test

class KidIntroClockTest {
    @Test fun onlyTheLoadingWaveRepeatsAfterReveal() {
        val clock = KidIntroClock()
        for (frame in 0..250) {
            val now = frame * 16L
            val reveal = clock.advance(now)
            if (now < 1600L) {
                assertEquals(-1f, clock.loadingWave, 0f)
            } else {
                assertEquals(1f, reveal, 0f)
                assertEquals(((frame - 100) % 75) / 75f, clock.loadingWave, .00001f)
            }
        }
    }

    @Test fun loadingWavePausesWhenWindowLosesFocus() {
        val clock = KidIntroClock()
        for (frame in 0..125) clock.advance(frame * 16L)
        val phase = clock.loadingWave
        clock.pause()
        assertEquals(1f, clock.advance(20000L), 0f)
        assertEquals(phase, clock.loadingWave, 0f)
    }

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
