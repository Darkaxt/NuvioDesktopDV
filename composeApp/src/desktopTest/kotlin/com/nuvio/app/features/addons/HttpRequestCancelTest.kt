package com.nuvio.app.features.addons

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A server that sends its headers and the start of the body, and then nothing more. */
class HttpRequestCancelTest {

    private class StalledServer : AutoCloseable {
        private val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}/reviews"
        val bodyStarted = CountDownLatch(1)
        val clientLeft = CountDownLatch(1)

        init {
            thread(isDaemon = true) {
                runCatching {
                    socket.accept().use { client ->
                        val input = client.getInputStream()
                        val head = StringBuilder()
                        while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
                        client.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 1000\r\n\r\nstart".toByteArray())
                            flush()
                        }
                        bodyStarted.countDown()
                        // Ends (or fails) only when the client closes its side.
                        runCatching { while (input.read() != -1) Unit }
                        clientLeft.countDown()
                    }
                }
            }
        }

        override fun close() = socket.close()
    }

    private suspend fun request(url: String) = httpRequestRaw(method = "GET", url = url, headers = emptyMap(), body = "")

    @Test
    fun timeoutEndsTheWaitForAStalledBody() {
        StalledServer().use { server ->
            val started = System.nanoTime()
            runBlocking {
                assertFailsWith<TimeoutCancellationException> { withTimeout(1_000) { request(server.url) } }
            }
            val seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started)
            assertTrue(seconds < 10, "waited $seconds seconds for a request limited to one")
            assertTrue(server.clientLeft.await(5, TimeUnit.SECONDS), "the connection stayed open")
        }
    }

    @Test
    fun leavingCancelsTheRealCallAtOnce() {
        StalledServer().use { server ->
            runBlocking {
                val call = async(Dispatchers.Default) { request(server.url) }
                withContext(Dispatchers.IO) { assertTrue(server.bodyStarted.await(10, TimeUnit.SECONDS)) }
                call.cancel()
                val closed = withContext(Dispatchers.IO) { server.clientLeft.await(5, TimeUnit.SECONDS) }
                assertTrue(closed, "the connection stayed open after leaving")
                assertFailsWith<CancellationException> { call.await() }
            }
        }
    }
}
