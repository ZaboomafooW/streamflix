package com.streamflixreborn.streamflix.utils

import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.Response
import java.io.IOException
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class MetadataHttpFailure(val status: Int) : IOException("Metadata HTTP $status")
internal data class MetadataText(val url: HttpUrl, val text: String)

internal fun sameHttpsOrigin(base: HttpUrl, reference: String): HttpUrl {
    if (reference.isBlank()) throw UnsupportedProviderResponse()
    val url = base.resolve(reference) ?: throw UnsupportedProviderResponse()
    if (!url.isHttps || url.host != base.host || url.port != base.port ||
        url.username.isNotEmpty() || url.password.isNotEmpty()) throw UnsupportedProviderResponse()
    return url
}

/** Bound decoded metadata only; media byte streams use Media3's own data source. */
internal suspend fun readMetadata(call: Call, limit: Int = 2 * 1024 * 1024): MetadataText =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val metadata = response.use {
                        if (!it.isSuccessful) throw MetadataHttpFailure(it.code)
                        val body = it.body ?: throw UnsupportedProviderResponse()
                        if (body.contentLength() > limit) throw UnsupportedProviderResponse()
                        val output = ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        val input = body.byteStream()
                        while (true) {
                            val count = input.read(chunk)
                            if (count < 0) break
                            if (output.size() + count > limit) throw UnsupportedProviderResponse()
                            output.write(chunk, 0, count)
                        }
                        MetadataText(it.request.url, output.toString((body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8).name()))
                    }
                    if (continuation.isActive) continuation.resume(metadata)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        })
    }
