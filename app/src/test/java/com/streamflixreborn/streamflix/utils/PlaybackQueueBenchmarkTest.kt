package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.Provider
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test

/** Also runs unmodified at 99ec4634. Dispatch includes coordinator overhead before provider entry. */
class PlaybackQueueBenchmarkTest {
    @Test fun queuedDiscovery() = runBlocking {
        val starts = ConcurrentHashMap<String, Long>()
        val joins = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CountDownLatch>()
        val calls = AtomicInteger()
        val movie = Video.Type.Movie("fixture", "fixture", "", "", null)
        val provider = Proxy.newProxyInstance(Provider::class.java.classLoader, arrayOf(Provider::class.java)) { obj, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(obj)
                "equals" -> obj === args?.first()
                "getLanguage" -> "en"
                "getServers" -> {
                    calls.incrementAndGet()
                    starts[args!![0] as String] = System.nanoTime()
                    // Keep the flight active until the intended consumers have actually joined.
                    joins[args!![0] as String]?.let { check(it.await(2, java.util.concurrent.TimeUnit.SECONDS)) }
                    Thread.sleep(12)
                    emptyList<Video.Server>()
                }
                else -> error(method.name)
            }
        } as Provider
        val waits = mutableListOf<Long>()
        repeat(25) { run ->
            val batch = (0..5).map { slot ->
                val id = "$run-$slot"
                joins[id] = java.util.concurrent.CountDownLatch(1)
                val start = System.nanoTime()
                val flow = ServerAvailability.prefetch(provider, id, movie)
                repeat(3) { check(flow === ServerAvailability.prefetch(provider, id, movie)) }
                joins.remove(id)!!.countDown()
                Triple(id, start, flow)
            }
            batch.forEach { (id, start, flow) ->
                withTimeout(3000) { flow.first { it.finished } }
                if (run >= 5) waits.add((starts.getValue(id) - start) / 1000)
            }
        }
        waits.sort()
        println("QUEUE dispatch us n=120 median=${waits[59]} p95=${waits[113]} calls=${calls.get()}")
        check(calls.get() == 150)
    }
}
