package com.nuvio.app.features.playback.svp

import com.nuvio.app.features.playback.classification.AnimationToggleState
import com.nuvio.app.features.player.InterpolationBackend
import com.nuvio.app.features.player.PlayerSettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InterpolationMetricsTest {
    private var clock = 1_000_000L

    private fun metrics() = InterpolationStreamMetrics(
        backend = "fruc_vulkan",
        environment = { Triple("RTX 4080, 999.99", "libmpv-test", null) },
        now = { clock },
        resources = { 0.25 to 2048L },
    )

    private fun InterpolationStreamMetrics.tick(output: Double, target: Double, presentationDrops: Long) {
        clock += 250
        onActiveTick(reached = output >= target * 0.9, outputFps = output, targetFps = target, counters = longArrayOf(presentationDrops, 0, 0, 0))
    }

    @Test
    fun timeRatesAndCostsCountOnlyWhileInterpolating() {
        val record = metrics()
        record.onSource(InterpolationStreamRecord.Source(1920, 1080, 23.976, "p010", 10, "hdr10", codec = "hevc", decoder = "vulkan"))
        record.onPlan(165.0, 82.5, 82_500, "fruc-1080p-hdr", limitedByLearned = false)
        record.onSetupStarted()
        clock += 1_200
        record.onActive()
        // The first active tick only sets the counter baseline: drops from before activation are not counted.
        repeat(41) { record.tick(82.0, 82.5, 5 + it / 10L) }
        // A seek requested while interpolating; the target is back 900 ms later.
        record.onSeek(clock)
        record.onUnsteadyTick()
        clock += 650
        record.tick(82.0, 82.5, 9)
        // Animation On removes the filter; drops of the plain playback in between are not charged.
        record.onInactive()
        record.onActiveTick(reached = true, outputFps = 82.0, targetFps = 82.5, counters = longArrayOf(40, 0, 0, 0))
        record.tick(82.0, 82.5, 41)
        // After a breach the target drops to 55: output and target are averaged over the same samples.
        record.onPlan(165.0, 55.0, 55_000, "fruc-1080p-hdr", limitedByLearned = true)
        record.onBreach()

        val finished = record.finish()

        assertEquals(1_200L, finished.cost.timeToTargetRateMs)
        assertEquals(1, finished.cost.seekRecoveries)
        assertEquals(900L, finished.cost.meanSeekRecoveryMs)
        // 40 gaps of 250 ms before the seek, none across it or across the removal, one after.
        assertEquals(10.25, finished.outcome.interpolatingSeconds)
        // 5 -> 9 before the seek, 9 -> 9 after it, 40 -> 41 after reactivation.
        assertEquals(4L + 1L, finished.outcome.presentationDrops)
        assertEquals(82.5, finished.outcome.meanTargetFps)
        assertEquals(1, finished.outcome.budgetBreaches)
        assertEquals(1, finished.outcome.targetChanges)
        assertNull(finished.outcome.fallbackToPlain)
    }

    @Test
    fun aRequestedSeekIsTimedFromTheRequestNotFromTheEarlierTick() {
        val record = metrics()
        record.tick(82.0, 82.5, 0) // steady tick at t
        clock += 200
        record.onSeek(clock) // request at t + 200
        clock += 50
        record.onDiscontinuity() // the jump seen at t + 250 must not move the start back to t
        record.onActiveTick(reached = true, outputFps = 82.0, targetFps = 82.5, counters = longArrayOf(0, 0, 0, 0))
        assertEquals(50L, record.finish().cost.meanSeekRecoveryMs)
    }

    @Test
    fun aResyncWithoutSeekOrJumpIsNoSeek() {
        val record = metrics()
        record.tick(82.0, 82.5, 0)
        record.onUnsteadyTick() // mpv resync: not steady, no request, no jump
        record.tick(82.0, 82.5, 0)
        assertEquals(0, record.finish().cost.seekRecoveries)
    }

    @Test
    fun retriesOfTheSameStreamStayOneRecordWithFreshCounters() {
        val record = metrics()
        record.tick(82.0, 82.5, 3)
        record.tick(82.0, 82.5, 4)
        record.onNewNativePlayer()
        // The new native player starts mpv's counters at zero again.
        record.tick(82.0, 82.5, 0)
        record.tick(82.0, 82.5, 2)
        val finished = record.finish()
        assertEquals(2, finished.nativePlayers)
        assertEquals(1L + 2L, finished.outcome.presentationDrops)
        assertEquals(0.5, finished.outcome.interpolatingSeconds)
    }

    @Test
    fun anyBackendFailureIsAFallbackToPlainPlayback() {
        val refused = metrics()
        refused.onFallback("fruc_vulkan could not start the Vulkan player (x); playing without interpolation")
        assertTrue(refused.finish().outcome.fallbackToPlain!!.startsWith("fruc_vulkan could not start"))

        val stopped = metrics()
        stopped.onFailure("Interpolation stopped (output 23.98 fps)")
        val finished = stopped.finish()
        assertEquals("Interpolation stopped (output 23.98 fps)", finished.outcome.fallbackToPlain)
        assertEquals(1, finished.outcome.failures.size)
    }

    @Test
    fun settingChangesWhilePlayingAreCounted() {
        val record = metrics()
        record.onSettings("svp", true)
        record.onSettings("fruc_vulkan", true)
        record.onSettings("svp", true)
        record.onSettings("svp", false)
        val user = record.finish().user
        assertEquals(2, user.backendChanges)
        assertEquals(1, user.interpolationSwitchChanges)
        assertEquals("svp", user.backendAtEnd)
        assertEquals(false, user.interpolationOnAtEnd)
    }

    @Test
    fun bitDepthComesFromThePixelFormat() {
        assertEquals(10, InterpolationStreamMetrics.bitDepth("p010"))
        assertEquals(10, InterpolationStreamMetrics.bitDepth("yuv420p10"))
        assertEquals(8, InterpolationStreamMetrics.bitDepth("nv12"))
        assertNull(InterpolationStreamMetrics.bitDepth("d3d11"))
        assertNull(InterpolationStreamMetrics.bitDepth(null))
    }

    @Test
    fun anOptOutDuringAPlaybackLeavesNoRecordEvenAfterOnAgainAndARetry() {
        val directory = Files.createTempDirectory("interpolation-metrics-session")
        try {
            val log = InterpolationMetricsLog(directory)
            val session = SvpSession(runtime = SvpRuntime(directory.resolve("svp")), metricsLog = log)
            PlayerSettingsRepository.setInterpolationMetricsEnabled(true)
            val plan = SvpStartPlan(emptyList(), MutableStateFlow(AnimationToggleState()), InterpolationBackend.FrucVulkan, collectMetrics = true)
            session.beginStream(plan)
            session.awaitIdle()
            // Off and on again between ticks, then a retry of the same playback.
            PlayerSettingsRepository.setInterpolationMetricsEnabled(false)
            PlayerSettingsRepository.setInterpolationMetricsEnabled(true)
            session.beginStream(plan)
            session.endSession()
            session.awaitIdle()
            assertFalse(Files.exists(log.file))
            // A fresh playback is recorded again.
            session.beginStream(plan.copy())
            session.endSession()
            session.awaitIdle()
            assertEquals(1, Files.readAllLines(log.file).count { it.isNotBlank() })
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun theLogAppendsOneJsonLineAndRotatesPastItsBound() {
        val directory = Files.createTempDirectory("interpolation-metrics-test")
        try {
            val log = InterpolationMetricsLog(directory, maxBytes = 600)
            repeat(3) { log.append(metrics().finish()) }
            val lines = Files.readAllLines(log.file).filter { it.isNotBlank() }
            assertTrue(lines.isNotEmpty())
            val parsed = Json.parseToJsonElement(lines.last()).jsonObject
            assertEquals("fruc_vulkan", parsed["backend"]!!.jsonPrimitive.content)
            assertFalse(lines.last().contains("http"))
            assertTrue(Files.isRegularFile(directory.resolve("streams.1.jsonl")))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
