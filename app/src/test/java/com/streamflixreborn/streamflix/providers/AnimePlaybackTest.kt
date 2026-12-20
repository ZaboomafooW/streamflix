package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.utils.ServerAvailability
import org.junit.Assert.*
import org.junit.Test

class AnimePlaybackTest {
    @Test fun mkissaEpisodeIdOrdersButDoesNotLockAnEdition() {
        val counts = mapOf("sub" to (1..10).toSet(), "dub" to (1..7).toSet(), "raw" to (1..10).toSet())
        assertEquals(listOf("sub", "dub"), mkissaEditions(3, "sub", counts))
        assertEquals(listOf("dub", "sub"), mkissaEditions(7, "dub", counts))
        assertEquals(listOf("sub"), mkissaEditions(8, "dub", counts))
        assertTrue(mkissaEditions(11, null, counts).isEmpty())
        assertEquals(listOf("dub"), mkissaEditions(1, null, mapOf("dub" to setOf(1))))
    }

    @Test fun nonContiguousEpisodesKeepTheirActualEditionAndNumber() {
        val editions = mapOf("sub" to setOf(4, 2), "dub" to setOf(2, 3), "raw" to setOf(1))
        assertEquals(listOf(2, 3, 4), mkissaEpisodeList(editions))
        assertEquals(listOf("dub"), mkissaEditions(3, "sub", editions))
        assertEquals(listOf("sub"), mkissaEditions(4, "dub", editions))
    }

    @Test fun bothEditionPagesSurviveDeduplication() = kotlinx.coroutines.runBlocking {
        val page = mkissaPage<String>({ it }) { edition ->
            if (edition == "sub") listOf("a", "b", "c") else listOf("a", "d", "e")
        }
        assertEquals(listOf("a", "b", "d", "c", "e"), page)
    }

    @Test fun aFailedEditionDoesNotDiscardTheOther() = kotlinx.coroutines.runBlocking {
        val page = mkissaPage<String>({ it }) { edition ->
            if (edition == "sub") throw java.io.IOException()
            listOf("dub")
        }
        assertEquals(listOf("dub"), page)
    }

    @Test(expected = kotlinx.coroutines.CancellationException::class)
    fun cancellationIsNotAnEmptyPage() {
        kotlinx.coroutines.runBlocking {
            mkissaPage<String>({ it }) { throw kotlinx.coroutines.CancellationException() }
        }
    }

    @Test(expected = MkissaLinkRejected::class)
    fun successfulHttpResponseCanStillRejectEpisodeLookup() {
        val response = com.google.gson.JsonParser.parseString(
            """{"data":{"episode":null},"errors":[{"message":"AA_CRYPTO_MISSING","path":["episode"]}]}"""
        ).asJsonObject
        checkMkissaEpisodeErrors(response.getAsJsonArray("errors").asSequence().map {
            it.asJsonObject.get("message").asString
        })
    }

    @Test fun animePaheKeepsBothEditionsAndQualities() {
        val servers = AnimePaheProvider.editions("""[
            {"audio":"jpn","quality":"1080p","url":"https://example.org/e/a"},
            {"audio":"eng","quality":"720p","url":"https://example.org/e/b"},
            {"audio":"eng","quality":"1080p","url":"https://example.org/e/c"},
            {"audio":"unknown","url":"https://example.org/e/d"}]""")
        assertEquals(3, servers.size)
        assertTrue(servers.first().name.contains("SUB"))
        assertTrue(servers.last().name.contains("English DUB"))
        val media = AnimePaheProvider.playback("""{"proxy_url":"/proxy?url=https%3A%2F%2Fexample.org%2Fa.m3u8"}""")
        assertTrue(media.source.startsWith(AnimePaheProvider.baseUrl + "proxy?"))
        assertEquals("application/x-mpegURL", media.type)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsForeignMediaRelay() {
        AnimePaheProvider.playback("""{"proxy_url":"https://example.org/proxy?url=test"}""")
    }

    @Test fun namedMissesDoNotAnnouncePlayback() {
        val state = ServerAvailability.Result(missedSources = listOf("VixSrc", "Ridoo"))
        assertTrue(state.searchMessage().contains("VixSrc"))
        assertTrue(state.searchMessage().contains("Ridoo"))
        assertFalse(state.searchMessage().contains("Found playback"))
    }
}
