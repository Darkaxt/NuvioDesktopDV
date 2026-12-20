package com.nuvio.app.core.window

import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.StandardWatchEventKinds

/**
 * One NuvioDV process per user. The first start holds a file lock; a later start (for example while the
 * window is hidden to the tray) drops a request file with its launch arguments and exits, and the running
 * process shows its window and handles the arguments (nuvio:// and stremio:// links).
 */
internal object DesktopSingleInstance {
    private val log = Logger.withTag("DesktopSingleInstance")
    private val _showRequests = MutableStateFlow(0L)

    /** Increments on every hand-off from a later start; the window shows itself on each change. */
    val showRequests: StateFlow<Long> = _showRequests.asStateFlow()

    // Held for the life of the process; the OS releases the lock when it exits.
    private var channel: FileChannel? = null
    private var lock: FileLock? = null

    /**
     * Returns true when this process is the running instance (or the lock is unusable, which never blocks
     * a start). Returns false after handing [args] to the running instance: the caller exits.
     */
    fun acquireOrHandOff(dir: Path, args: Array<String>, onArgs: (Array<String>) -> Unit): Boolean {
        val requests = dir.resolve("requests")
        return try {
            Files.createDirectories(requests)
            val opened = FileChannel.open(dir.resolve("instance.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            // An update restart may still be finishing the previous process's exit (an icon-change restart
            // releases the lock first); kept short because every ordinary second start waits it out.
            var acquired = opened.tryLock()
            var waited = 0L
            while (acquired == null && waited < HANDOFF_GRACE_MILLIS) {
                Thread.sleep(LOCK_RETRY_MILLIS)
                waited += LOCK_RETRY_MILLIS
                acquired = opened.tryLock()
            }
            if (acquired == null) {
                opened.close()
                handOff(requests, args)
                false
            } else {
                channel = opened
                lock = acquired
                watch(requests, onArgs)
                true
            }
        } catch (error: Exception) {
            log.w(error) { "single-instance lock unavailable; starting normally" }
            true
        }
    }

    /** Releases the lock before this process starts its own replacement (restart after an icon change). */
    fun release() {
        runCatching { lock?.release() }
        runCatching { channel?.close() }
        lock = null
        channel = null
    }

    private const val HANDOFF_GRACE_MILLIS = 300L
    private const val LOCK_RETRY_MILLIS = 100L

    private fun handOff(requests: Path, args: Array<String>) {
        val temp = Files.createTempFile(requests, "request", ".tmp")
        Files.write(temp, args.toList(), StandardCharsets.UTF_8)
        Files.move(temp, requests.resolve(temp.fileName.toString().removeSuffix(".tmp") + ".req"), StandardCopyOption.ATOMIC_MOVE)
    }

    private fun watch(requests: Path, onArgs: (Array<String>) -> Unit) {
        val watcher = requests.fileSystem.newWatchService()
        requests.register(watcher, StandardWatchEventKinds.ENTRY_CREATE)
        Thread({
            // Requests left by a start that raced this one's lock are handled first.
            drain(requests, onArgs)
            while (true) {
                val key = runCatching { watcher.take() }.getOrNull() ?: return@Thread
                key.pollEvents()
                drain(requests, onArgs)
                if (!key.reset()) return@Thread
            }
        }, "nuvio-single-instance").apply { isDaemon = true }.start()
    }

    private fun drain(requests: Path, onArgs: (Array<String>) -> Unit) {
        val files = runCatching { Files.list(requests).use { stream -> stream.filter { it.toString().endsWith(".req") }.toList() } }
            .getOrDefault(emptyList())
        for (file in files) {
            val args = runCatching { Files.readAllLines(file, StandardCharsets.UTF_8) }.getOrDefault(emptyList())
            runCatching { Files.deleteIfExists(file) }
            _showRequests.value = _showRequests.value + 1
            runCatching { onArgs(args.filter { it.isNotBlank() }.toTypedArray()) }
                .onFailure { error -> log.w(error) { "launch arguments from a second start failed" } }
        }
    }
}
