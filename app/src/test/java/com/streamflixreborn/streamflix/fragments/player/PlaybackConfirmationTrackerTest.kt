package com.streamflixreborn.streamflix.fragments.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackConfirmationTrackerTest {
    @Test fun `playback is confirmed only after continuous monotonic playing time`() {
        var nowMs = 1_000L
        val tracker = PlaybackConfirmationTracker(
            thresholdMs = 10_000L,
            monotonicNowMs = { nowMs },
        )
        tracker.firstFrame()

        assertFalse(tracker.sample(true, nowMs))
        nowMs = 10_999L
        assertFalse(tracker.sample(true, nowMs))
        nowMs = 11_000L
        assertTrue(tracker.sample(true, nowMs))
        assertFalse(tracker.sample(true, nowMs))
    }

    @Test fun `pause and position discontinuity require a fresh continuous interval`() {
        var nowMs = 0L
        val tracker = PlaybackConfirmationTracker(
            thresholdMs = 10_000L,
            monotonicNowMs = { nowMs },
        )
        tracker.firstFrame()

        assertFalse(tracker.sample(true, nowMs))
        nowMs = 9_000L
        assertFalse(tracker.sample(false, nowMs))
        nowMs = 60_000L // A large seek/timeline jump must be irrelevant to confirmation.
        assertFalse(tracker.sample(true, nowMs))
        nowMs = 69_999L
        assertFalse(tracker.sample(true, nowMs))

        tracker.positionDiscontinuity()
        nowMs = 70_000L
        assertFalse(tracker.sample(true, nowMs))
        nowMs = 79_999L
        assertFalse(tracker.sample(true, nowMs))
        nowMs = 80_000L
        assertTrue(tracker.sample(true, nowMs))
    }
}
