package com.nuvio.app.features.translation

import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Fetches [url] to [target], which appears only when its size and SHA-256 are the pinned ones. */
internal fun downloadPinned(url: String, target: Path, size: Long, sha256: String, stall: Duration = Duration.ofSeconds(30)) {
    Files.createDirectories(target.parent)
    val partial = Files.createTempFile(target.parent, "download", ".part")
    try {
        val request = HttpRequest.newBuilder(URI.create(url)).timeout(stall).header("User-Agent", "NuvioDV").GET().build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        val digest = MessageDigest.getInstance("SHA-256")
        val progress = AtomicLong(System.nanoTime())
        response.body().use { input ->
            // The client has no limit for a transfer that stops halfway; closing its stream ends the wait.
            val stalled = watch.scheduleWithFixedDelay({
                if (System.nanoTime() - progress.get() > stall.toNanos()) runCatching { input.close() }
            }, stall.toMillis(), stall.toMillis() / 4, TimeUnit.MILLISECONDS)
            try {
                if (response.statusCode() != 200) throw IOException("HTTP ${response.statusCode()} for ${target.fileName}")
                Files.newOutputStream(partial).use { output ->
                    val buffer = ByteArray(1 shl 16)
                    var written = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        progress.set(System.nanoTime())
                        written += read
                        if (written > size) break
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                    if (written != size) throw IOException("${target.fileName} does not have the expected size")
                }
            } finally {
                stalled.cancel(false)
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != sha256) throw IOException("${target.fileName} failed verification")
        Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(partial)
    }
}

private val watch by lazy {
    Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "nuvio-translation-download").apply { isDaemon = true } }
}

private val client by lazy {
    HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build()
}
