package com.nuvio.app.features.mdblist

import co.touchlab.kermit.Logger
import com.nuvio.app.features.catalog.CatalogTitleFacts
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class MdbListTitleFactsState(
    val facts: Map<String, CatalogTitleFacts> = emptyMap(),
    val isLoading: Boolean = false,
    val failed: Boolean = false,
)

/** Scores and age ratings for the catalog filter bar, asked once per title and app session. */
internal class MdbListTitleFactsLoader(
    private val client: MdbListRatingsClient,
    private val scope: CoroutineScope,
    private val credential: () -> MdbListRatingsCredential?,
) {
    private val log = Logger.withTag("MdbListTitleFacts")
    private val _state = MutableStateFlow(MdbListTitleFactsState())
    val state: StateFlow<MdbListTitleFactsState> = _state.asStateFlow()

    private var job: Job? = null

    /** Called from the UI thread. After a failure nothing is asked again until [retry]. */
    fun request(items: List<MetaPreview>) {
        val current = _state.value
        if (current.isLoading || current.failed) return
        val missing = items.filter { it.stableKey() !in current.facts && it.mdbListRef() != null }
        val credential = credential()
        if (missing.isEmpty() || credential == null) return
        _state.update { it.copy(isLoading = true) }
        job = scope.launch {
            val failed = try {
                missing.groupBy { item -> requireNotNull(item.mdbListRef()).copy(id = "") }.forEach { (group, titles) ->
                    titles.chunked(MAX_BATCH_SIZE).forEach { batch ->
                        val facts = load(group.idProvider, group.mediaType, batch, credential)
                        // clear() may have run while the request was open.
                        ensureActive()
                        _state.update { it.copy(facts = it.facts + facts) }
                    }
                }
                false
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                log.w { "Title facts request failed for ${missing.size} items" }
                true
            }
            _state.update { it.copy(isLoading = false, failed = failed) }
        }
    }

    fun retry() {
        _state.update { it.copy(failed = false) }
    }

    fun clear() {
        job?.cancel()
        _state.value = MdbListTitleFactsState()
    }

    private suspend fun load(
        idProvider: String,
        mediaType: String,
        batch: List<MetaPreview>,
        credential: MdbListRatingsCredential,
    ): Map<String, CatalogTitleFacts> {
        client.checkCredential(credential)
        val payload = client.getMediaBatch(
            mediaType = mediaType,
            ids = batch.map { requireNotNull(it.mdbListRef()).id }.distinct(),
            credential = credential,
            idProvider = idProvider,
        )
        client.checkCredential(credential)
        val found = parseMdbListTitleFactsBatch(payload, idProvider)
        // A title MDBList does not know gets empty facts, so it is not asked again.
        return batch.associate { it.stableKey() to (found[requireNotNull(it.mdbListRef()).id] ?: CatalogTitleFacts()) }
    }

    private companion object {
        const val MAX_BATCH_SIZE = 200
    }
}

internal object MdbListTitleFactsRepository {
    private val lazyLoader = lazy {
        MdbListTitleFactsLoader(
            client = MdbListTracker.ratings,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            credential = { MdbListSettingsRepository.snapshot().takeIf { it.isActive }?.credential },
        )
    }
    private val loader by lazyLoader

    val state: StateFlow<MdbListTitleFactsState>
        get() = loader.state

    fun request(items: List<MetaPreview>) = loader.request(items)

    fun retry() = loader.retry()

    fun clear() {
        if (lazyLoader.isInitialized()) loader.clear()
    }
}

internal data class MdbListTitleRef(
    val idProvider: String,
    val mediaType: String,
    val id: String,
)

private val imdbIdPattern = Regex("tt[0-9]+")
private val tmdbIdPattern = Regex("tmdb:([0-9]+)")

internal fun MetaPreview.mdbListRef(): MdbListTitleRef? {
    val mediaType = if (type.trim().lowercase() == "movie") "movie" else "show"
    imdbIdPattern.find(id)?.let { return MdbListTitleRef("imdb", mediaType, it.value) }
    return tmdbIdPattern.matchEntire(id.trim())?.let { MdbListTitleRef("tmdb", mediaType, it.groupValues[1]) }
}
