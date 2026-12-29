package com.nuvio.app.core.storage

import co.touchlab.kermit.Logger
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Comparator
import java.util.Locale
import java.util.Properties
import kotlin.io.path.exists

internal object DesktopStorage {
    const val STORAGE_ROOT_PROPERTY = "nuviodv.storage.root"
    private val json = Json { ignoreUnknownKeys = true }
    private val log = Logger.withTag("DesktopStorage")
    private val stores = mutableMapOf<String, Store>()

    val rootDir: Path by lazy {
        resolveAppDataDir().also { Files.createDirectories(it) }
    }

    val cacheDir: Path by lazy {
        runCatching { resolveCacheDir().also { Files.createDirectories(it) } }
            .getOrElse {
                Paths.get(System.getProperty("java.io.tmpdir")).resolve("nuvio-cache")
                    .also { Files.createDirectories(it) }
            }
    }

    fun store(name: String): Store = synchronized(stores) {
        stores.getOrPut(name) { Store(rootDir.resolve("$name.properties")) }
    }

    /**
     * Deletes everything. The stores stay registered, because their users keep them as long as the app runs, and none
     * can write between the deletion of its file and that of its values.
     */
    fun wipe() = synchronized(stores) {
        val all = stores.values.toList()
        val wipeAll: () -> Unit = {
            try {
                deleteFiles()
            } finally {
                all.forEach(Store::reset)
            }
        }
        all.fold(wipeAll) { inner, store -> { store.hold(inner) } }()
    }

    private fun deleteFiles() {
        if (!rootDir.exists()) return
        Files.walk(rootDir).use { stream ->
            stream
                .sorted(Comparator.reverseOrder())
                .filter { it != rootDir }
                .forEach { path -> runCatching { Files.deleteIfExists(path) } }
        }
    }

    // NuvioDV: test runs set this so they never read or write the user's real profile.
    private fun storageRootOverride(): Path? =
        System.getProperty(STORAGE_ROOT_PROPERTY)?.takeIf { it.isNotBlank() }?.let(Paths::get)

    private fun resolveAppDataDir(): Path {
        storageRootOverride()?.let { return it.resolve("data") }
        val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        val userHome = Paths.get(System.getProperty("user.home").orEmpty())
        return when {
            osName.contains("mac") -> userHome.resolve("Library/Application Support/NuvioDV")
            osName.contains("win") -> {
                val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
                (appData?.let(Paths::get) ?: userHome.resolve("AppData/Roaming")).resolve("NuvioDV")
            }
            else -> {
                val xdgConfig = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
                (xdgConfig?.let(Paths::get) ?: userHome.resolve(".config")).resolve("nuviodv")
            }
        }
    }

    private fun resolveCacheDir(): Path {
        storageRootOverride()?.let { return it.resolve("cache") }
        val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        val userHome = Paths.get(System.getProperty("user.home").orEmpty())
        return when {
            osName.contains("mac") -> userHome.resolve("Library/Caches/NuvioDV")
            osName.contains("win") -> {
                val localAppData = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                (localAppData?.let(Paths::get) ?: userHome.resolve("AppData/Local")).resolve("NuvioDV/Cache")
            }
            else -> {
                val xdgCache = System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }
                (xdgCache?.let(Paths::get) ?: userHome.resolve(".cache")).resolve("nuviodv")
            }
        }
    }

    internal class Store(
        private val file: Path,
    ) {
        private val lock = Any()
        private val properties = Properties()
        private var loaded = false

        /**
         * False while the file on disk is behind memory because the last write failed. The next change to the store
         * writes again, even one that sets a value memory already holds, so retrying the same save persists it.
         */
        @Volatile
        var isDurable: Boolean = true
            private set

        fun contains(key: String): Boolean = synchronized(lock) {
            ensureLoaded()
            properties.containsKey(key)
        }

        fun getString(key: String): String? = synchronized(lock) {
            ensureLoaded()
            properties.getProperty(key)
        }

        fun putString(key: String, value: String?) = synchronized(lock) {
            ensureLoaded()
            val changed = if (value == null) {
                properties.remove(key) != null
            } else {
                properties.setProperty(key, value) != value
            }
            if (changed || !isDurable) persist()
        }

        /**
         * Sets [key] and returns only once it is on disk, for values (credentials) whose save must not be reported
         * before it is committed. A failed write throws and puts the old value back in memory, so nothing reads a
         * value the disk does not hold and saving the same value again tries the write again.
         */
        fun commitString(key: String, value: String) = synchronized(lock) {
            ensureLoaded()
            val previous = properties.getProperty(key)
            if (previous == value && isDurable) return@synchronized
            properties.setProperty(key, value)
            if (!persist()) {
                if (previous == null) properties.remove(key) else properties.setProperty(key, previous)
                throw IOException("could not save ${file.fileName}")
            }
        }

        fun getBoolean(key: String): Boolean? =
            getString(key)?.toBooleanStrictOrNull()

        fun putBoolean(key: String, value: Boolean) {
            putString(key, value.toString())
        }

        fun getInt(key: String): Int? =
            getString(key)?.toIntOrNull()

        fun putInt(key: String, value: Int) {
            putString(key, value.toString())
        }

        fun getFloat(key: String): Float? =
            getString(key)?.toFloatOrNull()

        fun putFloat(key: String, value: Float) {
            putString(key, value.toString())
        }

        fun getStringSet(key: String): Set<String>? =
            getString(key)?.let { payload ->
                runCatching { json.decodeFromString<List<String>>(payload).toSet() }.getOrNull()
            }

        fun putStringSet(key: String, values: Set<String>) {
            putString(key, json.encodeToString(values.toList()))
        }

        fun remove(key: String) = synchronized(lock) {
            ensureLoaded()
            if (properties.remove(key) != null || !isDurable) persist()
        }

        /** Removes every key of this store. */
        fun clear() = synchronized(lock) {
            ensureLoaded()
            if (properties.isNotEmpty() || !isDurable) {
                properties.clear()
                persist()
            }
        }

        fun removeAll(keys: Iterable<String>) = synchronized(lock) {
            ensureLoaded()
            var changed = false
            keys.forEach { key ->
                if (properties.remove(key) != null) changed = true
            }
            if (changed || !isDurable) persist()
        }

        /** Removes [removed] and sets [values] in one atomic file write, so no half-replaced state reaches disk. */
        fun replace(removed: Iterable<String>, values: Map<String, String>) = synchronized(lock) {
            ensureLoaded()
            var changed = false
            removed.forEach { key ->
                if (key !in values && properties.remove(key) != null) changed = true
            }
            values.forEach { (key, value) ->
                if (properties.setProperty(key, value) != value) changed = true
            }
            if (changed || !isDurable) persist()
        }

        fun clearInMemory() = synchronized(lock) {
            properties.clear()
            loaded = false
        }

        /** Runs [block] while nobody else reads or changes the store. */
        fun hold(block: () -> Unit) = synchronized(lock, block)

        /** Starts empty after the files were deleted; one that could not be deleted is emptied. */
        fun reset() = synchronized(lock) {
            clearInMemory()
            isDurable = true
            if (file.exists()) {
                loaded = true
                persist()
            }
        }

        private fun ensureLoaded() {
            if (loaded) return
            loaded = true
            properties.clear()
            if (!file.exists()) return
            runCatching {
                Files.newInputStream(file).use { input ->
                    properties.load(input)
                }
            }
        }

        private fun persist(): Boolean {
            isDurable = runCatching {
                DesktopCache.writeAtomically(file) { pending ->
                    Files.newOutputStream(pending).use { output ->
                        properties.store(output, "NuvioDV desktop preferences")
                    }
                }
            }.onFailure { error -> log.w(error) { "could not save ${file.fileName}" } }.isSuccess
            return isDurable
        }
    }
}
