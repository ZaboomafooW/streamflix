package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.*
import com.streamflixreborn.streamflix.providers.Provider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

class ProviderBenchmarkTest {
    @Test fun measure() = runBlocking {
        val joins = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CountDownLatch>()
        val calls = AtomicInteger()
        val searches = AtomicInteger()
        val movie = Video.Type.Movie("1", "fixture", "", "2020", "tt123")
        val provider = Proxy.newProxyInstance(Provider::class.java.classLoader, arrayOf(Provider::class.java)) { obj, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(obj)
                "equals" -> obj === args?.first()
                "getLanguage" -> "en"
                "search" -> {
                    searches.incrementAndGet()
                    listOf(Movie(id = "native", title = "fixture", imdbId = "tt123"))
                }
                "getServers" -> {
                    calls.incrementAndGet()
                    // Keep the flight active until the intended consumers have actually joined.
                    joins[args!![0] as String]?.let { check(it.await(2, java.util.concurrent.TimeUnit.SECONDS)) }
                    Thread.sleep(2)
                    emptyList<Video.Server>()
                }
                else -> error(method.name)
            }
        } as Provider
        val samples = mutableMapOf<String, MutableList<Long>>()
        suspend fun time(label: String, action: suspend () -> Unit) {
            val start = System.nanoTime()
            action()
            samples.getOrPut(label) { mutableListOf() }.add((System.nanoTime() - start) / 1000)
        }
        repeat(55) { n ->
            time("lookup") { check(MatchedSources.lookup(provider, movie).isEmpty()) }
            time("discovery") {
                joins["$n"] = java.util.concurrent.CountDownLatch(1)
                val result = ServerAvailability.prefetch(provider, "$n", movie)
                repeat(15) { check(ServerAvailability.prefetch(provider, "$n", movie) === result) }
                joins.remove("$n")!!.countDown()
                check(withTimeout(3000) { result.first { it.finished } }.servers.isEmpty())
            }
            val pending = ServerAvailability.prefetch(provider, "cancel$n", movie)
            time("invalidate") {
                ServerAvailability.invalidate()
                withTimeout(3000) { pending.first { it.finished } }
            }
            if (n == 4) samples.clear()
        }
        samples.forEach { (name, values) ->
            val ordered = values.sorted()
            println("BENCH $name us median=${ordered[24]} p95=${ordered[47]}")
        }
        println("BENCH searches=$searches calls=$calls")
    }
}
