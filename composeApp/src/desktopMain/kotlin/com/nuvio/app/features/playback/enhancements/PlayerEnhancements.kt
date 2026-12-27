package com.nuvio.app.features.playback.enhancements

import co.touchlab.kermit.Logger
import com.nuvio.app.features.playback.animejanai.AnimeJaNaiSession
import com.nuvio.app.features.playback.animejanai.AnimeJaNaiStartPlan
import com.nuvio.app.features.playback.animejanai.EnhancementStatus
import com.nuvio.app.features.playback.animejanai.isPresenting
import com.nuvio.app.features.playback.classification.AnimationToggleState
import com.nuvio.app.features.playback.classification.playbackToggleState
import com.nuvio.app.features.playback.svp.SvpPlanner
import com.nuvio.app.features.playback.svp.SvpSession
import com.nuvio.app.features.playback.svp.SvpStartPlan
import com.nuvio.app.features.player.ActivePlaybackTitle
import com.nuvio.app.features.player.InterpolationBackend
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** What a native player is started with; everything else changes live. */
internal data class EnhancementStartPlan(
    val path: GraphicsPath = GraphicsPath.Ordinary,
    val animeJaNai: AnimeJaNaiStartPlan? = null,
    val svp: SvpStartPlan? = null,
    val rtxVsr: Boolean = false,
    val rtxHdr: Boolean = false,
) {
    /** True when [wanted] cannot run in the player that was started with this plan. */
    fun needsReopenFor(wanted: Set<EnhancementFeature>): Boolean {
        val vsr = EnhancementFeature.RtxVsr in wanted
        val hdr = EnhancementFeature.RtxHdr in wanted
        if (vsr != rtxVsr || hdr != rtxHdr) return true
        val needed = pathOf(wanted) ?: return false
        return needed != GraphicsPath.Rtx && needed != path // whether RTX runs was compared above
    }
}

/**
 * One player's enhancements (docs/ENHANCEMENTS_MENU_SPEC.md): resolves the user's choices for the playing
 * video, applies what can change live, asks [reopen] for the rest and feeds the menu. The two filter
 * sessions keep their own evaluation; this class only tells them whether they are wanted.
 */
internal class PlayerEnhancements(
    /** Null where the menu does not exist; then nothing is changed live. */
    private val store: EnhancementChoiceStore?,
    val animeJaNai: AnimeJaNaiSession = AnimeJaNaiSession(),
    val svp: SvpSession = SvpSession(),
    private val reopen: (EnhancementStartPlan) -> Unit,
) : EnhancementMenuController {
    private val log = Logger.withTag("Enhancements")
    private val worker = ThreadPoolExecutor(0, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { runnable ->
        Thread(runnable, "nuvio-enhancements").apply { isDaemon = true }
    }
    private val ticking = AtomicBoolean(false)

    private val _menu = MutableStateFlow<EnhancementMenu?>(null)
    override val menu: StateFlow<EnhancementMenu?> = _menu.asStateFlow()

    private val nativeLock = Any()
    private var handle = 0L

    @Volatile private var plan = EnhancementStartPlan()
    @Volatile private var toggle: StateFlow<AnimationToggleState>? = null
    @Volatile private var streamKey: String? = null
    @Volatile private var showOriginal = false
    /** Features whose player did not start for this video, with the reason. */
    @Volatile private var refused = emptyMap<EnhancementFeature, String>()
    @Volatile private var menuOpen = false

    // Worker thread only.
    private var base: BaseImageOptions? = null
    private var applied: Map<String, String> = emptyMap()
    private var decision: EnhancementDecision? = null
    private var retry: EnhancementFeature? = null
    private var tooExpensive = emptySet<EnhancementFeature>()
    private val window = PerformanceWindow()
    private var report: PerformanceReport? = null
    private var ticks = 0
    private var shown: Any? = null

    private fun choices(): EnhancementChoices = store?.choices?.value ?: EnhancementChoices()

    /** Resolves the choices for a stream that is about to start. */
    suspend fun planStart(key: String): EnhancementStartPlan {
        if (streamKey != key) {
            streamKey = key
            worker.execute { tooExpensive = emptySet() }
            refused = emptyMap()
        }
        val choices = choices()
        toggle = ActivePlaybackTitle.current?.let { title ->
            runCatching { playbackToggleState(ProfileRepository.activeProfileId.toString(), title) }
                .onFailure { log.w(it) { "title classification unavailable" } }
                .getOrNull()
        }
        return planFor(EnhancementResolver.resolve(choices, facts()))
    }

    private fun planFor(decision: EnhancementDecision): EnhancementStartPlan {
        val settings = PlayerSettingsRepository.uiState.value
        val running = decision.running
        val backend = when {
            EnhancementFeature.Svp in running -> InterpolationBackend.Svp
            EnhancementFeature.OpticalFlow in running -> InterpolationBackend.FrucVulkan
            else -> null
        }
        return EnhancementStartPlan(
            path = decision.path,
            animeJaNai = animeJaNai.planStart(settings, EnhancementFeature.AnimeJaNai in running, isOn(EnhancementFeature.AnimeJaNai)),
            svp = svp.planStart(settings, backend),
            rtxVsr = EnhancementFeature.RtxVsr in running,
            rtxHdr = EnhancementFeature.RtxHdr in running,
        )
    }

    /** The plan the next native player is created with (also after a retry or a refused start). */
    fun beginStream(started: EnhancementStartPlan) {
        plan = started
        animeJaNai.beginStream(started.animeJaNai)
        svp.beginStream(started.svp)
    }

    /**
     * The player for [started] did not start: the plan to play the same video with instead, or null when
     * [started] was an ordinary one and the failure is not about an enhancement.
     */
    fun planAfterRefusal(started: EnhancementStartPlan, detail: String): EnhancementStartPlan? {
        val cause = when {
            started.rtxVsr || started.rtxHdr -> GraphicsPath.Rtx
            started.path == GraphicsPath.Ordinary || started.path == GraphicsPath.CopyBack -> return null
            else -> started.path
        }
        val reason = "The player did not start with it ($detail)"
        refused = refused + EnhancementFeature.entries.filter { it.path == cause }.associateWith { reason }
        log.w { "$cause refused ($detail); starting without it" }
        if (started.path == GraphicsPath.CopyBack) return started.copy(rtxVsr = false, rtxHdr = false) // SVP stays
        if (started.svp != null) svp.reportStartRefused(reason)
        return EnhancementStartPlan()
    }

    fun attachHandle(nativeHandle: Long) {
        synchronized(nativeLock) { handle = nativeHandle }
        animeJaNai.attachHandle(nativeHandle)
        svp.attachHandle(nativeHandle)
        worker.execute { forgetPlayer() }
    }

    /** Waits for any native call in flight, so none reaches a freed handle. */
    fun detachHandle(nativeHandle: Long) {
        synchronized(nativeLock) { if (handle == nativeHandle) handle = 0L }
        animeJaNai.detachHandle(nativeHandle)
        svp.detachHandle(nativeHandle)
    }

    private fun forgetPlayer() {
        base = null
        applied = emptyMap()
        report = null
        window.reset()
    }

    override fun choose(feature: EnhancementFeature, choice: EnhancementChoice) {
        // On again after a failure is another try.
        if (choice != EnhancementChoice.Off) {
            refused = refused - feature
            worker.execute { retry = feature }
        }
        store?.choose(feature, choice)
        tick(live = false)
    }

    override fun chooseTargetRate(divisor: Int) {
        store?.chooseTargetRate(divisor)
        tick(live = false)
    }

    override fun showOriginal(show: Boolean) {
        showOriginal = show
        tick(live = false)
    }

    override fun setMenuOpen(open: Boolean) {
        menuOpen = open
        if (!open) showOriginal = false
        tick(live = false)
    }

    /** Every 250 ms while the player exists; several quick choices are therefore handled once. */
    fun onTick() {
        animeJaNai.onTick()
        svp.onTick()
        tick(live = true)
    }

    private fun tick(live: Boolean) {
        if (!ticking.compareAndSet(false, true)) return
        worker.execute {
            ticking.set(false)
            runCatching { update(live) }.onFailure { log.w(it) { "update failed" } }
        }
    }

    private fun update(live: Boolean) {
        // Between two native players nothing can be applied; the latest choices are read once one is attached.
        if (store == null || synchronized(nativeLock) { handle } == 0L) return
        val started = plan
        val wanted = EnhancementResolver.resolve(choices(), facts())
        if (started.needsReopenFor(wanted.running)) {
            if (decision?.running != wanted.running) log.i { "reopening for ${wanted.running.joinToString { it.id }}" }
            decision = wanted
            if (menuOpen) _menu.value = buildMenu(wanted)
            val next = planFor(wanted)
            synchronized(nativeLock) { handle = 0L } // nothing more is applied to the player being replaced
            reopen(next)
            return
        }
        decision = wanted
        applyFilters(started, wanted)
        applyImageOptions(wanted)
        val due = live && ++ticks % SAMPLE_TICKS == 0
        if (due) sample(wanted)
        // The live figures change once a second; a choice shows at once.
        val key = if (menuOpen) Triple(choices(), wanted.running, showOriginal) else null
        if (key == null) _menu.value = null else if (due || key != shown) _menu.value = buildMenu(wanted)
        shown = key
    }

    private fun applyFilters(started: EnhancementStartPlan, wanted: EnhancementDecision) {
        val again = retry
        retry = null
        svp.targetDivisor = choices().targetDivisor
        started.svp?.let { svpPlan ->
            val feature = if (svpPlan.backend == InterpolationBackend.Svp) EnhancementFeature.Svp else EnhancementFeature.OpticalFlow
            val on = feature in wanted.running
            // The session turns itself off after a failure; only a new choice of the user tries again.
            if (!on || again == feature || svp.offByUser) svp.set(on)
        }
        if (started.animeJaNai != null) {
            animeJaNai.setWanted(EnhancementFeature.AnimeJaNai in wanted.running, isOn(EnhancementFeature.AnimeJaNai))
        }
    }

    private fun applyImageOptions(wanted: EnhancementDecision) {
        val initial = base ?: readBase() ?: return
        val options = ImageOptions.of(wanted.running, initial, EnhancementShaders::path, showOriginal)
        options.forEach { (name, value) ->
            if (applied[name] == value) return@forEach
            val result = command("set", name, value)
            if (result < 0) log.w { "$name=$value refused ($result)" }
        }
        applied = options
        compareFilters()
    }

    /** "Show original" also leaves out the filters that change the picture itself (RTX, AnimeJaNai). */
    private fun compareFilters() {
        if (plan.rtxVsr || plan.rtxHdr) {
            val filters = stringProperty("vf")
            RTX_LABELS.filter { "@$it:" in filters && ("@$it:!" in filters) != showOriginal }
                .forEach { command("vf", "toggle", "@$it") }
        }
        animeJaNai.showOriginal(showOriginal)
    }

    private fun readBase(): BaseImageOptions? {
        val scale = stringProperty("scale").trim().ifEmpty { return null }
        return BaseImageOptions(scale, stringProperty("deband").trim()).also { base = it }
    }

    private fun sample(wanted: EnhancementDecision) {
        val steady = stringProperty("core-idle").trim() == "no" && stringProperty("seeking").trim() == "no" &&
            isPresenting(number("display-fps"), number("estimated-display-fps")) && !showOriginal
        val outputFps = number("estimated-vf-fps")
        if (!steady || outputFps == null) {
            window.reset()
            report = null
            return
        }
        val current = window.add(
            PerformanceSample(
                atMillis = System.currentTimeMillis(),
                dropped = (number("frame-drop-count") ?: 0.0).toLong() + (number("decoder-frame-drop-count") ?: 0.0).toLong(),
                late = (number("vo-delayed-frame-count") ?: 0.0).toLong(),
                outputFps = outputFps,
                gpuMillis = PerformanceWindow.gpuMillis(stringProperty("vo-passes")),
            ),
        )
        report = current
        if (current == null || !window.drawingIsTooSlow(current)) return
        val costly = COSTLY_FIRST.firstOrNull { it in wanted.running && it !in tooExpensive } ?: return
        log.w { "${costly.id} is too expensive here: $current" }
        tooExpensive = tooExpensive + costly
        window.reset()
    }

    private fun facts(): EnhancementFacts {
        val settings = PlayerSettingsRepository.uiState.value
        val eligibility = toggle?.value?.eligibility
        val unavailable = buildMap {
            svp.unavailableReason(InterpolationBackend.Svp, settings.decoderPriority)?.let { put(EnhancementFeature.Svp, it) }
            svp.unavailableReason(InterpolationBackend.FrucVulkan, settings.decoderPriority)?.let { put(EnhancementFeature.OpticalFlow, it) }
            animeJaNai.unavailableReason(settings)?.let { put(EnhancementFeature.AnimeJaNai, it) }
            putAll(refused)
        }
        return EnhancementFacts(
            animation = eligibility?.animeJaNai == true,
            liveAction = eligibility?.svp == true,
            unavailable = unavailable,
            tooExpensive = tooExpensive,
            fastProfile = base?.fastProfile == true,
        )
    }

    private fun buildMenu(wanted: EnhancementDecision): EnhancementMenu {
        val choices = choices()
        val roomFor = EnhancementFeature.Fsrcnnx.takeIf {
            EnhancementFeature.EwaLanczos in wanted.running && it !in tooExpensive && report?.let(window::hasRoom) == true
        }
        return EnhancementMenu(
            picture = pictureLine(),
            performance = report?.let(::performanceLine),
            showingOriginal = showOriginal,
            rows = EnhancementFeature.entries.map { feature ->
                val running = feature in wanted.running
                val status = statusOf(feature).takeIf { running }
                EnhancementRow(
                    feature = feature,
                    choice = choices[feature],
                    running = running && (status == null || status.kind == EnhancementStatus.Kind.Active),
                    recommended = feature in wanted.recommended,
                    detail = status?.let(::detail) ?: wanted.notes[feature] ?: if (feature == roomFor) ROOM_FOR_IT else "",
                    warning = status?.warning ?: if (running && feature in tooExpensive) TOO_EXPENSIVE else "",
                )
            },
            targetRates = targetRates(),
            targetDivisor = choices.targetDivisor,
        )
    }

    private fun targetRates(): List<EnhancementTargetRate> {
        val source = number("container-fps") ?: return emptyList()
        val display = number("display-fps") ?: return emptyList()
        return SvpPlanner.targetRates(source, display).map { (divisor, milli) ->
            EnhancementTargetRate(divisor, "%.1f".format(java.util.Locale.ROOT, milli / 1000.0).removeSuffix(".0"))
        }
    }

    private fun statusOf(feature: EnhancementFeature): EnhancementStatus? = when (feature) {
        EnhancementFeature.Svp, EnhancementFeature.OpticalFlow -> svp.status.value
        EnhancementFeature.AnimeJaNai -> animeJaNai.status.value
        else -> null
    }

    private fun detail(status: EnhancementStatus): String {
        val source = status.sourceFps
        val output = status.outputFps
        return when {
            status.kind != EnhancementStatus.Kind.Active -> status.reason.orEmpty()
            source != null && output != null -> "%.2f → %.2f fps".format(java.util.Locale.ROOT, source, output)
            status.outputWidth != null -> "${status.inputWidth}×${status.inputHeight} → ${status.outputWidth}×${status.outputHeight}"
            else -> ""
        }
    }

    private fun pictureLine(): String {
        val width = number("video-dec-params/w")?.toInt() ?: return ""
        val height = number("video-dec-params/h")?.toInt() ?: return ""
        val range = when (stringProperty("video-dec-params/gamma").trim()) {
            "pq" -> if (stringProperty("current-tracks/video/dolby-vision-profile").isNotBlank()) "Dolby Vision" else "HDR10"
            "hlg" -> "HLG"
            else -> "SDR"
        }
        val target = number("osd-width")?.let { " → ${it.toInt()}×${number("osd-height")?.toInt() ?: 0}" }.orEmpty()
        val source = number("container-fps")
        val output = number("estimated-vf-fps")
        val rate = when {
            source == null -> ""
            output == null || output < source * 1.2 -> " · %.2f fps".format(java.util.Locale.ROOT, source)
            else -> " · %.2f → %.0f fps".format(java.util.Locale.ROOT, source, output)
        }
        return "$width×$height $range$target$rate"
    }

    private fun performanceLine(report: PerformanceReport): EnhancementPerformance = EnhancementPerformance(
        seconds = report.seconds,
        dropped = report.dropped,
        late = report.late,
        gpuMillis = report.gpuMillis,
        budgetMillis = report.budgetMillis,
    )

    private fun isOn(feature: EnhancementFeature): Boolean = choices()[feature] == EnhancementChoice.On

    private fun command(vararg args: String): Int = synchronized(nativeLock) {
        if (handle == 0L) return@synchronized -1
        runCatching { NativePlayerBridge.command(handle, arrayOf(*args)) }.getOrDefault(-1)
    }

    private fun stringProperty(name: String): String = synchronized(nativeLock) {
        if (handle == 0L) return@synchronized ""
        runCatching { NativePlayerBridge.stringProperty(handle, name) }.getOrDefault("")
    }

    private fun number(name: String): Double? = stringProperty(name).trim().toDoubleOrNull()?.takeIf { it > 0 }

    private companion object {
        /** Once a second. */
        const val SAMPLE_TICKS = 4
        /** The labels player_bridge.cpp gives RTX's filters; mpv lists a switched-off one as "@label:!name". */
        val RTX_LABELS = listOf("nuviortx", "nuviortxformat")
        const val ROOM_FOR_IT = "Estimate: this computer has room for it here, with finer detail"
        const val TOO_EXPENSIVE = "Frames are being lost and drawing the picture takes most of the time. Turn it off if the video stutters."
        val COSTLY_FIRST = listOf(
            EnhancementFeature.Fsrcnnx, EnhancementFeature.RtxVsr, EnhancementFeature.EwaLanczos, EnhancementFeature.Sharpening,
        )
    }
}
