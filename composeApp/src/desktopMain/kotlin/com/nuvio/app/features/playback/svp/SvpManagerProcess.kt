package com.nuvio.app.features.playback.svp

import co.touchlab.kermit.Logger
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/**
 * SVP's plugins draw a red border on the picture when SVP Manager is not running; SVP's developer
 * confirms this is deliberate (https://www.svp-team.com/forum/viewtopic.php?id=5344). While any
 * player plans SVP, the app keeps Manager running, and closes it once no player needs it, but only
 * a Manager the app started itself: one the user had open stays open.
 */
internal object SvpManagerProcess {
    private val log = Logger.withTag("SVP")
    private const val EXECUTABLE = "SVPManager.exe"
    private var users = 0
    private var owned: ProcessHandle? = null

    init {
        // The app closing mid-video also closes the Manager it started.
        Runtime.getRuntime().addShutdownHook(Thread({ closeOwned() }, "nuvio-svp-manager-close"))
    }

    /** A player plans SVP: count it and make sure Manager runs. */
    @Synchronized
    fun acquire(rootDir: Path) {
        users++
        ensureRunning(rootDir)
    }

    /** While SVP runs: start Manager again if it was closed. */
    @Synchronized
    fun ensureRunning(rootDir: Path) {
        if (users == 0 || owned?.isAlive == true || isRunning()) return
        val executable = rootDir.resolve(EXECUTABLE)
        if (!executable.isRegularFile()) {
            log.w { "SVP Manager not found at $executable; SVP may mark the picture" }
            return
        }
        owned = runCatching {
            ProcessBuilder(executable.toString())
                .directory(rootDir.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
                .toHandle()
        }
            .onFailure { error -> log.w(error) { "SVP Manager start failed" } }
            .getOrNull()
        owned?.let { log.i { "started SVP Manager pid=${it.pid()}" } }
    }

    /** A player no longer needs SVP: close the Manager the app started once no player needs it. */
    @Synchronized
    fun release() {
        if (users == 0) return
        users--
        if (users > 0) return
        closeOwned()
    }

    @Synchronized
    private fun closeOwned() {
        val handle = owned ?: return
        owned = null
        if (!handle.isAlive) return
        // A normal close request (no /F): Manager exits on its own and keeps its settings.
        runCatching {
            ProcessBuilder("taskkill", "/PID", handle.pid().toString())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
        }.onFailure { error -> log.w(error) { "SVP Manager close failed" } }
        log.i { "closing SVP Manager pid=${handle.pid()}" }
    }

    private fun isRunning(): Boolean = ProcessHandle.allProcesses().anyMatch { process ->
        process.info().command().map { it.endsWith(EXECUTABLE, ignoreCase = true) }.orElse(false)
    }
}
