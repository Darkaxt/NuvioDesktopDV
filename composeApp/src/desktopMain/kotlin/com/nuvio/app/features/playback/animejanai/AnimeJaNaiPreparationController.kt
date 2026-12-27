package com.nuvio.app.features.playback.animejanai

import co.touchlab.kermit.Logger
import com.nuvio.app.features.playback.enhancements.EnhancementFeature
import com.nuvio.app.features.playback.enhancements.platformEnhancementChoices
import com.nuvio.app.features.player.AnimeJaNaiProfile
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

sealed interface AnimeJaNaiPreparationState {
    data object Idle : AnimeJaNaiPreparationState
    data class Preparing(
        val slot: Int,
        val width: Int,
        val height: Int,
        val fps: Int,
        val elapsedSeconds: Int,
    ) : AnimeJaNaiPreparationState
    /** Engine built; a playing stream that waits for it inserts the filter live. */
    data class Ready(val slot: Int, val width: Int, val height: Int, val fps: Int) : AnimeJaNaiPreparationState
    data class Failed(val slot: Int, val width: Int, val height: Int, val fps: Int, val reason: String) :
        AnimeJaNaiPreparationState
}

/** The stream to prepare from: the same URL and HTTP header lines the player used. */
internal data class PreparationSource(val url: String, val headerLines: List<String>)

/**
 * Supervised engine preparation (spec P4): a hidden, windowless (`vo=null`) libmpv instance decodes
 * the title's own stream with nvdec and runs the filter in `stream-mode=prepare`, wakes it every
 * ~2 s with `vf-command aji poll ""` and finishes on the first non-`building` status
 * (`active` = ready). Only one runs at a time. Advance shapes never build during playback; the
 * engine a playing stream needs is built right away, and that stream then inserts the filter live.
 *
 * Preparation only builds the engine; there is no benchmark. Playback's live frame-drop monitor is
 * the safety net (see [AnimeJaNaiBudgets]).
 *
 * A hardware-decodable stream is required: the filter only accepts CUDA hardware frames, so software sources
 * such as `av://lavfi:testsrc2` fail with "Unknown hw_subfmt" (verified 2026-11-12), and the
 * stream's own size/rate is exactly the engine identity playback will request. Verified with the
 * owned build: real 960x540 23.976 clip, vo=null, building -> active in 44.5 s, then a
 * `stream-mode=required` playback of the same clip reached `active` in 1.75 s.
 */
internal object AnimeJaNaiPreparationController {
    private val log = Logger.withTag("AnimeJaNaiPreparation")
    private const val POLL_SECONDS = 2.0
    private const val TIMEOUT_MILLIS = 20 * 60 * 1000L

    val runtime: AnimeJaNaiRuntime by lazy { AnimeJaNaiRuntime() }
    val engineIndex: AnimeJaNaiEngineIndex by lazy { AnimeJaNaiEngineIndex(runtime) }
    val installer: AnimeJaNaiRuntimeInstaller by lazy { AnimeJaNaiRuntimeInstaller(runtime) }
    val budgets: AnimeJaNaiBudgets by lazy { AnimeJaNaiBudgets(runtime) }

    private val _state = MutableStateFlow<AnimeJaNaiPreparationState>(AnimeJaNaiPreparationState.Idle)
    val state: StateFlow<AnimeJaNaiPreparationState> = _state.asStateFlow()

    private val running = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    private val activePlaybacks = AtomicInteger(0)

    val isPreparing: Boolean get() = running.get()

    /**
     * A playing stream waiting for its engine. It is built during playback, ahead of any other work,
     * and settled exactly once: [finished] with a null [failure] means the engine is ready.
     */
    internal class LiveRequest(val key: EngineKey, val source: PreparationSource) {
        @Volatile var finished = false
            private set
        @Volatile var failure: String? = null
            private set

        fun finish(reason: String?) {
            failure = reason
            finished = true
        }
    }

    /** The live request to build next; withdrawn when its stream ends. */
    private val live = AtomicReference<LiveRequest?>(null)
    val hasActivePlayback: Boolean get() = activePlaybacks.get() > 0

    internal fun onPlaybackStarted() {
        activePlaybacks.incrementAndGet()
    }

    internal fun onPlaybackEnded() {
        if (activePlaybacks.updateAndGet { (it - 1).coerceAtLeast(0) } == 0) {
            // Let the closed player release the GPU, then continue the automatic queue.
            scope.launch {
                delay(PLAYBACK_RELEASE_DELAY_MILLIS)
                if (installAfterPlayback.getAndSet(false) && automaticMode) installOrContinue() else continueAutomatic()
            }
        }
    }

    /**
     * Stream shapes prepared in advance (no playback needed): the common anime release sizes at
     * 23.976 and 29.97 fps, which [EngineKey.of] rounds to 24 and 30. Each is prepared from a bundled
     * hardware-decodable H.264 sample of exactly that size and rate (`playback/animejanai-samples`).
     */
    internal data class AdvanceShape(val width: Int, val height: Int, val fps: Int, val sample: String)

    internal val ADVANCE_SHAPES = listOf(
        AdvanceShape(1920, 1080, 24, "sample-1080p24.mp4"),
        AdvanceShape(1280, 720, 24, "sample-720p24.mp4"),
        AdvanceShape(1920, 1080, 30, "sample-1080p30.mp4"),
        AdvanceShape(1280, 720, 30, "sample-720p30.mp4"),
    )
    private const val SAMPLE_RESOURCE_DIR = "playback/animejanai-samples"
    private const val PLAYBACK_RELEASE_DELAY_MILLIS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val automaticStarted = AtomicBoolean(false)
    /** AnimeJaNai was chosen while a video played and its runtime was missing. */
    private val installAfterPlayback = AtomicBoolean(false)
    /**
     * Builds automatic preparation already started this session (no retry loop after a failure):
     * advance shapes by key, a closed playback's engine by key and source.
     */
    private val attempted = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val automaticMode: Boolean
        get() = choices?.choices?.value?.uses(EnhancementFeature.AnimeJaNai) == true

    private val choices get() = platformEnhancementChoices()

    /**
     * Zero-touch AnimeJaNai (Windows, called once at app start): choosing Auto or On installs the
     * runtime when missing (after the video when one plays), and whenever the runtime is ready and no
     * video plays, the advance shapes and any engine a closed playback needed are prepared one at a
     * time in the background. An installation never changes the user's choice.
     */
    fun startAutomaticPreparation() {
        if (!automaticStarted.compareAndSet(false, true)) return
        scope.launch {
            val chosen = choices?.choices ?: return@launch
            combine(chosen, PlayerSettingsRepository.uiState) { all, settings -> all.uses(EnhancementFeature.AnimeJaNai) to settings.animeJaNaiProfile }
                .distinctUntilChanged()
                .collect { (used, _) ->
                    if (used) installOrContinue()
                }
        }
        scope.launch {
            installer.state.collect { state ->
                if (state is AnimeJaNaiInstallState.Installed) continueAutomatic()
            }
        }
    }

    private fun installOrContinue() {
        when {
            runtime.availability() !is AnimeJaNaiRuntime.Availability.Unavailable -> continueAutomatic()
            installer.isInstalling -> Unit
            hasActivePlayback -> installAfterPlayback.set(true)
            else -> installer.install()?.let { refusal -> log.i { "automatic install not started: $refusal" } }
        }
    }

    /**
     * Starts the next automatic preparation; no-op while one runs. A playing stream's live request
     * comes first and is built during playback; everything else only when no video plays. A build is
     * recorded as attempted only once it actually started, so a refusal is retried later.
     */
    @Synchronized
    internal fun continueAutomatic() {
        if (!automaticStarted.get() || !automaticMode) return
        if (running.get() || installer.isInstalling) return
        if (runtime.availability() is AnimeJaNaiRuntime.Availability.Unavailable) return
        // The user is watching the stream that waits for this one.
        live.get()?.let { request ->
            prepare(request.key, request.source, request)
            return
        }
        if (hasActivePlayback) return
        _pending.value?.let { request ->
            val attempt = "${request.key.storageKey}|${request.source.url}"
            if (attempt !in attempted) {
                if (prepare(request.key, request.source) == null) attempted.add(attempt)
                return
            }
        }
        val slot = PlayerSettingsRepository.uiState.value.animeJaNaiProfile.slot
        for (shape in ADVANCE_SHAPES) {
            val key = EngineKey(slot, shape.width, shape.height, shape.fps)
            if (isPrepared(key) || key.storageKey in attempted) continue
            val source = runCatching { sampleSource(shape) }
                .onFailure { log.w(it) { "sample ${shape.sample} unavailable" } }
                .getOrNull() ?: continue
            // A refusal (a video started meanwhile) leaves the shape for the next continuation.
            if (prepare(key, source) == null) attempted.add(key.storageKey)
            return
        }
    }

    /** Extracts the bundled sample clip for [shape] next to the runtime and returns it as a source. */
    private fun sampleSource(shape: AdvanceShape): PreparationSource {
        val dir = runtime.rootDir.resolve("samples")
        Files.createDirectories(dir)
        val target: Path = dir.resolve(shape.sample)
        val resource = "$SAMPLE_RESOURCE_DIR/${shape.sample}"
        val bytes = requireNotNull(javaClass.classLoader.getResourceAsStream(resource)) { "missing resource $resource" }
            .use { it.readBytes() }
        if (!Files.isRegularFile(target) || Files.size(target) != bytes.size.toLong()) {
            val temp = dir.resolve("${shape.sample}.part")
            Files.write(temp, bytes)
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
        }
        return PreparationSource(target.toAbsolutePath().toString(), emptyList())
    }

    /** Engine a closed playback needed but that is not prepared yet, with the stream to prepare from. */
    data class PendingPreparation(val key: EngineKey, val source: PreparationSource)

    private val _pending = MutableStateFlow<PendingPreparation?>(null)
    val pending: StateFlow<PendingPreparation?> = _pending.asStateFlow()

    /** The profile selection [key] belongs to: [key] followed by its cheaper fallback profiles. */
    internal fun selectionKeys(key: EngineKey): List<EngineKey> =
        AnimeJaNaiProfile.selectionSlots(key.slot).map { key.copy(slot = it) }

    private fun isPrepared(key: EngineKey): Boolean = engineIndex.find(key) != null

    /** Remembers [key] for an automatic build once no video plays, when its engine is missing. */
    internal fun rememberPending(key: EngineKey, source: PreparationSource) {
        if (!isPrepared(key)) _pending.value = PendingPreparation(key, source)
    }

    /** Builds the engine a playing stream needs now (or after the running preparation). */
    internal fun prepareForPlayback(key: EngineKey, source: PreparationSource): LiveRequest {
        val request = LiveRequest(key, source)
        if (isPrepared(key)) {
            request.finish(null)
            return request
        }
        live.getAndSet(request)?.finish("Superseded by another stream")
        scope.launch { continueAutomatic() }
        return request
    }

    /**
     * The stream of [request] ended: it no longer has priority. A build already running finishes.
     * Synchronized with [continueAutomatic], so a withdrawn request is never admitted afterwards.
     */
    @Synchronized
    internal fun withdraw(request: LiveRequest) {
        live.compareAndSet(request, null)
    }

    /**
     * Starts building [key]'s engine from [source]; returns a refusal reason, or null when started.
     * Only the [liveRequest] of a playing stream may build during playback.
     */
    private fun prepare(key: EngineKey, source: PreparationSource, liveRequest: LiveRequest? = null): String? {
        val availability = runtime.availability()
        if (availability is AnimeJaNaiRuntime.Availability.Unavailable) return availability.reason
        if (liveRequest == null && activePlaybacks.get() > 0) return "Engine preparation cannot run during playback"
        if (installer.isInstalling) return "The AnimeJaNai runtime is being installed"
        if (!running.compareAndSet(false, true)) return "Another engine preparation is already running"
        cancelRequested.set(false)
        _state.value = AnimeJaNaiPreparationState.Preparing(key.slot, key.width, key.height, key.fps, 0)
        Thread({
            val failure: String? = try {
                if (isPrepared(key)) null else runPreparation(key, source)
            } catch (error: Throwable) {
                log.w(error) { "preparation crashed key=${key.storageKey}" }
                "Preparation failed: ${error.message ?: error.javaClass.simpleName}"
            } finally {
                running.set(false)
            }
            // A pending engine is settled on success whatever its source; on failure only for this
            // source (recorded as attempted; another source may still build it).
            _pending.update { pending ->
                if (pending != null && pending.key == key && (failure == null || pending.source == source)) null else pending
            }
            // The live waiter learns the outcome; another build of the same engine also satisfies it.
            live.get()?.takeIf { it === liveRequest || (failure == null && it.key == key) }?.let { waiting ->
                live.compareAndSet(waiting, null)
                waiting.finish(failure)
            }
            if (liveRequest != null && !liveRequest.finished) liveRequest.finish(failure)
            _state.value = if (failure == null) {
                AnimeJaNaiPreparationState.Ready(key.slot, key.width, key.height, key.fps)
            } else {
                AnimeJaNaiPreparationState.Failed(key.slot, key.width, key.height, key.fps, failure)
            }
            if (!cancelRequested.get()) scope.launch { continueAutomatic() }
        }, "nuvio-animejanai-prepare").apply {
            isDaemon = true
            start()
        }
        return null
    }

    fun cancel() {
        cancelRequested.set(true)
    }

    /** Returns null on success or the failure reason. */
    private fun runPreparation(key: EngineKey, source: PreparationSource): String? {
        NativePlayerBridge.ensureLoaded()
        val before = runtime.engineFiles()
        val handle = NativePlayerBridge.headlessCreate(preparationOptions(key, source).toTypedArray())
        if (handle == 0L) return "Unable to start the preparation player"
        try {
            if (NativePlayerBridge.headlessCommand(handle, arrayOf("loadfile", source.url)) < 0) {
                return "Unable to open the stream for preparation"
            }
            val startedAt = System.currentTimeMillis()
            while (true) {
                if (cancelRequested.get()) return "Preparation cancelled"
                val elapsed = System.currentTimeMillis() - startedAt
                if (elapsed > TIMEOUT_MILLIS) return "Preparation timed out"
                _state.value = AnimeJaNaiPreparationState.Preparing(
                    key.slot, key.width, key.height, key.fps, (elapsed / 1000).toInt(),
                )
                NativePlayerBridge.headlessCommand(handle, arrayOf("vf-command", AnimeJaNaiRuntime.FILTER_LABEL, "poll", ""))
                val line = NativePlayerBridge.headlessNextLog(handle, POLL_SECONDS)
                when {
                    line.isEmpty() -> continue
                    line.startsWith("event:") -> return "Preparation player stopped unexpectedly ($line)"
                }
                val status = AjnStreamStatus.parse(line) ?: continue
                if (status.isBuilding) continue
                if (!status.isActive) return "Engine preparation ended with '${status.state}'"
                if (status.inWidth != key.width || status.inHeight != key.height) {
                    return "Stream decoded at ${status.inWidth}x${status.inHeight}, expected ${key.width}x${key.height}"
                }
                val after = runtime.engineFiles()
                val created = after.values.filter { before[it.name] != it }
                // Engine already existed (nothing new written): bind to the current engine set so a
                // later deletion invalidates the entry and forces re-preparation.
                val recorded = created.ifEmpty { after.values.toList() }
                if (recorded.isEmpty()) return "Preparation reported ready but no engine file was found"
                engineIndex.record(key, recorded)
                log.i { "prepared key=${key.storageKey} files=${recorded.map(EngineFile::name)}" }
                return null
            }
        } finally {
            NativePlayerBridge.headlessDestroy(handle)
        }
    }

    internal fun preparationOptions(key: EngineKey, source: PreparationSource): List<String> =
        headlessOptions(source) + "vf=${runtime.filter(key.slot, "prepare")}"

    private fun headlessOptions(source: PreparationSource): List<String> = buildList {
        add("vo=null")
        add("ao=null")
        add("hwdec=nvdec")
        add("nuvio-dll-dir=${runtime.inferenceDir}")
        add("nuvio-log-filter=${AnimeJaNaiRuntime.LOG_TOKEN}")
        add("nuvio-log-level=info")
        if (source.headerLines.isNotEmpty()) add("http-header-fields=${escapeHeaderList(source.headerLines)}")
    }

    /** mpv string-list syntax, as the player bridge builds it: ',' separated, '\' and ',' escaped. */
    internal fun escapeHeaderList(lines: List<String>): String =
        lines.joinToString(",") { line -> line.replace("\\", "\\\\").replace(",", "\\,") }
}
