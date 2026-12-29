package com.nuvio.app.features.trakt

import co.touchlab.kermit.Logger
import com.nuvio.app.core.sync.AccountWrites
import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tracking.TrackingProfileStore
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.tracking.TrackingRefreshIntent
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val BASE_URL = "https://api.trakt.tv"
private const val WATCHLIST_KEY = "trakt:watchlist"
private const val PERSONAL_LIST_PREFIX = "trakt:list:"
private const val LIST_FETCH_CONCURRENCY = 3
private const val TRAKT_PAGE_LIMIT = 1_000
private const val SNAPSHOT_CACHE_TTL_MS = 60_000L
private const val LIST_TABS_CACHE_TTL_MS = 60_000L
private const val FORCE_REFRESH_DEDUP_MS = 10_000L
private const val MAX_VISIBLE_ERROR_MESSAGE_LENGTH = 240
private const val STORAGE_VERSION = 1

data class TraktLibraryUiState(
    val listTabs: List<TraktListTab> = emptyList(),
    val entriesByList: Map<String, List<LibraryItem>> = emptyMap(),
    val allItems: List<LibraryItem> = emptyList(),
    val membershipByContent: Map<String, Set<String>> = emptyMap(),
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val errorMessage: String? = null,
)

object TraktLibraryRepository {
    private val log = Logger.withTag("TraktLibrary")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _uiState = MutableStateFlow(TraktLibraryUiState())
    val uiState: StateFlow<TraktLibraryUiState> = _uiState.asStateFlow()

    private var hasLoaded = false
    private val refreshMutex = Mutex()
    private val membershipMutex = Mutex()
    /** The UI shows what it holds: what Trakt has confirmed, with the changes on their way. */
    private val ledger = TraktLibraryLedger()
    private var storedRevision = 0L
    internal var refreshJob: Job? = null
        private set
    private var lastRefreshAtMs: Long = 0L
    private var lastListTabsRefreshAtMs: Long = 0L
    private val storageLock = SynchronizedObject()
    @Volatile
    private var profileGeneration = 0L
    @Volatile
    private var storedContent: Pair<List<TraktListTab>, Map<String, List<LibraryItem>>>? = null
    internal var storage: TraktLibraryPayloadStore = PlatformTraktLibraryPayloadStore
    internal var http = TraktWriteHttp { method, url, headers, body ->
        httpRequestRaw(method = method, url = url, headers = headers, body = body, followRedirects = true)
    }
    internal var headers: suspend () -> Map<String, String>? = { TraktAuthRepository.authorizedHeaders() }

    init {
        TrackingProviderRegistry.registerProfileStore(TraktLibraryProfileStore)
        scope.launch {
            var lastMarker: Pair<Int, String>? = null
            TraktSyncRepository.state
                .map { state -> state.snapshot.activities?.let { "${it.watchlistUpdatedAt}|${it.listsUpdatedAt}" } }
                .distinctUntilChanged()
                .collect { marker ->
                    if (marker == null) return@collect
                    val profileId = ProfileRepository.activeProfileId
                    val previous = lastMarker
                    lastMarker = profileId to marker
                    if (previous != null && previous.first == profileId && previous.second != marker) {
                        refresh(force = true)
                    }
                }
        }
    }

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        loadSnapshotFromDisk()
    }

    fun preloadListTabsAsync() {
        if (!TraktAuthRepository.isAuthenticated.value) return
        if (_uiState.value.listTabs.isNotEmpty()) return
        scope.launch {
            runCatching { preloadListTabs() }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    log.w { "Failed to preload Trakt list tabs: ${error.message}" }
                }
        }
    }

    fun onProfileChanged() {
        resetMemory()
        ensureLoaded()
    }

    fun clearLocalState() {
        resetMemory(clearStorage = true)
    }

    /** Drops what is stored for [profileId], and what is shown when it is the active one. */
    fun clearProfile(profileId: Int) {
        synchronized(storageLock) {
            storage.remove(profileId)
            if (profileId == ProfileRepository.activeProfileId) resetMemory(loaded = true)
        }
    }

    private fun resetMemory(clearStorage: Boolean = false, loaded: Boolean = false) {
        synchronized(storageLock) {
            profileGeneration += 1L
            // The next profile's refresh must not join this one's.
            refreshJob?.cancel()
            refreshJob = null
            ledger.reset()
            storedContent = null
            if (clearStorage) storage.save("")
            hasLoaded = loaded
            lastRefreshAtMs = 0L
            lastListTabsRefreshAtMs = 0L
            _uiState.value = TraktLibraryUiState()
        }
    }

    private fun isCurrent(profileId: Int, generation: Long): Boolean =
        profileId == ProfileRepository.activeProfileId && generation == profileGeneration

    fun currentListTabs(): List<TraktListTab> = _uiState.value.listTabs

    fun isInAnyList(itemId: String, itemType: String): Boolean {
        val key = traktLibraryContentKey(itemId, itemType)
        return _uiState.value.membershipByContent[key].orEmpty().isNotEmpty()
    }

    suspend fun refreshNow() {
        refresh(force = true)
    }

    suspend fun ensureFresh() {
        refresh(force = false)
    }

    private suspend fun preloadListTabs() {
        val profileId = ProfileRepository.activeProfileId
        val generation = profileGeneration
        ensureLoaded()
        refreshMutex.withLock {
            if (!isCurrent(profileId, generation) || _uiState.value.listTabs.isNotEmpty()) return

            val headers = headers() ?: return
            if (!isCurrent(profileId, generation)) return
            val tabs = fetchListTabs(headers)
            synchronized(storageLock) {
                if (!isCurrent(profileId, generation) || _uiState.value.listTabs.isNotEmpty()) return
                ledger.setTabs(tabs)
                _uiState.value = _uiState.value.copy(
                    listTabs = tabs,
                    errorMessage = null,
                )
                lastListTabsRefreshAtMs = TraktPlatformClock.nowEpochMs()
            }
        }
    }

    private suspend fun refresh(force: Boolean) {
        ensureLoaded()
        val job = synchronized(storageLock) {
            val runningRefresh = refreshJob?.takeIf(Job::isActive)
            if (runningRefresh != null) {
                // Automatic callers must not queue behind an already running request: while the
                // network is unavailable the request can stay suspended and every queued waiter
                // would be retained, eventually exhausting the heap.
                if (!force) return
                runningRefresh
            } else {
                scope.launch { refreshOnce(force) }.also { refreshJob = it }
            }
        }
        job.join()
    }

    private suspend fun refreshOnce(force: Boolean) {
        val profileId = ProfileRepository.activeProfileId
        val generation = profileGeneration
        refreshMutex.withLock {
            if (!isCurrent(profileId, generation)) return
            val now = TraktPlatformClock.nowEpochMs()
            val current = _uiState.value
            val cacheWindowMs = if (force) FORCE_REFRESH_DEDUP_MS else SNAPSHOT_CACHE_TTL_MS
            if (
                current.hasLoaded &&
                current.errorMessage == null &&
                now - lastRefreshAtMs <= cacheWindowMs
            ) {
                return
            }

            val headers = headers()
            if (!isCurrent(profileId, generation)) return
            if (headers == null) {
                synchronized(storageLock) {
                    if (!isCurrent(profileId, generation)) return
                    ledger.reset()
                    _uiState.value = TraktLibraryUiState()
                    lastRefreshAtMs = 0L
                    lastListTabsRefreshAtMs = 0L
                }
                return
            }

            synchronized(storageLock) {
                if (!isCurrent(profileId, generation)) return
                _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            }

            val result = runCatching { fetchAndPublish(profileId, generation, headers, now) }
            result.exceptionOrNull()?.let { error ->
                if (error is CancellationException) throw error
                log.w(error) { "Failed to refresh Trakt library" }
                val message = traktLibraryLoadErrorMessage(error)
                synchronized(storageLock) {
                    if (!isCurrent(profileId, generation)) return
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        hasLoaded = true,
                        errorMessage = message,
                    )
                }
                return
            }

            if (result.getOrThrow()) persistSnapshot(profileId, generation)
        }
    }

    /** Fetches again when a list change was made meanwhile: the answer may not have it. False after a profile switch. */
    private suspend fun fetchAndPublish(
        profileId: Int,
        generation: Long,
        headers: Map<String, String>,
        startedAtMs: Long,
    ): Boolean {
        while (true) {
            ledger.pendingCount.first { it == 0 }
            val (version, previous) = synchronized(storageLock) {
                if (!isCurrent(profileId, generation)) return false
                ledger.changeVersion to ledger.confirmed
            }
            val useCachedTabs = startedAtMs - lastListTabsRefreshAtMs <= LIST_TABS_CACHE_TTL_MS
            val fetched = runCatching { fetchSnapshot(headers, previous, useCachedTabs) { partialState, fetchedLists ->
                synchronized(storageLock) {
                    if (isCurrent(profileId, generation) && ledger.isUnchangedSince(version)) {
                        ledger.setLists(partialState, fetchedLists)
                        showLedger(isLoading = true, hasLoaded = true, errorMessage = null)
                    }
                }
            } }
            (fetched.exceptionOrNull() as? CancellationException)?.let { throw it }
            synchronized(storageLock) {
                if (!isCurrent(profileId, generation)) return false
                if (ledger.isUnchangedSince(version)) {
                    ledger.setAllLists(fetched.getOrThrow())
                    showLedger(isLoading = false, hasLoaded = true, errorMessage = null)
                    lastRefreshAtMs = startedAtMs
                    if (!useCachedTabs || previous.listTabs.isEmpty()) lastListTabsRefreshAtMs = startedAtMs
                    return true
                }
            }
        }
    }

    suspend fun getMembershipSnapshot(item: LibraryItem): TraktMembershipSnapshot {
        ensureLoaded()
        if (TraktAuthRepository.isAuthenticated.value) {
            ensureFresh()
        }
        val itemMembership = _uiState.value.membershipByContent[traktLibraryContentKey(item.id, item.type)].orEmpty()
        val map = _uiState.value.listTabs.associate { tab ->
            tab.key to itemMembership.contains(tab.key)
        }
        return TraktMembershipSnapshot(listMembership = map)
    }

    /** [profileId] is the profile the user made the change in. After a switch it is not sent. */
    suspend fun applyMembershipChanges(
        item: LibraryItem,
        changes: TraktMembershipChanges,
        profileId: Int = ProfileRepository.activeProfileId,
    ) {
        val generation = profileGeneration
        if (!isCurrent(profileId, generation)) return
        ensureLoaded()
        val headers = headers() ?: return
        if (!isCurrent(profileId, generation)) return

        getMembershipSnapshot(item)
        val savedAt = item.savedAtEpochMs.takeIf { it > 0L } ?: TraktPlatformClock.nowEpochMs()
        val change = MembershipChange(item.copy(savedAtEpochMs = savedAt), changes.desiredMembership)
        synchronized(storageLock) {
            if (!isCurrent(profileId, generation)) return
            ledger.begin(change)
            showLedger()
        }

        try {
            // One change at a time: what the one before it left decides what this one still has to send.
            membershipMutex.withLock {
                for ((key, after) in change.desired) {
                    val isConfirmed = synchronized(storageLock) {
                        if (!isCurrent(profileId, generation)) return
                        ledger.isConfirmed(change.item, key, after)
                    }
                    if (isConfirmed) continue
                    sendMembershipChange(headers, item, key, after)
                    synchronized(storageLock) {
                        if (!isCurrent(profileId, generation)) return
                        ledger.confirm(change.item, key, after)
                    }
                }
            }
        } catch (error: Throwable) {
            // The failed request may still have reached Trakt.
            if (isCurrent(profileId, generation)) TraktSyncRepository.refreshAsync(TrackingRefreshIntent.INVALIDATED)
            throw error
        } finally {
            synchronized(storageLock) {
                if (isCurrent(profileId, generation)) {
                    ledger.settle(change)
                    showLedger()
                }
            }
            persistSnapshot(profileId, generation)
        }
    }

    /** Call it under the lock. */
    private fun showLedger(
        isLoading: Boolean = _uiState.value.isLoading,
        hasLoaded: Boolean = _uiState.value.hasLoaded,
        errorMessage: String? = _uiState.value.errorMessage,
    ) {
        _uiState.value = ledger.shown().copy(isLoading = isLoading, hasLoaded = hasLoaded, errorMessage = errorMessage)
    }

    private suspend fun sendMembershipChange(headers: Map<String, String>, item: LibraryItem, key: String, add: Boolean) {
        if (key == WATCHLIST_KEY) {
            if (add) addToWatchlist(headers, item) else removeFromWatchlist(headers, item)
            return
        }
        val listId = key.removePrefix(PERSONAL_LIST_PREFIX)
        if (listId == key || listId.isBlank()) return
        if (add) addToPersonalList(headers, listId, item) else removeFromPersonalList(headers, listId, item)
    }

    private suspend fun fetchSnapshot(
        headers: Map<String, String>,
        previous: TraktLibraryUiState,
        useCachedTabs: Boolean,
        onPartialState: (TraktLibraryUiState, Set<String>) -> Unit,
    ): TraktLibraryUiState = withContext(Dispatchers.Default) {
        val allTabs = if (useCachedTabs && previous.listTabs.isNotEmpty()) previous.listTabs else fetchListTabs(headers)

        val entriesByList = fetchEntriesByList(
            headers = headers,
            allTabs = allTabs,
            previousEntries = previous.entriesByList,
            onProgress = { partialEntriesByList, fetchedLists ->
                onPartialState(traktLibraryUiState(allTabs, partialEntriesByList), fetchedLists)
            },
        )

        traktLibraryUiState(
            listTabs = allTabs,
            entriesByList = entriesByList,
        )
    }

    private fun loadSnapshotFromDisk() {
        val profileId = ProfileRepository.activeProfileId
        val generation = profileGeneration
        val payload = storage.load().orEmpty().trim()
        if (payload.isBlank()) return

        val cached = runCatching {
            json.decodeFromString<StoredTraktLibraryPayload>(payload)
        }.onFailure {
            log.w { "Failed to parse cached Trakt library payload: ${it.message}" }
        }.getOrNull()?.takeIf { it.version == STORAGE_VERSION } ?: return

        val watchlistTitle = runCatching { localizedString(Res.string.trakt_watchlist) }.getOrNull()
        val state = traktLibraryUiState(
            listTabs = cached.listTabs.map { tab ->
                if (tab.key == WATCHLIST_KEY && watchlistTitle != null) tab.copy(title = watchlistTitle) else tab
            },
            entriesByList = cached.entriesByList,
        )
        synchronized(storageLock) {
            if (!isCurrent(profileId, generation)) return
            ledger.setAllLists(state)
            storedContent = cached.listTabs to cached.entriesByList
            storedRevision = ledger.revision
            showLedger(isLoading = false, hasLoaded = true, errorMessage = null)
        }
    }

    /** Stores what Trakt has confirmed, once every list is known. */
    private fun persistSnapshot(profileId: Int, generation: Long) {
        val (content, revision) = synchronized(storageLock) {
            if (!isCurrent(profileId, generation) || !ledger.isComplete) return
            (ledger.confirmed.listTabs to ledger.confirmed.entriesByList) to ledger.revision
        }
        val payload = json.encodeToString(
            StoredTraktLibraryPayload(
                version = STORAGE_VERSION,
                listTabs = content.first,
                entriesByList = content.second,
            ),
        )
        synchronized(storageLock) {
            // Another save may have stored a newer state while this one was encoded.
            if (!isCurrent(profileId, generation) || revision < storedRevision) return
            storedRevision = revision
            if (storedContent == content) return
            AccountWrites.write { storage.save(payload) } ?: return
            storedContent = content
        }
    }

    private suspend fun traktLibraryLoadErrorMessage(error: Throwable): String {
        val fallback = getString(Res.string.trakt_library_load_failed)
        val detail = error.userVisibleMessage()
        return when {
            detail.isBlank() -> fallback
            detail.equals(fallback, ignoreCase = true) -> fallback
            else -> detail
        }
    }

    private fun Throwable.userVisibleMessage(): String {
        val raw = message?.trim()?.takeIf { it.isNotBlank() }
            ?: toString().trim()
        val firstLine = raw.lines().firstOrNull()?.trim().orEmpty()
        return if (firstLine.length <= MAX_VISIBLE_ERROR_MESSAGE_LENGTH) {
            firstLine
        } else {
            firstLine.take(MAX_VISIBLE_ERROR_MESSAGE_LENGTH).trimEnd() + "..."
        }
    }

    private suspend fun fetchListTabs(headers: Map<String, String>): List<TraktListTab> {
        val watchlistTabs = listOf(
            TraktListTab(
                key = WATCHLIST_KEY,
                title = getString(Res.string.trakt_watchlist),
                type = TraktListType.WATCHLIST,
                sortBy = "rank",
                sortHow = "asc",
            ),
        )
        return watchlistTabs + fetchPersonalLists(headers)
    }

    private suspend fun fetchEntriesByList(
        headers: Map<String, String>,
        allTabs: List<TraktListTab>,
        previousEntries: Map<String, List<LibraryItem>>,
        onProgress: (Map<String, List<LibraryItem>>, Set<String>) -> Unit,
    ): Map<String, List<LibraryItem>> = coroutineScope {
        val entriesByList = linkedMapOf<String, List<LibraryItem>>()
        allTabs.forEach { tab ->
            entriesByList[tab.key] = previousEntries[tab.key].orEmpty()
        }
        val listSemaphore = Semaphore(LIST_FETCH_CONCURRENCY)
        val personalTabs = allTabs.filter { it.type == TraktListType.PERSONAL }

        val watchlistDeferred = async {
            listSemaphore.withPermit {
                fetchWatchlistItems(headers)
            }
        }
        val personalEntries = personalTabs.associate { tab ->
            tab.key to async {
                val listId = tab.traktListId?.toString() ?: tab.slug.orEmpty()
                if (listId.isBlank()) {
                    emptyList()
                } else {
                    listSemaphore.withPermit {
                        fetchPersonalListItems(headers, tab)
                    }
                }
            }
        }

        entriesByList[WATCHLIST_KEY] = watchlistDeferred.await()
        val fetchedLists = mutableSetOf(WATCHLIST_KEY)
        onProgress(entriesByList.toMap(), fetchedLists.toSet())

        val pendingEntries = personalEntries.toMutableMap()
        while (pendingEntries.isNotEmpty()) {
            val (listKey, listItems) = select<Pair<String, List<LibraryItem>>> {
                pendingEntries.forEach { (key, deferred) ->
                    deferred.onAwait { key to it }
                }
            }
            entriesByList[listKey] = listItems
            pendingEntries.remove(listKey)
            fetchedLists += listKey
            onProgress(entriesByList.toMap(), fetchedLists.toSet())
        }

        entriesByList.toMap()
    }

    private suspend fun fetchPersonalLists(headers: Map<String, String>): List<TraktListTab> {
        val payload = getJson(headers = headers, url = "$BASE_URL/users/me/lists")
        val lists = json.decodeFromString<List<TraktListSummaryDto>>(payload)
        return lists
            .filter { it.type.equals("personal", ignoreCase = true) }
            .mapNotNull { list ->
                val traktId = list.ids?.trakt
                val listIdPath = traktId?.toString() ?: list.ids?.slug ?: return@mapNotNull null
                val fallbackTitle = traktId?.let { getString(Res.string.trakt_list_fallback_title, it) }
                    ?: "List $listIdPath"
                TraktListTab(
                    key = "$PERSONAL_LIST_PREFIX$listIdPath",
                    title = list.name?.ifBlank { null } ?: fallbackTitle,
                    type = TraktListType.PERSONAL,
                    traktListId = traktId,
                    slug = list.ids?.slug,
                    description = list.description,
                    privacy = TraktListPrivacy.fromApi(list.privacy),
                    sortBy = list.sortBy,
                    sortHow = list.sortHow,
                )
            }
    }

    private suspend fun fetchWatchlistItems(headers: Map<String, String>): List<LibraryItem> {
        val (movieItems, showItems) = coroutineScope {
            val moviesDeferred = async {
                fetchPagedListItems(
                    headers = headers,
                    urlForPage = { page ->
                        "$BASE_URL/users/me/watchlist/movies/rank?extended=full,images&page=$page&limit=$TRAKT_PAGE_LIMIT"
                    },
                )
            }
            val showsDeferred = async {
                fetchPagedListItems(
                    headers = headers,
                    urlForPage = { page ->
                        "$BASE_URL/users/me/watchlist/shows/rank?extended=full,images&page=$page&limit=$TRAKT_PAGE_LIMIT"
                    },
                )
            }
            moviesDeferred.await() to showsDeferred.await()
        }
        return (movieItems + showItems)
            .mapNotNull(::mapToLibraryItem)
            .sortedByDescending { it.savedAtEpochMs }
    }

    private suspend fun fetchPersonalListItems(
        headers: Map<String, String>,
        tab: TraktListTab,
    ): List<LibraryItem> {
        val listId = tab.traktListId?.toString() ?: tab.slug.orEmpty()
        if (listId.isBlank()) return emptyList()

        val sortQuery = buildSortQuery(tab.sortBy, tab.sortHow)
        val (movieItems, showItems) = coroutineScope {
            val moviesDeferred = async {
                fetchPagedListItems(
                    headers = headers,
                    urlForPage = { page ->
                        "$BASE_URL/users/me/lists/$listId/items/movie?extended=full,images&page=$page&limit=$TRAKT_PAGE_LIMIT$sortQuery"
                    },
                )
            }
            val showsDeferred = async {
                fetchPagedListItems(
                    headers = headers,
                    urlForPage = { page ->
                        "$BASE_URL/users/me/lists/$listId/items/show?extended=full,images&page=$page&limit=$TRAKT_PAGE_LIMIT$sortQuery"
                    },
                )
            }
            moviesDeferred.await() to showsDeferred.await()
        }

        return (movieItems + showItems)
            .mapNotNull(::mapToLibraryItem)
            .sortedWith(
                compareBy<LibraryItem> { it.traktRank ?: Int.MAX_VALUE }
                    .thenByDescending { it.savedAtEpochMs },
            )
    }

    private suspend fun fetchPagedListItems(
        headers: Map<String, String>,
        urlForPage: (Int) -> String,
    ): List<TraktListItemDto> {
        val items = mutableListOf<TraktListItemDto>()
        var page = 1

        while (true) {
            val response = getJsonResponse(headers = headers, url = urlForPage(page))
            val pageItems = json.decodeFromString<List<TraktListItemDto>>(response.body)
            items.addAll(pageItems)

            val pageCount = response.headerInt("x-pagination-page-count") ?: page
            if (page >= pageCount || pageItems.size < TRAKT_PAGE_LIMIT) break
            page += 1
        }

        return items
    }

    private suspend fun getJson(headers: Map<String, String>, url: String): String =
        getJsonResponse(headers, url).body

    private suspend fun getJsonResponse(
        headers: Map<String, String>,
        url: String,
    ): RawHttpResponse {
        val response = http.send(
            method = "GET",
            url = url,
            headers = mapOf("Accept" to "application/json") + headers,
            body = "",
        )
        if (response.status !in 200..299) {
            throw IllegalStateException(errorMessageForStatus(response.status, localizedString(Res.string.trakt_error_request_failed)))
        }
        if (response.body.isBlank()) {
            throw IllegalStateException(localizedString(Res.string.trakt_error_empty_response))
        }
        return response
    }

    private suspend fun postJson(
        url: String,
        body: String,
        headers: Map<String, String>,
    ): RawHttpResponse {
        val response = http.send(
            method = "POST",
            url = url,
            headers = mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/json",
            ) + headers,
            body = body,
        )
        if (response.status !in 200..299) {
            throw IllegalStateException(errorMessageForStatus(response.status, localizedString(Res.string.trakt_error_request_failed)))
        }
        return response
    }

    private fun RawHttpResponse.headerInt(name: String): Int? =
        headers.entries.firstOrNull { (key, _) -> key.equals(name, ignoreCase = true) }
            ?.value
            ?.substringBefore(',')
            ?.trim()
            ?.toIntOrNull()

    private fun buildSortQuery(sortBy: String?, sortHow: String?): String = buildString {
        sortBy?.takeIf { it.isNotBlank() }?.let { append("&sort_by=").append(it) }
        sortHow?.takeIf { it.isNotBlank() }?.let { append("&sort_how=").append(it) }
    }

    private suspend fun addToWatchlist(headers: Map<String, String>, item: LibraryItem) {
        val body = buildMutationBody(item)
        val response = postJson(
            url = "$BASE_URL/sync/watchlist",
            body = body,
            headers = headers,
        )
        if (!isSuccessfulAddResponse(response.body)) {
            throw IllegalStateException(errorMessageForStatus(response.status, localizedString(Res.string.trakt_error_add_watchlist_failed)))
        }
    }

    private suspend fun removeFromWatchlist(headers: Map<String, String>, item: LibraryItem) {
        val body = buildMutationBody(item)
        val response = postJson(
            url = "$BASE_URL/sync/watchlist/remove",
            body = body,
            headers = headers,
        )
        confirmRemoval(response, item) { fetchWatchlistItems(headers) }
    }

    private suspend fun addToPersonalList(headers: Map<String, String>, listId: String, item: LibraryItem) {
        val body = buildMutationBody(item)
        val response = postJson(
            url = "$BASE_URL/users/me/lists/$listId/items",
            body = body,
            headers = headers,
        )
        if (!isSuccessfulAddResponse(response.body)) {
            throw IllegalStateException(errorMessageForStatus(response.status, localizedString(Res.string.trakt_error_add_list_failed)))
        }
    }

    private suspend fun removeFromPersonalList(headers: Map<String, String>, listId: String, item: LibraryItem) {
        val body = buildMutationBody(item)
        val response = postJson(
            url = "$BASE_URL/users/me/lists/$listId/items/remove",
            body = body,
            headers = headers,
        )
        confirmRemoval(response, item) {
            fetchPersonalListItems(headers, TraktListTab(key = "", title = "", type = TraktListType.PERSONAL, slug = listId))
        }
    }

    private suspend fun buildMutationBody(item: LibraryItem): String {
        val type = normalizeTraktLibraryType(item.type)
        val ids = resolveIds(item)
        if (!ids.hasAnyId()) {
            throw IllegalStateException(localizedString(Res.string.trakt_error_missing_ids))
        }

        val request = if (type == "movie") {
            TraktListItemsMutationRequestDto(
                movies = listOf(
                    TraktListMovieRequestItemDto(
                        title = item.name,
                        year = extractYear(item.releaseInfo),
                        ids = ids,
                    ),
                ),
            )
        } else {
            TraktListItemsMutationRequestDto(
                shows = listOf(
                    TraktListShowRequestItemDto(
                        title = item.name,
                        year = extractYear(item.releaseInfo),
                        ids = ids,
                    ),
                ),
            )
        }
        return json.encodeToString(request)
    }

    private fun resolveIds(item: LibraryItem): TraktIdsDto {
        val parsed = parseTraktContentIds(item.id)

        return TraktIdsDto(
            imdb = item.imdbId ?: parsed.imdb,
            tmdb = item.tmdbId ?: parsed.tmdb,
            trakt = item.traktId ?: parsed.trakt,
        )
    }

    private fun mapToLibraryItem(item: TraktListItemDto): LibraryItem? {
        val movie = item.movie
        val show = item.show
        val type = when (item.type?.lowercase()) {
            "movie" -> "movie"
            "show" -> "series"
            else -> return null
        }
        val media = when (type) {
            "movie" -> movie
            else -> show
        } ?: return null
        val ids = media.ids

        val fallbackId = when {
            ids?.trakt != null -> "trakt:${ids.trakt}"
            item.id != null -> "trakt-item:${item.id}"
            !media.title.isNullOrBlank() -> "${type}:${media.title.lowercase()}:${media.year ?: 0}"
            else -> null
        } ?: return null

        val id = normalizeTraktContentId(
            ids?.toExternalIds(),
            fallback = fallbackId,
        ).takeIf { it.isNotBlank() }
            ?: return null

        val poster = media.images.traktBestPosterUrl()
        val banner = media.images.traktBestBackdropUrl()
        val logo = media.images.traktBestLogoUrl()

        val savedAt = item.listedAt
            ?.takeIf { it.isNotBlank() }
            ?.let(TraktPlatformClock::parseIsoDateTimeToEpochMs)
            ?: TraktPlatformClock.nowEpochMs()

        return LibraryItem(
            id = id,
            type = type,
            name = media.title?.ifBlank { id } ?: id,
            poster = poster,
            banner = banner,
            logo = logo,
            description = media.overview,
            releaseInfo = media.year?.toString(),
            imdbRating = media.rating?.toString(),
            genres = media.genres.orEmpty(),
            traktRank = item.rank,
            imdbId = ids?.imdb?.takeIf { it.isNotBlank() },
            tmdbId = ids?.tmdb,
            traktId = ids?.trakt,
            savedAtEpochMs = savedAt,
        )
    }

    private fun isSuccessfulAddResponse(body: String): Boolean {
        val response = mutationResponse(body)
        return response?.added.total > 0 || response?.existing.total > 0
    }

    /** Trakt also answers 200 when it deleted nothing, so then the list itself says whether the title is gone. */
    private suspend fun confirmRemoval(response: RawHttpResponse, item: LibraryItem, fetchList: suspend () -> List<LibraryItem>) {
        if (mutationResponse(response.body)?.deleted.total > 0) return
        val keys = traktLibraryContentKeys(item)
        if (fetchList().any { entry -> traktLibraryContentKeys(entry).any(keys::contains) }) {
            throw IllegalStateException(errorMessageForStatus(response.status, localizedString(Res.string.trakt_error_request_failed)))
        }
    }

    private fun mutationResponse(body: String): TraktListItemsMutationResponseDto? =
        runCatching { json.decodeFromString<TraktListItemsMutationResponseDto>(body) }.getOrNull()

    private val TraktListMutationCountDto?.total: Int
        get() = if (this == null) 0 else (movies ?: 0) + (shows ?: 0) + (seasons ?: 0) + (episodes ?: 0)

    private fun localizedString(resource: StringResource): String = runBlocking { getString(resource) }

    private fun errorMessageForStatus(status: Int, defaultMessage: String): String =
        when (status) {
            401, 403 -> localizedString(Res.string.trakt_error_authorization_expired)
            404 -> localizedString(Res.string.trakt_error_list_not_found)
            420 -> localizedString(Res.string.trakt_error_list_limit_reached)
            429 -> localizedString(Res.string.trakt_error_rate_limit_reached)
            else -> "$defaultMessage ($status)"
        }

    private fun extractYear(releaseInfo: String?): Int? {
        if (releaseInfo.isNullOrBlank()) return null
        val yearText = Regex("(19|20)\\d{2}").find(releaseInfo)?.value ?: return null
        return yearText.toIntOrNull()
    }

    private fun TraktIdsDto.hasAnyId(): Boolean =
        trakt != null || !imdb.isNullOrBlank() || tmdb != null

    private fun TraktIdsDto.toExternalIds(): TraktExternalIds =
        TraktExternalIds(
            trakt = trakt,
            imdb = imdb,
            tmdb = tmdb,
        )
}

internal interface TraktLibraryPayloadStore {
    fun load(): String?
    fun save(payload: String)
    fun remove(profileId: Int)
}

private object PlatformTraktLibraryPayloadStore : TraktLibraryPayloadStore {
    override fun load(): String? = TraktLibraryStorage.loadPayload()

    override fun save(payload: String) {
        TraktLibraryStorage.savePayload(payload)
    }

    override fun remove(profileId: Int) = TraktLibraryStorage.removeProfile(profileId)
}

private object TraktLibraryProfileStore : TrackingProfileStore {
    override val providerId: TrackingProviderId = TrackingProviderId.TRAKT

    override fun onProfileChanged() = Unit

    override fun clearLocalState() = Unit

    override fun removeStoredProfile(profileId: Int) {
        TraktLibraryStorage.removeProfile(profileId)
    }
}

@Serializable
private data class StoredTraktLibraryPayload(
    val version: Int = 0,
    val listTabs: List<TraktListTab> = emptyList(),
    val entriesByList: Map<String, List<LibraryItem>> = emptyMap(),
)

@Serializable
private data class TraktListSummaryDto(
    val name: String? = null,
    val description: String? = null,
    val privacy: String? = null,
    val type: String? = null,
    @SerialName("sort_by") val sortBy: String? = null,
    @SerialName("sort_how") val sortHow: String? = null,
    val ids: TraktListIdsDto? = null,
)

@Serializable
private data class TraktListIdsDto(
    val trakt: Long? = null,
    val slug: String? = null,
)

@Serializable
private data class TraktListItemDto(
    val rank: Int? = null,
    val id: Long? = null,
    @SerialName("listed_at") val listedAt: String? = null,
    val type: String? = null,
    val movie: TraktMediaDto? = null,
    val show: TraktMediaDto? = null,
)

@Serializable
private data class TraktMediaDto(
    val title: String? = null,
    val year: Int? = null,
    val ids: TraktIdsDto? = null,
    val overview: String? = null,
    val rating: Double? = null,
    val genres: List<String>? = null,
    val images: TraktImagesDto? = null,
)

@Serializable
private data class TraktIdsDto(
    val trakt: Int? = null,
    val imdb: String? = null,
    val tmdb: Int? = null,
)

@Serializable
private data class TraktListItemsMutationRequestDto(
    val movies: List<TraktListMovieRequestItemDto>? = null,
    val shows: List<TraktListShowRequestItemDto>? = null,
)

@Serializable
private data class TraktListItemsMutationResponseDto(
    val added: TraktListMutationCountDto? = null,
    val existing: TraktListMutationCountDto? = null,
    val deleted: TraktListMutationCountDto? = null,
)

@Serializable
private data class TraktListMutationCountDto(
    val movies: Int? = null,
    val shows: Int? = null,
    val seasons: Int? = null,
    val episodes: Int? = null,
)

@Serializable
private data class TraktListMovieRequestItemDto(
    val title: String? = null,
    val year: Int? = null,
    val ids: TraktIdsDto? = null,
)

@Serializable
private data class TraktListShowRequestItemDto(
    val title: String? = null,
    val year: Int? = null,
    val ids: TraktIdsDto? = null,
)
