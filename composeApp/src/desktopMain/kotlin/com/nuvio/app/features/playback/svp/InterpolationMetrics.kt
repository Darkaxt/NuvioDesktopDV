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
 * A stream is one planned playback, across native player retries. Machine-local, never synced or
 * uploaded; no titles, URLs or addon data.
 */
@Serializable
internal data class InterpolationStreamRecord(
    val schema: Int = 2,
    val startedAt: String,
    val endedAt: String,
    val backend: String,
    /** fruc_vulkan options, or the SVP script parameters. */
    val backendSettings: String? = null,
    val gpu: String,
    val libmpv: String,
    /** SVP component versions (SVP only). */
    val svpComponents: String? = null,
    /** Native players the stream used (1 plus retries). */
    val nativePlayers: Int = 1,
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
        /** Decoded bit depth from the pixel format; null when the format does not say. */
        val bitDepth: Int? = null,
        /** sdr:<transfer>, hdr10, hlg or dolby-vision. */
        val transfer: String? = null,
        val dolbyVisionProfile: Int? = null,
        val codec: String? = null,
        val decoder: String? = null,
    )

    @Serializable
    data class Plan(
        val displayFps: Double? = null,
        /** The last planned target; [Outcome.meanTargetFps] weights every target by time. */
        val targetFps: Double? = null,
        val capabilityClass: String? = null,
        /** A learned frame-budget limit lowered the target. */
        val limitedByLearned: Boolean = false,
        /** Why the planner skipped interpolation for this stream, if it did. */
        val skipReason: String? = null,
    )

    @Serializable
    data class Outcome(
        /** Steady playback time with the filter active at its target. */
        val interpolatingSeconds: Double,
        /** Mean output and planned target over the same active samples, so their ratio is meaningful. */
        val meanOutputFps: Double? = null,
        val meanTargetFps: Double? = null,
        /** Counted only while interpolating; plain playback before, between and after is excluded. */
        val presentationDrops: Long,
        val decoderDrops: Long,
        val delayedFrames: Long,
        val mistimedFrames: Long,
        val budgetBreaches: Int,
        val targetChanges: Int,
        val failures: List<String>,
        /** The stream went on without interpolation because the backend failed (any failure, either backend). */
        val fallbackToPlain: String? = null,
    )

    @Serializable
    data class Cost(
        /** From the filter setup (script write or filter add) until the output first reached 90% of the target. */
        val timeToTargetRateMs: Long? = null,
        /** Seeks while interpolating, from the request (or the first tick that saw the jump) to the target rate again. */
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
        /** Interpolation backend changes in Settings while the stream played. */
        val backendChanges: Int = 0,
        /** Motion interpolation switch changes in Settings while the stream played. */
        val interpolationSwitchChanges: Int = 0,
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
    private var nativePlayers = 1
    private var backendSettings: String? = null
    private var source: InterpolationStreamRecord.Source? = null
    private var plan: InterpolationStreamRecord.Plan? = null
    private var lastTargetMilli: Int? = null
    private var targetChanges = 0
    private var setupStartedAt: Long? = null
    private var timeToTarget: Long? = null
    private var interpolatingMillis = 0L
    private var outputFpsSum = 0.0
    private var targetFpsSum = 0.0
    private var rateSamples = 0
    private var lastTickAt: Long? = null
    private val drops = LongArray(4)
    /** Counter values at the last active sample; -1 = no baseline (next active sample only sets it). */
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
    private var lastBackendSetting: String? = null
    private var lastSwitchSetting: Boolean? = null
    private var backendChanges = 0
    private var switchChanges = 0

    /** The same stream continues on a new native player (retry); mpv's counters start again. */
    fun onNewNativePlayer() {
        nativePlayers++
        onInactive()
    }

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

    /** Filter setup begins (before the script write or the filter add). */
    fun onSetupStarted() {
        setupStartedAt = now()
    }

    fun onActive() {
        val started = setupStartedAt ?: return
        if (timeToTarget == null) timeToTarget = now() - started
    }

    /** A seek the player requested, at [at]; the first request of a burst starts the wait. */
    fun onSeek(at: Long = now()) {
        if (seekStartedAt == null) seekStartedAt = at
    }

    /**
     * A frame jump seen at this tick with no request recorded (a seek the player did not report): it
     * happened after the previous active tick, which is the best start available.
     */
    fun onDiscontinuity() {
        if (seekStartedAt == null) seekStartedAt = lastTickAt ?: now()
    }

    /** The filter is gone or the native player changed: stop counting until it is active again. */
    fun onInactive() {
        lastTickAt = null
        lastCounters.fill(-1)
        seekStartedAt = null
    }

    /**
     * A steady tick with the filter active. [reached]: the output rate is at the target. Time, rate
     * and counter deltas count from the previous active tick only, so plain playback is never charged.
     */
    fun onActiveTick(reached: Boolean, outputFps: Double?, targetFps: Double, counters: LongArray) {
        val time = now()
        val previous = lastTickAt
        lastTickAt = time
        if (reached) seekStartedAt?.let { started -> seekRecoveries += time - started; seekStartedAt = null }
        if (previous != null) interpolatingMillis += (time - previous).coerceAtMost(MAX_TICK_GAP_MILLIS)
        if (outputFps != null) {
            outputFpsSum += outputFps
            targetFpsSum += targetFps
            rateSamples++
        }
        for (index in counters.indices) {
            val value = counters[index]
            if (value < 0) continue
            val last = lastCounters[index]
            if (last >= 0 && value >= last) drops[index] += value - last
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

    /** Not steady (pause, seek, buffering): the next active tick does not count the gap. */
    fun onUnsteadyTick() {
        lastTickAt = null
    }

    fun onBreach() {
        breaches++
    }

    /** A backend failure; playback goes on without interpolation. */
    fun onFailure(reason: String) {
        failures += reason
        if (fallback == null) fallback = reason
        onInactive()
    }

    fun onFallback(reason: String) = onFailure(reason)

    fun onAnimationToggle() {
        toggleChanges++
    }

    /** Settings seen at a tick; changes while the stream plays are counted. */
    fun onSettings(backendSetting: String, interpolationOn: Boolean) {
        lastBackendSetting?.let { if (it != backendSetting) backendChanges++ }
        lastSwitchSetting?.let { if (it != interpolationOn) switchChanges++ }
        lastBackendSetting = backendSetting
        lastSwitchSetting = interpolationOn
    }

    fun finish(): InterpolationStreamRecord {
        val (gpu, libmpv, components) = environment()
        return InterpolationStreamRecord(
            startedAt = Instant.ofEpochMilli(startedAt).toString(),
            endedAt = Instant.ofEpochMilli(now()).toString(),
            backend = backend,
            backendSettings = backendSettings,
            gpu = gpu,
            libmpv = libmpv,
            svpComponents = components,
            nativePlayers = nativePlayers,
            source = source,
            plan = plan,
            outcome = InterpolationStreamRecord.Outcome(
                interpolatingSeconds = interpolatingMillis / 1000.0,
                meanOutputFps = if (rateSamples > 0) outputFpsSum / rateSamples else null,
                meanTargetFps = if (rateSamples > 0) targetFpsSum / rateSamples else null,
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
                timeToTargetRateMs = timeToTarget,
                seekRecoveries = seekRecoveries.size,
                meanSeekRecoveryMs = seekRecoveries.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                maxSeekRecoveryMs = seekRecoveries.maxOrNull(),
                meanProcessCpu = if (cpuSamples > 0) cpuSum / cpuSamples else null,
                peakProcessCpu = cpuPeak,
                peakCommittedMemoryMib = memoryPeak,
            ),
            user = InterpolationStreamRecord.UserActions(
                animationToggleChanges = toggleChanges,
                backendChanges = backendChanges,
                interpolationSwitchChanges = switchChanges,
                backendAtEnd = lastBackendSetting,
                interpolationOnAtEnd = lastSwitchSetting,
            ),
        )
    }

    companion object {
        /** 20 ticks of 250 ms: one resource sample every 5 seconds of interpolation. */
        const val RESOURCE_SAMPLE_TICKS = 20
        /** A longer gap between steady ticks (a stalled worker) counts as one tick, not as interpolation. */
        const val MAX_TICK_GAP_MILLIS = 1_000L

        /** Bit depth named by an mpv pixel format (p010, yuv420p10, nv12, yuv420p ...); null when it does not say. */
        fun bitDepth(pixelFormat: String?): Int? {
            val format = pixelFormat?.lowercase()?.trim().orEmpty()
            if (format.isEmpty()) return null
            return when {
                format == "p010" || format.endsWith("p10") || format.contains("p10le") || format == "y210" -> 10
                format == "p012" || format.endsWith("p12") || format.contains("p12le") -> 12
                format == "p016" || format.endsWith("p16") || format.contains("p16le") -> 16
                format == "nv12" || format == "yuv420p" || format == "yuv422p" || format == "yuv444p" || format == "yuyv422" -> 8
                else -> null
            }
        }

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
