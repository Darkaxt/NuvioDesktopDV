package com.nuvio.app.core.storage

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopCachePruneTest {
    @Test
    fun removesEveryVersionDirectoryExceptTheInstalledOne() = withTempRoot { root ->
        val current = Files.createDirectories(root.resolve(CURRENT))
        val previous = Files.createDirectories(root.resolve(PREVIOUS))
        Files.writeString(previous.resolve("libplayer_bridge.dll"), "stale payload")

        pruneVersionDirectories(root, current)

        assertTrue(Files.isDirectory(current))
        assertFalse(Files.exists(previous))
    }

    @Test
    fun neverPrunesThroughANamespaceThatIsAJunction() = withTempRoot { root ->
        val outside = Files.createDirectories(root.resolve("outside"))
        val foreign = Files.createDirectories(outside.resolve(PREVIOUS))
        val cache = Files.createDirectories(root.resolve("cache"))
        val namespace = cache.resolve("namespace")
        if (!link(namespace, outside)) return@withTempRoot

        pruneVersionDirectories(namespace, namespace.resolve(CURRENT))

        assertTrue(Files.isDirectory(foreign))
        assertFalse(isPlainDirectoryChain(cache, namespace))
    }

    @Test
    fun leavesDirectoriesThisCacheDidNotNameAlone() = withTempRoot { root ->
        val current = Files.createDirectories(root.resolve(CURRENT))
        val other = Files.createDirectories(root.resolve("payload"))

        pruneVersionDirectories(root, current)

        assertTrue(Files.isDirectory(other))
    }

    @Test
    fun neverDeletesThroughALinkInsideAStaleVersion() = withTempRoot { root ->
        val namespace = Files.createDirectories(root.resolve("namespace"))
        val current = Files.createDirectories(namespace.resolve(CURRENT))
        val previous = Files.createDirectories(namespace.resolve(PREVIOUS))
        val outside = Files.createDirectories(root.resolve("outside"))
        val kept = Files.writeString(outside.resolve("keep.txt"), "keep")
        if (!link(previous.resolve("link"), outside)) return@withTempRoot

        pruneVersionDirectories(namespace, current)

        assertTrue(Files.exists(kept))
        assertFalse(Files.exists(previous))
    }

    @Test
    fun leavesFilesInsideTheNamespaceAlone() = withTempRoot { root ->
        val current = Files.createDirectories(root.resolve(CURRENT))
        val stray = Files.writeString(root.resolve("notes.txt"), "keep")

        pruneVersionDirectories(root, current)

        assertTrue(Files.isDirectory(current))
        assertTrue(Files.exists(stray))
    }

    @Test
    fun doesNothingWhenTheNamespaceDoesNotExist() = withTempRoot { root ->
        val missing = root.resolve("missing")

        pruneVersionDirectories(missing, missing.resolve(CURRENT))

        assertFalse(Files.exists(missing))
    }

    @Test
    fun ignoresAVersionDirectoryOutsideTheNamespace() = withTempRoot { root ->
        val namespace = Files.createDirectories(root.resolve("namespace"))
        val installed = Files.createDirectories(namespace.resolve(PREVIOUS))
        val outside = Files.createDirectories(root.resolve("outside"))

        pruneVersionDirectories(namespace, outside)

        assertTrue(Files.isDirectory(installed))
    }

    private companion object {
        const val CURRENT = "0123456789abcdef01234567"
        const val PREVIOUS = "fedcba9876543210fedcba98"
    }

    /** A junction on Windows (no privilege needed), a symbolic link elsewhere. */
    private fun link(link: Path, target: Path): Boolean =
        runCatching {
            ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                .redirectErrorStream(true).start().waitFor() == 0
        }.getOrDefault(false) || runCatching { Files.createSymbolicLink(link, target) }.isSuccess

    private fun withTempRoot(block: (Path) -> Unit) {
        val root = Files.createTempDirectory("nuvio-cache-prune-test")
        try {
            block(root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
