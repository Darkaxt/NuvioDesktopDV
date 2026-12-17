package com.nuvio.app.core.storage

import java.net.JarURLConnection
import java.net.URL
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal object DesktopCache {
    fun installVersionedFiles(namespace: String, files: Map<String, ByteArray>): Path {
        require(files.isNotEmpty())
        val directory = versionedDirectory(namespace, files)
        files.forEach { (relativePath, bytes) ->
            writeIfChanged(resolveTarget(directory, relativePath), bytes)
        }
        pruneOtherVersions(namespace, directory)
        return directory
    }

    fun installVersionedResources(namespace: String, resources: Map<String, URL>): Path {
        require(resources.isNotEmpty())
        val directory = versionedDirectory(
            namespace,
            resources.mapValues { (_, url) -> resourceStamp(url).toByteArray(Charsets.UTF_8) },
        )
        resources.forEach { (relativePath, url) ->
            val target = resolveTarget(directory, relativePath)
            if (!Files.exists(target)) {
                openResourceStream(url).use { input ->
                    writeAtomically(target) { pending -> Files.copy(input, pending, StandardCopyOption.REPLACE_EXISTING) }
                }
            }
        }
        pruneOtherVersions(namespace, directory)
        return directory
    }

    /**
     * Version directories are content addressed, so every desktop update installs a
     * new one. Without this the previous native player payload (~110 MB) and player
     * UI copies stayed on disk forever. Best effort: files still held open by another
     * instance are skipped, and the leftover directory is retried on the next launch.
     */
    private fun pruneOtherVersions(namespace: String, keep: Path) {
        val cacheDir = DesktopStorage.cacheDir
        val root = cacheDir.resolve(namespace).normalize()
        if (!root.startsWith(cacheDir) || keep.parent != root) return
        if (!isPlainDirectoryChain(cacheDir, root)) return
        pruneVersionDirectories(root, keep)
    }

    private fun versionedDirectory(namespace: String, versionInputs: Map<String, ByteArray>): Path {
        require(namespace.isNotBlank())
        val digest = MessageDigest.getInstance("SHA-256")
        versionInputs.toSortedMap().forEach { (path, bytes) ->
            digest.update(path.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(bytes)
        }
        val version = digest.digest().joinToString("") { byte -> "%02x".format(byte) }.take(24)
        val directory = DesktopStorage.cacheDir.resolve(namespace).resolve(version).normalize()
        require(directory.startsWith(DesktopStorage.cacheDir))
        return directory
    }

    private fun resolveTarget(directory: Path, relativePath: String): Path {
        val target = directory.resolve(relativePath).normalize()
        require(target.startsWith(directory))
        return target
    }

    private fun resourceStamp(url: URL): String =
        if (url.protocol.equals("file", ignoreCase = true)) {
            Path.of(url.toURI()).let { path ->
                "${Files.size(path)}:${Files.getLastModifiedTime(path).toMillis()}"
            }
        } else {
            val connection = url.openConnection().apply { useCaches = false }
            when (connection) {
                is JarURLConnection -> connection.jarFile.use { jarFile ->
                    val entry = requireNotNull(jarFile.getJarEntry(connection.entryName))
                    "${entry.size}:${entry.crc}"
                }
                else -> {
                    val stamp = "${connection.contentLengthLong}:${connection.lastModified}"
                    connection.getInputStream().use { }
                    stamp
                }
            }
        }

    private fun openResourceStream(url: URL) =
        url.openConnection().apply { useCaches = false }.getInputStream()

    private fun writeIfChanged(target: Path, bytes: ByteArray) {
        if (Files.exists(target) && Files.readAllBytes(target).contentEquals(bytes)) return
        writeAtomically(target) { pending -> Files.write(pending, bytes) }
    }

    internal fun writeAtomically(target: Path, write: (Path) -> Unit) {
        Files.createDirectories(target.parent)
        val pending = Files.createTempFile(target.parent, target.fileName.toString(), ".part")
        try {
            write(pending)
            runCatching {
                Files.move(
                    pending,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }.getOrElse {
                Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(pending) }
        }
    }
}

private val versionDirectoryName = Regex("[0-9a-f]{24}")

/**
 * Removes the other version directories of one namespace. Only names this cache creates (24 hex
 * digits) qualify, and links or junctions are never followed: a reparse point is removed as a link,
 * not entered, so nothing outside the namespace can be deleted.
 */
internal fun pruneVersionDirectories(root: Path, keep: Path) {
    if (!isPlainDirectory(root)) return
    if (keep.parent != root) return
    val keepName = keep.fileName?.toString() ?: return
    runCatching {
        Files.newDirectoryStream(root).use { entries ->
            for (entry in entries) {
                val name = entry.fileName.toString()
                if (name == keepName || !versionDirectoryName.matches(name)) continue
                val attributes = runCatching {
                    Files.readAttributes(entry, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                }.getOrNull() ?: continue
                if (!attributes.isDirectory || attributes.isSymbolicLink || attributes.isOther) continue
                runCatching { deleteTreeWithoutFollowingLinks(entry) }
            }
        }
    }
}

/** A real directory: not a link, junction or other reparse point (a junction reads as directory and other). */
private fun isPlainDirectory(path: Path): Boolean = runCatching {
    val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    attributes.isDirectory && !attributes.isSymbolicLink && !attributes.isOther
}.getOrDefault(false)

/** Every component below [base] down to [path] is a plain directory, so pruning cannot be redirected. */
internal fun isPlainDirectoryChain(base: Path, path: Path): Boolean {
    if (!path.startsWith(base)) return false
    var current = base
    for (part in base.relativize(path)) {
        current = current.resolve(part)
        if (!isPlainDirectory(current)) return false
    }
    return true
}

private fun deleteTreeWithoutFollowingLinks(directory: Path) {
    Files.walkFileTree(directory, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
            // A junction reads as a directory and as "other": remove the link itself, never its target.
            if (dir != directory && (attrs.isSymbolicLink || attrs.isOther)) {
                runCatching { Files.delete(dir) }
                return FileVisitResult.SKIP_SUBTREE
            }
            return FileVisitResult.CONTINUE
        }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            runCatching { Files.delete(file) }
            return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult = FileVisitResult.CONTINUE

        override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult {
            runCatching { Files.delete(dir) }
            return FileVisitResult.CONTINUE
        }
    })
}
