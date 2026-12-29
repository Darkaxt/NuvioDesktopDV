package com.nuvio.app.features.comments

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class DesktopAnimeListPlatformTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val platform by lazy { DesktopAnimeListPlatform(folder.root.toPath().resolve("anime-list")) }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val url = "http://127.0.0.1:${server.address.port}/list"

    @AfterTest
    fun stop() = server.stop(0)

    /** Announces [announced] bytes and sends [body], packed as the real server does. */
    private fun serve(body: ByteArray, announced: Int = body.size) {
        server.createContext("/list") { exchange ->
            exchange.responseHeaders.add("ETag", "W/\"1\"")
            if (exchange.requestHeaders.getFirst("If-None-Match") == "W/\"1\"") {
                exchange.sendResponseHeaders(304, -1)
            } else {
                exchange.responseHeaders.add("Content-Encoding", "gzip")
                exchange.sendResponseHeaders(200, announced.toLong())
                runCatching { exchange.responseBody.write(body) }
            }
            exchange.close()
        }
        server.start()
    }

    private val packed = ByteArrayOutputStream()
        .also { out -> GZIPOutputStream(out).use { it.write(AnimeListFixture.ALL.toByteArray()) } }.toByteArray()

    @Test
    fun fileIsReplacedAsAWholeAndLeavesNothingBeside() {
        assertNull(platform.read("list"))
        platform.write("list", byteArrayOf(1, 2, 3))
        platform.write("list", byteArrayOf(4))
        assertContentEquals(byteArrayOf(4), platform.read("list"))
        assertEquals(listOf("list"), folder.root.resolve("anime-list").list()?.toList())
    }

    @Test
    fun packedListIsUnpackedAndAnUnchangedOneIsNotSentAgain() = runBlocking {
        serve(packed)
        val received = ByteArrayOutputStream()
        val answer = platform.download(url, null) { bytes, length -> received.write(bytes, 0, length) }
        assertEquals(200 to "W/\"1\"", answer.status to answer.etag)
        assertEquals(AnimeListFixture.ALL, received.toString("UTF-8"))
        assertEquals(304, platform.download(url, answer.etag) { _, _ -> error("no body expected") }.status)
    }

    @Test
    fun downloadThatEndsTooEarlyIsAnError() {
        serve(packed.copyOf(packed.size / 2), announced = packed.size)
        assertFailsWith<IOException> { runBlocking { platform.download(url, null) { _, _ -> } } }
    }
}
