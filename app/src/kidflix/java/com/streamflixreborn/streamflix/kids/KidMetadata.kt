package com.streamflixreborn.streamflix.kids

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A missing resource is distinct from a failed lookup. Never include a request URL in diagnostics. */
internal suspend fun Call.metadataBody(): String? = suspendCancellableCoroutine { pending ->
    val call = this
    call.timeout().timeout(12, TimeUnit.SECONDS)
    pending.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            pending.resumeWith(Result.failure(IOException("Metadata transport failed", e)))
        }

        override fun onResponse(call: Call, response: Response) {
            pending.resumeWith(runCatching {
                response.use {
                    when {
                        it.code == 404 -> null
                        !it.isSuccessful -> throw IOException("Metadata HTTP ${it.code}")
                        else -> it.body?.string()?.takeIf(String::isNotBlank)
                            ?: throw IOException("Empty metadata")
                    }
                }
            })
        }
    })
}

internal fun checkedPage(requested: Int, returned: Int, pages: Int, hasResults: Boolean): Int {
    if (requested !in 1..500 || returned != requested || pages < 0 || !hasResults) {
        throw IOException("Incomplete discovery page")
    }
    return if (requested < minOf(500, pages)) requested + 1 else 0
}
