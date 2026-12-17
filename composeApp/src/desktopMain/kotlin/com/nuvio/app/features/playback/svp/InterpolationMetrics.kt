package com.nuvio.app.features.playback.svp

import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.DesktopStorage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant

/**
 * One record per stream on which an interpolation backend was planned (issue #15): what ran, on what
 * source, how it went and what it cost, so SVP and fruc_vulkan can be compared on real playback.
 * Machine-local, never synced or uploaded; no titles, URLs or addon data.
 */
@Serializable
internal data class InterpolationStreamRecord(
    val schema: Int = 1,
    val startedAt: String,
    val endedAt: String,
    val backend: String,
    /** fruc_vulkan options, or the SVP script parameters. */
    val backendSettings: String? = null,
    val gpu: String,
    val libmpv: String,
    /** SVP component versions (SVP only). */
    val svpComponents: String? = null,
    val source: Source? = null,
    val plan: Plan? = null,
    val outcome: Outcome,
    val cost: Cost,
    val user: UserActions,
) {
    @Serializable
    data class Source(
        val width: Int,
        val height: Int,
        val fps: Double? = null,
        val pixelFormat: String? = null,
        /** SDR, HDR10 (pq), HLG or the transfer name mpv reports. */
        val transfer: String? = null,
        val dolbyVisionProfile: Int? = null,
        val codec: String? = null,
        val decoder: String? = null,
    )

    @Serializable
    data class Plan(
        val displayFps: Double? = null,
        val targetFps: Double? = null,
        val capabilityClass: String? = null,
        /** A learned frame-budget limit lowered the target. */
        val limitedByLearned: Boolean = false,
        /** Why the planner skipped interpolation for this stream, if it did. */
        val skipReason: String? = null,
    )

    @Serializable
    data class Outcome(
        val interpolatingSeconds: Double,
        val meanOutputFps: Double? = null,
        val presentationDrops: Long,
        val decoderDrops: Long,
        val delayedFrames: Long,
        val mistimedFrames: Long,
        val budgetBreaches: Int,
        val targetChanges: Int,
        val failures: List<String>,
        /** The stream started again without interpolation (fruc_vulkan refused by the player). */
        val fallbackToPlain: String? = null,
    )

    @Serializable
    data class Cost(
        val timeToFirstInterpolatedMs: Long? = null,
        val seekRecoveries: Int,
        val meanSeekRecoveryMs: Long? = null,
        val maxSeekRecoveryMs: Long? = null,
        /** Process CPU load (0..1 of all cores), mean and peak of the 5-second samples while interpolating. */
        val meanProcessCpu: Double? = null,
        val peakProcessCpu: Double? = null,
        /** Committed process memory, peak, in MiB. GPU load is not sampled (no cheap reading). */
        val peakCommittedMemoryMib: Long? = null,
    )

    @Serializable
    data class UserActions(
        val animationToggleChanges: Int,
        val backendAtEnd: String? = null,
        val interpolationOnAtEnd: Boolean? = null,
    )
}

/**
 * Accumulates one stream's record on the SVP session worker (never the player or UI thread) from the
 * readings the session already takes at its 250 ms tick.
 */
internal class InterpolationStreamMetrics(
    private val backend: String,
    private val environment: () -> Triple<String, String, String?>,
    private val now: () -> Long = System::currentTimeMillis,
    private val resources: () -> Pair<Double?, Long?> = ::processResources,
) {
    private val startedAt = now()
    private var backendSettings: String? = null
    private var source: InterpolationStreamRecord.Source? = null
    private var plan: InterpolationStreamRecord.Plan? = null
    private var lastTargetMilli: Int? = null
    private var targetChanges = 0
    private var insertedAt: Long? = null
    private var timeToFirst: Long? = null
    private var interpolatingMillis = 0L
    private var outputFpsSum = 0.0
    private var outputFpsSamples = 0
    private var lastTickAt: Long? = null
    private val drops = LongArray(4)
    private val lastCounters = LongArray(4) { -1 }
    private var breaches = 0
    private val failures = mutableListOf<String>()
    private var fallback: String? = null
    private var seekStartedAt: Long? = null
    private val seekRecoveries = mutableListOf<Long>()
    private var cpuSum = 0.0
    private var cpuSamples = 0
    private var cpuPeak: Double? = null
    private var memoryPeak: Long? = null
    private var ticksSinceResourceSample = 0
    private var toggleChanges = 0

    fun onBackendSettings(settings: String) {
        backendSettings = settings
    }

    fun onSource(value: InterpolationStreamRecord.Source) {
        source = value
    }

    fun onPlan(displayFps: Double?, targetFps: Double, targetMilli: Int, capabilityClass: String, limitedByLearned: Boolean) {
        if (lastTargetMilli != null && lastTargetMilli != targetMilli) targetChanges++
        lastTargetMilli = targetMilli
        plan = InterpolationStreamRecord.Plan(displayFps, targetFps, capabilityClass, limitedByLearned)
    }

    fun onSkip(reason: String, displayFps: Double?) {
        plan = (plan ?: InterpolationStreamRecord.Plan(displayFps = displayFps)).copy(skipReason = reason)
    }

    fun onInserted() {
        if (insertedAt == null) insertedAt = now()
    }

    fun onActive() {
        val inserted = insertedAt ?: return
        if (timeToFirst == null) timeToFirst = now() - inserted
    }

    fun onSeeking() {
        if (seekStartedAt == null) seekStartedAt = now()
    }

    /** A steady tick with the filter in place. [reached]: the output rate is at the target again. */
    fun onSteadyTick(active: Boolean, reached: Boolean, outputFps: Double?, counters: LongArray) {
        val time = now()
        val previous = lastTickAt
        lastTickAt = time
        if (reached) seekStartedAt?.let { started -> seekRecoveries += time - started; seekStartedAt = null }
        if (!active) return
        if (previous != null) interpolatingMillis += (time - previous).coerceAtMost(MAX_TICK_GAP_MILLIS)
        if (outputFps != null) {
            outputFpsSum += outputFps
            outputFpsSamples++
        }
        // mpv's counters are cumulative per native player; a new player starts them again at zero.
        for (index in counters.indices) {
            val value = counters[index]
            if (value < 0) continue
            val last = lastCounters[index]
            drops[index] += when {
                last < 0 -> value
                value >= last -> value - last
                else -> value
            }
            lastCounters[index] = value
        }
        if (++ticksSinceResourceSample >= RESOURCE_SAMPLE_TICKS) {
            ticksSinceResourceSample = 0
            val (cpu, memoryMib) = resources()
            if (cpu != null && cpu >= 0) {
                cpuSum += cpu
                cpuSamples++
                cpuPeak = maxOf(cpuPeak ?: 0.0, cpu)
            }
            if (memoryMib != null) memoryPeak = maxOf(memoryPeak ?: 0L, memoryMib)
        }
    }

    /** Not steady (pause, seek, buffering): the next steady tick does not count the gap. */
    fun onUnsteadyTick() {
        lastTickAt = null
    }

    fun onBreach() {
        breaches++
    }

    fun onFailure(reason: String) {
        failures += reason
    }

    fun onFallback(reason: String) {
        fallback = reason
        failures += reason
    }

    fun onAnimationToggle() {
        toggleChanges++
    }

    fun finish(backendAtEnd: String?, interpolationOnAtEnd: Boolean?): InterpolationStreamRecord {
        val (gpu, libmpv, components) = environment()
        return InterpolationStreamRecord(
            startedAt = Instant.ofEpochMilli(startedAt).toString(),
            endedAt = Instant.ofEpochMilli(now()).toString(),
            backend = backend,
            backendSettings = backendSettings,
            gpu = gpu,
            libmpv = libmpv,
            svpComponents = components,
            source = source,
            plan = plan,
            outcome = InterpolationStreamRecord.Outcome(
                interpolatingSeconds = interpolatingMillis / 1000.0,
                meanOutputFps = if (outputFpsSamples > 0) outputFpsSum / outputFpsSamples else null,
                presentationDrops = drops[0],
                decoderDrops = drops[1],
                delayedFrames = drops[2],
                mistimedFrames = drops[3],
                budgetBreaches = breaches,
                targetChanges = targetChanges,
                failures = failures.toList(),
                fallbackToPlain = fallback,
            ),
            cost = InterpolationStreamRecord.Cost(
                timeToFirstInterpolatedMs = timeToFirst,
                seekRecoveries = seekRecoveries.size,
                meanSeekRecoveryMs = seekRecoveries.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                maxSeekRecoveryMs = seekRecoveries.maxOrNull(),
                meanProcessCpu = if (cpuSamples > 0) cpuSum / cpuSamples else null,
                peakProcessCpu = cpuPeak,
                peakCommittedMemoryMib = memoryPeak,
            ),
            user = InterpolationStreamRecord.UserActions(toggleChanges, backendAtEnd, interpolationOnAtEnd),
        )
    }

    companion object {
        /** 20 ticks of 250 ms: one resource sample every 5 seconds of interpolation. */
        const val RESOURCE_SAMPLE_TICKS = 20
        /** A longer gap between steady ticks (a stalled worker) counts as one tick, not as interpolation. */
        const val MAX_TICK_GAP_MILLIS = 1_000L

        private fun processResources(): Pair<Double?, Long?> = runCatching {
            val bean = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
            bean.processCpuLoad.takeIf { it >= 0 } to bean.committedVirtualMemorySize / (1024 * 1024)
        }.getOrDefault(null to null)
    }
}

/**
 * Append-only JSONL at `<app data>/interpolation-metrics/streams.jsonl`, one line per stream. Bounded:
 * past [maxBytes] the file moves to `streams.1.jsonl` (replacing the older one) and a new one starts.
 */
internal class InterpolationMetricsLog(
    private val directory: Path = DesktopStorage.rootDir.resolve("interpolation-metrics"),
    private val maxBytes: Long = 4L * 1024 * 1024,
) {
    private val log = Logger.withTag("InterpolationMetrics")
    private val json = Json { encodeDefaults = true; explicitNulls = false }

    val file: Path get() = directory.resolve("streams.jsonl")

    @Synchronized
    fun append(record: InterpolationStreamRecord) {
        runCatching {
            Files.createDirectories(directory)
            val current = file
            if (Files.isRegularFile(current) && Files.size(current) >= maxBytes) {
                Files.move(current, directory.resolve("streams.1.jsonl"), StandardCopyOption.REPLACE_EXISTING)
            }
            val line = json.encodeToString(InterpolationStreamRecord.serializer(), record) + "\n"
            Files.writeString(current, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
        }.onFailure { error -> log.w(error) { "metrics record not written" } }
    }

    companion object {
        val shared by lazy { InterpolationMetricsLog() }
    }
}
