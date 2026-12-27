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

    /** True when a player made with this plan starts with exactly what [wanted] needs. */
    fun startsWith(wanted: Set<EnhancementFeature>): Boolean =
        rtxVsr == (EnhancementFeature.RtxVsr in wanted) && rtxHdr == (EnhancementFeature.RtxHdr in wanted) &&
            path == (pathOf(wanted) ?: GraphicsPath.Ordinary)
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
    /** Asks for the video to be opened again; [planToReopen] then gives the plan at that moment. */
    private val reopen: () -> Unit,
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
    /** Asked for another player; the present one is left alone until it is replaced or the choice is taken back. */
    @Volatile private var reopening = false
    /** The next player is needed even if its plan is the same (another try of RTX's filter). */
    @Volatile private var rebuild = false

    // Written on the worker thread only.
    @Volatile private var base: BaseImageOptions? = null
    @Volatile private var decision: EnhancementDecision? = null
    @Volatile private var stream: StreamFacts? = null
    @Volatile private var tooExpensive = emptySet<EnhancementFeature>()
    /** RTX features whose filter the player did not accept. */
    @Volatile private var rtxMissing = emptySet<EnhancementFeature>()
    private var rtxMissingSamples = 0
    @Volatile private var optionsRefused = emptySet<EnhancementFeature>()
    private val options = AppliedOptions { name, value ->
        command("set", name, value).also { if (it < 0) log.w { "$name=$value refused ($it)" } }
    }
    /** The feature a too heavy combination could do without, as long as the combination stays. */
    private var heavy: EnhancementFeature? = null
    private var retry: EnhancementFeature? = null
    private val window = PerformanceWindow()
    private val watch = LoadWatch()
    private var report: PerformanceReport? = null
    private var ticks = 0
    private var shown: Any? = null

    private fun choices(): EnhancementChoices = store?.choices?.value ?: EnhancementChoices()

    /** Resolves the choices for a stream that is about to start. */
    suspend fun planStart(key: String): EnhancementStartPlan {
        val another = streamKey != key
        if (another) {
            streamKey = key
            worker.execute { tooExpensive = emptySet() }
            refused = emptyMap()
        }
        reopening = false
        toggle = ActivePlaybackTitle.current?.let { title ->
            runCatching { playbackToggleState(ProfileRepository.activeProfileId.toString(), title) }
                .onFailure { log.w(it) { "title classification unavailable" } }
                .getOrNull()
        }
        // What was learned while watching belongs to the video before.
        val known = facts().let { if (another) it.copy(stream = null, stopped = emptyMap(), waiting = emptySet(), tooExpensive = emptySet()) else it }
        return planFor(EnhancementResolver.resolve(choices(), known))
    }

    private fun resolve(): EnhancementDecision = EnhancementResolver.resolve(choices(), facts())

    /**
     * The plan for the player asked for by [reopen], from the choices as they are now; null when they are back
     * to what the present player can do, which then stays.
     */
    fun planToReopen(): EnhancementStartPlan? {
        val wanted = resolve()
        if (!rebuild && !plan.needsReopenFor(wanted.running)) {
            reopening = false
            tick(live = false)
            return null
        }
        rebuild = false
        return planFor(wanted)
    }

    /** [planned], or a newer plan when the choices changed while the previous player was taken down. */
    fun latestPlan(planned: EnhancementStartPlan): EnhancementStartPlan {
        val wanted = resolve()
        return if (planned.startsWith(wanted.running)) planned else planFor(wanted)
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
     * [started] was an ordinary one and the failure is not about an enhancement. RTX goes first and leaves SVP;
     * after that only the ordinary player is left.
     */
    fun planAfterRefusal(started: EnhancementStartPlan, detail: String): EnhancementStartPlan? {
        val cause = when {
            started.rtxVsr || started.rtxHdr -> GraphicsPath.Rtx
            started.path == GraphicsPath.Ordinary -> return null
            else -> started.path
        }
        val reason = "The player did not start with it ($detail)"
        refused = refused + EnhancementFeature.entries.filter { it.path == cause }.associateWith { reason }
        log.w { "$cause refused ($detail); starting without it" }
        if (cause == GraphicsPath.Rtx && started.path == GraphicsPath.CopyBack) return started.copy(rtxVsr = false, rtxHdr = false) // SVP stays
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
        reopening = false
        base = null
        stream = null
        decision = null
        options.reset()
        optionsRefused = emptySet()
        rtxMissing = emptySet()
        rtxMissingSamples = 0
        measureAgain()
    }

    /** Live figures and advice describe one load; nothing of them is kept for the next. */
    private fun measureAgain() {
        heavy = null
        watch.forget()
        startWindowAgain()
    }

    private fun startWindowAgain() {
        window.reset()
        report = null
    }

    override fun choose(feature: EnhancementFeature, choice: EnhancementChoice) {
        worker.execute { measureAgain() }
        // On again after a failure is another try.
        if (choice != EnhancementChoice.Off) {
            refused = refused - feature
            worker.execute {
                retry = feature
                options.forget()
            }
        }
        store?.choose(feature, choice)
        tick(live = false)
    }

    override fun chooseTargetRate(divisor: Int) {
        worker.execute { measureAgain() }
        store?.chooseTargetRate(divisor)
        tick(live = false)
    }

    override fun showOriginal(show: Boolean) {
        showOriginal = show
        worker.execute { measureAgain() }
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
        if (store == null) return
        // Between two native players nothing can be applied; the menu still follows the choices.
        if (reopening || synchronized(nativeLock) { handle } == 0L) {
            if (menuOpen) _menu.value = _menu.value?.copy(rows = rowsOf(resolve()), targetDivisor = choices().targetDivisor)
            return
        }
        readStream()?.let { stream = it }
        val started = plan
        val wanted = resolve()
        if (stream == null) {
            // Which player this video needs is decided once its size and range are known.
            applyImageOptions(wanted, due = false)
            if (menuOpen) _menu.value = buildMenu(wanted)
            return
        }
        // The native player builds a refused RTX filter only once.
        if (retry in rtxMissing) rebuild = true
        if (rebuild || started.needsReopenFor(wanted.running)) {
            log.i { "reopening for ${wanted.running.joinToString { it.id }}" }
            retry = null
            decision = wanted
            if (menuOpen) _menu.value = buildMenu(wanted)
            reopening = true
            reopen()
            return
        }
        decision = wanted
        val due = live && ++ticks % SAMPLE_TICKS == 0
        applyFilters(started, wanted)
        applyImageOptions(wanted, due)
        if (due) checkRtx(wanted)
        // Before the menu is drawn, so it never shows another load's figures.
        if (watch.changed(loadOf(wanted))) {
            heavy = null
            startWindowAgain()
        }
        if (due) sample(wanted)
        // The live figures change once a second; a choice shows at once.
        val key = if (menuOpen) listOf(choices(), wanted, showOriginal) else null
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
            val feature = EnhancementFeature.AnimeJaNai
            animeJaNai.setWanted(feature in wanted.fitting, isOn(feature), retry = again == feature)
        }
    }

    private fun applyImageOptions(wanted: EnhancementDecision, due: Boolean) {
        val initial = base ?: readBase() ?: return
        options.apply(ImageOptions.of(wanted.fitting, initial, EnhancementShaders::path, showOriginal), retry = due)
        optionsRefused = options.refused.flatMapTo(mutableSetOf()) { ImageOptions.OWNERS.getValue(it) }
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

    private fun readStream(): StreamFacts? {
        val width = number("video-dec-params/w")?.toInt() ?: return null
        val height = number("video-dec-params/h")?.toInt() ?: return null
        val gamma = stringProperty("video-dec-params/gamma").trim().ifEmpty { return null }
        // Margins are negative where the picture is larger than the window.
        fun margin(side: String) = stringProperty("osd-dimensions/$side").trim().toDoubleOrNull() ?: 0.0
        fun drawn(size: String, before: String, after: String) =
            number("osd-dimensions/$size")?.let { (it - margin(before) - margin(after)).toInt() }?.coerceAtLeast(0) ?: 0
        return StreamFacts(
            width, height, drawn("w", "ml", "mr"), drawn("h", "mt", "mb"),
            hdr = gamma == "pq" || gamma == "hlg", sourceFps = number("container-fps"),
        )
    }

    /** RTX's filter is built by the native player; its chain shows whether that worked, also while paused. */
    private fun checkRtx(wanted: EnhancementDecision) {
        if (!plan.rtxVsr && !plan.rtxHdr) return
        val filters = stringProperty("vf")
        val missing = RTX_PARTS.filter { (feature, parts) -> feature in wanted.fitting && parts.any { it !in filters } }.keys
        rtxMissingSamples = if (missing.isEmpty()) 0 else rtxMissingSamples + 1
        if (missing.isEmpty()) rtxMissing = emptySet() else if (rtxMissingSamples >= RTX_MISSING_SAMPLES) rtxMissing = missing
    }

    private fun loadOf(wanted: EnhancementDecision): Any = listOf(
        wanted.active, stream, choices().targetDivisor, svp.status.value.outputFps,
        animeJaNai.status.value.slot, animeJaNai.status.value.kind, showOriginal,
    )

    private fun sample(wanted: EnhancementDecision) {
        if (watch.jumped(stringProperty("time-pos").trim().toDoubleOrNull(), number("speed") ?: 1.0, System.currentTimeMillis())) startWindowAgain()
        val steady = stringProperty("core-idle").trim() == "no" && stringProperty("seeking").trim() == "no" &&
            isPresenting(number("display-fps"), number("estimated-display-fps")) && !showOriginal
        val outputFps = number("estimated-vf-fps")
        if (!steady || outputFps == null) return startWindowAgain()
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
        if (current != null && window.isFine(current)) heavy = null
        if (current == null || !window.drawingIsTooSlow(current)) return
        // Which part of the combination costs how much is not known: Auto gives up its own part first.
        val costly = COSTLY_FIRST.filter { it in wanted.active }
        val lighter = costly.firstOrNull { !isOn(it) && it !in tooExpensive } ?: costly.firstOrNull() ?: return
        log.w { "too heavy together: ${wanted.active.joinToString { it.id }}; ${lighter.id} could go: $current" }
        if (isOn(lighter)) heavy = lighter
        if (!isOn(lighter) || lighter == EnhancementFeature.EwaLanczos) tooExpensive = tooExpensive + lighter
        window.reset()
    }

    /** Features of the present decision whose own engine or the player does not run them, with the reason. */
    private fun stopped(): Map<EnhancementFeature, String> = buildMap {
        val before = decision?.running.orEmpty()
        ENGINES.filter { it in before && EnhancementResolver.unsuitable(it, stream) == null }.forEach { feature ->
            statusOf(feature)?.takeIf { it.kind == EnhancementStatus.Kind.Skipped || it.kind == EnhancementStatus.Kind.Failed }
                ?.let { put(feature, it.reason.orEmpty()) }
        }
        optionsRefused.forEach { put(it, "The player did not accept this setting") }
        rtxMissing.forEach { put(it, "The graphics driver did not accept its filter. Choose it again for another try.") }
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
            stream = stream,
            stopped = stopped(),
            waiting = setOf(EnhancementFeature.AnimeJaNai).filterTo(mutableSetOf()) {
                it in decision?.running.orEmpty() && animeJaNai.status.value.kind == EnhancementStatus.Kind.PreparationRequired
            },
        )
    }

    private fun buildMenu(wanted: EnhancementDecision) = EnhancementMenu(
        picture = pictureLine(),
        performance = report?.let(::performanceLine),
        showingOriginal = showOriginal,
        rows = rowsOf(wanted),
        targetRates = targetRates(),
        targetDivisor = choices().targetDivisor,
    )

    private fun rowsOf(wanted: EnhancementDecision): List<EnhancementRow> {
        val choices = choices()
        val roomFor = EnhancementFeature.Fsrcnnx.takeIf { hasRoomFor(it, wanted) }
        return EnhancementFeature.entries.map { feature ->
            val active = feature in wanted.active
            val status = statusOf(feature).takeIf { feature in wanted.running }
            EnhancementRow(
                feature = feature,
                choice = choices[feature],
                running = active && (status == null || status.kind == EnhancementStatus.Kind.Active),
                recommended = feature in wanted.recommended,
                detail = wanted.notes[feature] ?: status?.let(::detail) ?: if (feature == roomFor) ROOM_FOR_IT else "",
                warning = status?.warning?.takeIf { active } ?: when {
                    active && feature == heavy -> TOO_HEAVY
                    feature in optionsRefused && feature !in wanted.running -> "The player did not accept the last change"
                    else -> ""
                },
            )
        }
    }

    private fun hasRoomFor(feature: EnhancementFeature, wanted: EnhancementDecision): Boolean =
        feature !in wanted.running && feature !in tooExpensive && stream?.sized == true &&
            EnhancementResolver.unsuitable(feature, stream) == null &&
            wanted.active.none { it != EnhancementFeature.EwaLanczos && it.conflictsWith(feature) } &&
            report?.let(window::hasRoom) == true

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
        const val TOO_HEAVY = "Frames are being lost with this combination. Turning this off makes it lighter."
        val ENGINES = listOf(EnhancementFeature.Svp, EnhancementFeature.OpticalFlow, EnhancementFeature.AnimeJaNai)
        /** What player_bridge.cpp's filters contain for each. */
        val RTX_PARTS = mapOf(
            EnhancementFeature.RtxVsr to listOf("scaling-mode=nvidia"),
            EnhancementFeature.RtxHdr to listOf("nvidia-true-hdr", "@nuviortxformat"),
        )
        const val RTX_MISSING_SAMPLES = 4
        val COSTLY_FIRST = listOf(
            EnhancementFeature.Fsrcnnx, EnhancementFeature.RtxVsr, EnhancementFeature.EwaLanczos, EnhancementFeature.Sharpening,
        )
    }
}
