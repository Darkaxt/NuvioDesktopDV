package com.nuvio.app.features.playback.svp

import co.touchlab.kermit.Logger
import com.nuvio.app.features.playback.animejanai.EnhancementStatus
import com.nuvio.app.features.playback.animejanai.LiveBudgetMonitor
import com.nuvio.app.features.playback.classification.AnimationToggleState
import com.nuvio.app.features.playback.classification.playbackToggleState
import com.nuvio.app.features.player.ActivePlaybackTitle
import com.nuvio.app.features.player.InterpolationBackend
import com.nuvio.app.features.player.PlayerSettingsUiState
import com.nuvio.app.features.player.SvpMode
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Start-time SVP decision; the options make the stream able to host the filter. */
internal data class SvpStartPlan(
    val startOptions: List<String>,
    val toggleState: StateFlow<AnimationToggleState>,
    val backend: InterpolationBackend = InterpolationBackend.Svp,
)

/**
 * Per-player SVP integration (spec P5). One instance per native player controller. The app owns
 * the whole filter: it generates the VapourSynth script, inserts it under its own label after the
 * decoded video and display refresh are known, and only ever removes that label (other filters are
 * untouched). SVP Manager never controls the filter; it is only kept running while SVP is planned
 * ([SvpManagerLifecycle]), because SVP marks the picture without it. The stream is never reloaded.
 */
internal class SvpSession(
    private val runtime: SvpRuntime = sharedRuntime,
    private val capability: SvpCapability = sharedCapability,
    private val scriptDir: Path = defaultScriptDir(),
    private val manager: SvpManagerLifecycle = SvpManagerLifecycle.shared,
) {
    private val log = Logger.withTag("SVP")
    private val worker = ThreadPoolExecutor(0, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { runnable ->
        Thread(runnable, "nuvio-svp").apply { isDaemon = true }
    }
    private val evaluating = AtomicBoolean(false)

    private val _status = MutableStateFlow(EnhancementStatus.Off)
    val status: StateFlow<EnhancementStatus> = _status.asStateFlow()

    // Mutated on the worker thread only.
    @Volatile private var plan: SvpStartPlan? = null
    private val nativeLock = Any()
    private var handle: Long = 0L
    @Volatile private var decidedKey: String? = null
    @Volatile private var inserted: SvpDecision.Interpolate? = null
    @Volatile private var insertedBufferedFrames = 0
    /** The player's `video-sync` before SVP switched it to [SvpPlanner.VIDEO_SYNC]; restored on removal. */
    @Volatile private var restoreVideoSync: String? = null
    /** Consecutive steady ticks in which the filtered rate stayed below the target. */
    @Volatile private var lowFpsTicks = 0
    @Volatile private var svpEligible = true
    @Volatile private var bufferedFrames = SvpPlanner.INITIAL_BUFFERED_FRAMES
    @Volatile private var bufferIncreaseRequested = false
    @Volatile private var displayWaitStartMillis = 0L
    /** Off for the rest of this stream (failure or no sustainable target left). */
    @Volatile private var disabledForStream = false
    @Volatile private var liveMonitor = LiveBudgetMonitor()
    /** Source frame number at the previous budget check; -1 after a reset. */
    @Volatile private var lastSourceFrame = -1L
    /** This player has a stream with SVP planned and counts as a user of SVP Manager (worker thread only). */
    private var holdsManager = false
    private var managerCheckTicks = 0

    /** Toggle state of a stream that started without SVP only because of its classification. */
    @Volatile var deferredToggleState: StateFlow<AnimationToggleState>? = null
        private set

    suspend fun planStart(settings: PlayerSettingsUiState): SvpStartPlan? {
        deferredToggleState = null
        if (settings.svpMode != SvpMode.Automatic) {
            _status.value = EnhancementStatus.Off
            return null
        }
        fun skip(reason: String): SvpStartPlan? {
            _status.value = EnhancementStatus(EnhancementStatus.Kind.Skipped, reason)
            return null
        }
        // Interpolation takes priority over RTX VSR/HDR: the player turns them off for streams it runs on.
        val backend = settings.interpolationBackend
        when (backend) {
            InterpolationBackend.Svp -> {
                val availability = runtime.availability()
                if (availability is SvpRuntime.Availability.Unavailable) return skip(availability.reason)
            }
            InterpolationBackend.FrucVulkan -> {
                // The filter takes Vulkan frames only; software decoding is the user's explicit choice.
                if (settings.decoderPriority == SvpRuntime.SOFTWARE_DECODING) {
                    return skip("fruc_vulkan needs hardware decoding; the decoder is set to software")
                }
                if (!SvpRuntime.vulkanLoaderPresent()) {
                    return skip("fruc_vulkan needs Vulkan, which this machine's graphics driver does not provide")
                }
            }
        }
        val title = ActivePlaybackTitle.current ?: return skip("Title is unknown")
        val profileId = ProfileRepository.activeProfileId.toString()
        val toggleState = runCatching { playbackToggleState(profileId, title) }.getOrElse { error -> return skip("Animation toggle unavailable: ${error.message}") }
        val state = toggleState.value
        if (!state.eligibility.svp) {
            deferredToggleState = toggleState
            return skip(ineligibleReason(state))
        }
        svpEligible = true
        if (backend == InterpolationBackend.FrucVulkan) {
            return SvpStartPlan(SvpRuntime.frucStartOptions(), toggleState, backend)
        }
        // Started before playback so Manager is up by the time the filter is inserted.
        worker.execute { holdManager() }
        return SvpStartPlan(runtime.playerStartOptions(settings.decoderPriority), toggleState, backend)
    }

    fun beginStream(startPlan: SvpStartPlan?) {
        worker.execute {
            plan = startPlan
            decidedKey = null
            inserted = null
            bufferedFrames = SvpPlanner.INITIAL_BUFFERED_FRAMES
            bufferIncreaseRequested = false
            displayWaitStartMillis = 0L
            disabledForStream = false
            liveMonitor.reset()
            lastTiming = null
            // Held for as long as the player has a stream with SVP planned, across native handles
            // (retry, User-Agent retry, play without audio), and released when a stream without it starts.
            // Only SVP needs Manager.
            if (startPlan?.backend == InterpolationBackend.Svp) holdManager() else releaseManager()
            if (startPlan != null) {
                _status.value = EnhancementStatus(EnhancementStatus.Kind.Pending, "Waiting for video")
            }
        }
    }

    /**
     * The native player could not start with fruc_vulkan's Vulkan options; the controller starts the
     * stream again without them. Ordered after that stream's [beginStream] on the session worker.
     */
    fun reportStartRefused(reason: String) {
        worker.execute {
            disabledForStream = true
            _status.value = EnhancementStatus(EnhancementStatus.Kind.Failed, reason)
        }
    }

    fun attachHandle(nativeHandle: Long) {
        synchronized(nativeLock) { handle = nativeHandle }
    }

    /** Called before the native player is disposed; waits for any in-flight native call. */
    fun detachHandle(nativeHandle: Long) {
        synchronized(nativeLock) {
            if (handle == nativeHandle) {
                handle = 0L
                inserted = null
                restoreVideoSync = null
            }
        }
    }

    /**
     * The player's stream ends (source change or leaving the video), with or without a native handle:
     * the Manager the app started is closed once no player holds it.
     */
    fun endSession() {
        worker.execute { releaseManager() }
    }

    /** Waits until the work queued so far has run (tests). */
    internal fun awaitIdle() {
        worker.submit {}.get(5, TimeUnit.SECONDS)
    }

    private fun holdManager() {
        if (holdsManager) return
        holdsManager = true
        managerCheckTicks = 0
        manager.acquire(runtime.rootDir)
    }

    private fun releaseManager() {
        if (!holdsManager) return
        holdsManager = false
        manager.release()
    }

    fun onTick() {
        if (plan == null) return
        if (!evaluating.compareAndSet(false, true)) return
        worker.execute {
            try {
                // About every 5 s: start Manager again if it was closed while SVP is planned.
                if (holdsManager && ++managerCheckTicks >= MANAGER_CHECK_TICKS) {
                    managerCheckTicks = 0
                    manager.ensureRunning(runtime.rootDir)
                }
                evaluate()
                monitor()
            } catch (error: Throwable) {
                log.w(error) { "evaluation failed" }
            } finally {
                evaluating.set(false)
            }
        }
    }

    /** `mpvLog:` lines forwarded by the native bridge (filtered on [SvpRuntime.BUFFER_WARNING_TOKEN]). */
    fun onLogLine(line: String) {
        if (!line.contains(SvpRuntime.BUFFER_WARNING_TOKEN)) return
        bufferIncreaseRequested = true
    }

    /** Live Animation toggle change: Animation On removes SVP; Off inserts it on an SVP-capable stream. */
    fun applyAnimationToggle(eligible: Boolean) {
        worker.execute {
            if (plan == null) {
                _status.value = EnhancementStatus(
                    EnhancementStatus.Kind.Pending,
                    if (eligible) "SVP applies at the next stream start" else "Animation is On",
                )
                return@execute
            }
            svpEligible = eligible
            if (!eligible) {
                removeFilter()
                _status.value = _status.value.copy(kind = EnhancementStatus.Kind.Skipped, reason = "Animation is On", outputFps = null)
            } else {
                decidedKey = null // re-evaluated on the next tick
            }
        }
    }

    suspend fun observeToggle(toggleState: StateFlow<AnimationToggleState>) {
        var last: Boolean? = null
        toggleState.collect { state ->
            val eligible = state.eligibility.svp
            if (last != null && last != eligible) applyAnimationToggle(eligible)
            last = eligible
        }
    }

    private fun evaluate() {
        val backend = (plan ?: return).backend
        if (!svpEligible || disabledForStream) return
        val width = intProperty("video-dec-params/w") ?: return
        val height = intProperty("video-dec-params/h") ?: return
        if (width <= 0 || height <= 0) return
        val sourceFps = doubleProperty("container-fps")
        // display-fps is the detected refresh; the estimate (display-sync only) jitters, so round it.
        val displayFps = doubleProperty("display-fps")
            ?: doubleProperty("estimated-display-fps")?.let { Math.round(it * 10) / 10.0 }
        if (displayFps == null) {
            // The refresh rate is known once the window is shown; give it a bounded wait.
            val now = System.currentTimeMillis()
            if (displayWaitStartMillis == 0L) displayWaitStartMillis = now
            if (now - displayWaitStartMillis < DISPLAY_WAIT_MILLIS) return
        }
        val gamma = stringProperty("video-dec-params/gamma")
        val capabilityClass = SvpPlanner.capabilityClass(SvpPlanner.resolutionClass(width, height), gamma, backend)
        val key = "${width}x$height|$sourceFps|$displayFps|$gamma|$bufferedFrames|${capability.breachedTargetMilli(capabilityClass)}"
        if (key == decidedKey && !bufferIncreaseRequested) return
        decidedKey = key

        if (bufferIncreaseRequested) {
            bufferIncreaseRequested = false
            val increased = SvpPlanner.increasedBufferedFrames(bufferedFrames)
            if (increased == null) {
                failForStream("VapourSynth frame buffer exhausted at $bufferedFrames frames")
                return
            }
            log.i { "buffered-frames $bufferedFrames -> $increased" }
            bufferedFrames = increased
        }

        val decision = SvpPlanner.plan(
            SvpInput(sourceFps, displayFps, width, height, gamma, capability.breachedTargetMilli(capabilityClass), backend),
        )
        val current = inserted
        if (decision is SvpDecision.Skip) {
            removeFilter()
            _status.value = EnhancementStatus(
                EnhancementStatus.Kind.Skipped, decision.reason,
                inputWidth = width, inputHeight = height, sourceFps = sourceFps,
            )
            return
        }
        decision as SvpDecision.Interpolate
        if (current == decision && insertedBufferedFrames == bufferedFrames && filterPresent()) return
        removeFilter()
        val filter = when (backend) {
            InterpolationBackend.Svp -> {
                val script = runCatching { writeScript(decision) }.getOrElse { error ->
                    disabledForStream = true
                    _status.value = EnhancementStatus(EnhancementStatus.Kind.Failed, "Script write failed: ${error.message}")
                    return
                }
                SvpPlanner.filter(script, bufferedFrames, SvpPlanner.concurrentFrames())
            }
            InterpolationBackend.FrucVulkan -> SvpPlanner.frucFilter(decision)
        }
        val result = command("vf", "add", filter)
        if (result < 0) {
            disabledForStream = true
            _status.value = EnhancementStatus(
                EnhancementStatus.Kind.Failed, "Filter insertion failed ($result)",
                inputWidth = width, inputHeight = height, sourceFps = decision.sourceFps,
            )
            return
        }
        inserted = decision
        insertedBufferedFrames = bufferedFrames
        if (restoreVideoSync == null) {
            restoreVideoSync = stringProperty("video-sync").trim().ifEmpty { "audio" }
            val result = command("set", "video-sync", SvpPlanner.VIDEO_SYNC)
            log.i { "video-sync $restoreVideoSync -> ${SvpPlanner.VIDEO_SYNC} ($result)" }
        }
        log.i { "inserted ${backend.storageValue} ${decision.sourceFps} -> ${decision.targetFps} fps class=${decision.capabilityClass}" }
        lowFpsTicks = 0
        liveMonitor = SvpPlanner.budgetMonitor(decision.targetFps)
        lastSourceFrame = -1L
        _status.value = EnhancementStatus(
            EnhancementStatus.Kind.Pending, "Starting",
            inputWidth = width, inputHeight = height,
            sourceFps = decision.sourceFps, outputFps = decision.targetFps,
        )
    }

    /** Activation check and live budget watch of the inserted filter. */
    private fun monitor() {
        val active = inserted ?: return
        if (bufferIncreaseRequested) return // the next evaluation re-inserts with more buffering
        if (!steady()) {
            // Pause, seek and buffering are not judged.
            lowFpsTicks = 0
            liveMonitor.reset()
            lastSourceFrame = -1L
            return
        }
        val vfFps = doubleProperty("estimated-vf-fps")
        val reached = vfFps != null && vfFps >= active.targetFps * 0.9
        lowFpsTicks = if (reached) 0 else lowFpsTicks + 1
        val status = _status.value
        if (status.kind != EnhancementStatus.Kind.Active) {
            if (reached) {
                _status.value = status.copy(kind = EnhancementStatus.Kind.Active, reason = "Interpolating with ${backendName()}")
            } else if (lowFpsTicks >= ACTIVATION_TICKS) {
                // The filter failed (mpv bypasses a failed filter) or never produced frames.
                failForStream(notStartedReason(vfFps ?: 0.0))
            }
            return
        }
        if (lowFpsTicks >= STOPPED_TICKS) {
            // mpv disables a failed filter and passes the source frames through.
            failForStream("Interpolation stopped (output %.2f fps)".format(vfFps ?: 0.0))
            return
        }
        val sourceFrame = intProperty("estimated-frame-number")?.toLong() ?: return
        if (SvpPlanner.isDiscontinuity(lastSourceFrame, sourceFrame, active.sourceFps)) liveMonitor.reset()
        lastSourceFrame = sourceFrame
        val outputFrame = (sourceFrame * active.targetFps / active.sourceFps).toLong()
        val voDrops = intProperty("frame-drop-count") ?: 0
        val decoderDrops = intProperty("decoder-frame-drop-count") ?: 0
        // Presentation (VO) and decoding drops are reported apart so a breach can be attributed.
        lastTiming = "vo-drops=$voDrops decoder-drops=$decoderDrops" +
            " delayed=${stringProperty("vo-delayed-frame-count").trim()}" +
            " mistimed=${stringProperty("mistimed-frame-count").trim()}" +
            " sync=${stringProperty("video-sync").trim()} display-fps=${stringProperty("display-fps").trim()}" +
            " vf-fps=${vfFps?.let { "%.2f".format(it) }}"
        val breach = liveMonitor.sample(outputFrame, (voDrops + decoderDrops).toLong(), steady = true) ?: return
        log.w { "budget breach class=${active.capabilityClass} target=${active.targetMilli}: $breach ($lastTiming)" }
        capability.recordBreach(active.capabilityClass, active.targetMilli)
        // The next evaluation sees the recorded breach and picks a lower divisor, or skips.
        decidedKey = null
        _status.value = status.copy(kind = EnhancementStatus.Kind.Pending, reason = "Lowering the target after frame drops ($breach)")
    }

    private fun backendName(): String = plan?.backend?.label ?: InterpolationBackend.Svp.label

    private fun notStartedReason(outputFps: Double): String = when (plan?.backend) {
        InterpolationBackend.FrucVulkan ->
            "fruc_vulkan did not start (output %.2f fps): it needs an RTX 30 or newer GPU whose driver exposes VK_NV_optical_flow, and Vulkan video decoding of this stream".format(outputFps)
        else -> "Interpolation did not start (output %.2f fps)".format(outputFps)
    }

    private fun failForStream(reason: String) {
        removeFilter()
        disabledForStream = true
        _status.value = _status.value.copy(kind = EnhancementStatus.Kind.Failed, reason = reason, outputFps = null)
    }

    private fun steady(): Boolean =
        stringProperty("core-idle").trim() == "no" && stringProperty("seeking").trim() == "no"

    private fun filterPresent(): Boolean = stringProperty("vf").contains(SvpRuntime.FILTER_LABEL)

    private fun removeFilter() {
        if (inserted != null || filterPresent()) command("vf", "remove", "@${SvpRuntime.FILTER_LABEL}")
        inserted = null
        restoreVideoSync?.let {
            val result = command("set", "video-sync", it)
            log.i { "video-sync restored to $it ($result)" }
        }
        restoreVideoSync = null
    }

    private fun writeScript(decision: SvpDecision.Interpolate): Path {
        val text = SvpPlanner.script(decision, runtime.flow1Plugin, runtime.flow2Plugin)
        val name = "svp-" + sha256(text).take(16) + ".vpy"
        val path = scriptDir.resolve(name)
        if (!Files.isRegularFile(path) || Files.readString(path) != text) {
            Files.createDirectories(scriptDir)
            val temp = Files.createTempFile(scriptDir, "svp-", ".tmp")
            Files.writeString(temp, text)
            Files.move(temp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
        return path
    }

    private fun command(vararg args: String): Int = synchronized(nativeLock) {
        val current = handle
        if (current == 0L) return -1
        runCatching { NativePlayerBridge.command(current, arrayOf(*args)) }.getOrElse { error ->
            log.w(error) { "mpv command failed ${args.firstOrNull()}" }
            -1
        }
    }

    private fun stringProperty(name: String): String = synchronized(nativeLock) {
        val current = handle
        if (current == 0L) return ""
        runCatching { NativePlayerBridge.stringProperty(current, name) }.getOrDefault("")
    }

    private fun intProperty(name: String): Int? = stringProperty(name).trim().toDoubleOrNull()?.toInt()

    private fun doubleProperty(name: String): Double? =
        stringProperty(name).trim().toDoubleOrNull()?.takeIf { it > 0 }

    companion object {
        /** Latest playback timing counters of the active SVP filter, for logs and the debug status. */
        @Volatile
        internal var lastTiming: String? = null

        private const val DISPLAY_WAIT_MILLIS = 5_000L
        /** Steady ticks (250 ms) allowed to reach the target after insertion, and to lose it later. */
        private const val ACTIVATION_TICKS = 32
        private const val STOPPED_TICKS = 16
        private const val MANAGER_CHECK_TICKS = 20

        private val sharedRuntime by lazy { SvpRuntime() }
        private val sharedCapability by lazy { SvpCapability(environment = { SvpCapability.defaultEnvironment(sharedRuntime) }) }

        fun defaultScriptDir(): Path {
            val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                ?: Paths.get(System.getProperty("user.home"), "AppData", "Local").toString()
            return Paths.get(base, "NuvioDV", "SVP", "scripts")
        }

        internal fun ineligibleReason(state: AnimationToggleState): String = when {
            state.explicitValue == true -> "Animation is On"
            state.classification.animationEvidence == true -> "Title is classified as animation"
            else -> "Content type is unknown"
        }

        private fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
