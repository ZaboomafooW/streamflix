package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.StreamFlixApp
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.configuredKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import java.io.File

class GoogleDriveExtractor : Extractor() {
    override val name = "GoogleDrive"
    override val mainUrl = "https://drive.google.com"

    private interface Service {
        @GET("files/{id}?fields=id,mimeType,capabilities(canDownload),webContentLink")
        suspend fun metadata(@Path("id") id: String, @Header("X-Goog-Api-Key") key: String): DriveFile
    }

    private companion object {
        val service by lazy {
            Retrofit.Builder()
                .baseUrl("https://www.googleapis.com/drive/v3/")
                .client(OkHttpClient.Builder().followRedirects(false).build())
                .addConverterFactory(GsonConverterFactory.create())
                .build().create(Service::class.java)
        }
    }

    override suspend fun extract(link: String): Video {
        val id = driveFileId(link)
        val key = withContext(Dispatchers.IO) {
            val file = File(StreamFlixApp.instance.noBackupFilesDir, "drive-api-key")
            configuredKey(if (file.isFile) file.readText() else "")
        }
        return service.metadata(id, key).video(id)
    }
}

internal fun driveFileId(link: String): String {
    val url = requireNotNull(link.toHttpUrlOrNull())
    require(url.host == "drive.google.com" && url.isHttps)
    val id = if (url.pathSegments.take(2) == listOf("file", "d")) url.pathSegments.getOrNull(2)
        else url.queryParameterValues("id").singleOrNull()
    return requireNotNull(id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) })
}

internal data class DriveFile(
    val id: String?, val mimeType: String?, val capabilities: Capabilities?, val webContentLink: String?
) {
    data class Capabilities(val canDownload: Boolean)

    fun video(expected: String): Video {
        require(id == expected && mimeType?.startsWith("video/") == true)
        if (capabilities?.canDownload != true) throw SecurityException("Download unavailable")
        val url = requireNotNull(webContentLink?.toHttpUrlOrNull())
        require(url.isHttps && url.host in setOf("drive.google.com", "drive.usercontent.google.com"))
        // A public download may still require confirmation. Let media validation reject HTML.
        return Video(source = url.toString())
    }
}
