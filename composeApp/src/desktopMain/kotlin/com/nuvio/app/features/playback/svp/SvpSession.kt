package com.nuvio.app.features.playback.svp

import co.touchlab.kermit.Logger
import com.nuvio.app.features.playback.animejanai.AnimeJaNaiBudgets
import com.nuvio.app.features.playback.animejanai.EnhancementStatus
import com.nuvio.app.features.playback.animejanai.InterpolationSwitch
import com.nuvio.app.features.playback.animejanai.LiveBudgetMonitor
import com.nuvio.app.features.playback.animejanai.isPresenting
import com.nuvio.app.features.playback.classification.AnimationToggleState
import com.nuvio.app.features.playback.classification.playbackToggleState
import com.nuvio.app.features.player.ActivePlaybackTitle
import com.nuvio.app.features.player.InterpolationBackend
import com.nuvio.app.features.player.PlayerSettingsRepository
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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Start-time SVP decision; the options make the stream able to host the filter. */
internal data class SvpStartPlan(
    val startOptions: List<String>,
    val toggleState: StateFlow<AnimationToggleState>,
    val backend: InterpolationBackend = InterpolationBackend.Svp,
    /** Keep a metrics record for this stream (Settings > Playback > Interpolation metrics, #15). */
    val collectMetrics: Boolean = false,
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
    private val metricsLog: InterpolationMetricsLog = InterpolationMetricsLog.shared,
) : InterpolationSwitch {
    private val log = Logger.withTag("SVP")
    private val worker = ThreadPoolExecutor(0, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { runnable ->
        Thread(runnable, "nuvio-svp").apply { isDaemon = true }
    }
    private val evaluating = AtomicBoolean(false)

    init {
        liveSessions.add(this)
    }

    /** At app exit: writes the current stream's record, waiting a bounded time (shutdown hook). */
    private fun finishAtExit() {
        runCatching { worker.submit { finishMetrics() }.get(EXIT_WAIT_MILLIS, TimeUnit.MILLISECONDS) }
    }

    private val _status = MutableStateFlow(EnhancementStatus.Off)
    val status: StateFlow<EnhancementStatus> = _status.asStateFlow()

    private val _enabled = MutableStateFlow<Boolean?>(null)
    /** The user's per-video switch: on at each new stream with a plan, null without one. */
    override val enabled: StateFlow<Boolean?> = _enabled.asStateFlow()
    /** The switch was turned off by a failure, not by the user (worker thread). */
    @Volatile private var switchOffByFailure = false
    /** The latest live breach text, shown in the warning when the lowest target still falls behind. */
    @Volatile private var lastBreach: String? = null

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
    @Volatile private var lateMonitor = LiveBudgetMonitor()
    /** Source frame number at the previous budget check; -1 after a reset. */
    @Volatile private var lastSourceFrame = -1L
    /** This player has a stream with SVP planned and counts as a user of SVP Manager (worker thread only). */
    private var holdsManager = false
    private var managerCheckTicks = 0
    /** The current stream's metrics record, when collection is on (worker thread only). */
    private var metrics: InterpolationStreamMetrics? = null
    /** [PlayerSettingsRepository.interpolationMetricsOptOuts] when the current record started. */
    private var metricsOptOuts = 0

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
        val collectMetrics = settings.interpolationMetricsEnabled
        if (backend == InterpolationBackend.FrucVulkan) {
            return SvpStartPlan(SvpRuntime.frucStartOptions(), toggleState, backend, collectMetrics)
        }
        // Started before playback so Manager is up by the time the filter is inserted.
        worker.execute { holdManager() }
        return SvpStartPlan(runtime.playerStartOptions(settings.decoderPriority), toggleState, backend, collectMetrics)
    }

    fun beginStream(startPlan: SvpStartPlan?) {
        worker.execute {
            val sameStream = startPlan != null && startPlan === plan
            if (sameStream) {
                // A retry, User-Agent retry or play-without-audio of the same planned stream: it keeps its
                // record, and one discarded by an opt-out stays discarded.
                metrics?.onNewNativePlayer()
                // A restart after a failure tries again, as before the switch existed.
                if (switchOffByFailure) {
                    switchOffByFailure = false
                    _enabled.value = true
                }
            } else {
                finishMetrics()
                _enabled.value = if (startPlan != null) true else null
                switchOffByFailure = false
                lastBreach = null
                metrics = startPlan?.takeIf { it.collectMetrics && metricsWanted() }?.let { started ->
                    warmGpuIdentity()
                    metricsOptOuts = PlayerSettingsRepository.interpolationMetricsOptOuts
                    InterpolationStreamMetrics(started.backend.storageValue, environment = { metricsEnvironment(started.backend) })
                        .also(::observeSettings)
                }
            }
            plan = startPlan
            decidedKey = null
            inserted = null
            bufferedFrames = SvpPlanner.INITIAL_BUFFERED_FRAMES
            bufferIncreaseRequested = false
            displayWaitStartMillis = 0L
            disabledForStream = false
            liveMonitor.reset()
            lateMonitor.reset()
            lastTiming = null
            // Held for as long as the player has a stream with SVP planned, across native handles
            // (retry, User-Agent retry, play without audio), and released when a stream without it starts.
            // Only SVP needs Manager.
            if (startPlan?.backend == InterpolationBackend.Svp) holdManager() else releaseManager()
            if (startPlan != null) {
                _status.value = if (_enabled.value == false) {
                    EnhancementStatus(EnhancementStatus.Kind.Skipped, TURNED_OFF)
                } else {
                    EnhancementStatus(EnhancementStatus.Kind.Pending, "Waiting for video")
                }
            }
        }
    }

    /**
     * The native player could not start with fruc_vulkan's Vulkan options; the controller starts the
     * stream again without them. Ordered after that stream's [beginStream] on the session worker.
     */
    fun reportStartRefused(reason: String) {
        worker.execute {
            metrics?.onFallback(reason)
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
        worker.execute {
            releaseManager()
            finishMetrics()
        }
    }

    /** The player seeks; a seek while interpolating is timed until the target rate is back. */
    fun onSeekRequested() {
        val at = System.currentTimeMillis()
        worker.execute {
            if (inserted != null && _status.value.kind == EnhancementStatus.Kind.Active) metrics?.onSeek(at)
        }
    }

    private fun metricsWanted(): Boolean = PlayerSettingsRepository.uiState.value.interpolationMetricsEnabled

    /** Still collecting: on now, and not turned off (even briefly) since this playback's record started. */
    private fun metricsStillWanted(): Boolean =
        metricsWanted() && PlayerSettingsRepository.interpolationMetricsOptOuts == metricsOptOuts

    /**
     * Writes the current stream's metrics record, if one is kept (worker thread). Turning collection off
     * at any point discards the stream's record. Failures here never affect playback.
     */
    private fun finishMetrics() {
        val current = metrics ?: return
        metrics = null
        if (!metricsStillWanted()) return
        runCatching {
            observeSettings(current)
            metricsLog.append(current.finish())
        }.onFailure { error -> log.w(error) { "interpolation metrics not recorded" } }
    }

    private fun observeSettings(record: InterpolationStreamMetrics) {
        val settings = PlayerSettingsRepository.uiState.value
        record.onSettings(settings.interpolationBackend.storageValue, settings.svpMode == SvpMode.Automatic)
    }

    private fun metricsEnvironment(backend: InterpolationBackend): Triple<String, String, String?> {
        val components = if (backend == InterpolationBackend.Svp) {
            runCatching { runtime.componentVersions().toSortedMap().entries.joinToString(";") { "${it.key}=${it.value}" } }.getOrNull()
        } else {
            null
        }
        // The GPU lookup runs a child process: wait for it a bounded time, never on the playback path.
        val gpu = runCatching { warmGpuIdentity().get(GPU_IDENTITY_WAIT_MILLIS, TimeUnit.MILLISECONDS) }.getOrDefault("unknown")
        return Triple(gpu, NativePlayerBridge.libmpvIdentity(), components)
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
                metrics?.let { record ->
                    if (metricsStillWanted()) observeSettings(record) else metrics = null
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
            metrics?.onAnimationToggle()
            if (!eligible) removeFilter() else decidedKey = null // re-evaluated on the next tick
            showSwitchState()
        }
    }

    /** The in-video switch: off removes interpolation from this video; on tries it again, even after a failure. */
    override fun set(enabled: Boolean) {
        worker.execute {
            if (plan == null || _enabled.value == null || _enabled.value == enabled) return@execute
            switchOffByFailure = false
            _enabled.value = enabled
            if (!enabled) {
                removeFilter()
            } else {
                disabledForStream = false
                decidedKey = null // re-evaluated on the next tick
            }
            showSwitchState()
        }
    }

    /**
     * The status after the per-video switch or the Animation toggle changed: one place decides from both,
     * so neither leaves the other's text behind (worker thread).
     */
    private fun showSwitchState() {
        val current = _status.value
        _status.value = when {
            // A failure keeps its reason until the user acts on the switch.
            disabledForStream && (switchOffByFailure || _enabled.value != false) -> current
            _enabled.value == false -> current.copy(kind = EnhancementStatus.Kind.Skipped, reason = TURNED_OFF, outputFps = null, warning = null)
            !svpEligible -> current.copy(kind = EnhancementStatus.Kind.Skipped, reason = "Animation is On", outputFps = null, warning = null)
            inserted != null -> current
            else -> EnhancementStatus(EnhancementStatus.Kind.Pending, "Turning on")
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
        if (!svpEligible || disabledForStream || _enabled.value == false) return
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

        val learnedLimit = capability.breachedTargetMilli(capabilityClass)
        val decision = SvpPlanner.plan(SvpInput(sourceFps, displayFps, width, height, gamma, learnedLimit, backend))
        metrics?.let { recordSource(it, width, height, sourceFps, gamma) }
        val current = inserted
        // Fell behind before at this (the lowest) target: advise, never block.
        val warning = if (decision is SvpDecision.Interpolate && learnedLimit != null && decision.targetMilli >= learnedLimit) {
            fellBehindWarning(decision.targetFps)
        } else {
            null
        }
        if (decision is SvpDecision.Skip) {
            metrics?.onSkip(decision.reason, displayFps)
            removeFilter()
            _status.value = EnhancementStatus(
                EnhancementStatus.Kind.Skipped, decision.reason,
                inputWidth = width, inputHeight = height, sourceFps = sourceFps,
            )
            return
        }
        decision as SvpDecision.Interpolate
        metrics?.let { record ->
            val unlimited = if (learnedLimit == null) decision else SvpPlanner.plan(SvpInput(sourceFps, displayFps, width, height, gamma, null, backend))
            val limited = unlimited is SvpDecision.Interpolate && unlimited.targetMilli > decision.targetMilli
            record.onPlan(displayFps, decision.targetFps, decision.targetMilli, decision.capabilityClass, limited)
        }
        if (current == decision && insertedBufferedFrames == bufferedFrames && filterPresent()) {
            // Same target after a breach: keep interpolating and show the latest evaluation.
            val status = _status.value
            _status.value = if (status.kind == EnhancementStatus.Kind.Active) {
                status.copy(reason = "Interpolating with ${backendName()}", warning = warning)
            } else {
                status.copy(warning = warning)
            }
            return
        }
        removeFilter()
        metrics?.onSetupStarted()
        val filter = when (backend) {
            InterpolationBackend.Svp -> {
                val script = runCatching { writeScript(decision) }.getOrElse { error ->
                    disableForStream()
                    metrics?.onFailure("Script write failed: ${error.message}")
                    _status.value = EnhancementStatus(EnhancementStatus.Kind.Failed, "Script write failed: ${error.message}")
                    return
                }
                metrics?.onBackendSettings(
                    "super=${SvpPlanner.superParams(decision.resolutionClass)} block=${decision.blockWidth} algo=13 buffered-frames=$bufferedFrames " +
                        "concurrent-frames=${SvpPlanner.concurrentFrames()}",
                )
                SvpPlanner.filter(script, bufferedFrames, SvpPlanner.concurrentFrames())
            }
            InterpolationBackend.FrucVulkan -> {
                metrics?.onBackendSettings(SvpPlanner.FRUC_OPTIONS)
                SvpPlanner.frucFilter(decision)
            }
        }
        val result = command("vf", "add", filter)
        if (result < 0) {
            metrics?.onFailure("Filter insertion failed ($result)")
            disableForStream()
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
        lateMonitor = SvpPlanner.lateFrameMonitor(decision.targetFps)
        lastSourceFrame = -1L
        _status.value = EnhancementStatus(
            EnhancementStatus.Kind.Pending, "Starting",
            inputWidth = width, inputHeight = height,
            sourceFps = decision.sourceFps, outputFps = decision.targetFps,
            warning = warning,
        )
    }

    /** Activation check and live budget watch of the inserted filter. */
    private fun monitor() {
        val active = inserted ?: return
        if (bufferIncreaseRequested) return // the next evaluation re-inserts with more buffering
        val status = _status.value
        if (!steady()) {
            // Not steady (pause, seek, resync): sampling stops; only a seek request or a frame jump starts a seek wait.
            metrics?.onUnsteadyTick()
            // Pause, seek and buffering are not judged.
            lowFpsTicks = 0
            liveMonitor.reset()
            lateMonitor.reset()
            lastSourceFrame = -1L
            return
        }
        val vfFps = doubleProperty("estimated-vf-fps")
        val reached = vfFps != null && vfFps >= active.targetFps * 0.9
        lowFpsTicks = if (reached) 0 else lowFpsTicks + 1
        if (status.kind != EnhancementStatus.Kind.Active) {
            // Not interpolating at the target yet (starting, or lowering after a breach): not counted.
            metrics?.onInactive()
            if (reached) {
                metrics?.onActive()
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
        if (SvpPlanner.isDiscontinuity(lastSourceFrame, sourceFrame, active.sourceFps)) {
            liveMonitor.reset()
            lateMonitor.reset()
            metrics?.onDiscontinuity()
        }
        lastSourceFrame = sourceFrame
        val outputFrame = (sourceFrame * active.targetFps / active.sourceFps).toLong()
        val voDrops = intProperty("frame-drop-count") ?: 0
        val decoderDrops = intProperty("decoder-frame-drop-count") ?: 0
        val delayed = stringProperty("vo-delayed-frame-count").trim().toLongOrNull()
        // Presentation (VO) and decoding drops are reported apart so a breach can be attributed.
        lastTiming = "vo-drops=$voDrops decoder-drops=$decoderDrops" +
            " delayed=${delayed ?: "?"}" +
            " mistimed=${stringProperty("mistimed-frame-count").trim()}" +
            " sync=${stringProperty("video-sync").trim()} display-fps=${stringProperty("display-fps").trim()}" +
            " vf-fps=${vfFps?.let { "%.2f".format(it) }}"
        metrics?.onActiveTick(
            reached = reached,
            outputFps = vfFps,
            targetFps = active.targetFps,
            counters = longArrayOf(
                voDrops.toLong(),
                decoderDrops.toLong(),
                delayed ?: -1,
                stringProperty("mistimed-frame-count").trim().toLongOrNull() ?: -1,
            ),
        )
        // Both windows advance every tick; late frames cost fluidity even when none are dropped.
        val dropBreach = liveMonitor.sample(outputFrame, (voDrops + decoderDrops).toLong(), steady = true)
        val lateBreach = delayed?.let { lateMonitor.sample(outputFrame, it, steady = true) }
        val breach = dropBreach ?: lateBreach ?: return
        liveMonitor.reset()
        lateMonitor.reset()
        val learned = capability.breachedTargetMilli(active.capabilityClass)
        if (learned != null && active.targetMilli >= learned) {
            // Already at the lowest target and already recorded: only the warning's evidence changes.
            lastBreach = breach
            _status.value = status.copy(warning = fellBehindWarning(active.targetFps))
            return
        }
        metrics?.onBreach()
        log.w { "budget breach class=${active.capabilityClass} target=${active.targetMilli}: $breach ($lastTiming)" }
        capability.recordBreach(active.capabilityClass, active.targetMilli)
        lastBreach = breach
        // The next evaluation sees the recorded breach and picks a lower divisor, or keeps the lowest one
        // and shows the warning. Interpolation keeps running meanwhile.
        decidedKey = null
        _status.value = status.copy(reason = "Lowering the target after frame drops ($breach)")
    }

    private fun backendName(): String = plan?.backend?.label ?: InterpolationBackend.Svp.label

    private fun notStartedReason(outputFps: Double): String = when (plan?.backend) {
        InterpolationBackend.FrucVulkan ->
            "fruc_vulkan did not start (output %.2f fps): it needs an RTX 30 or newer GPU whose driver exposes VK_NV_optical_flow, and Vulkan video decoding of this stream".format(outputFps)
        else -> "Interpolation did not start (output %.2f fps)".format(outputFps)
    }

    /** Off for the rest of this stream; the switch shows off, so one press retries. */
    private fun disableForStream() {
        disabledForStream = true
        if (_enabled.value == true) {
            _enabled.value = false
            switchOffByFailure = true
        }
    }

    private fun failForStream(reason: String) {
        metrics?.onFailure(reason)
        removeFilter()
        disableForStream()
        _status.value = _status.value.copy(kind = EnhancementStatus.Kind.Failed, reason = reason, outputFps = null)
    }

    /** Source facts for the metrics record; read only on a new decision, and only while collecting. */
    private fun recordSource(record: InterpolationStreamMetrics, width: Int, height: Int, fps: Double?, gamma: String) {
        val dvProfile = stringProperty("current-tracks/video/dolby-vision-profile").trim().toIntOrNull()
        // A hardware decoder reports its surface (d3d11, vulkan) as the format and the real one apart.
        val pixelFormat = stringProperty("video-dec-params/hw-pixelformat").trim().ifEmpty { null }
            ?: stringProperty("video-dec-params/pixelformat").trim().ifEmpty { null }
        record.onSource(
            InterpolationStreamRecord.Source(
                width = width,
                height = height,
                fps = fps,
                pixelFormat = pixelFormat,
                bitDepth = InterpolationStreamMetrics.bitDepth(pixelFormat),
                transfer = when (val transfer = gamma.trim()) {
                    "" -> null
                    "pq" -> if (dvProfile != null) "dolby-vision" else "hdr10"
                    "hlg" -> "hlg"
                    else -> "sdr:$transfer"
                },
                dolbyVisionProfile = dvProfile,
                codec = stringProperty("current-tracks/video/codec").trim().ifEmpty { null },
                decoder = stringProperty("hwdec-current").trim().ifEmpty { null },
            ),
        )
    }

    /** Playing, not seeking, and the picture is actually being presented (see [isPresenting]). */
    private fun steady(): Boolean =
        stringProperty("core-idle").trim() == "no" && stringProperty("seeking").trim() == "no" &&
            isPresenting(doubleProperty("display-fps"), doubleProperty("estimated-display-fps"))

    private fun filterPresent(): Boolean = stringProperty("vf").contains(SvpRuntime.FILTER_LABEL)

    private fun fellBehindWarning(targetFps: Double): String {
        val evidence = lastBreach?.let { " ($it)" } ?: " on an earlier video"
        return "Fell behind at %.2f fps%s. Turn Interpolation off for this video if motion stutters.".format(targetFps, evidence)
    }

    private fun removeFilter() {
        metrics?.onInactive()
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
        private const val TURNED_OFF = "Turned off for this video"
        /** Latest playback timing counters of the active SVP filter, for logs and the debug status. */
        @Volatile
        internal var lastTiming: String? = null

        private const val DISPLAY_WAIT_MILLIS = 5_000L
        private const val GPU_IDENTITY_WAIT_MILLIS = 2_000L
        private const val EXIT_WAIT_MILLIS = 2_000L

        private val liveSessions: MutableSet<SvpSession> =
            java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(java.util.WeakHashMap()))

        init {
            Runtime.getRuntime().addShutdownHook(
                Thread({ synchronized(liveSessions) { liveSessions.toList() }.forEach { it.finishAtExit() } }, "nuvio-metrics-exit"),
            )
        }

        private val gpuIdentityLookup = AtomicReference<CompletableFuture<String>?>(null)

        /** Starts the GPU identity lookup once, on its own daemon thread. */
        private fun warmGpuIdentity(): CompletableFuture<String> {
            gpuIdentityLookup.get()?.let { return it }
            val future = CompletableFuture<String>()
            if (!gpuIdentityLookup.compareAndSet(null, future)) return gpuIdentityLookup.get()!!
            Thread({ future.complete(runCatching { AnimeJaNaiBudgets.gpuIdentity }.getOrDefault("unknown")) }, "nuvio-gpu-identity")
                .apply { isDaemon = true }
                .start()
            return future
        }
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
