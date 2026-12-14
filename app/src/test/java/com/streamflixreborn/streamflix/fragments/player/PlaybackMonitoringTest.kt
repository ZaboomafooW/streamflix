package com.streamflixreborn.streamflix.fragments.player

import org.junit.Assert.*
import org.junit.Test

class PlaybackMonitoringTest {
    @Test fun t01t02t04RenderingAndProgressAreBothRequired() {
        var clock = 0L
        val tracker = PlaybackConfirmationTracker { clock }
        repeat(60) {
            clock += 250
            assertFalse(tracker.sample(true, clock))
        }
        tracker.firstFrame()
        repeat(60) {
            clock += 250
            assertFalse(tracker.sample(true, 0))
        }
        repeat(39) {
            clock += 250
            assertFalse(tracker.sample(true, (it + 1) * 250L))
        }
        clock += 250
        assertTrue(tracker.sample(true, 10000))
        assertFalse(tracker.sample(true, 10500))
    }

    @Test fun t05t07NoRenderFailsOnlyOnceEvenWhenAudioAdvances() {
        val monitor = PlaybackWatchdog(Deadlines(500, 1000))
        assertNull(monitor.poll(0, true, false, true, 0))
        assertEquals(PlaybackTimeout.Stage.FIRST_FRAME, monitor.poll(500, true, false, true, 500)?.stage)
        assertNull(monitor.poll(9000, true, false, false, 500))
    }

    @Test fun t06BufferingOrFrozenPlayingFailsAfterProgress() {
        for (playing in listOf(false, true)) {
            val monitor = PlaybackWatchdog(Deadlines(500, 1000))
            for (now in 0L..12000 step 250) assertNull(monitor.poll(now, true, true, true, now))
            assertNull(monitor.poll(12999, true, true, playing, 12000))
            assertEquals(PlaybackTimeout.Stage.PROGRESS, monitor.poll(13000, true, true, playing, 12000)?.stage)
        }
    }

    @Test fun t09t10t15PauseSuppressionSeekAndLifecycleInterruptBothClocks() {
        val monitor = PlaybackWatchdog(Deadlines(100, 100))
        repeat(4) {
            val now = it * 10000L
            assertNull(monitor.poll(now, true, true, false, 0))
            assertNull(monitor.poll(now + 5000, false, true, false, 0))
            assertNull(monitor.poll(now + 6000, true, true, false, 0))
            monitor.interrupt()
        }
    }

    @Test fun t23EditionPolicy() {
        assertEquals(listOf("ja", "en"), audioOrder("ja", false))
        assertEquals(listOf("en", "ja"), audioOrder("ja", true))
    }

    @Test fun t11t12t22RepreparingSameValueRetiresEveryPreviousGeneration() {
        data class Token(val media: String)
        val owner = AttemptOwner<Token>()
        val tokens = List(20) { Token("same") }
        for ((index, attempt) in tokens.withIndex()) {
            owner.install(attempt)
            tokens.take(index).forEach(owner::retire)
            assertEquals(1, tokens.count(owner::owns))
            assertTrue(owner.owns(attempt))
        }
        owner.clear()
        owner.clear()
        assertFalse(tokens.any(owner::owns))
    }
}
