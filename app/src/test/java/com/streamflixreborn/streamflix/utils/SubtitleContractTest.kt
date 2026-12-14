package com.streamflixreborn.streamflix.utils

import com.google.gson.Gson
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import com.sun.net.httpserver.HttpServer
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

    @Test fun noArbitraryFirstEntry() {
        assertThrows(IOException::class.java) { SubtitleFiles.unpack(archive("1.srt", "2.srt").inputStream()) }
        assertThrows(IOException::class.java) { SubtitleFiles.unpack(archive("readme.txt").inputStream()) }
    }

    @Test fun redirectedZipAndCancelledDownload() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val entered = CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        server.createContext("/redirect") {
            it.responseHeaders.add("Location", "/zip")
            it.sendResponseHeaders(302, -1)
            it.close()
        }
        server.createContext("/zip") {
            val data = archive("notes.txt", "nested/episode.srt")
            it.sendResponseHeaders(200, data.size.toLong())
            it.responseBody.use { stream -> stream.write(data) }
        }
        server.createContext("/slow") {
            entered.complete(Unit)
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            it.close()
        }
        server.start()
        val base = "http://127.0.0.1:${server.address.port}"
        try {
            val file = SubtitleFiles.download("$base/redirect")
            try {
                assertEquals("srt", file.extension)
                assertTrue(file.readText().endsWith("안녕"))
                assertTrue(file.readText().contains("00:00:01,000"))
            } finally { file.delete() }
            val waiting = launch { SubtitleFiles.download("$base/slow") }
            withTimeout(3000) { entered.await() }
            withTimeout(1000) { waiting.cancelAndJoin() }
            assertTrue(waiting.isCancelled)
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}
