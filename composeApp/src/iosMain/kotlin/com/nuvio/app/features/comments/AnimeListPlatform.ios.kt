package com.nuvio.app.features.comments

import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy

internal actual fun animeListPlatform(): AnimeListPlatform = IosAnimeListPlatform

@OptIn(ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
private object IosAnimeListPlatform : AnimeListPlatform {
    private val directory = "${NSHomeDirectory()}/Library/Caches/NuvioAnimeList"

    override fun read(name: String): ByteArray? {
        val data = NSData.dataWithContentsOfFile("$directory/$name") ?: return null
        val bytes = ByteArray(data.length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        return bytes
    }

    override fun write(name: String, bytes: ByteArray) {
        NSFileManager.defaultManager.createDirectoryAtPath(directory, true, null, null)
        val isWritten = bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong()).writeToFile("$directory/$name", true)
        }
        check(isWritten) { "Could not write $name" }
    }

    override suspend fun download(url: String, etag: String?, onBytes: (ByteArray, Int) -> Unit): AnimeListAnswer {
        val headers = etag?.let { mapOf("If-None-Match" to it) }.orEmpty()
        val answer = httpRequestRaw("GET", url, headers, body = "", maxResponseBodyBytes = 64 * 1024 * 1024)
        if (answer.status == 200) onBytes(answer.bodyBytes, answer.bodyBytes.size)
        return AnimeListAnswer(answer.status, answer.headers.entries.find { it.key.equals("etag", ignoreCase = true) }?.value)
    }
}
