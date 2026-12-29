package com.nuvio.app.core.ui

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.CacheStrategy
import coil3.network.NetworkClient
import coil3.network.NetworkFetcher
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.toBitmap
import com.nuvio.app.core.poster.CustomPosterFallbackInterceptor
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.Path.Companion.toOkioPath
import okio.Source
import okio.Timeout
import okio.buffer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

class RatingPosterRefreshTest {
    private val directory = Files.createTempDirectory("rating-posters").toFile()
    private val loaders = mutableListOf<ImageLoader>()
    private val service = FakeService()
    private var time = 1_800_000_000_000L

    @AfterTest
    fun cleanUp() {
        loaders.forEach { it.diskCache?.shutdown(); it.shutdown() }
        directory.deleteRecursively()
    }

    @Test
    fun `a poster within its limit is not asked for again`() = runBlocking {
        val loader = loader()
        assertEquals(Red, loader.show(Poster))
        service.color = Green
        time += 119.minutes.inWholeMilliseconds

        assertEquals(Red, loader.show(Poster))
        assertEquals(Red, restarted(loader).show(Poster))
        assertEquals(1, service.requests.size)
    }

    @Test
    fun `time spent in a shared cache counts towards the limit`() = runBlocking {
        service.headers = mapOf("Cache-Control" to "public, max-age=7200", "Age" to "3600")
        val loader = loader()
        loader.show(Poster)
        service.color = Green
        time += 61.minutes.inWholeMilliseconds

        assertEquals(Green, loader.show(Poster))
    }

    @Test
    fun `a poster with a minute left is asked for again once that minute has passed`() = runBlocking {
        service.headers = mapOf("Cache-Control" to "public, max-age=7200", "Age" to "7140")
        val loader = loader()
        loader.show(Poster)
        service.color = Green
        time += 30.seconds.inWholeMilliseconds
        assertEquals(Red, loader.show(Poster))
        time += 90.seconds.inWholeMilliseconds

        assertEquals(Green, loader.show(Poster))
        assertEquals(2, service.requests.size)
    }

    @Test
    fun `a poster that may not be kept is asked for once per view`() = runBlocking {
        val loader = loader()
        for (cacheControl in listOf("max-age=0", "no-cache")) {
            service.headers = mapOf("Cache-Control" to cacheControl)
            service.color = Red
            service.requests.clear()
            assertEquals(Red, loader.show(Poster))
            Thread.sleep(200)
            assertEquals(1, service.requests.size)

            service.color = Green
            assertEquals(Green, loader.show(Poster))
            assertEquals(2, service.requests.size)
        }
    }

    @Test
    fun `an expired poster is replaced in the same view and stored`() = runBlocking {
        val loader = loader()
        loader.show(Poster)
        service.color = Green
        time += 3.hours.inWholeMilliseconds

        assertEquals(Green, loader.show(Poster))
        assertEquals(2, service.requests.size)
        assertEquals("Sat, 05 Dec 2026 19:01:43 GMT", service.requests.last().headers["If-Modified-Since"])

        assertEquals(Green, restarted(loader).show(Poster))
        assertEquals(2, service.requests.size)
    }

    @Test
    fun `an unchanged poster stays and gets a new limit`() = runBlocking {
        val loader = loader()
        loader.show(Poster)
        service.code = 304
        time += 3.hours.inWholeMilliseconds

        assertEquals(Red, loader.show(Poster))
        time += 1.hours.inWholeMilliseconds
        assertEquals(Red, restarted(loader).show(Poster))
        assertEquals(2, service.requests.size)
    }

    @Test
    fun `memory copies in other sizes and variants do not keep the old scores`() = runBlocking {
        val loader = loader()
        assertEquals(Red, loader.show(Poster, size = 20))
        assertEquals(Red, loader.show(Poster, size = 20, extra = "other card"))
        service.color = Green
        time += 3.hours.inWholeMilliseconds

        assertEquals(Green, loader.show(Poster, size = 20))
        assertEquals(Green, loader.show(Poster, size = 20, extra = "other card"))
        assertEquals(2, service.requests.size)
    }

    @Test
    fun `memory copies do not keep the old scores when the disk copy is gone`() = runBlocking {
        val loader = loader()
        assertEquals(Red, loader.show(Poster, size = 20))
        assertEquals(Red, loader.show(Poster, size = 20, extra = "other card"))
        assertEquals(true, loader.diskCache?.remove(Poster))
        service.color = Green
        time += 3.hours.inWholeMilliseconds

        assertEquals(Green, loader.show(Poster, size = 20))
        assertEquals(Green, loader.show(Poster, size = 20, extra = "other card"))
        assertEquals(2, service.requests.size)
    }

    @Test
    fun `offline shows the stored poster and tries again at a later view`() = runBlocking {
        checkFailure { service.failure = IOException("offline") }
    }

    @Test
    fun `an error answer keeps the stored poster and later updates still arrive`() = runBlocking {
        checkFailure { service.code = 404 }
    }

    @Test
    fun `a web page instead of a picture keeps the stored poster`() = runBlocking {
        checkFailure {
            service.headers = service.headers + ("Content-Type" to "text/html")
            service.posterBody = "<html>Down for maintenance</html>".encodeToByteArray()
        }
    }

    @Test
    fun `an answer without a picture keeps the stored poster`() = runBlocking {
        checkFailure { service.posterBody = """{"error":"limit reached"}""".encodeToByteArray() }
    }

    @Test
    fun `an empty answer keeps the stored poster`() = runBlocking {
        checkFailure { service.posterBody = ByteArray(0) }
    }

    @Test
    fun `a stored poster is still there after an answer without a picture and a restart`() = runBlocking {
        val loader = loader()
        loader.show(Poster)
        time += 3.hours.inWholeMilliseconds
        service.color = Green
        service.posterBody = """{"error":"limit reached"}""".encodeToByteArray()

        assertEquals(Red, loader.show(Poster))
        assertEquals(Red, restarted(loader).show(Poster))
    }

    @Test
    fun `a first answer without a picture is not stored`() = runBlocking {
        service.posterBody = """{"error":"limit reached"}""".encodeToByteArray()
        val loader = loader()
        assertEquals(Red, loader.show(Poster))
        assertEquals(NormalPoster, service.requests.last().url)

        service.posterBody = null
        service.color = Green
        assertEquals(Green, loader.show(Poster))
        assertEquals(2, service.requests.count { it.url == Poster })
    }

    @Test
    fun `a damaged picture keeps the stored poster and is not stored on a first answer`() = runBlocking {
        val whole = picture(Green)
        // Only the signature, cut inside the header, and a whole header without any picture data.
        for (length in listOf(8, 20, 33)) {
            directory.deleteRecursively()
            service.posterBody = null
            service.color = Red
            service.requests.clear()
            val loader = loader()
            assertEquals(Red, loader.show(Poster))
            time += 3.hours.inWholeMilliseconds
            service.color = Green
            service.posterBody = whole.copyOf(length)

            assertEquals(Red, loader.show(Poster))
            val afterRestart = restarted(loader)
            assertEquals(Red, afterRestart.show(Poster))
            assertTrue(service.requests.none { it.url == NormalPoster })

            afterRestart.diskCache?.remove(Poster)
            afterRestart.memoryCache?.clear()
            time += 3.hours.inWholeMilliseconds
            assertEquals(Green, afterRestart.show(Poster))
            assertEquals(NormalPoster, service.requests.last().url)
            assertEquals(false, afterRestart.diskCache?.openSnapshot(Poster)?.use { true } == true)
            afterRestart.diskCache?.shutdown()
        }
    }

    @Test
    fun `JPEG and WebP posters are stored too`() = runBlocking {
        for (format in listOf(EncodedImageFormat.JPEG, EncodedImageFormat.WEBP)) {
            directory.deleteRecursively()
            service.requests.clear()
            service.posterBody = picture(Red, format)
            val loader = loader()
            loader.show(Poster)
            restarted(loader).also { it.show(Poster) }.diskCache?.shutdown()
            assertEquals(listOf(Poster), service.requests.map { it.url })
        }
    }

    private suspend fun checkFailure(breakService: () -> Unit) {
        val loader = loader()
        loader.show(Poster)
        val goodHeaders = service.headers
        time += 3.hours.inWholeMilliseconds
        service.color = Green
        breakService()

        assertEquals(Red, loader.show(Poster))
        assertEquals(Red, loader.show(Poster))
        assertEquals(2, service.requests.size, "no second try right after a failed one")

        service.failure = null
        service.code = 200
        service.posterBody = null
        service.headers = goodHeaders
        time += 6.minutes.inWholeMilliseconds
        assertEquals(Green, loader.show(Poster))
        assertEquals(Green, restarted(loader).show(Poster))
        assertEquals(3, service.requests.size)
        assertTrue(service.requests.none { it.url == NormalPoster })
    }

    @Test
    fun `a service that does not answer in time leaves the stored poster`() = runBlocking {
        val loader = loader(answerLimit = 300.milliseconds)
        loader.show(Poster)
        time += 3.hours.inWholeMilliseconds
        service.color = Green
        service.silent = true

        assertEquals(Red, loader.show(Poster))
        assertEquals(Red, loader.show(Poster))
        assertEquals(2, service.requests.size)

        service.silent = false
        time += 6.minutes.inWholeMilliseconds
        assertEquals(Green, loader.show(Poster))
    }

    @Test
    fun `a download that stalls half way leaves the stored poster`() = runBlocking {
        val loader = loader(answerLimit = 300.milliseconds)
        loader.show(Poster)
        time += 3.hours.inWholeMilliseconds
        service.color = Green
        service.bodyDelay = 2.seconds

        val started = System.nanoTime()
        assertEquals(Red, loader.show(Poster))
        assertTrue(System.nanoTime() - started < 1_800_000_000L, "waited for the blocked download")

        Thread.sleep(2_200)
        service.bodyDelay = Duration.ZERO
        time += 6.minutes.inWholeMilliseconds
        assertEquals(Green, loader.show(Poster))
        assertEquals(Green, restarted(loader).show(Poster))
        assertEquals(3, service.requests.size)
    }

    @Test
    fun `a card that is not on screen yet does not refresh its poster`() = runBlocking {
        val loader = loader()
        loader.show(Poster)
        service.color = Green
        time += 3.hours.inWholeMilliseconds

        assertEquals(Red, loader.show(Poster, prefetch = true))
        assertEquals(1, service.requests.size)
        assertEquals(Green, loader.show(Poster))
    }

    @Test
    fun `pictures from other addresses always come from the disk`() = runBlocking {
        val loader = loader()
        loader.show(OtherPicture)
        service.color = Green
        time += 10_000.hours.inWholeMilliseconds

        assertEquals(Red, loader.show(OtherPicture))
        assertEquals(Red, restarted(loader).show(OtherPicture))
        assertEquals(1, service.requests.size)
    }

    private fun loader(answerLimit: Duration = 10.seconds): ImageLoader =
        ImageLoader.Builder(PlatformContext.INSTANCE)
            .components {
                add(CustomPosterFallbackInterceptor())
                addRatingPosterRefresh(networkClient = { service }, now = { time }, answerLimit = answerLimit)
                add(NetworkFetcher.Factory(networkClient = { service }, cacheStrategy = { CacheStrategy.DEFAULT }))
            }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(16L * 1024 * 1024).build() }
            .diskCache {
                DiskCache.Builder().directory(directory.toOkioPath()).maxSizeBytes(16L * 1024 * 1024).build()
            }
            .build()
            .also { loaders += it }

    /** The same disk cache in a new run of the app. */
    private fun restarted(loader: ImageLoader): ImageLoader {
        loader.diskCache?.shutdown()
        loader.shutdown()
        loaders -= loader
        return loader()
    }

    private suspend fun ImageLoader.show(
        url: String,
        size: Int = 40,
        extra: String? = null,
        prefetch: Boolean = false,
    ): Int {
        val result = execute(
            ImageRequest.Builder(PlatformContext.INSTANCE)
                .data(url)
                .precision(Precision.INEXACT)
                .size(size)
                .memoryCacheKeyExtra(CustomPosterFallbackInterceptor.FALLBACK_URL_KEY, NormalPoster)
                .apply {
                    if (extra != null) memoryCacheKeyExtra("variant", extra)
                    if (prefetch) extras[NuvioPrefetchKey] = true
                }
                .build(),
        )
        assertTrue(result is SuccessResult, result.toString())
        val bitmap = result.image.toBitmap()
        return bitmap.getColor(bitmap.width / 2, bitmap.height / 2)
    }

    private inner class FakeService : NetworkClient {
        val requests: MutableList<NetworkRequest> = Collections.synchronizedList(mutableListOf())
        @Volatile var color = Red
        @Volatile var code = 200
        /** Sent instead of the rating poster. */
        @Volatile var posterBody: ByteArray? = null
        @Volatile var failure: IOException? = null
        @Volatile var silent = false
        @Volatile var bodyDelay: Duration = Duration.ZERO
        @Volatile var headers = mapOf(
            "Cache-Control" to "public, max-age=7200",
            "Last-Modified" to "Sat, 05 Dec 2026 19:01:43 GMT",
            "Content-Type" to "image/png",
        )

        override suspend fun <T> executeRequest(
            request: NetworkRequest,
            block: suspend (response: NetworkResponse) -> T,
        ): T {
            requests += request
            failure?.let { throw it }
            if (silent) awaitCancellation()
            val bytes = when {
                code != 200 -> ByteArray(0)
                request.url == Poster -> posterBody ?: picture(color)
                else -> picture(color)
            }
            val source = SlowSource(Buffer().write(bytes), bodyDelay).buffer()
            return block(
                NetworkResponse(
                    code = code,
                    requestMillis = time,
                    responseMillis = time,
                    headers = NetworkHeaders.Builder()
                        .apply { this@FakeService.headers.forEach { (name, value) -> set(name, value) } }
                        .build(),
                    body = NetworkResponseBody(source),
                ),
            )
        }
    }

    /** Blocks its thread like a stalled socket, which cancelling a coroutine does not end. */
    private class SlowSource(private val bytes: Buffer, private val delay: Duration) : Source {
        private var waited = false

        override fun read(sink: Buffer, byteCount: Long): Long {
            if (!waited) Thread.sleep(delay.inWholeMilliseconds)
            waited = true
            return bytes.read(sink, byteCount)
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() = Unit
    }

    private companion object {
        const val Poster = "https://api.ratingposterdb.com/test-key/imdb/poster-default/tt0000001.jpg"
        const val NormalPoster = "https://pictures.example/normal.png"
        const val OtherPicture = "https://pictures.example/other.png"
        const val Red = 0xFFFF0000.toInt()
        const val Green = 0xFF00FF00.toInt()

        fun picture(color: Int, format: EncodedImageFormat = EncodedImageFormat.PNG): ByteArray {
            val bitmap = Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(400, 600)) }
            Canvas(bitmap).use { it.clear(color) }
            return Image.makeFromBitmap(bitmap).encodeToData(format)!!.bytes
        }
    }
}
