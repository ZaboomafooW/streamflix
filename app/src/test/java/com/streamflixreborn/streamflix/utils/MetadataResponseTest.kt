package com.streamflixreborn.streamflix.utils

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class MetadataResponseTest {
    @Test fun originAndCredentialsAreNotInferredFromResponse() {
        val base = "https://fixture.test/".toHttpUrl()
        assertEquals("https://fixture.test/episode?a=1%26b", sameHttpsOrigin(base, "/episode?a=1%26b").toString())
        for (bad in listOf("", "http://fixture.test/a", "https://other.test/a", "https://u:p@fixture.test/a", "https://fixture.test:444/a")) {
            assertThrows(UnsupportedProviderResponse::class.java) { sameHttpsOrigin(base, bad) }
        }
    }

    @Test fun configurationCannotCarrySecretsOrIntroduceSearchSegments() {
        assertEquals("https://custom.test:8443/api/", configuredBaseUrl("https://custom.test:8443/api"))
        for (bad in listOf("http://custom.test", "https://u:p@custom.test", "https://custom.test/?key=x", "https://custom.test/#x")) {
            assertThrows(UnsupportedProviderResponse::class.java) { configuredBaseUrl(bad) }
        }
        val value = "A/B %2F?#한국"
        assertEquals(value, "https://fixture.test/${subtitlePathValue(value)}".toHttpUrl().pathSegments.single())
    }

    @Test fun statusLimitAndCancellationRemainDistinct() = runBlocking {
        val request = Request.Builder().url("https://fixture.test/metadata").build()
        fun call(status: Int, text: String) = OkHttpClient.Builder().addInterceptor {
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture").body(text.toResponseBody()).build()
        }.build().newCall(request)
        assertEquals("ok", readMetadata(call(200, "ok"), 2).text)
        assertTrue(runCatching { readMetadata(call(200, "123"), 2) }.exceptionOrNull() is UnsupportedProviderResponse)
        for ((status, expected) in mapOf(401 to "authorization", 403 to "authorization",
            404 to "missing", 410 to "missing", 429 to "rate-limit", 503 to "http")) {
            val error = runCatching { readMetadata(call(status, "secret")) }.exceptionOrNull()!!
            val failure = ServerAvailability.classify(1, 1, "lookup", error)
            assertEquals(expected, failure.kind)
            assertFalse(failure.toString().contains("secret"))
        }
        val started = CompletableDeferred<Unit>()
        val hold = java.util.concurrent.CountDownLatch(1)
        val blocked = OkHttpClient.Builder().addInterceptor {
            started.complete(Unit)
            hold.await(5, java.util.concurrent.TimeUnit.SECONDS)
            throw java.io.IOException()
        }.build().newCall(request)
        try {
            val job = launch { readMetadata(blocked) }
            withTimeout(5000) { started.await() }
            job.cancelAndJoin()
            assertTrue(blocked.isCanceled())
        } finally { hold.countDown() }
    }
}
