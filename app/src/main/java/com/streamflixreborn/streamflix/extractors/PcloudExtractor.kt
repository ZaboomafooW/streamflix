package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.ProviderRateLimit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.io.IOException

class PcloudExtractor : Extractor() {
    override val name = "Pcloud"
    override val mainUrl = "https://u.pcloud.link"

    private interface Service {
        @GET("getpublinkdownload")
        suspend fun download(@Query("code") code: String, @Query("fileid") fileId: Long?): PcloudLink
    }

    private companion object {
        val service by lazy {
            Retrofit.Builder().baseUrl("https://api.pcloud.com/")
                .addConverterFactory(GsonConverterFactory.create())
                .build().create(Service::class.java)
        }
    }

    override suspend fun extract(link: String): Video {
        val (code, id) = pcloudIdentity(link)
        return service.download(code, id).video()
    }
}

internal fun pcloudIdentity(link: String): Pair<String, Long?> {
    val url = requireNotNull(link.toHttpUrlOrNull())
    require(url.host == "u.pcloud.link")
    val code = requireNotNull(url.queryParameterValues("code").singleOrNull()?.takeIf { it.isNotBlank() })
    val ids = url.queryParameterValues("fileid")
    val id = if (ids.isEmpty()) null else requireNotNull(ids.singleOrNull()?.toLongOrNull()?.takeIf { it > 0 })
    return code to id
}

internal data class PcloudLink(val result: Int?, val hosts: List<String>?, val path: String?) {
    fun video(): Video {
        when (result) {
            0 -> Unit
            1000, 2000 -> throw SecurityException("pCloud authorization required")
            4000 -> throw ProviderRateLimit("pCloud rate limit")
            2009 -> throw java.io.FileNotFoundException("pCloud file missing")
            5002 -> throw IOException("pCloud temporarily unavailable")
            else -> throw IllegalArgumentException("Invalid pCloud response")
        }
        require(path != null && path.startsWith("/") && !path.startsWith("//"))
        val sources = hosts.orEmpty().distinct().take(3).map { host ->
            require(host.matches(Regex("[a-zA-Z0-9.-]+")))
            val url = requireNotNull("https://$host$path".toHttpUrlOrNull())
            Video(source = url.toString())
        }
        require(sources.isNotEmpty())
        return sources.first().copy(alternateSources = sources.drop(1))
    }
}
