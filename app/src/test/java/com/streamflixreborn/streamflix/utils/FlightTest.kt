package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.Provider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class FlightTest {
    @Test fun concurrentConsumersShareOneProviderCallAndEmptyResponsesExpire() = runBlocking {
        val calls = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val provider = Proxy.newProxyInstance(Provider::class.java.classLoader, arrayOf(Provider::class.java)) { obj, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(obj)
                "equals" -> obj === args?.first()
                "getLanguage" -> "en"
                "getServers" -> {
                    calls.incrementAndGet()
                    started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    emptyList<Video.Server>()
                }
                else -> error(method.name)
            }
        } as Provider
        val movie = Video.Type.Movie("1", "fixture", "", "", null)
        val first = ServerAvailability.prefetch(provider, "1", movie)
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val consumers = List(32) { async(Dispatchers.Default) { ServerAvailability.prefetch(provider, "1", movie, true) } }.awaitAll()
            consumers.forEach { assertSame(first, it) }
            assertEquals(1, calls.get())
            release.countDown()
            assertNull(withTimeout(5000) { first.first { it.finished } }.error)
            val next = withTimeout(5000) {
                var current = first
                while (current === first) { yield(); current = ServerAvailability.prefetch(provider, "1", movie) }
                current
            }
            withTimeout(5000) { next.first { it.finished } }
            assertEquals(2, calls.get())
        } finally {
            release.countDown()
            ServerAvailability.invalidate()
        }
    }
}
