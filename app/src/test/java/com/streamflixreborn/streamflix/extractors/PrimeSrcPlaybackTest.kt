package com.streamflixreborn.streamflix.extractors

import com.google.gson.Gson
import com.streamflixreborn.streamflix.utils.ServerAvailability
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class PrimeSrcPlaybackTest {
    @Test fun duplicateHostNamesRetainEveryDistinctResolutionKey() {
        // Redacted shape of the nine-row movie response. Audio labels are not track evidence.
        val names = listOf("Filemoon", "Filemoon", "Filemoon", "Filemoon", "Vidmoly",
            "Vinovo", "Vidara", "Streamplay", "VidsST")
        val rows = names.mapIndexed { i, name ->
            """{"name":"$name","key":"redacted-$i","quality":null,"audio_language":"en","audio_type":"orig"}"""
        }
        val response = Gson().fromJson("""{"servers":[${rows.joinToString()}]}""",
            PrimeSrcExtractor.ServersResponse::class.java)
        val prime = PrimeSrcExtractor()
        val candidates = response.candidates(prime.mainUrl)
        assertEquals(9, candidates.map { it.id }.distinct().size)
        assertEquals(9, candidates.map { it.name }.distinct().size)
        candidates.forEachIndexed { index, server ->
            val url = server.src.toHttpUrl()
            assertEquals("/api/v1/l", url.encodedPath)
            assertEquals("redacted-$index", url.queryParameter("key"))
            assertSame(prime, selectExtractor(server.src, server, listOf(prime)))
            assertNull(server.video)
        }
    }

    @Test fun linkRefusalIsNeitherPlaybackNorCatalogAbsence() {
        val error = HttpException(Response.error<Unit>(403, "{}".toResponseBody()))
        val failure = ServerAvailability.classify(1L, 1, "extraction", error)
        assertEquals(403, failure.status)
        assertEquals("authorization", failure.kind)
        val result = ServerAvailability.Result(finished = true, failures = listOf(failure))
        assertEquals(ServerAvailability.Availability.TEMPORARY_FAILURE, result.availability)
        assertFalse(result.confirmedMissing)
        assertTrue(result.servers.isEmpty())
    }
}
