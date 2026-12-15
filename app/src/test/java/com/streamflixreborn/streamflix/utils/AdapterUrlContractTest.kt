package com.streamflixreborn.streamflix.utils

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class AdapterUrlContractTest {
    @Test fun exactNumericIndexAndSignedPath() {
        for (index in 0..13) assertEquals(index, numericServerIndex("https://fixture.test/api?sr=$index"))
        for (query in listOf("", "sr=1&sr=10", "sr=01", "sr=14", "sr=-1", "sr=1a")) {
            assertThrows(UnsupportedProviderResponse::class.java) { numericServerIndex("https://fixture.test/api?$query") }
        }
        assertEquals("video/mp4", mediaPathMime("https://fixture.test/a.mp4?token=.m3u8"))
        assertNull(mediaPathMime("https://fixture.test/a?token=.mp4"))
    }
    @Test fun roundTripOpaqueValues() {
        for (input in listOf("A&B #2", "A+B", "%", "Unicode 한", "\"quote\"", "a\nb", "a\\b")) {
            val url = encodedQueryUrl("https://fixture.test/api", "title" to input, "tmdbId" to "123").toHttpUrl()
            assertEquals(input, url.queryParameter("title"))
            assertEquals("123", url.queryParameter("tmdbId"))
        }
    }
}
