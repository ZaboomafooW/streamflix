package com.streamflixreborn.streamflix.extractors

import android.util.Log
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.streamflixreborn.streamflix.BuildConfig
import com.streamflixreborn.streamflix.utils.*
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.StringReader
import java.util.concurrent.TimeUnit

// Only fetch bounded player metadata here. Media3 owns all media transfers.
internal object PlayerMetadata {
    private val client by lazy {
        OkHttpClient.Builder().dns(DnsResolver.doh)
            .callTimeout(12, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                sameHttpsOrigin(chain.call().request().url, request.url.toString())
                chain.proceed(request)
            }.build()
    }

    suspend fun get(url: HttpUrl, headers: Map<String, String>): MetadataText {
        val request = Request.Builder().url(url)
        headers.forEach { (key, value) -> request.header(key, value) }
        return readMetadata(client.newCall(request.build()))
    }

    // Read JSON as JSON. Passing a signed URL through an HTML parser can alter its query.
    fun source(body: String): String = JsonReader(StringReader(body)).use { reader ->
        var src: String? = null
        reader.beginObject()
        while (reader.hasNext()) {
            if (reader.nextName() != "src") reader.skipValue()
            else {
                if (src != null || reader.peek() != JsonToken.STRING) throw UnsupportedProviderResponse()
                src = reader.nextString().trim()
            }
        }
        reader.endObject()
        if (reader.peek() != JsonToken.END_DOCUMENT) throw UnsupportedProviderResponse()
        src?.takeIf { it.isNotBlank() } ?: throw UnsupportedProviderResponse()
    }

    suspend fun <T> stage(label: String, block: suspend () -> T): T {
        try {
            return block().also { if (BuildConfig.DEBUG) Log.d("TvExtractors", "$label ok") }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            val reason = if (e is MetadataHttpFailure) "HTTP ${e.status}" else e.javaClass.simpleName
            if (BuildConfig.DEBUG) Log.w("TvExtractors", "$label failed $reason")
            throw e
        }
    }
}
