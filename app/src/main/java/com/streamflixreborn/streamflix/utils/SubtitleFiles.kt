package com.streamflixreborn.streamflix.utils

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import kotlin.coroutines.resumeWithException

internal object SubtitleFiles {
    private val client = OkHttpClient.Builder().followRedirects(false).callTimeout(25, TimeUnit.SECONDS).build()
    private const val limit = 8 * 1024 * 1024
    private val extensions = setOf("srt", "vtt", "ass", "ssa", "ttml", "xml", "sub")

    private fun InputStream.bounded(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val n = read(chunk)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > limit) throw IOException("Subtitle too large")
            out.write(chunk, 0, n)
        }
    }

    internal fun unpack(input: InputStream): Pair<String, ByteArray> = ZipInputStream(input).use { zip ->
        var selected: Pair<String, ByteArray>? = null
        var total = 0
        var entries = 0
        while (true) {
            val entry = zip.nextEntry ?: break
            if (++entries > 32) throw IOException("Too many archive entries")
            if (!safeSubtitleArchiveEntry(entry.name)) throw IOException("Unsafe subtitle archive path")
            val data = zip.bounded()
            total += data.size
            if (total > limit) throw IOException("Subtitle archive too large")
            val ext = File(entry.name).extension.lowercase()
            if (entry.isDirectory || ext !in extensions) continue
            if (!validSubtitlePayload(ext, data)) throw IOException("Invalid subtitle content")
            if (selected != null) throw IOException("Ambiguous subtitle archive")
            selected = ext to data
        }
        selected ?: throw IOException("No subtitle in archive")
    }

    suspend fun download(url: String, gzipCharset: Charset? = null, name: String? = null,
                         transport: Call.Factory = client): File =
        suspendCancellableCoroutine { continuation ->
            if (!validRemoteMediaUrl(url)) throw UnsupportedProviderResponse()
            val request = Request.Builder().url(url).build()
            val call = transport.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(IOException("Subtitle transfer failed"))
                }

                override fun onResponse(call: Call, response: Response) {
                    var output: File? = null
                    try {
                        val (extension, bytes) = response.use {
                            if (!it.isSuccessful) throw MetadataHttpFailure(it.code)
                            val input = it.body?.byteStream() ?: throw IOException("Empty subtitle")
                            if (gzipCharset == null) unpack(input) else {
                                val ext = File(name.orEmpty()).extension.lowercase()
                                if (ext !in extensions) throw IOException("Unsupported subtitle")
                                val data = GZIPInputStream(input).use { stream -> stream.bounded() }
                                val decoded = String(data, gzipCharset).toByteArray(Charsets.UTF_8)
                                if (!validSubtitlePayload(ext, decoded)) throw IOException("Invalid subtitle content")
                                ext to decoded
                            }
                        }
                        if (!continuation.isActive) return
                        val file = File.createTempFile("subtitle-", ".$extension")
                        output = file
                        file.writeBytes(bytes)
                        continuation.resume(file) { _, unused, _ -> unused.delete() }
                    } catch (e: Exception) {
                        output?.delete()
                        continuation.resumeWithException(e)
                    }
                }
            })
        }
}
