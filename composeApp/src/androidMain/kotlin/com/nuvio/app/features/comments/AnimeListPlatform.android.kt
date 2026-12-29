package com.nuvio.app.features.comments

import android.content.Context
import android.util.AtomicFile
import com.nuvio.app.features.addons.AddonHttpClientProvider
import java.io.File

internal actual fun animeListPlatform(): AnimeListPlatform = AndroidAnimeListPlatform

internal object AndroidAnimeListPlatform : AnimeListPlatform {
    private var directory: File? = null

    /** Not in the backup: the list is public and comes again by itself. */
    fun initialize(context: Context) {
        directory = File(context.noBackupFilesDir, "anime-list")
    }

    override fun read(name: String): ByteArray? =
        file(name).let { file -> if (file.baseFile.isFile) file.readFully() else null }

    override fun write(name: String, bytes: ByteArray) {
        val file = file(name)
        file.baseFile.parentFile?.mkdirs()
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
    }

    override suspend fun download(url: String, etag: String?, onBytes: (ByteArray, Int) -> Unit): AnimeListAnswer =
        AddonHttpClientProvider.get().downloadAnimeList(url, etag, onBytes)

    private fun file(name: String) = AtomicFile(File(checkNotNull(directory) { "No directory for the anime list" }, name))
}
