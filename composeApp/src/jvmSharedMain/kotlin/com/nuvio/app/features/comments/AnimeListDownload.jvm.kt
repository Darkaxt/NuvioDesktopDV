package com.nuvio.app.features.comments

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** For [AnimeListPlatform.download]. OkHttp unpacks the body and refuses one that ends too early. */
internal suspend fun OkHttpClient.downloadAnimeList(
    url: String,
    etag: String?,
    onBytes: (ByteArray, Int) -> Unit,
): AnimeListAnswer = withContext(Dispatchers.IO) {
    val client = newBuilder().cache(null).callTimeout(5, TimeUnit.MINUTES).build()
    val request = Request.Builder().url(url).apply { etag?.let { header("If-None-Match", it) } }.build()
    client.newCall(request).execute().use { response ->
        if (response.code == 200) {
            val input = checkNotNull(response.body).byteStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                check(total <= MAX_LIST_BYTES) { "The anime list is too large" }
                onBytes(buffer, read)
            }
        }
        AnimeListAnswer(response.code, response.header("ETag"))
    }
}

// It has 6 MB.
private const val MAX_LIST_BYTES = 64L * 1024 * 1024
