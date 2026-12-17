package com.nuvio.app.features.playback.svp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InterpolationMetricsTest {
    private var clock = 1_000_000L

    private fun metrics() = InterpolationStreamMetrics(
        backend = "fruc_vulkan",
        environment = { Triple("RTX 4080, 999.99", "libmpv-test", null) },
        now = { clock },
        resources = { 0.25 to 2048L },
    )

    @Test
    fun recordsTheStreamFromTheSessionReadings() {
        val record = metrics()
        record.onSource(InterpolationStreamRecord.Source(1920, 1080, 23.976, "p010", "hdr10", codec = "hevc", decoder = "vulkan"))
        record.onPlan(165.0, 82.5, 82_500, "fruc-1080p-hdr", limitedByLearned = true)
        record.onBackendSettings(SvpPlanner.FRUC_OPTIONS)
        record.onInserted()
        clock += 1_200
        record.onActive()
        repeat(40) {
            clock += 250
            record.onSteadyTick(active = true, reached = true, outputFps = 82.0, counters = longArrayOf(it / 10L, 0, 1, 0))
        }
        // A seek: unsteady ticks, then the target is reached again 900 ms after it started.
        record.onSeeking()
        record.onUnsteadyTick()
        clock += 900
        record.onSteadyTick(active = true, reached = true, outputFps = 82.0, counters = longArrayOf(3, 0, 1, 0))
        // A new native player starts mpv's counters at zero again.
        clock += 250
        record.onSteadyTick(active = true, reached = true, outputFps = 82.0, counters = longArrayOf(2, 1, 0, 0))
        record.onPlan(165.0, 55.0, 55_000, "fruc-1080p-hdr", limitedByLearned = true)
        record.onBreach()
        record.onAnimationToggle()

        val finished = record.finish("fruc_vulkan", true)

        assertEquals("fruc_vulkan", finished.backend)
        assertEquals("perf=fast:grid=4", finished.backendSettings)
        assertEquals(1_200L, finished.cost.timeToFirstInterpolatedMs)
        assertEquals(1, finished.cost.seekRecoveries)
        assertEquals(900L, finished.cost.meanSeekRecoveryMs)
        assertEquals(0.25, finished.cost.meanProcessCpu)
        assertEquals(2048L, finished.cost.peakCommittedMemoryMib)
        // 39 counted gaps of 250 ms before the seek, none across it, one after the native player change.
        assertEquals(10.0, finished.outcome.interpolatingSeconds)
        assertEquals(3L + 2L, finished.outcome.presentationDrops)
        assertEquals(1L, finished.outcome.decoderDrops)
        assertEquals(1, finished.outcome.budgetBreaches)
        assertEquals(1, finished.outcome.targetChanges)
        assertEquals(1, finished.user.animationToggleChanges)
        assertTrue(finished.plan!!.limitedByLearned)
    }

    @Test
    fun aRefusedStartIsAFallbackAndAFailure() {
        val record = metrics()
        record.onFallback("fruc_vulkan could not start the Vulkan player (x); playing without interpolation")
        val finished = record.finish("fruc_vulkan", true)
        assertTrue(finished.outcome.fallbackToPlain!!.startsWith("fruc_vulkan could not start"))
        assertEquals(1, finished.outcome.failures.size)
        assertEquals(0.0, finished.outcome.interpolatingSeconds)
    }

    @Test
    fun theLogAppendsOneJsonLineAndRotatesPastItsBound() {
        val directory = Files.createTempDirectory("interpolation-metrics-test")
        try {
            val log = InterpolationMetricsLog(directory, maxBytes = 600)
            repeat(3) { log.append(metrics().finish("svp", true)) }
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
