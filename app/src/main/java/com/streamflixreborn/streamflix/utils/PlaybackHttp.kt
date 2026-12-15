package com.streamflixreborn.streamflix.utils

import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.streamflixreborn.streamflix.models.Video
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request

internal object PlaybackHttp {
    internal fun scoped(request: Request, current: Video?): Request {
        val url = request.url
        val master = current?.source?.takeUnless { it.startsWith("data:") }?.toHttpUrlOrNull()
        val same = master != null && url.scheme == master.scheme && url.host == master.host && url.port == master.port
        if (same) {
            val token = current?.segmentToken?.encodedQuery
            // A child can carry its own signature. Only supply the inherited token
            // to unsigned children or refresh the master's original query.
            return if (token != null && (url.encodedQuery == null || url.encodedQuery == master?.encodedQuery))
                request.newBuilder().url(url.newBuilder().encodedQuery(token).build()).build()
            else request
        }
        val builder = request.newBuilder()
        val safe = setOf("user-agent", "accept", "accept-language", "origin", "referer", "range")
        current?.headers.orEmpty().keys.filterNot { it.lowercase() in safe }.forEach { builder.removeHeader(it) }
        for (name in listOf("Cookie", "Authorization", "Proxy-Authorization", "X-Api-Key"))
            builder.removeHeader(name)
        for (name in listOf("Referer", "Origin")) {
            val value = request.header(name) ?: continue
            val parsed = value.toHttpUrlOrNull()
            if (parsed == null || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) builder.removeHeader(name)
            else if (parsed.query != null || parsed.fragment != null)
                builder.header(name, parsed.newBuilder().query(null).fragment(null).build().toString())
        }
        return builder.build()
    }

    fun factory(video: () -> Video?): OkHttpDataSource.Factory {
        // Network interceptors run again for each redirect, after cookie handling.
        val client = NetworkClient.default.newBuilder().followSslRedirects(false)
            .addNetworkInterceptor(Interceptor { chain ->
                chain.proceed(scoped(chain.request(), video()))
            }).build()
        return OkHttpDataSource.Factory(client)
    }
}
