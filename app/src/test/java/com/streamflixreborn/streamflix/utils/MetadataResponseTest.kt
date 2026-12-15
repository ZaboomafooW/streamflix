package com.streamflixreborn.streamflix.utils

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class MetadataResponseTest {
    @Test fun originAndCredentialsAreNotInferredFromResponse() {
        val base = "https://fixture.test/".toHttpUrl()
        assertEquals("https://fixture.test/episode?a=1%26b", sameHttpsOrigin(base, "/episode?a=1%26b").toString())
        for (bad in listOf("", "http://fixture.test/a", "https://other.test/a", "https://u:p@fixture.test/a", "https://fixture.test:444/a")) {
            assertThrows(UnsupportedProviderResponse::class.java) { sameHttpsOrigin(base, bad) }
        }
    }
}
