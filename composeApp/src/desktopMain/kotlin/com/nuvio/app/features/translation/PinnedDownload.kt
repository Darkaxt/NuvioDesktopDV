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

/** Fetches [url] to [target], which appears only when its size and SHA-256 are the pinned ones. */
internal fun downloadPinned(url: String, target: Path, size: Long, sha256: String) {
    Files.createDirectories(target.parent)
    val partial = Files.createTempFile(target.parent, "download", ".part")
    try {
        val request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(10)).header("User-Agent", "NuvioDV").GET().build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        val digest = MessageDigest.getInstance("SHA-256")
        response.body().use { input ->
            if (response.statusCode() != 200) throw IOException("HTTP ${response.statusCode()} for ${target.fileName}")
            Files.newOutputStream(partial).use { output ->
                val buffer = ByteArray(1 shl 16)
                var written = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    written += read
                    if (written > size) break
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
                if (written != size) throw IOException("${target.fileName} does not have the expected size")
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != sha256) throw IOException("${target.fileName} failed verification")
        Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(partial)
    }
}

private val client by lazy {
    HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build()
}
