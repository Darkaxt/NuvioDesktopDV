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
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.inputStream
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
    private val program: TranslationPack.File = PROGRAM,
    private val download: (url: String, target: Path, size: Long, sha256: String) -> Unit = ::downloadPinned,
) : OnDeviceTranslator {
    private val log = Logger.withTag("Translation")
    private val packsDir = root.resolve("packs")
    private val resultsDir = root.resolve("results")
    private val exe = root.resolve("engine").resolve(program.name)
    private val engine = TranslationEngine(exe, packsDir, root)

    /** Files whose contents were checked since the app started. */
    private val checked = ConcurrentHashMap.newKeySet<Path>()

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
        val hasEngine = hasEngine()
        if (hasEngine && missing.isEmpty()) return@withContext
        // A running program would hold on to the files that are replaced.
        engine.stop()
        if (!hasEngine) download(program.location, exe, program.size, program.sha256)
        missing.forEach(::install)
        engine.stop()
    }

    override suspend fun translate(text: String, from: String, to: String): String = withContext(Dispatchers.IO) {
        val chain = chain(from, to)
        val earlier = resultsDir.resolve(sha256("${chain.joinToString { it.folder }}\n$text") + ".txt")
        if (earlier.isRegularFile()) return@withContext earlier.readText()
        val translated = try {
            translationPieces(text, from).joinToString("") { if (it.translate) engine.translate(it.text, from, to) else it.text }
        } catch (failure: Exception) {
            // Perhaps a file was damaged meanwhile: the next try looks at them again.
            checked.clear()
            throw failure
        }
        runCatching { keep(earlier, translated) }.onFailure { log.w(it) { "translation not kept" } }
        translated
    }

    /** Ends the program now instead of when it has been idle. */
    fun close() = engine.stop()

    private fun chain(from: String, to: String): List<TranslationPack> =
        TranslationPack.chain(from, to, packs) ?: error("No language pack for $from to $to")

    private fun hasEngine(): Boolean = intact(exe, program)

    /** The description is written last, so a pack half there is never taken for one. */
    private fun installed(pack: TranslationPack): Boolean {
        val dir = packsDir.resolve(pack.folder)
        return holds(dir.resolve(DESCRIPTION), pack.modelInfo()) && holds(dir.resolve(CONFIG), pack.config()) &&
            pack.files.all { intact(dir.resolve(it.name), it) }
    }

    private fun holds(file: Path, text: String): Boolean = runCatching { file.isRegularFile() && file.readText() == text }.getOrDefault(false)

    /** The size is looked at every time, the contents once per run and again after a failure. */
    private fun intact(file: Path, pinned: TranslationPack.File): Boolean = runCatching {
        file.isRegularFile() && Files.size(file) == pinned.size && synchronized(checked) {
            file in checked || (sha256(file) == pinned.sha256 && checked.add(file))
        }
    }.getOrDefault(false)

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
            if (!intact(target, file)) download(TranslationPack.CDN + file.location, target, file.size, file.sha256)
        }
        writeWhole(dir.resolve(CONFIG), pack.config())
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

    private fun sha256(text: String): String = hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    private fun sha256(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return hex(digest.digest())
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    companion object {
        private const val DESCRIPTION = "model_info.json"
        private const val CONFIG = "config.intgemm8bitalpha.yml"
        private const val KEPT = 2_000

        /** translateLocally v0.0.2+8e31cff for Windows, mirrored unchanged on MailCraft's release. */
        private val PROGRAM = "translatelocally-0.0.2-8e31cff-windows-x64.exe".let { name ->
            TranslationPack.File(
                kind = "program",
                name = name,
                size = 59_515_392L,
                sha256 = "b7cb0f58369cc508812f049af8c07ed59f2340e8007d31ee672dcef450e53aa4",
                location = "https://github.com/Darkaxt/mailcraft/releases/download/translate-engine-0.0.2/$name",
            )
        }
    }
}
