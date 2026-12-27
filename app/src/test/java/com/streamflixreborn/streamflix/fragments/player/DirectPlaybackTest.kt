package com.streamflixreborn.streamflix.fragments.player

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.utils.selectionId
import com.streamflixreborn.streamflix.utils.sourceAffinityId
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.toList
import org.junit.Assert.*
import org.junit.Test

class DirectPlaybackTest {
    private val movie = Video.Type.Movie("fixture", "fixture", "", "", null)

    private fun provider(list: () -> List<Video.Server>) = Proxy.newProxyInstance(
        Provider::class.java.classLoader, arrayOf(Provider::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "getServers" -> list()
            "getName" -> "fixture"
            else -> throw AssertionError("Unexpected ${method.name}")
        }
    } as Provider

    private suspend fun directServers(provider: Provider, id: String, type: Video.Type): List<Video.Server> {
        val sources = DirectSources()
        return sources.append(discoverDirect(provider, id, type).toList().flatten())
    }

    @Test fun lateBatchesKeepOriginalSelection() {
        val sources = DirectSources()
        val first = Video.Server("id", "first", "first")
        val selected = sources.append(listOf(first)).single()
        val expanded = sources.append(listOf(first.copy(), Video.Server("id", "second", "second")))
        assertEquals(2, expanded.size)
        assertSame(selected, expanded.first())
    }

    @Test fun descriptorsAreAvailableBeforeExtraction() = runBlocking {
        val source = Video.Server("same", "first", "https://fixture.invalid/a")
        val other = Video.Server("same", "second", "https://fixture.invalid/b")
        val attached = Video("https://fixture.invalid/c")
        val owner = provider { listOf(source, other, Video.Server("third", "third").apply { video = attached }) }
        other.resolver = owner
        val servers = directServers(owner, movie.id, movie)
        assertEquals(3, servers.map { it.selectionId }.distinct().size)
        assertSame(owner, servers[1].resolver)
        assertSame(attached, servers.last().video)
        assertSame(servers.last(), directChoice(servers, null))
        assertSame(servers[1], directChoice(servers, servers[1].selectionId))
        assertSame(servers.last(), directChoice(servers, servers.last().sourceAffinityId))
        assertSame(servers.last(), directChoice(servers, "stale"))
        assertNull(directChoice(emptyList(), null))
    }

    @Test fun lookupFailureAllowsFallback() = runBlocking {
        assertTrue(directServers(provider { throw java.io.IOException() }, movie.id, movie).isEmpty())
    }

    @Test(expected = CancellationException::class)
    fun cancellationDoesNotStartFallback() {
        runBlocking { directServers(provider { throw CancellationException() }, movie.id, movie) }
    }

    @Test fun automaticRecoveryPrefersMatchedOwnerAndKeepsManualOverride() {
        val owner = provider { emptyList() }
        val raw = Video.Server("id", "host", "url")
        val matched = ownedDescriptors(owner, listOf(raw)).single()
        assertNull(raw.resolver)
        assertSame(owner, matched.resolver)
        val options = DirectSources().append(listOf(raw, matched))
        assertEquals(2, options.size)
        assertSame(owner, directChoice(options, null)?.resolver)
        assertSame(options.first(), directChoice(options, options.first().selectionId))
    }
}
