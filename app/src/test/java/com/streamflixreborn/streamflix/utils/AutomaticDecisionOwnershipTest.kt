package com.streamflixreborn.streamflix.utils

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class AutomaticDecisionOwnershipTest {
    @Test fun alreadyPublishedPreferredIsVisibleAtDeadline() = runBlocking {
        val owner = Any()
        val states = MutableStateFlow(owner)
        val published = MutableStateFlow(false)
        val window = AudioPreferenceWindow()
        window.observeFallback(0)
        published.value = true
        awaitDecisionChange(published, states, owner, window.remaining(4000)) { it }
        assertTrue(published.value)
        assertTrue(window.mayDispatch(4000, true, published.value, false, true))
        window.close()
        assertEquals(0L, window.remaining(4001))
    }

    @Test fun manualOrEpisodeReplacementReleasesWaitWithoutDispatch() = runBlocking {
        withTimeout(5000) {
            val owner = Any()
            val states = MutableStateFlow(owner)
            val published = MutableStateFlow(false)
            val entered = CompletableDeferred<Unit>()
            var dispatches = 0
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) {
                entered.complete(Unit)
                awaitDecisionChange(published, states, owner, null) { it }
                if (states.value === owner && published.value) dispatches++
            }
            entered.await()
            states.value = Any()
            published.value = true
            waiting.join()
            assertEquals(0, dispatches)
        }
    }

    @Test fun cancelledWaitCannotDispatchOnLatePublication() = runBlocking {
        withTimeout(5000) {
            val owner = Any()
            val states = MutableStateFlow(owner)
            val published = MutableStateFlow(false)
            var dispatches = 0
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) {
                awaitDecisionChange(published, states, owner, null) { it }
                dispatches++
            }
            waiting.cancelAndJoin()
            published.value = true
            assertEquals(0, dispatches)
        }
    }
}
