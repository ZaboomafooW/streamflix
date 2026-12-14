package com.streamflixreborn.streamflix.utils

import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class FailureTest {
    @Test fun httpFailuresNeverExposeBodies() {
        for ((status, expected) in mapOf(401 to "authorization", 403 to "authorization", 404 to "missing",
            410 to "missing", 429 to "rate-limit", 500 to "http")) {
            val error = retrofit2.HttpException(retrofit2.Response.error<String>(status, "private-token".toResponseBody()))
            val failure = ServerAvailability.classify(3, 2, "validation", java.io.IOException("secret", error))
            assertEquals(status, failure.status)
            assertEquals(expected, failure.kind)
            assertFalse(failure.toString().contains("secret"))
            assertFalse(failure.toString().contains("private-token"))
        }
    }
    @Test fun distinguishNetworkAndCancellation() {
        for ((error, kind) in listOf(java.net.SocketTimeoutException() to "timeout",
            java.io.IOException() to "transport", IllegalArgumentException() to "metadata",
            kotlinx.coroutines.CancellationException() to "cancelled")) {
            assertEquals(kind, ServerAvailability.classify(1, 1, "discovery", error).kind)
        }
    }
    @Test fun editionDefaults() {
        assertEquals(listOf("en", "ko"), com.streamflixreborn.streamflix.fragments.player.audioOrder("ko", true))
        assertEquals(listOf("ko", "en"), com.streamflixreborn.streamflix.fragments.player.audioOrder("ko", false))
        assertEquals(listOf("en"), com.streamflixreborn.streamflix.fragments.player.audioOrder(null, true))
    }
}
