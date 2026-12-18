package com.streamflixreborn.streamflix.kids

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KidIntroClockTest {
    @Test fun completedLaunchIntroDoesNotReplayWhenHomeRebuilds() {
        val session = KidLaunchIntro()
        assertTrue(session.shouldShow())
        // A cancelled initial load has not shown the full intro yet.
        assertTrue(session.shouldShow())
        session.complete()
        repeat(3) { assertFalse(session.shouldShow()) }
        assertTrue(KidLaunchIntro().shouldShow())
    }

    @Test fun onlyTheLoadingWaveRepeatsAfterReveal() {
        val clock = KidIntroClock()
        for (frame in 0..560) {
            val now = frame * 16L
            val reveal = clock.advance(now)
            if (now < 3200L) {
                assertEquals(-1f, clock.loadingWave, 0f)
            } else {
                assertEquals(1f, reveal, 0f)
                assertEquals(((frame - 200) % 180) / 180f, clock.loadingWave, .00001f)
            }
        }
    }

    @Test fun loadingWavePausesWhenWindowLosesFocus() {
        val clock = KidIntroClock()
        for (frame in 0..275) clock.advance(frame * 16L)
        val phase = clock.loadingWave
        clock.pause()
        assertEquals(1f, clock.advance(20000L), 0f)
        assertEquals(phase, clock.loadingWave, 0f)
    }

    @Test fun firstDrawAndStallsCannotSkipAnimation() {
        val clock = KidIntroClock()
        assertEquals(0f, clock.advance(9000), 0f)
        assertEquals(.025f, clock.advance(15000), 0f)
        clock.pause()
        assertEquals(.025f, clock.advance(60000), 0f)
    }

    @Test fun completesAfterVisibleFramesAndStaysComplete() {
        val clock = KidIntroClock()
        for (i in 0..200) assertEquals(i / 200f, clock.advance(i * 16L), .00001f)
        assertEquals(1f, clock.advance(4000), 0f)
    }
}
