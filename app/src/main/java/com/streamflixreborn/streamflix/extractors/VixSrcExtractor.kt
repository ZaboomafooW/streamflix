package com.streamflixreborn.streamflix.extractors

import android.util.Base64
import android.util.Log
import androidx.media3.common.MimeTypes
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.tanasi.retrofit_jsoup.converter.JsoupConverterFactory
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.DnsResolver
import com.streamflixreborn.streamflix.utils.HlsAudioPreference
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.Url
import okhttp3.Request
import com.streamflixreborn.streamflix.utils.UserPreferences
import java.util.concurrent.TimeUnit

internal fun vixLanguage(url: okhttp3.HttpUrl, fallback: () -> String): String {
    val values = url.queryParameterValues("lang")
    if (values.isEmpty()) return com.streamflixreborn.streamflix.utils.languageCode(fallback()).ifBlank { "en" }
    return values.singleOrNull()?.takeIf {
        it.matches(Regex("[A-Za-z]{2,3}([-_][A-Za-z0-9]{1,8})*")) &&
            com.streamflixreborn.streamflix.utils.languageCode(it).isNotBlank()
    } ?: throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()
}

class VixSrcExtractor : Extractor() {

    override val name = "VixSrc"
    override val mainUrl = "https://vixsrc.to"

    fun server(videoType: Video.Type, language: String = "en"): Video.Server {
        val requestedLanguage = com.streamflixreborn.streamflix.utils.languageCode(language).ifBlank { "en" }
        return Video.Server(
            id = name,
            name = name,
            src = (when (videoType) {
                is Video.Type.Episode -> "$mainUrl/api/tv/${videoType.tvShow.id}/${videoType.season.number}/${videoType.number}"
                is Video.Type.Movie -> "$mainUrl/api/movie/${videoType.id}"
            }) + "?lang=$requestedLanguage",
        )
    }

    override suspend fun extract(link: String): Video {
        val base = requireNotNull(mainUrl.toHttpUrlOrNull())
        val requested = com.streamflixreborn.streamflix.utils.sameHttpsOrigin(base, link)
        // The initiating TMDb request owns the language, even during background discovery.
        val providerLang = vixLanguage(requested) { UserPreferences.currentProvider?.language ?: "en" }
        val acceptLanguage = when (com.streamflixreborn.streamflix.utils.languageCode(providerLang)) {
            "en" -> "en-US,en;q=0.9"
            "it" -> "it-IT,it;q=0.9,en-US;q=0.8,en;q=0.7"
            else -> "$providerLang,en;q=0.7"
        }
        val service = VixSrcExtractorService.build(mainUrl, acceptLanguage)

        val path = requested.encodedPath.trimStart('/')
        val apiBuilder = requested.newBuilder().encodedPath(if (path.startsWith("api/")) "/$path" else "/api/$path")
        if (requested.queryParameter("lang") == null) apiBuilder.addQueryParameter("lang", providerLang)
        val apiUrl = apiBuilder.build()
        val apiPath = apiUrl.encodedPath.trimStart('/') + (apiUrl.encodedQuery?.let { "?$it" } ?: "")
        
        val apiResponse = try {
            service.getSourceApi(apiPath)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (e: Exception) {
            Log.e("VixSrcDebug", "API call failed: ${e.javaClass.simpleName}")
            throw e
        }
        
        fun embedPath(src: String): String {
            if (apiPath.substringBefore('?').startsWith("api/tv/127635/")) {
                val encoded = android.net.Uri.parse(src).getQueryParameter("t")
                val title = encoded?.let { runCatching { Base64.decode(it, Base64.DEFAULT).toString(Charsets.UTF_8) }.getOrNull() }
                if (title?.contains("Meet Spidey", ignoreCase = true) == true) {
                    throw java.io.IOException("VixSrc returned the Meet Spidey shorts for the main series")
                }
            }
            val resolved = com.streamflixreborn.streamflix.utils.sameHttpsOrigin(base, src)
            return resolved.encodedPath.trimStart('/') + (resolved.encodedQuery?.let { "?$it" } ?: "")
        }
        var currentEmbedPath = embedPath(apiResponse.src)
        
        val source = try {
            service.getSource(currentEmbedPath)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (e: Exception) {
            val isGone = (e as? retrofit2.HttpException)?.code() == 410
            if (isGone) {
                Log.w("VixSrcDebug", "410 Gone detected, retrying API call...")
                val retryApiResponse = service.getSourceApi(apiPath)
                currentEmbedPath = embedPath(retryApiResponse.src)
                service.getSource(currentEmbedPath)
            } else throw e
        }
        val scriptText = source.select("script").map { it.data() }.filter {
            it.contains("window.video") && it.contains("window.masterPlaylist")
        }.singleOrNull() ?: throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()
        
        val videoId = scriptText
            .substringAfter("window.video = {", "")
            .substringAfter("id: '", "")
            .substringBefore("',", "")
            .trim()

        val token = scriptText
            .substringAfter("window.masterPlaylist", "")
            .substringAfter("'token': '", "")
            .substringBefore("',", "")
            .trim()

        val expires = scriptText
            .substringAfter("window.masterPlaylist", "")
            .substringAfter("'expires': '", "")
            .substringBefore("',", "")
            .trim()

        val hasBParam = scriptText
            .substringAfter("url:", "")
            .substringBefore(",", "")
            .contains("b=1")

        if (!videoId.matches(Regex("[0-9]+")) || token.isBlank() || expires.isBlank()) {
            throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()
        }
        val canPlayFHD = scriptText.contains("window.canPlayFHD = true")

        val masterParams = mutableMapOf<String, String>()
        masterParams["token"] = token
        masterParams["expires"] = expires

        if (hasBParam) masterParams["b"] = "1"
        if (canPlayFHD) masterParams["h"] = "1"
        masterParams["lang"] = providerLang

        val baseUrl = "https://vixsrc.to/playlist/${videoId}"
        val httpUrlBuilder = baseUrl.toHttpUrlOrNull()?.newBuilder()
            ?: throw IllegalArgumentException("Invalid base URL")
        masterParams.forEach { (key, value) -> httpUrlBuilder.addQueryParameter(key, value) }
        val finalUrl = httpUrlBuilder.build().toString()

        val finalHeaders = mutableMapOf("Referer" to "$mainUrl/$currentEmbedPath", "Accept-Language" to acceptLanguage, "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
        
        var videoSource = finalUrl

        try {
            val client = OkHttpClient.Builder()
                .dns(DnsResolver.doh)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .addNetworkInterceptor { chain ->
                    com.streamflixreborn.streamflix.utils.sameHttpsOrigin(base, chain.request().url.toString())
                    chain.proceed(chain.request())
                }
                .build()
            val headersBuilder = okhttp3.Headers.Builder()
            finalHeaders.forEach { (k, v) -> headersBuilder.add(k, v) }
            val request = Request.Builder().url(finalUrl).headers(headersBuilder.build()).build()
            
            com.streamflixreborn.streamflix.utils.readMetadata(client.newCall(request)).let { response ->
                    val playlistContent = response.text
                    if (!playlistContent.trimStart().startsWith("#EXTM3U")) {
                        throw java.io.IOException("Unexpected playlist format")
                    }
                    val langCode = providerLang
                    val baseUri = response.url
                    

                    val lines = HlsAudioPreference.forcedSubtitles(
                        HlsAudioPreference.prefer(playlistContent.lines(), langCode), langCode
                    )
                    val finalLines = mutableListOf<String>()
                    val uriRegex = """URI=["']([^"']+)["']""".toRegex()

                    for (line in lines) {
                        var patchedLine = line
                        
                        if (line.startsWith("#")) {
                            patchedLine = uriRegex.replace(line) { matchResult ->
                                val relative = matchResult.groupValues[1]
                                if (relative.startsWith("http") || relative.startsWith("data:")) matchResult.value
                                else "URI=\"${baseUri.resolve(relative) ?: relative}\""
                            }
                        } else if (line.isNotBlank() && !line.startsWith("#")) {
                            patchedLine = baseUri.resolve(line)?.toString() ?: line
                        }

                        finalLines.add(patchedLine)
                    }
                    val base64Manifest = Base64.encodeToString(finalLines.joinToString("\n").toByteArray(), Base64.NO_WRAP)
                    videoSource = "data:application/vnd.apple.mpegurl;base64,$base64Manifest"
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (e: Exception) {
            Log.e("VixSrcDebug", "Error in patching: ${e.javaClass.simpleName}")
        }

        return Video(
            source = videoSource,
            subtitles = listOf(),
            type = MimeTypes.APPLICATION_M3U8,
            headers = finalHeaders
        )
    }

    private interface VixSrcExtractorService {
        companion object {
            fun build(baseUrl: String, acceptLanguage: String): VixSrcExtractorService {
                val client = OkHttpClient.Builder()
                    .dns(DnsResolver.doh)
                    .followRedirects(true)
                    .followSslRedirects(false)
                    .callTimeout(25, TimeUnit.SECONDS)
                    .addNetworkInterceptor { chain ->
                        com.streamflixreborn.streamflix.utils.sameHttpsOrigin(requireNotNull(baseUrl.toHttpUrlOrNull()), chain.request().url.toString())
                        chain.proceed(chain.request())
                    }
                    .addInterceptor { chain ->
                        val request = chain.request().newBuilder()
                            .header("Referer", baseUrl)
                            .header("Accept-Language", acceptLanguage)
                            .build()
                        chain.proceed(request)
                    }
                    .build()
                return Retrofit.Builder()
                    .baseUrl(baseUrl)
                    .client(client)
                    .addConverterFactory(JsoupConverterFactory.create())
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()
                    .create(VixSrcExtractorService::class.java)
            }
        }

        @GET
        @Headers(
            "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
            "Accept: application/json, text/plain, */*",
            "X-Requested-With: XMLHttpRequest"
        )
        suspend fun getSourceApi(@Url url: String): VixSrcApiResponse

        @GET
        @Headers(
            "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
            "Accept: text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7",
            "X-Requested-With: XMLHttpRequest"
        )
        suspend fun getSource(@Url url: String): Document

        data class VixSrcApiResponse(val src: String)

        data class WindowVideo(
            @SerializedName("id") val id: Int,
            @SerializedName("filename") val filename: String
        )

        data class WindowParams(
            @SerializedName("token") val token: String?,
            @SerializedName("expires") val expires: String?
        )
    }
}
