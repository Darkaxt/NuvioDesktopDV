package com.nuvio.app.features.playback.svp

import com.nuvio.app.features.playback.animejanai.LiveBudgetMonitor
import com.nuvio.app.features.playback.enhancements.EnhancementResolver
import com.nuvio.app.features.player.InterpolationBackend
import java.nio.file.Path
import kotlin.math.roundToInt

/** Measured stream/display facts a plan is derived from. */
internal data class SvpInput(
    val sourceFps: Double?,
    val displayFps: Double?,
    val width: Int,
    val height: Int,
    /** `video-dec-params/gamma` (pq/hlg = HDR). */
    val gamma: String,
    /** Lowest target (milli-fps) that breached the frame budget for this environment and size class. */
    val breachedTargetMilli: Int? = null,
    val backend: InterpolationBackend = InterpolationBackend.Svp,
    /** The user's target: the refresh rate divided by this. 0 leaves it to the plan. */
    val targetDivisor: Int = 0,
)

internal sealed interface SvpDecision {
    data class Interpolate(
        val sourceFps: Double,
        val targetMilli: Int,
        val blockWidth: Int,
        val resolutionClass: String,
        /** Key of the learned frame budget: HDR (10-bit, heavier) learns apart from SDR. */
        val capabilityClass: String = resolutionClass,
    ) : SvpDecision {
        val targetFps: Double get() = targetMilli / 1000.0
    }

    data class Skip(val reason: String) : SvpDecision
}

/**
 * Pure SVP planning (spec P5): picks a sustainable output cadence from the actual source FPS, the
 * display refresh, the source resolution and learned machine capability. Targets are integer
 * divisors of the refresh rate (judder-free cadence), never a hardcoded 60, and interpolation is
 * skipped when the source cadence is already adequate.
 */
internal object SvpPlanner {
    /** Sources at or above this rate are already high frame rate. */
    const val HIGH_FRAME_RATE = EnhancementResolver.HIGH_FRAME_RATE

    /** A target must be at least this many times the source rate to be worth interpolating. */
    const val MIN_GAIN = 1.5

    /** A refresh rate within 1% of a resolution cap counts as that cap. */
    const val CAP_TOLERANCE = 1.01

    fun resolutionClass(width: Int, height: Int): String {
        val longSide = maxOf(width, height)
        val shortSide = minOf(width, height)
        return when {
            longSide <= 1920 && shortSide <= 1080 -> "1080"
            longSide <= 2560 && shortSide <= 1440 -> "1440"
            longSide <= 3840 && shortSide <= 2160 -> "2160"
            else -> "above2160"
        }
    }

    /**
     * The learned-budget key for a size class and `video-dec-params/gamma`. HDR learns apart from
     * SDR, and fruc_vulkan apart from SVP, so one backend's breach never limits the other.
     */
    fun capabilityClass(
        resolutionClass: String,
        gamma: String,
        backend: InterpolationBackend = InterpolationBackend.Svp,
    ): String {
        val sized = when (gamma.trim().lowercase()) {
            "pq", "hlg" -> "$resolutionClass-hdr"
            else -> resolutionClass
        }
        return if (backend == InterpolationBackend.FrucVulkan) "fruc-$sized" else sized
    }

    /**
     * Upper bound of the output rate by source size: motion search cost scales with the frame area.
     * fruc_vulkan runs on the optical-flow engine and stays on the GPU; at its fast setting it held
     * 1080p and 4K 60 -> 120 in real time (issue #14), so its caps are higher than SVP's.
     */
    fun targetCapFps(resolutionClass: String, backend: InterpolationBackend = InterpolationBackend.Svp): Double? =
        when (backend) {
            InterpolationBackend.Svp -> when (resolutionClass) {
                "1080" -> 165.0
                "1440" -> 120.0
                "2160" -> 60.0
                else -> null
            }
            InterpolationBackend.FrucVulkan -> when (resolutionClass) {
                "1080" -> 165.0
                "1440" -> 144.0
                "2160" -> 120.0
                else -> null
            }
        }

    /** The size limit [decision]'s rate is above (only a rate the user chose can be), or null. */
    fun exceededCapFps(decision: SvpDecision.Interpolate, backend: InterpolationBackend): Double? =
        targetCapFps(decision.resolutionClass, backend)?.takeIf { decision.targetMilli > it * 1000 * CAP_TOLERANCE }

    /** Refresh-rate divisors worth interpolating [source] to, with their rate in thousandths. */
    fun targetRates(source: Double, display: Double): Map<Int, Int> =
        if (source >= HIGH_FRAME_RATE) emptyMap() else (1..4)
            .associateWith { divisor -> ((display / divisor) * 1000).roundToInt() }
            .filterValues { it >= source * MIN_GAIN * 1000 }

    fun plan(input: SvpInput): SvpDecision {
        val source = input.sourceFps?.takeIf { it > 1.0 } ?: return SvpDecision.Skip("Source frame rate is unknown")
        if (source >= HIGH_FRAME_RATE) return SvpDecision.Skip("Source is already high frame rate (%.3f fps)".format(source))
        if (input.width <= 0 || input.height <= 0) return SvpDecision.Skip("Video size is unknown")
        val display = input.displayFps?.takeIf { it > 1.0 } ?: return SvpDecision.Skip("Display refresh rate is unknown")
        if (display < source * MIN_GAIN) {
            return SvpDecision.Skip("Display refresh (%.2f Hz) is not above the source cadence".format(display))
        }
        val resolutionClass = resolutionClass(input.width, input.height)
        val cap = targetCapFps(resolutionClass, input.backend) ?: return SvpDecision.Skip("Source is larger than 4K")
        val rates = targetRates(source, display)
        // Nominal refresh rates are reported slightly high (165 Hz as 165.06), hence the tolerance.
        val candidates = rates.values.filter { it <= cap * 1000 * CAP_TOLERANCE }
        // The user's own target is not lowered by the cap or by learned breaches; the player only warns.
        val chosen = rates[input.targetDivisor]
        if (candidates.isEmpty() && chosen == null) {
            return SvpDecision.Skip("No refresh-rate divisor between %.0f and %.0f fps".format(source * MIN_GAIN, cap))
        }
        val sustainable = candidates.filter { input.breachedTargetMilli == null || it < input.breachedTargetMilli }
        // Learned breaches only lower the target. At the lowest divisor it still runs: the player warns
        // and the user decides with the per-video switch.
        val target = chosen ?: sustainable.maxOrNull() ?: candidates.min()
        val blockWidth = if (resolutionClass == "1080") 16 else 32
        return SvpDecision.Interpolate(
            source, target, blockWidth, resolutionClass, capabilityClass(resolutionClass, input.gamma, input.backend),
        )
    }

    /**
     * Frame timing while SVP runs. The output rate is a refresh divisor, so frames are locked to
     * vsync and audio is resampled; audio-clock timing (`audio`) drops frames whenever one misses a
     * vsync, which at near-refresh output rates is a presentation artefact, not a filter overload.
     */
    const val VIDEO_SYNC = "display-resample"

    /** Seconds of warmup and per judged window for the live budget check. */
    const val BUDGET_WINDOW_SECONDS = 3.0

    /**
     * Live budget monitor for an output rate. Windows are time-based: a seek re-initialises the script
     * and briefly drops frames, which a frame-count window sized for 24 fps would judge at 165 fps.
     */
    fun budgetMonitor(targetFps: Double): LiveBudgetMonitor {
        val frames = (targetFps * BUDGET_WINDOW_SECONDS).toLong().coerceAtLeast(48)
        return LiveBudgetMonitor(windowFrames = frames, warmupFrames = frames)
    }

    /**
     * Late-frame watch for an output rate: frames mpv presents late (vo-delayed-frame-count) never show
     * as drops but cost fluidity. Over [MAX_LATE_FRACTION] of the frames in two consecutive windows
     * lowers the target like a drop breach (4K Dolby Vision at 41 fps showed about 20% late).
     */
    fun lateFrameMonitor(targetFps: Double): LiveBudgetMonitor {
        val frames = (targetFps * BUDGET_WINDOW_SECONDS).toLong().coerceAtLeast(48)
        return LiveBudgetMonitor(
            windowFrames = frames,
            warmupFrames = frames,
            maxDropFraction = MAX_LATE_FRACTION,
            counted = "shown late",
        )
    }

    const val MAX_LATE_FRACTION = 0.05

    /**
     * True when the source frame number moved backwards or further than playback can advance between
     * two checks: a seek that completed between ticks, which must restart the budget window.
     */
    fun isDiscontinuity(previousFrame: Long, currentFrame: Long, sourceFps: Double): Boolean =
        previousFrame >= 0 && (currentFrame < previousFrame || currentFrame - previousFrame > sourceFps * BUDGET_WINDOW_SECONDS)

    /** `concurrent-frames` for vf_vapoursynth: bounded by the CPU and a fixed ceiling. */
    fun concurrentFrames(processors: Int = Runtime.getRuntime().availableProcessors()): Int =
        processors.coerceIn(2, 8)

    const val INITIAL_BUFFERED_FRAMES = 8
    const val MAX_BUFFERED_FRAMES = 24

    /** Next `buffered-frames` after vf_vapoursynth asked for more, or null at the ceiling. */
    fun increasedBufferedFrames(current: Int): Int? =
        (current * 2).coerceAtMost(MAX_BUFFERED_FRAMES).takeIf { it > current }

    /**
     * SVP super-clip settings by source size. Half-pixel precision (pel 2) builds a search image at twice
     * the frame size: affordable at 1080p, but 7680x4320 per frame for 4K, where 4K DV playback fell
     * behind (about 20% of frames late at 41 fps). Larger sources use full-pixel precision, as SVP's own
     * 4K profiles do.
     */
    const val SVP_BINARY_CACHE_VARIABLE = "__SVP_BINARY_CACHE"

    fun superParams(resolutionClass: String): String =
        if (resolutionClass == "1080") "{pel:2,gpu:1}" else "{pel:1,gpu:1}"

    /**
     * The VapourSynth script for [decision]. 10-bit sources keep their depth for the rendered
     * frames; motion analysis runs on an 8-bit copy, as SVP's own generator does.
     *
     * svpflow2 stores the address of its GPU kernel cache in the process variable
     * [SVP_BINARY_CACHE_VARIABLE] and reads it back when the next SmoothFps is created. mpv tears the
     * script (and the plugin with its memory) down on every re-initialisation, so the address dangles
     * and the next creation crashed the player (access violation in svpflow2_vs.dll during loading).
     * The script clears the variable first, so each creation starts a fresh cache.
     */
    fun script(decision: SvpDecision.Interpolate, flow1: Path, flow2: Path): String {
        val superParams = superParams(decision.resolutionClass)
        val analyseParams = "{block:{w:${decision.blockWidth},overlap:2},main:{search:{coarse:{distance:-10}}},refine:[{thsad:200}]}"
        val smoothParams = "{rate:{num:${decision.targetMilli},den:1000,abs:true},algo:13,mask:{area:100},scene:{}}"
        val fallbackFps = "%.6f".format(java.util.Locale.ROOT, decision.sourceFps)
        return buildString {
            appendLine("# Generated by NuvioDV for SVP interpolation; do not edit.")
            // Guarded: a layout without ctypes keeps playing (and only loses the crash protection).
            appendLine("try:")
            appendLine("    import ctypes")
            appendLine("    ctypes.windll.kernel32.SetEnvironmentVariableW(\"$SVP_BINARY_CACHE_VARIABLE\", None)")
            appendLine("except Exception:")
            appendLine("    pass")
            appendLine("import vapoursynth as vs")
            appendLine("core = vs.core")
            appendLine("if not hasattr(core, 'svp1'):")
            appendLine("    core.std.LoadPlugin(r\"$flow1\")")
            appendLine("if not hasattr(core, 'svp2'):")
            appendLine("    core.std.LoadPlugin(r\"$flow2\")")
            appendLine("clip = video_in")
            appendLine("src_fps = container_fps if container_fps > 0.1 else $fallbackFps")
            appendLine("if clip.format.id not in (vs.YUV420P8, vs.YUV420P10):")
            appendLine("    clip = clip.resize.Bicubic(format=vs.YUV420P10 if clip.format.bits_per_sample > 8 else vs.YUV420P8)")
            appendLine("clip8 = clip if clip.format.id == vs.YUV420P8 else clip.resize.Point(format=vs.YUV420P8)")
            appendLine("sup = core.svp1.Super(clip8, \"$superParams\")")
            appendLine("vec = core.svp1.Analyse(sup[\"clip\"], sup[\"data\"], clip8, \"$analyseParams\")")
            appendLine(
                "smooth = core.svp2.SmoothFps(clip, sup[\"clip\"], sup[\"data\"], vec[\"clip\"], vec[\"data\"], " +
                    "\"$smoothParams\", src=clip, fps=src_fps)",
            )
            appendLine("smooth = core.std.AssumeFPS(smooth, fpsnum=smooth.fps_num, fpsden=smooth.fps_den)")
            appendLine("smooth.set_output()")
        }
    }

    /**
     * fruc_vulkan settings: the fast optical-flow level on a 4x4 grid. The default (slow, finest grid)
     * ran at about 0.7x real time at 1080p 60 -> 120; this one held real time at 1080p and 4K (#14).
     */
    const val FRUC_OPTIONS = "perf=fast:grid=4"

    /** `vf add` argument for fruc_vulkan at the planned output rate (its `fps` is an expression). */
    fun frucFilter(decision: SvpDecision.Interpolate): String =
        "@${SvpRuntime.FILTER_LABEL}:fruc_vulkan=fps=${decision.targetMilli}/1000:$FRUC_OPTIONS"

    /** `vf add` argument for the labelled filter; the path uses mpv's length-prefixed quoting. */
    fun filter(scriptPath: Path, bufferedFrames: Int, concurrentFrames: Int): String {
        val path = scriptPath.toString()
        val length = path.toByteArray(Charsets.UTF_8).size
        // The owned libmpv's seek soft reset parks input and output frame numbers together, which
        // only holds for 1:1 scripts; a rate-changing script must be re-initialised on seek.
        return "@${SvpRuntime.FILTER_LABEL}:vapoursynth=file=%$length%$path" +
            ":buffered-frames=$bufferedFrames:concurrent-frames=$concurrentFrames:skip-seek-pre-target=no"
    }
}
