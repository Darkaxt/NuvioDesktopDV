package com.nuvio.app.features.playback.svp

import co.touchlab.kermit.Logger
import java.io.File
import java.nio.file.Path
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.io.path.isRegularFile

/** One SVP Manager process the app started. */
internal interface SvpManagerProcess {
    val pid: Long
    val isAlive: Boolean

    /** Sends a normal close request (no force); true when Windows accepted it. */
    fun requestClose(): Boolean

    /** Runs [action] once the process has exited (at once if it already has). */
    fun onExit(action: () -> Unit)
}

/** Finds and starts SVP Manager. */
internal interface SvpManagerHost {
    /** Any SVP Manager runs, the app's own or the user's. */
    fun isRunning(): Boolean

    fun start(rootDir: Path): SvpManagerProcess?
}

internal fun interface SvpDelayScheduler {
    /** Runs [action] after [delayMillis]; the returned function cancels it. */
    fun schedule(delayMillis: Long, action: () -> Unit): () -> Unit
}

/**
 * SVP's plugins draw a red border on the picture when SVP Manager is not running; SVP's developer
 * confirms this is deliberate (https://www.svp-team.com/forum/viewtopic.php?id=5344). While any
 * player holds SVP, the app keeps Manager running. A few seconds after the last player lets go it
 * closes the Manager, but only one the app started itself: one the user had open stays open.
 *
 * The app keeps the process it started until that process has exited. A close request made in
 * Manager's first seconds is refused by Windows, so the request is repeated until Manager exits.
 */
internal class SvpManagerLifecycle(
    private val host: SvpManagerHost,
    private val scheduler: SvpDelayScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = Thread::sleep,
) {
    private val log = Logger.withTag("SVP")
    private var users = 0
    private var rootDir: Path? = null
    private var owned: SvpManagerProcess? = null
    private var ownedStartedAt = 0L
    /** Windows accepted a close request for [owned]: it is exiting and no longer counts as running. */
    private var closeAccepted = false
    private var closeAttempts = 0
    private var cancelPendingClose: (() -> Unit)? = null
    /** Bumped by every cancel, so a close step already waiting for the lock does not run on. */
    private var closeGeneration = 0
    private var startBlockedUntil = 0L

    /** A player holds SVP: count it and make sure Manager runs. */
    @Synchronized
    fun acquire(rootDir: Path) {
        users++
        cancelClose()
        ensureRunning(rootDir)
    }

    /** While SVP is held: start Manager if none runs. */
    @Synchronized
    fun ensureRunning(rootDir: Path) {
        this.rootDir = rootDir
        if (users == 0) return
        val current = owned
        if (current != null) {
            // A Manager being closed is replaced once it has exited (see exited()).
            if (current.isAlive) return
            exited(current)
            return
        }
        if (host.isRunning()) return
        val now = clock()
        if (now < startBlockedUntil) return
        val started = host.start(rootDir)
        if (started == null) {
            startBlockedUntil = now + START_BACKOFF_MILLIS
            return
        }
        owned = started
        ownedStartedAt = now
        closeAccepted = false
        closeAttempts = 0
        log.i { "started SVP Manager pid=${started.pid}" }
        started.onExit { exited(started) }
    }

    /** A player no longer holds SVP: close the Manager the app started once no player holds it. */
    @Synchronized
    fun release() {
        if (users == 0) return
        users--
        if (users > 0 || owned == null) return
        cancelClose()
        scheduleCloseStep(CLOSE_DELAY_MILLIS)
    }

    /**
     * At app exit: ask the Manager the app started to close until it has exited, for a few seconds.
     * A young Manager refuses the request or accepts it and stays, so only its exit counts.
     */
    fun closeAtExit() {
        val process = synchronized(this) { owned } ?: return
        val deadline = clock() + EXIT_CLOSE_MILLIS
        while (process.isAlive && clock() < deadline) {
            process.requestClose()
            val requestDeadline = minOf(deadline, clock() + EXIT_RETRY_MILLIS)
            while (process.isAlive && clock() < requestDeadline) sleep(EXIT_POLL_MILLIS)
        }
        if (process.isAlive) log.w { "SVP Manager pid=${process.pid} still running at exit" }
    }

    private fun scheduleCloseStep(delayMillis: Long) {
        val generation = closeGeneration
        cancelPendingClose = scheduler.schedule(delayMillis) { closeStep(generation) }
    }

    @Synchronized
    private fun closeStep(generation: Int) {
        if (generation != closeGeneration) return
        cancelPendingClose = null
        val process = owned ?: return
        if (users > 0) return
        if (!process.isAlive) {
            exited(process)
            return
        }
        if (closeAttempts >= MAX_CLOSE_ATTEMPTS) {
            log.w { "SVP Manager pid=${process.pid} still running after $closeAttempts close requests" }
            return
        }
        closeAttempts++
        val accepted = process.requestClose()
        if (accepted) closeAccepted = true
        log.i { "close request $closeAttempts for SVP Manager pid=${process.pid}: ${if (accepted) "accepted" else "refused"}" }
        // Asked again until it has exited: Windows refuses the request while Manager starts up.
        scheduleCloseStep(CLOSE_RETRY_MILLIS)
    }

    @Synchronized
    private fun exited(process: SvpManagerProcess) {
        if (owned !== process) return
        val quickExit = !closeAccepted && clock() - ownedStartedAt < QUICK_EXIT_MILLIS
        owned = null
        closeAccepted = false
        closeAttempts = 0
        cancelClose()
        if (quickExit) {
            // Typically a second instance leaving because a Manager this app cannot see already runs.
            startBlockedUntil = clock() + START_BACKOFF_MILLIS
            log.w { "SVP Manager pid=${process.pid} exited right after start; not restarting it for a minute" }
        } else {
            log.i { "SVP Manager pid=${process.pid} exited" }
        }
        val root = rootDir
        if (users > 0 && root != null) ensureRunning(root)
    }

    private fun cancelClose() {
        closeGeneration++
        cancelPendingClose?.invoke()
        cancelPendingClose = null
    }

    companion object {
        const val CLOSE_DELAY_MILLIS = 5_000L
        const val CLOSE_RETRY_MILLIS = 2_000L
        const val MAX_CLOSE_ATTEMPTS = 15
        const val QUICK_EXIT_MILLIS = 5_000L
        const val START_BACKOFF_MILLIS = 60_000L
        private const val EXIT_CLOSE_MILLIS = 6_000L
        private const val EXIT_RETRY_MILLIS = 1_000L
        private const val EXIT_POLL_MILLIS = 100L

        val shared: SvpManagerLifecycle by lazy {
            val executor = ScheduledThreadPoolExecutor(1) { runnable ->
                Thread(runnable, "nuvio-svp-manager").apply { isDaemon = true }
            }.apply { removeOnCancelPolicy = true }
            val scheduler = SvpDelayScheduler { delayMillis, action ->
                val future = executor.schedule(Runnable { action() }, delayMillis, TimeUnit.MILLISECONDS)
                ({ future.cancel(false) })
            }
            SvpManagerLifecycle(WindowsSvpManagerHost, scheduler).also { lifecycle ->
                // The app closing mid-video also closes the Manager it started.
                Runtime.getRuntime().addShutdownHook(Thread({ lifecycle.closeAtExit() }, "nuvio-svp-manager-close"))
            }
        }
    }
}

internal object WindowsSvpManagerHost : SvpManagerHost {
    private val log = Logger.withTag("SVP")
    private const val EXECUTABLE = "SVPManager.exe"
    private const val TASKKILL_WAIT_SECONDS = 5L
    private val nul = File("NUL")

    override fun isRunning(): Boolean = ProcessHandle.allProcesses().anyMatch { process ->
        process.info().command().map { it.endsWith(EXECUTABLE, ignoreCase = true) }.orElse(false)
    }

    override fun start(rootDir: Path): SvpManagerProcess? {
        val executable = rootDir.resolve(EXECUTABLE)
        if (!executable.isRegularFile()) {
            log.w { "SVP Manager not found at $executable; SVP may mark the picture" }
            return null
        }
        return runCatching {
            ProcessBuilder(executable.toString())
                .directory(rootDir.toFile())
                .redirectInput(ProcessBuilder.Redirect.from(nul))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
                .toHandle()
        }
            .onFailure { error -> log.w(error) { "SVP Manager start failed" } }
            .getOrNull()
            ?.let(::HandleProcess)
    }

    private class HandleProcess(private val handle: ProcessHandle) : SvpManagerProcess {
        override val pid: Long get() = handle.pid()
        override val isAlive: Boolean get() = handle.isAlive

        override fun requestClose(): Boolean {
            if (!handle.isAlive) return true
            return runCatching {
                val taskkill = ProcessBuilder("taskkill", "/PID", handle.pid().toString())
                    .redirectInput(ProcessBuilder.Redirect.from(nul))
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start()
                if (taskkill.waitFor(TASKKILL_WAIT_SECONDS, TimeUnit.SECONDS)) {
                    taskkill.exitValue() == 0
                } else {
                    taskkill.destroy()
                    false
                }
            }
                .onFailure { error -> log.w(error) { "SVP Manager close request failed" } }
                .getOrDefault(false)
        }

        override fun onExit(action: () -> Unit) {
            handle.onExit().thenRun { action() }
        }
    }
}
