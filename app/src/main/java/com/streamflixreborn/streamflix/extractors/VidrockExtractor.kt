package com.streamflixreborn.streamflix.extractors

import android.util.Base64
import com.streamflixreborn.streamflix.utils.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.streamflixreborn.streamflix.models.Video
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Url
import java.net.URLDecoder
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class VidrockExtractor : Extractor() {

    override val name = "Vidrock"
    override val mainUrl = "https://vidrock.net"

    private val passphrase = "x7k9mPqT2rWvY8zA5bC3nF6hJ2lK4mN9"

    suspend fun servers(videoType: Video.Type): List<Video.Server> {
        val encoded = when (videoType) {
            is Video.Type.Movie -> encryptAndEncode(videoType.id)
            is Video.Type.Episode -> encryptAndEncode("${videoType.tvShow.id}_${videoType.season.number}_${videoType.number}")
        }

        val apiUrl = when (videoType) {
            is Video.Type.Episode -> "$mainUrl/api/tv/$encoded"
            is Video.Type.Movie -> "$mainUrl/api/movie/$encoded"
        }

        val response = Service.build(mainUrl).getStreams(apiUrl)
        return response.mapNotNull { (serverName, data) ->
            val videoUrl = data["url"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Video.Server(
                id = "$serverName-$videoUrl (Vidrock)",
                name = "$serverName (Vidrock)",
                src = "$apiUrl#$serverName",
            )
        }
    }

    suspend fun server(videoType: Video.Type): Video.Server? {
        return servers(videoType).firstOrNull()
    }

    override suspend fun extract(link: String): Video {
        val serverName = link.substringAfter("#", "").takeIf { it != link }
        val apiLink = link.substringBefore("#")
        val service = Service.build(mainUrl)
        val response = service.getStreams(apiLink)

        val serverEntry = if (!serverName.isNullOrBlank()) {
            response.entries.singleOrNull { it.key.equals(serverName, ignoreCase = true) }
        } else {
            response.entries.singleOrNull { it.value["url"]?.isNotBlank() == true }
        } ?: throw UnsupportedProviderResponse()

        val initialUrl = serverEntry.value["url"]
            ?.takeIf { it.isNotBlank() }
            ?: throw Exception("Vidrock server returned an empty URL")

        if (!validRemoteMediaUrl(initialUrl)) throw UnsupportedProviderResponse()
        val direct = Video(initialUrl, headers = defaultHeaders(), type = mediaPathMime(initialUrl))
        if (initialUrl.toHttpUrlOrNull()?.host != "hls2.vdrk.site" &&
            !serverEntry.key.equals("Atlas", ignoreCase = true)) return direct

        val qualities = try {
            service.getQualities(initialUrl)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Exception) {
            // Only a recognizable media URL can stand on its own after a failed listing.
            if (direct.type != null) return direct
            throw error
        }
        return presentations(qualities) ?: direct.takeIf { it.type != null } ?: throw UnsupportedProviderResponse()
    }

    internal fun presentations(qualities: List<QualitySource>): Video? {
        val items = qualities.sortedByDescending { it.resolution.toIntOrNull() ?: 0 }.mapNotNull {
            val url = try {
                if (it.url.startsWith(PROXY_PREFIX)) {
                    val path = it.url.removePrefix(PROXY_PREFIX).removePrefix("/")
                    URLDecoder.decode(path, Charsets.UTF_8.name())
                } else it.url
            } catch (_: IllegalArgumentException) { return@mapNotNull null }
            if (!validRemoteMediaUrl(url)) return@mapNotNull null
            Video(url, headers = mapOf("Referer" to "https://lok-lok.cc/", "Origin" to "https://lok-lok.cc"),
                type = mediaPathMime(url))
        }.distinctBy { it.presentationIdentity() }
        return items.firstOrNull()?.copy(alternateSources = items.drop(1))
    }

    private fun defaultHeaders(): Map<String, String> = mapOf(
        "Referer" to "$mainUrl/",
        "Origin" to mainUrl,
    )

    private fun encryptAndEncode(data: String): String {
        val key = passphrase.toByteArray(Charsets.UTF_8)
        val iv = key.copyOfRange(0, 16)

        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        val secretKey = SecretKeySpec(key, "AES")
        val ivSpec = IvParameterSpec(iv)

        cipher.init(Cipher.ENCRYPT_MODE, secretKey, ivSpec)
        val encrypted = cipher.doFinal(data.toByteArray(Charsets.UTF_8))

        return Base64.encodeToString(encrypted, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private interface Service {
        companion object {
            fun build(baseUrl: String): Service {
                val client = OkHttpClient.Builder().build()
                return Retrofit.Builder()
                    .baseUrl(baseUrl)
                    .addConverterFactory(GsonConverterFactory.create())
                    .client(client)
                    .build()
                    .create(Service::class.java)
            }
        }

        @GET
        suspend fun getStreams(@Url url: String): Map<String, Map<String, String>>

        @GET
        suspend fun getQualities(@Url url: String): List<QualitySource>
    }

    data class QualitySource(
        val resolution: String = "",
        val url: String = "",
    )

    companion object {
        private const val PROXY_PREFIX = "https://proxy.vidrock.store/"
    }
}
