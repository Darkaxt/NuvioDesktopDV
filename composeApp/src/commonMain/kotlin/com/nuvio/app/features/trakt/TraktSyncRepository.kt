package com.nuvio.app.features.trakt

import co.touchlab.kermit.Logger
import com.nuvio.app.core.sync.AccountWrites
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tracking.TrackingProfileStore
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.tracking.TrackingRefreshGate
import com.nuvio.app.features.tracking.TrackingRefreshIntent
import kotlinx.coroutines.CancellationException
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal object TraktSyncRepository : TrackingProfileStore {
    override val providerId: TrackingProviderId = TrackingProviderId.TRAKT

    private val log = Logger.withTag("TraktSync")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val snapshotMutex = Mutex()
    private val refreshGate = TrackingRefreshGate()
    internal var engine = TraktSyncEngine(TraktApiSyncRemote(), TraktPlatformClock::nowEpochMs)
    internal var isAuthenticated: () -> Boolean = {
        TraktAuthRepository.ensureLoaded()
        TraktAuthRepository.isAuthenticated.value
    }
    internal var currentLogin: () -> TraktLogin? = { TraktAuthRepository.currentLogin() }
    internal var storage: TraktSyncPayloadStore = PlatformTraktSyncPayloadStore
    internal var activeProfileId: () -> Int = { ProfileRepository.activeProfileId }
    internal var now: () -> Long = TraktPlatformClock::nowEpochMs

    private val _state = MutableStateFlow(TraktSyncState())
    private val _projection = MutableStateFlow(TraktSnapshotProjection.Empty)
    val state: StateFlow<TraktSyncState> = _state.asStateFlow()
    val projection: StateFlow<TraktSnapshotProjection> = _projection.asStateFlow()

    private var hasLoaded = false
    private val loadLock = SynchronizedObject()
    private var loadJob: Job? = null
    private var profileGeneration = 0L

    init {
        TrackingProviderRegistry.registerProfileStore(this)
        scope.launch {
            while (true) {
                delay(TRAKT_AUTOMATIC_REFRESH_INTERVAL_MS)
                try {
                    refresh(TrackingRefreshIntent.AUTOMATIC)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    log.w { "Periodic Trakt sync failed: ${error.message}" }
                }
            }
        }
    }

    fun ensureLoaded() {
        synchronized(loadLock) {
            if (hasLoaded) return
            hasLoaded = true
            val generation = profileGeneration
            val profileId = activeProfileId()
            loadJob = scope.launch { load(profileId, generation) }
        }
    }

    internal suspend fun awaitLoaded() {
        ensureLoaded()
        synchronized(loadLock) { loadJob }?.join()
    }

    private suspend fun load(profileId: Int, generation: Long) {
        val persisted = storage.load(profileId)
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let { payload ->
                runCatching { json.decodeFromString<TraktSyncSnapshot>(payload) }
                    .onFailure { error -> log.w { "Failed to parse Trakt sync snapshot: ${error.message}" } }
                    .getOrNull()
            }
        val playback = persisted?.let { stored ->
            storage.loadPlayback(profileId)
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.let { payload ->
                    runCatching { json.decodeFromString<TraktStoredPlayback>(payload) }
                        .onFailure { error -> log.w { "Failed to parse Trakt playback: ${error.message}" } }
                        .getOrNull()
                }
                ?.takeIf { it.storageRevision == stored.storageRevision }
        }
        val snapshot = playback?.let { stored ->
            persisted?.copy(
                playback = stored.playback,
                activities = stored.activities,
                lastSyncedAtEpochMs = stored.lastSyncedAtEpochMs,
                lastCheckedAtEpochMs = stored.lastCheckedAtEpochMs,
            )
        } ?: persisted ?: TraktSyncSnapshot()
        val projection = TraktSnapshotProjection.create(snapshot)
        snapshotMutex.withLock {
            ifCurrent(profileId, generation) {
                _projection.value = projection
                _state.value = TraktSyncState(snapshot = snapshot, hasLoaded = true)
            }
        }
    }

    fun refreshAsync(intent: TrackingRefreshIntent) {
        scope.launch { refresh(intent) }
    }

    suspend fun refresh(intent: TrackingRefreshIntent) {
        awaitLoaded()
        val generation = profileGeneration
        val profileId = activeProfileId()
        var login: TraktLogin? = null
        refreshGate.runIfNeeded(
            profileGeneration = generation,
            shouldRun = {
                if (!isCurrent(profileId, generation) || !isAuthenticated()) return@runIfNeeded false
                login = currentLogin()?.takeIf { it.profileId == profileId } ?: return@runIfNeeded false
                val current = _state.value
                shouldRunTraktRefresh(
                    intent = intent,
                    lastCheckedAtEpochMs = current.snapshot.lastCheckedAtEpochMs,
                    nowEpochMs = now(),
                    failedAtEpochMs = current.failedAtEpochMs,
                )
            },
        ) {
            login?.let { refreshSnapshot(profileId, generation, it) }
        }
    }

    /** Drops what is stored for [profileId], and what is shown when it is the active one. */
    fun clearProfile(profileId: Int) {
        synchronized(loadLock) {
            storage.save(profileId, "")
            if (profileId != activeProfileId()) return
            profileGeneration += 1L
            hasLoaded = true
            _projection.value = TraktSnapshotProjection.Empty
            _state.value = TraktSyncState(hasLoaded = true)
        }
    }

    /** The profile and account a change belongs to, taken before the first wait. */
    internal data class Session(val profileId: Int, val generation: Long)

    internal fun session() = Session(activeProfileId(), profileGeneration)

    internal fun isCurrent(session: Session): Boolean = isCurrent(session.profileId, session.generation)

    internal suspend fun commit(receipt: TraktMutationReceipt, session: Session) {
        awaitLoaded()
        val (profileId, generation) = session
        snapshotMutex.withLock {
            if (!isCurrent(profileId, generation)) return@withLock
            val current = _state.value
            val snapshot = current.snapshot.applyReceipt(receipt)
            if (snapshot == current.snapshot) return@withLock
            val projection = projectionFor(current.snapshot, snapshot)
            store(profileId, generation, current.snapshot, snapshot) { stored ->
                _projection.value = projection
                _state.value = current.copy(snapshot = stored)
            }
        }
    }

    /** Every request of the sync is made as [login]; once that one is replaced, the rest are not sent. */
    private suspend fun refreshSnapshot(profileId: Int, generation: Long, login: TraktLogin) = snapshotMutex.withLock {
        if (!isCurrent(profileId, generation)) return@withLock
        val previous = _state.value
        ifCurrent(profileId, generation) { _state.value = previous.copy(isLoading = true) }
        val result = try {
            withContext(login) { engine.synchronize(previous.snapshot) }
        } catch (error: CancellationException) {
            ifCurrent(profileId, generation) { _state.value = previous }
            throw error
        } catch (error: Throwable) {
            log.w { "Trakt sync failed: ${error.message}" }
            ifCurrent(profileId, generation) {
                _state.value = previous.copy(
                    isLoading = false,
                    hasLoaded = true,
                    errorMessage = error.message ?: "Unable to sync Trakt",
                    failedAtEpochMs = now(),
                )
            }
            return@withLock
        }
        if (!isCurrent(profileId, generation)) return@withLock
        val projection = projectionFor(previous.snapshot, result)
        store(profileId, generation, previous.snapshot, result) { stored ->
            _projection.value = projection
            _state.value = TraktSyncState(snapshot = stored, hasLoaded = true)
        }
    }

    private suspend fun projectionFor(previous: TraktSyncSnapshot, next: TraktSyncSnapshot): TraktSnapshotProjection =
        when {
            !next.hasSameListsAs(previous) -> buildProjection(next)
            next.playback === previous.playback -> _projection.value
            else -> withContext(Dispatchers.Default) { _projection.value.withUpdatedPlayback(next) }
        }

    @OptIn(ExperimentalUuidApi::class)
    private suspend fun store(
        profileId: Int,
        generation: Long,
        previous: TraktSyncSnapshot,
        next: TraktSyncSnapshot,
        publish: (TraktSyncSnapshot) -> Unit,
    ) {
        if (!next.hasSameListsAs(previous)) {
            val stored = next.copy(storageRevision = Uuid.random().toString())
            val payload = encode(stored)
            ifCurrent(profileId, generation) {
                storage.save(profileId, payload)
                publish(stored)
            }
            return
        }
        val stored = next.copy(storageRevision = previous.storageRevision)
        if (stored.playback == previous.playback && stored.activities == previous.activities) {
            ifCurrent(profileId, generation) { publish(stored) }
            return
        }
        val payload = withContext(Dispatchers.Default) {
            json.encodeToString(
                TraktStoredPlayback(
                    storageRevision = stored.storageRevision,
                    playback = stored.playback,
                    activities = stored.activities,
                    lastSyncedAtEpochMs = stored.lastSyncedAtEpochMs,
                    lastCheckedAtEpochMs = stored.lastCheckedAtEpochMs,
                ),
            )
        }
        ifCurrent(profileId, generation) {
            storage.savePlayback(profileId, payload)
            publish(stored)
        }
    }

    private fun TraktSyncSnapshot.hasSameListsAs(previous: TraktSyncSnapshot): Boolean =
        previous.isInitialized &&
            isInitialized &&
            schemaVersion == previous.schemaVersion &&
            watchedMovies === previous.watchedMovies &&
            watchedShows === previous.watchedShows &&
            droppedShows === previous.droppedShows &&
            ratings === previous.ratings

    private fun isCurrent(profileId: Int, generation: Long): Boolean =
        profileId == activeProfileId() && generation == profileGeneration

    /** Under the lock of a switch and of a deletion, so nothing late brings back a deleted profile's data. */
    private inline fun ifCurrent(profileId: Int, generation: Long, crossinline block: () -> Unit) {
        AccountWrites.write { synchronized(loadLock) { if (isCurrent(profileId, generation)) block() } }
    }

    private suspend fun buildProjection(snapshot: TraktSyncSnapshot): TraktSnapshotProjection =
        withContext(Dispatchers.Default) { TraktSnapshotProjection.create(snapshot) }

    private suspend fun encode(snapshot: TraktSyncSnapshot): String =
        withContext(Dispatchers.Default) { json.encodeToString(snapshot) }

    override fun onProfileChanged() {
        synchronized(loadLock) {
            profileGeneration += 1L
            hasLoaded = false
            _projection.value = TraktSnapshotProjection.Empty
            _state.value = TraktSyncState()
        }
        ensureLoaded()
    }

    override fun clearLocalState() {
        synchronized(loadLock) {
            profileGeneration += 1L
            hasLoaded = false
            _projection.value = TraktSnapshotProjection.Empty
            _state.value = TraktSyncState()
            storage.save(activeProfileId(), "")
        }
    }

    override fun removeStoredProfile(profileId: Int) {
        synchronized(loadLock) { TraktSyncStorage.removeProfile(profileId) }
    }
}

internal interface TraktSyncPayloadStore {
    fun load(profileId: Int): String?
    fun save(profileId: Int, payload: String)
    fun loadPlayback(profileId: Int): String?
    fun savePlayback(profileId: Int, payload: String)
}

private object PlatformTraktSyncPayloadStore : TraktSyncPayloadStore {
    override fun load(profileId: Int): String? = TraktSyncStorage.loadPayload(profileId)

    override fun save(profileId: Int, payload: String) {
        TraktSyncStorage.savePayload(profileId, payload)
    }

    override fun loadPlayback(profileId: Int): String? = TraktSyncStorage.loadPlayback(profileId)

    override fun savePlayback(profileId: Int, payload: String) {
        TraktSyncStorage.savePlayback(profileId, payload)
    }
}

@Serializable
private data class TraktStoredPlayback(
    val storageRevision: String? = null,
    val playback: List<TraktSyncPlayback> = emptyList(),
    val activities: TraktSyncActivities? = null,
    val lastSyncedAtEpochMs: Long? = null,
    val lastCheckedAtEpochMs: Long? = null,
)
