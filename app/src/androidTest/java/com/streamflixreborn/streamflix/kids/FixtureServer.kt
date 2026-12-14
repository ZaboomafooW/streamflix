package com.streamflixreborn.streamflix.kids

import android.content.res.AssetManager
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Loopback only. Preload sees valid media. Arm faults when the actual player attaches. */
internal class FixtureServer(private val assets: AssetManager) : Closeable {
    private val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    private val workers = Executors.newFixedThreadPool(8)
    val calls = AtomicInteger()
    @Volatile var armed = false
    val root = "http://127.0.0.1:${socket.localPort}"
    private val names = assets.list("").orEmpty().toSet()

    init {
        workers.execute {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                workers.execute { runCatching { client.use { serve(it) } } }
            }
        }
    }

    private fun serve(client: Socket) {
        client.soTimeout = 5000
        val input = client.getInputStream().bufferedReader()
        val path = input.readLine().split(' ')[1]
        val route = path.substringAfter('/').substringBefore('/')
        val name = path.substringAfterLast('/')
        val range = generateSequence { input.readLine() }.takeWhile { it.isNotBlank() }
            .firstOrNull { it.startsWith("Range:", true) }?.substringAfter("bytes=")
        val out = client.getOutputStream()
        calls.incrementAndGet()
        if (armed && (route == "startup" || route == "stall" && name == "film8.ts")) {
            Thread.sleep(28000)
            return
        }
        if (route == "missing" || name !in names || armed && route == "error") {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val data = assets.open(name).use { it.readBytes() }
        val start = range?.substringBefore('-')?.toIntOrNull() ?: 0
        val end = minOf(data.lastIndex, range?.substringAfter('-')?.toIntOrNull() ?: data.lastIndex)
        val status = if (range == null) "200 OK" else "206 Partial Content\r\nContent-Range: bytes $start-$end/${data.size}"
        val length = end - start + 1
        out.write("HTTP/1.1 $status\r\nContent-Length: $length\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(data, start, length)
    }

    override fun close() {
        socket.close()
        workers.shutdownNow()
    }
}
