package com.streamflixreborn.streamflix.utils

import org.junit.Test

/** Copy into the JVM test source set on either revision. Never talks to a service. */
class CatalogProbeTest {
    @Test fun scorePage() {
        // Visibility changed between revisions. Invoke the same four-argument method on both.
        val method = TmdbUtils::class.java.declaredMethods.single {
            it.name.substringBefore('$') == "scoreCandidate" && it.parameterCount == 4
        }.apply { isAccessible = true }
        val page = listOf("Spider-Man", "Spider-Man Shorts", "Spider-Man", "Spider Man") +
            List(16) { "Other title $it" }
        val timings = mutableListOf<Long>()
        repeat(220) { n ->
            val start = System.nanoTime()
            val scores = page.mapIndexed { i, title ->
                method.invoke(TmdbUtils, listOf(title), "Spider-Man", 2026, if (i == 2) 1993 else 2026) as Int
            }
            if (n >= 20) timings.add((System.nanoTime() - start) / 1000)
            check(scores.first() == scores.maxOrNull())
            if (n == 219) println("PAGE first four scores=${scores.take(4)}")
        }
        timings.sort()
        println("PAGE us n=200 median=${timings[99]} p95=${timings[189]}")
    }
}
