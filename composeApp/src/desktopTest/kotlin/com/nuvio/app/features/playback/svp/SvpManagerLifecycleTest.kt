package com.nuvio.app.features.playback.svp

import com.nuvio.app.features.playback.classification.AnimationToggleState
import com.nuvio.app.features.player.InterpolationBackend
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SvpManagerLifecycleTest {
    private val root: Path = Paths.get("svp-root")
    private val host = FakeHost()
    private val scheduler = FakeScheduler()
    private var now = 1_000_000L
    private val lifecycle = SvpManagerLifecycle(host, scheduler, clock = { now }, sleep = { now += it })

    @Test
    fun startsOnceForTwoPlayersAndClosesAfterTheLastRelease() {
        lifecycle.acquire(root)
        lifecycle.acquire(root)
        assertEquals(1, host.started.size)
        lifecycle.release()
        assertTrue(scheduler.tasks.isEmpty())
        lifecycle.release()
        assertEquals(1, scheduler.tasks.size)
        scheduler.runNext()
        assertEquals(1, host.started[0].closeRequests)
    }

    @Test
    fun newHoldDuringTheCloseDelayKeepsManager() {
        lifecycle.acquire(root)
        lifecycle.release()
        lifecycle.acquire(root)
        assertTrue(scheduler.tasks.isEmpty())
        assertEquals(0, host.started[0].closeRequests)
        assertEquals(1, host.started.size)
    }

    @Test
    fun refusedCloseIsRepeatedUntilManagerExitsAndStaysOwned() {
        lifecycle.acquire(root)
        val manager = host.started[0]
        manager.refuseCloses = 2
        lifecycle.release()
        scheduler.runNext() // refused: Manager still starting up
        scheduler.runNext() // refused
        scheduler.runNext() // accepted
        assertEquals(3, manager.closeRequests)
        manager.exit()
        assertTrue(scheduler.tasks.isEmpty())
        // Still the app's own Manager: the next video starts a new one instead of trusting a stale one.
        now += 60_000
        lifecycle.acquire(root)
        assertEquals(2, host.started.size)
    }

    @Test
    fun holdWhileManagerIsExitingStartsAFreshOneAfterItHasGone() {
        lifecycle.acquire(root)
        val first = host.started[0]
        now += 30_000
        lifecycle.release()
        scheduler.runNext() // accepted, still exiting
        lifecycle.acquire(root)
        assertEquals(1, host.started.size)
        first.exit()
        assertEquals(2, host.started.size)
        assertTrue(host.started[1].isAlive)
    }

    @Test
    fun managerTheUserStartedIsNeverClosed() {
        host.externalRunning = true
        lifecycle.acquire(root)
        lifecycle.release()
        assertTrue(host.started.isEmpty())
        assertTrue(scheduler.tasks.isEmpty())
    }

    @Test
    fun managerClosedWhileHeldIsStartedAgain() {
        lifecycle.acquire(root)
        now += 30_000
        host.started[0].exit()
        assertEquals(2, host.started.size)
    }

    @Test
    fun managerExitingRightAfterStartIsNotRestartedForAMinute() {
        lifecycle.acquire(root)
        now += 500
        host.started[0].exit()
        lifecycle.ensureRunning(root)
        assertEquals(1, host.started.size)
        now += SvpManagerLifecycle.START_BACKOFF_MILLIS
        lifecycle.ensureRunning(root)
        assertEquals(2, host.started.size)
    }

    @Test
    fun appExitRepeatsTheCloseRequestUntilManagerHasExited() {
        lifecycle.acquire(root)
        val manager = host.started[0]
        // Young Manager: refuses once, then accepts and stays, exits on the third request.
        manager.refuseCloses = 1
        manager.exitOnRequest = 3
        lifecycle.closeAtExit()
        assertEquals(3, manager.closeRequests)
        assertTrue(!manager.isAlive)
    }

    @Test
    fun sessionHoldsManagerAcrossNativeHandlesUntilTheStreamEnds() {
        val session = SvpSession(runtime = SvpRuntime(root), manager = lifecycle)
        val plan = SvpStartPlan(emptyList(), MutableStateFlow(AnimationToggleState()))
        session.beginStream(plan)
        session.attachHandle(1L)
        // retry / User-Agent retry / play without audio: same plan on a new native player
        session.detachHandle(1L)
        session.beginStream(plan)
        session.attachHandle(2L)
        session.detachHandle(2L)
        session.awaitIdle()
        assertEquals(1, host.started.size)
        assertTrue(scheduler.tasks.isEmpty())
        // Leaving the video before or after a native player exists ends the hold.
        session.endSession()
        session.awaitIdle()
        assertEquals(1, scheduler.tasks.size)
        // A following stream without SVP does not hold it again.
        session.beginStream(null)
        session.awaitIdle()
        assertEquals(1, scheduler.tasks.size)
    }

    @Test
    fun frucVulkanStreamDoesNotHoldManager() {
        val session = SvpSession(runtime = SvpRuntime(root), manager = lifecycle)
        val svpPlan = SvpStartPlan(emptyList(), MutableStateFlow(AnimationToggleState()))
        session.beginStream(svpPlan)
        session.awaitIdle()
        assertEquals(1, host.started.size)
        // Switching the next stream to fruc_vulkan lets Manager go.
        session.beginStream(svpPlan.copy(backend = InterpolationBackend.FrucVulkan))
        session.awaitIdle()
        assertEquals(1, scheduler.tasks.size)
    }

    private class FakeProcess(override val pid: Long) : SvpManagerProcess {
        override var isAlive = true
        var refuseCloses = 0
        var closeRequests = 0
        /** Request number on which the process exits (0: never on its own). */
        var exitOnRequest = 0
        private val exitActions = mutableListOf<() -> Unit>()

        override fun requestClose(): Boolean {
            closeRequests++
            if (closeRequests == exitOnRequest) exit()
            if (refuseCloses > 0) {
                refuseCloses--
                return false
            }
            return true
        }

        override fun onExit(action: () -> Unit) {
            if (isAlive) exitActions += action else action()
        }

        fun exit() {
            isAlive = false
            exitActions.toList().forEach { it() }
        }
    }

    private class FakeHost : SvpManagerHost {
        var externalRunning = false
        val started = mutableListOf<FakeProcess>()
        override fun isRunning() = externalRunning || started.any { it.isAlive }
        override fun start(rootDir: Path) = FakeProcess(started.size + 1L).also { started += it }
    }

    private class FakeScheduler : SvpDelayScheduler {
        class Task(val action: () -> Unit)
        val tasks = mutableListOf<Task>()

        override fun schedule(delayMillis: Long, action: () -> Unit): () -> Unit {
            val task = Task(action)
            tasks += task
            return { tasks.remove(task) }
        }

        fun runNext() = tasks.removeAt(0).action()
    }
}
