package com.streamflixreborn.streamflix.utils

import com.google.gson.Gson
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.net.ServerSocket
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SubtitleContractTest {
    private fun archive(vararg names: String): ByteArray {
        val data = ByteArrayOutputStream()
        ZipOutputStream(data).use { out ->
            names.forEach {
                out.putNextEntry(ZipEntry(it))
                out.write("1\n00:00:01,000 --> 00:00:02,000\n안녕".toByteArray())
                out.closeEntry()
            }
        }
        return data.toByteArray()
    }

    @Test fun discardInvalidOptionalCaptionsIndividually() {
        val base = "https://example.org/video/item"
        for (bad in listOf(null, "", "file:///data/file", "content://example/path", "https://user:pw@example.org/sub")) {
            assertNull(remoteSubtitle(base, null, bad))
        }
        assertEquals("https://example.org/text.vtt?sig=x", remoteSubtitle(base, "A", "../text.vtt?sig=x")?.file)
    }

    @Test fun exactEpisodeOnly() {
        val data = Gson().fromJson("""{"status":true,"results":[{"type":"tv","imdb_id":"tt1"}],
            "subtitles":[{"season":0,"episode":1,"hi":true,"fps":"24","url":"/one.zip"},
            {"season":0,"episode":1,"full_season":true,"url":"/pack.zip"},
            {"season":0,"episode":1,"episode_end":2,"url":"/pair.zip"},
            {"season":0,"episode":2,"url":"/wrong.zip"}]}""", SubDL.SearchResponse::class.java)
        val row = data.checked("tt1", null, "tv", 0, 1).single()
        assertTrue(row.hearingImpaired)
        assertEquals("24", row.fps)
        assertTrue(data.checked("tt2", null, "tv", 0, 1).isEmpty())
        assertTrue(data.checked("tt1", null, "movie", null, null).isEmpty())
        assertThrows(IOException::class.java) { data.copy(status = false).checked(null, null, null, null, null) }
        assertThrows(IllegalArgumentException::class.java) {
            data.copy(results = emptyList()).checked(null, null, null, null, null)
        }
    }

    @Test fun movieRejectsContradictoryYearsAndEpisodeRanges() {
        val item = SubDL.Identity("tt1", "movie", 2025)
        val valid = SubDL.Subtitle(url = "/movie.zip")
        val response = SubDL.SearchResponse(listOf(item), true, listOf(valid,
            valid.copy(season = 1), valid.copy(first = 1), valid.copy(last = 2)))
        assertEquals(listOf(valid), response.checked("tt1", 2025, "movie", null, null))
        assertTrue(response.checked("tt1", 2026, "movie", null, null).isEmpty())
    }

    @Test fun noArbitraryFirstEntry() {
        assertThrows(IOException::class.java) { SubtitleFiles.unpack(archive("1.srt", "2.srt").inputStream()) }
        assertThrows(IOException::class.java) { SubtitleFiles.unpack(archive("readme.txt").inputStream()) }
    }

    @Test fun rejectUnsafePathsAndNonSubtitleBodies() {
        for (name in listOf("../one.srt", "/one.srt", "C:/one.srt", "nested/../one.srt")) {
            assertThrows(IOException::class.java) { SubtitleFiles.unpack(archive(name).inputStream()) }
        }
        assertTrue(safeSubtitleArchiveEntry("nested/episode.srt"))
        assertTrue(validSubtitlePayload("srt", "1\n00:00:01,000 --> 00:00:02,000\nHello".toByteArray()))
        assertTrue(validSubtitlePayload("vtt", "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello".toByteArray()))
        assertFalse(validSubtitlePayload("srt", "<html>Access denied</html>".toByteArray()))
        assertFalse(validSubtitlePayload("vtt", "{\"error\":\"unavailable\"}".toByteArray()))
        assertFalse(validSubtitlePayload("srt", byteArrayOf(0, 1, 2)))
    }

    @Test fun rejectRedirectAndVerifyDirectZipAndCancelledDownload() = runBlocking {
        val server = ServerSocket().apply {
            bind(InetSocketAddress("127.0.0.1", 0))
            soTimeout = 5000
        }
        val entered = CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        val fixture = launch(Dispatchers.IO) {
            repeat(4) {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    val route = reader.readLine().split(" ")[1]
                    while (!reader.readLine().isNullOrEmpty()) { }
                    val output = socket.getOutputStream()
                    when (route) {
                        "/redirect" -> output.write(("HTTP/1.1 302 Found\r\nLocation: /zip\r\n" +
                            "Content-Length: 0\r\nConnection: close\r\n\r\n").toByteArray())
                        "/zip" -> {
                            val data = archive("notes.txt", "nested/episode.srt")
                            output.write(("HTTP/1.1 200 OK\r\nContent-Length: ${data.size}\r\n" +
                                "Connection: close\r\n\r\n").toByteArray())
                            output.write(data)
                        }
                        "/missing" -> output.write(("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n" +
                            "Connection: close\r\n\r\n").toByteArray())
                        "/slow" -> {
                            entered.complete(Unit)
                            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        }
                    }
                }
            }
        }
        // Only the injected test transport maps the validated HTTPS URL to a local socket.
        val transport = okhttp3.OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            val request = chain.request()
            val loopback = request.url.newBuilder().scheme("http").host("127.0.0.1").port(server.localPort).build()
            chain.proceed(request.newBuilder().url(loopback).build())
        }.build()
        val base = "https://fixture.invalid"
        try {
            for ((path, code) in listOf("redirect" to 302, "missing" to 404)) {
                try {
                    SubtitleFiles.download("$base/$path", transport = transport)
                    fail("Unexpected download")
                } catch (error: MetadataHttpFailure) { assertEquals(code, error.status) }
            }
            val file = SubtitleFiles.download("$base/zip", transport = transport)
            try {
                assertEquals("srt", file.extension)
                assertTrue(file.readText().endsWith("안녕"))
                assertTrue(file.readText().contains("00:00:01,000"))
            } finally { file.delete() }
            val waiting = launch { SubtitleFiles.download("$base/slow", transport = transport) }
            withTimeout(3000) { entered.await() }
            withTimeout(1000) { waiting.cancelAndJoin() }
            assertTrue(waiting.isCancelled)
        } finally {
            release.countDown()
            server.close()
            fixture.join()
        }
    }
}
