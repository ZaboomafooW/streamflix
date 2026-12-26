package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.Provider
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class PlaybackReliabilityTest {
    private val movie = Video.Type.Movie("1", "fixture", "", "", null)
    private fun episode(number: Int) = Video.Type.Episode("same", number, null, null, null,
        Video.Type.Episode.TvShow("series", "fixture", null, null, null, null),
        Video.Type.Episode.Season(1, null))

    private class Fixtures : Provider by (Proxy.newProxyInstance(Provider::class.java.classLoader,
        arrayOf(Provider::class.java)) { _, method, _ -> error(method.name) } as Provider), FixtureValidation {
        override var language = "en"
        val calls = AtomicInteger()
        val resolutions = AtomicInteger()
        val validations = AtomicInteger()
        var enumerate: suspend () -> List<Video.Server> = {
            listOf(Video.Server("id", "same", "a"), Video.Server("id", "same", "b"))
        }
        var resolve: suspend (Video.Server) -> Video = { Video(it.src) }
        var checkMedia: suspend (Video) -> Boolean = { true }
        override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
            calls.incrementAndGet()
            return enumerate()
        }
        override suspend fun getVideo(server: Video.Server): Video {
            resolutions.incrementAndGet()
            return resolve(server)
        }
        override suspend fun validate(media: Video): Boolean {
            validations.incrementAndGet()
            return checkMedia(media)
        }
    }

    private val provider = Fixtures()
    private fun open(id: String = "1", type: Video.Type = movie) = ServerAvailability.prefetch(provider, id, type)
    private suspend fun StateFlow<ServerAvailability.Result>.done() = withTimeout(3000) { first { it.finished } }

    @After fun reset() {
        ServerAvailability.invalidate()
        ServerAvailability.budget = ServerAvailability.Budget()
        ServerAvailability.timings = null
    }

    @Test fun queuedExpiryResolvesFreshMediaOnce() = runBlocking {
        var now = monotonicMs() - 62_500
        ServerAvailability.budget = ServerAvailability.Budget(now = { now })
        provider.enumerate = { listOf(Video.Server("id", "fixture")) }
        provider.resolve = { Video("media-${provider.resolutions.get()}") }
        provider.checkMedia = { now = monotonicMs(); true }
        val published = open().done().servers.single()
        assertEquals("media-2", published.video?.source)
        assertEquals(2, provider.validations.get())
    }

    @Test fun repeatedExpiryStopsAfterOneRefresh() = runBlocking {
        var now = monotonicMs()
        ServerAvailability.budget = ServerAvailability.Budget(now = { now })
        provider.enumerate = { listOf(Video.Server("id", "fixture")) }
        provider.checkMedia = { now += 62_500; true }
        provider.resolve = { Video("media") }
        assertTrue(open().done().servers.isEmpty())
        assertEquals(2, provider.resolutions.get())
    }

    @Test fun t03t21PreparationFailureEnds() = runBlocking {
        provider.checkMedia = { false }
        val result = open().done()
        assertTrue(result.servers.isEmpty())
        assertTrue(result.error is java.io.IOException)
        assertTrue(result.failures.any { it.stage == "validation" })
        assertFalse(result.confirmedMissing)
    }

    @Test fun t08t22FailedResolutionEvictedWithoutInvalidatingSiblingOrRefresh() = runBlocking {
        val first = open().done().servers
        assertEquals(2, first.size)
        ServerAvailability.outcome(first.first(), Outcome.FAILED)
        assertSame(first.last(), open().done().servers.single())
        assertEquals(2, provider.resolutions.get())
        ServerAvailability.invalidate()
        val fresh = open().done().servers
        ServerAvailability.outcome(first.last(), Outcome.FAILED)
        assertEquals(2, open().done().servers.size)
        assertNotSame(first.last(), fresh.last())
    }

    @Test fun terminalHandoffKeepsExactPreparedObjectsAndDoesNotRepeatDiscovery() = runBlocking {
        val first = open().done()
        // This deliberately reacquires as soon as the terminal publication is visible;
        // job completion/cache insertion need not have run yet.
        val second = open().done()
        assertEquals(1, provider.calls.get())
        assertEquals(first.servers.map { it.selectionId }, second.servers.map { it.selectionId })
        first.servers.zip(second.servers).forEach { (before, after) -> assertSame(before, after) }
    }

    @Test fun retryDuringFailedTerminalHandoffStartsFreshDiscovery() {
        provider.checkMedia = { false }
        // Hold the completion callback outside the registry until the retry joins.
        val retry = synchronized(ServerAvailability) {
            val failed = open()
            assertTrue(runBlocking { failed.done() }.servers.isEmpty())
            provider.checkMedia = { true }
            open().also { assertNotSame(failed, it) }
        }
        assertEquals(2, runBlocking { retry.done() }.servers.size)
        assertEquals(2, provider.calls.get())
    }

    @Test fun t08AgeStartsAtResolution() {
        val candidate = PlaybackCandidate(1, 0, "one")
        candidate.resolved(20)
        candidate.record(Outcome.PREPARED)
        candidate.record(Outcome.CONFIRMED)
        assertTrue(candidate.reusable(60_019))
        assertFalse(candidate.reusable(60_020))
        assertEquals(Outcome.EXPIRED, candidate.outcome)
    }

    @Test fun t13t14AbandonedPreparationReleasesPermit() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        provider.checkMedia = {
            entered.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        }
        ServerAvailability.budget = ServerAvailability.Budget(2000, 150, 60)
        val result = open()
        withTimeout(1000) { entered.await() }
        delay(250)
        assertEquals(ServerAvailability.Availability.CANCELLED, result.done().availability)
        withTimeout(1000) { stopped.await() }
        provider.checkMedia = { true }
        assertEquals(2, open().done().servers.size)
    }

    @Test fun t13t16HandoffAndOneConsumerLeaving() = runBlocking {
        val release = CompletableDeferred<Unit>()
        provider.enumerate = { release.await(); listOf(Video.Server("s", "s", "a")) }
        ServerAvailability.budget = ServerAvailability.Budget(2500, 200, 80)
        val detail = open()
        val other = launch(start = CoroutineStart.UNDISPATCHED) {
            ServerAvailability.playback(provider, "1", movie).collect()
        }
        val demand = async(start = CoroutineStart.UNDISPATCHED) {
            ServerAvailability.playback(provider, "1", movie).first { it.finished }
        }
        other.cancelAndJoin()
        delay(300)
        assertFalse(detail.value.finished)
        release.complete(Unit)
        assertSame(detail.done(), demand.await())
        assertEquals(1, provider.calls.get())
    }

    @Test fun t17EpisodeAndLanguageIsolation() = runBlocking {
        val one = open(type = episode(1))
        val two = open(type = episode(2))
        assertNotSame(one, two)
        ServerAvailability.outcome(one.done().servers.first(), Outcome.FAILED)
        assertEquals(2, two.done().servers.size)
        provider.language = "fr"
        assertEquals(2, open(type = episode(1)).done().servers.size)
        assertEquals(3, provider.calls.get())
    }

    @Test fun t18InvalidationDuringPreparation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        provider.checkMedia = { entered.complete(Unit); awaitCancellation() }
        val old = open()
        withTimeout(2000) { entered.await() }
        ServerAvailability.invalidate()
        assertEquals(ServerAvailability.Availability.CANCELLED, old.done().availability)
        provider.checkMedia = { true }
        assertEquals(2, open().done().servers.size)
        assertEquals(2, provider.calls.get())
    }

    @Test fun unsupportedProviderResponseDoesNotSuppressSiblingOrProveAbsence() = runBlocking {
        provider.resolve = { if (it.src == "a") throw UnsupportedProviderResponse() else Video(it.src) }
        val result = open().done()
        assertEquals(listOf("b"), result.servers.map { it.src })
        assertEquals("unsupported-response", result.failures.single().kind)
        assertFalse(result.confirmedMissing)
        assertNull(result.error)
    }

    @Test fun t19ResourceMissingTimeoutAndEmptyAreNotCatalogEvidence() = runBlocking {
        provider.resolve = { throw java.io.FileNotFoundException() }
        assertFalse(open().done().confirmedMissing)
        provider.enumerate = { emptyList() }
        assertEquals(ServerAvailability.Availability.NO_ELIGIBLE_MEDIA, open("empty").done().availability)
        assertTrue(ServerAvailability.Result(finished = true, catalogAbsent = true).confirmedMissing)
        assertFalse(ServerAvailability.Result(finished = true, error = CancellationException()).confirmedMissing)
    }

    @Test fun t21QueueAndExecutionShareDeadline() = runBlocking {
        ServerAvailability.budget = ServerAvailability.Budget(800, 3000, 100)
        val release = CompletableDeferred<Unit>()
        provider.enumerate = {
            // Simulate three non-cooperative calls holding all discovery permits.
            withContext(NonCancellable) { release.await() }
            emptyList()
        }
        try {
            val results = (1..5).map { open("queued$it") }
            results.forEach { assertTrue(it.done().error is java.net.SocketTimeoutException) }
            assertEquals(3, provider.calls.get())
        } finally {
            release.complete(Unit)
        }
    }

    @Test fun t24CompletionOrderAndAlternatives() = runBlocking {
        for (slow in listOf("a", "b")) {
            val gate = CompletableDeferred<Unit>()
            provider.resolve = {
                if (it.src == slow) gate.await()
                Video(it.src, alternateSources = listOf(Video(it.src), Video(it.src + "2")))
            }
            val session = open(slow)
            val early = withTimeout(1500) { session.first { it.servers.isNotEmpty() } }
            assertNotEquals(slow, early.servers.first().src)
            gate.complete(Unit)
            val all = session.done().servers
            assertEquals(listOf("a", "a2", "b", "b2"), all.map { it.video?.source })
            assertEquals(4, all.map { it.selectionId }.distinct().size)
            ServerAvailability.outcome(all[0], Outcome.FAILED)
            assertEquals(all.drop(1).map { it.selectionId }, open(slow).done().servers.map { it.selectionId })
        }
        assertEquals(8, provider.validations.get())
    }

    @Test fun oneValidationExceptionCannotCancelItsSibling() = runBlocking {
        provider.checkMedia = { if (it.source == "a") throw java.io.IOException() else true }
        val result = open().done()
        assertEquals(1, result.servers.size)
        assertTrue(result.failures.any { it.stage == "validation" })
        assertFalse(result.confirmedMissing)
    }

    @Test fun syntheticColdWarmAndEviction() = runBlocking {
        val stages = java.util.concurrent.CopyOnWriteArrayList<ServerAvailability.Timing>()
        ServerAvailability.timings = { stages.add(it) }
        provider.checkMedia = { delay(2); true }
        val cold = mutableListOf<Long>()
        val warm = mutableListOf<Long>()
        val fallback = mutableListOf<Long>()
        repeat(35) { n ->
            val id = "bench$n"
            val start = System.nanoTime()
            val session = open(id)
            val prepared = session.done().servers
            val ready = System.nanoTime()
            check(open(id).done().servers.first() === prepared.first())
            val hit = System.nanoTime()
            ServerAvailability.outcome(prepared.first(), Outcome.FAILED)
            check(open(id).done().servers.single() === prepared.last())
            val recovered = System.nanoTime()
            if (n >= 5) {
                cold.add((ready - start) / 1000)
                warm.add((hit - ready) / 1000)
                fallback.add((recovered - hit) / 1000)
            }
        }
        fun stats(name: String, values: List<Long>) {
            val sorted = values.sorted()
            println("STAGE $name us n=${values.size} median=${sorted[(values.size-1)/2]} p95=${sorted[(values.size*95-1)/100]}")
        }
        stats("cold", cold)
        stats("warm", warm)
        stats("invalidate-to-sibling", fallback)
        for (name in listOf("session", "resolution", "validation")) {
            val samples = stages.filter { it.stage == name }.takeLast(if (name == "session") 30 else 60)
            stats("$name-queue", samples.map { it.queuedUs })
            stats("$name-execution", samples.map { it.executionUs })
        }
        assertEquals(35, provider.calls.get())
        assertEquals(70, provider.resolutions.get())
        assertEquals(70, provider.validations.get())
    }
}
