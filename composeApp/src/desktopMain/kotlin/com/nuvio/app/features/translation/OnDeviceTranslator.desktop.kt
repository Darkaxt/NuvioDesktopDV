package com.nuvio.app.features.translation

import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.desktop.DesktopHostOs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

internal actual fun onDeviceTranslator(): OnDeviceTranslator? =
    if (DesktopHostOs.current == DesktopHostOs.WINDOWS) {
        DesktopTranslator(DesktopStorage.cacheDir.resolve("translation"), DesktopStorage.store("nuvio_comment_translation"))
    } else {
        null
    }

/** The program, the packs and earlier results in [root]; each part is fetched when a language first needs it. */
internal class DesktopTranslator(
    private val root: Path,
    private val store: DesktopStorage.Store,
    private val packs: List<TranslationPack> = TranslationPack.all,
    private val download: (url: String, target: Path, size: Long, sha256: String) -> Unit = ::downloadPinned,
) : OnDeviceTranslator {
    private val log = Logger.withTag("Translation")
    private val packsDir = root.resolve("packs")
    private val resultsDir = root.resolve("results")
    private val exe = root.resolve("engine").resolve(ENGINE_NAME)
    private val engine = TranslationEngine(exe, packsDir, root)

    override val languages: List<String> = packs.flatMap { listOf(it.from, it.to) }.distinct()

    override fun languageName(code: String): String =
        Locale.forLanguageTag(code).let { if ('-' in code) it.displayName else it.displayLanguage }.ifEmpty { code }

    override fun appLanguage(): String = Locale.getDefault().toLanguageTag()
    override fun loadSetting(key: String): String? = store.getString(key)
    override fun saveSetting(key: String, value: String) = store.putString(key, value)

    override suspend fun isReady(from: String, to: String): Boolean = withContext(Dispatchers.IO) {
        hasEngine() && chain(from, to).all(::installed)
    }

    override suspend fun prepare(from: String, to: String) = withContext(Dispatchers.IO) {
        val missing = chain(from, to).filterNot(::installed)
        if (!hasEngine()) download(ENGINE_URL, exe, ENGINE_SIZE, ENGINE_SHA256)
        if (missing.isEmpty()) return@withContext
        missing.forEach(::install)
        engine.stop()
    }

    override suspend fun translate(text: String, from: String, to: String): String = withContext(Dispatchers.IO) {
        val chain = chain(from, to)
        val earlier = resultsDir.resolve(sha256("${chain.joinToString { it.folder }}\n$text") + ".txt")
        if (earlier.isRegularFile()) return@withContext earlier.readText()
        val translated = translationPieces(text).joinToString("") { if (it.translate) engine.translate(it.text, from, to) else it.text }
        runCatching { keep(earlier, translated) }.onFailure { log.w(it) { "translation not kept" } }
        translated
    }

    /** Ends the program now instead of when it has been idle. */
    fun close() = engine.stop()

    private fun chain(from: String, to: String): List<TranslationPack> =
        TranslationPack.chain(from, to, packs) ?: error("No language pack for $from to $to")

    private fun hasEngine(): Boolean = exe.isRegularFile() && Files.size(exe) == ENGINE_SIZE

    /** The description is written last, so a pack half there is never taken for one. */
    private fun installed(pack: TranslationPack): Boolean = packsDir.resolve(pack.folder).resolve(DESCRIPTION).isRegularFile()

    private fun install(pack: TranslationPack) {
        log.i { "getting ${pack.folder}" }
        Files.createDirectories(packsDir)
        // An older version would be a second pack for the same languages.
        packsDir.listDirectoryEntries("${pack.from}-${pack.to}-*").filter { it.name != pack.folder }.forEach {
            engine.stop()
            it.toFile().deleteRecursively()
        }
        val dir = packsDir.resolve(pack.folder)
        pack.files.forEach { file ->
            val target = dir.resolve(file.name)
            if (!target.exists()) download(TranslationPack.CDN + file.location, target, file.size, file.sha256)
        }
        dir.resolve("config.intgemm8bitalpha.yml").writeText(pack.config())
        writeWhole(dir.resolve(DESCRIPTION), pack.modelInfo())
    }

    private fun keep(file: Path, text: String) {
        Files.createDirectories(resultsDir)
        writeWhole(file, text)
        val all = resultsDir.toFile().listFiles().orEmpty()
        if (all.size > KEPT) all.sortedBy { it.lastModified() }.take(all.size - KEPT * 3 / 4).forEach { it.delete() }
    }

    /** The file appears with all of its text or not at all, also when the app ends meanwhile. */
    private fun writeWhole(file: Path, text: String) {
        val partial = Files.createTempFile(file.parent, "write", ".part")
        try {
            partial.writeText(text)
            Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(partial)
        }
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        private const val DESCRIPTION = "model_info.json"
        private const val KEPT = 2_000

        /** translateLocally v0.0.2+8e31cff for Windows, mirrored unchanged on MailCraft's release. */
        private const val ENGINE_NAME = "translatelocally-0.0.2-8e31cff-windows-x64.exe"
        private const val ENGINE_URL = "https://github.com/Darkaxt/mailcraft/releases/download/translate-engine-0.0.2/$ENGINE_NAME"
        private const val ENGINE_SIZE = 59_515_392L
        private const val ENGINE_SHA256 = "b7cb0f58369cc508812f049af8c07ed59f2340e8007d31ee672dcef450e53aa4"
    }
}
