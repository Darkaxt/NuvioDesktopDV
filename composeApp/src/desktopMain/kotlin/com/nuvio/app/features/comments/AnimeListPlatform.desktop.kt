package com.nuvio.app.features.comments

import com.nuvio.app.core.storage.DesktopCache
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.addons.desktopHttpClient
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

internal actual fun animeListPlatform(): AnimeListPlatform =
    DesktopAnimeListPlatform(DesktopStorage.cacheDir.resolve("anime-list"))

internal class DesktopAnimeListPlatform(private val directory: Path) : AnimeListPlatform {
    override fun read(name: String): ByteArray? =
        directory.resolve(name).takeIf { Files.isRegularFile(it) }?.let(Files::readAllBytes)

    override fun write(name: String, bytes: ByteArray) =
        DesktopCache.writeAtomically(directory.resolve(name)) { pending ->
            FileChannel.open(pending, StandardOpenOption.WRITE).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                // On the disk before it takes the old one's place, so that a power cut leaves one of the two.
                channel.force(true)
            }
        }

    override suspend fun download(url: String, etag: String?, onBytes: (ByteArray, Int) -> Unit): AnimeListAnswer =
        desktopHttpClient.downloadAnimeList(url, etag, onBytes)
}
