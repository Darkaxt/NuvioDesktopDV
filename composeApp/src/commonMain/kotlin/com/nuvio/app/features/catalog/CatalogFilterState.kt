package com.nuvio.app.features.catalog

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.mdblist.ListScore
import com.nuvio.app.features.mdblist.MdbListScoresRepository
import com.nuvio.app.features.mdblist.MdbListScoresStore
import com.nuvio.app.features.mdblist.MdbListSettingsRepository
import com.nuvio.app.features.mdblist.mdbListRef
import com.nuvio.app.features.watching.application.WatchingState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlin.time.Clock

internal data class CatalogFilterState(
    /** The choices in effect; ones the list or the settings no longer offer are left out. */
    val filter: CatalogFilter,
    /** The list to load, with the genre when its add-on filters by it. */
    val target: CatalogTarget,
    val result: CatalogFilterResult,
    /** What [result] was sorted or filtered with, by the stable key of its titles; their posters show it. */
    val listScores: Map<String, ListScore>,
    /** Whether [result] was filtered or sorted by the app, not only by the add-on. */
    val filtersLocally: Boolean,
    val genres: List<String>,
    val genreRequired: Boolean,
    val selectedGenre: String?,
    val scoreSources: List<String>,
    val isLoadingFacts: Boolean,
    val factsFailed: Boolean,
    val onChange: (CatalogFilter) -> Unit,
)

@Composable
internal fun rememberCatalogFilterState(
    baseTarget: CatalogTarget,
    uiState: CatalogUiState,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
): CatalogFilterState {
    val addons by AddonRepository.uiState.collectAsStateWithLifecycle()
    val filters by remember {
        CatalogFilterRepository.ensureLoaded()
        CatalogFilterRepository.filters
    }.collectAsStateWithLifecycle()
    val mdbListSettings by remember {
        MdbListSettingsRepository.ensureLoaded()
        MdbListSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val scoresState by MdbListScoresRepository.state.collectAsStateWithLifecycle()

    val manifest = remember(addons, baseTarget) {
        (baseTarget as? CatalogTarget.Addon)?.let { target ->
            addons.addons.firstOrNull { it.manifest?.transportUrl == target.manifestUrl || it.manifestUrl == target.manifestUrl }
                ?.manifest
        }
    }
    val listKey = remember(baseTarget, manifest) { baseTarget.filterKey(manifest) }
    val genreParameter = remember(baseTarget, manifest) { baseTarget.genreParameter(manifest) }
    val scoreSources = remember(mdbListSettings) {
        listOf(CATALOG_SCORE_SOURCE_LIST) +
            if (mdbListSettings.isActive) mdbListSettings.enabledProvidersInPriorityOrder() else emptyList()
    }

    val stored = filters[listKey] ?: CatalogFilter()
    val filter = stored.copy(
        genre = stored.genre?.takeIf { genreParameter == null || it in genreParameter.options },
        scoreSource = stored.scoreSource.takeIf { it in scoreSources } ?: CATALOG_SCORE_SOURCE_LIST,
    )
    val localFilter = if (genreParameter != null) filter.copy(genre = null) else filter
    val canUseMdbList = mdbListSettings.isActive
    // Saved, so the list is still sorted the same after a visit to a title page.
    val sortedList = rememberSaveable(baseTarget, localFilter) { CatalogSortedFacts.newList() }
    val facts = remember(uiState.items, sortedList, localFilter.isActive, scoresState) {
        if (localFilter.isActive) {
            CatalogSortedFacts.ofList(sortedList)
                .of(uiState.items, scoresState, Clock.System.now().toEpochMilliseconds())
        } else {
            emptyMap()
        }
    }
    val result = remember(uiState.items, localFilter, facts, canUseMdbList, watchedKeys, fullyWatchedSeriesKeys) {
        applyCatalogFilter(
            items = uiState.items,
            filter = localFilter,
            facts = facts,
            canLoadFacts = { canUseMdbList && it.mdbListRef() != null },
            isWatched = { WatchingState.isPosterWatched(watchedKeys, it, fullyWatchedSeriesKeys) },
        )
    }
    val listScores = remember(result, localFilter, facts, baseTarget) {
        catalogListScores(result.items, localFilter, facts, baseTarget.listScoreOrigin())
    }
    val scoresBar = remember { MdbListScoresStore.FilterBar() }
    LaunchedEffect(scoresBar) { MdbListScoresRepository.showFilterBar(scoresBar) }
    LaunchedEffect(uiState.items, result.pending, scoresState.isLoading, scoresState.failed) {
        // The first frame can still hold the previous list; its titles are not worth a request.
        if (result.pending.isNotEmpty() && CatalogRepository.uiState.value.items === uiState.items) {
            MdbListScoresRepository.request(result.pending.mapNotNull { it.mdbListRef() }, scoresBar)
        }
    }

    val genres = remember(genreParameter, uiState.items, filter.genre) {
        genreParameter?.options
            ?: (catalogItemGenres(uiState.items) + listOfNotNull(filter.genre)).distinctBy(String::lowercase)
    }
    return CatalogFilterState(
        filter = filter,
        target = baseTarget.withGenre(filter.genre, genreParameter),
        result = result,
        listScores = listScores,
        filtersLocally = localFilter.isActive,
        genres = genres,
        genreRequired = genreParameter?.isRequired == true,
        selectedGenre = filter.genre ?: (baseTarget as? CatalogTarget.Addon)?.genre,
        scoreSources = scoreSources,
        isLoadingFacts = result.pending.isNotEmpty() && !scoresState.failed,
        factsFailed = result.pending.isNotEmpty() && scoresState.failed,
        onChange = { CatalogFilterRepository.setFilter(listKey, it) },
    )
}

/** Whether more pages may load without the user asking for them. */
internal fun mayAutoLoadCatalog(
    uiState: CatalogUiState,
    isLoadingFacts: Boolean,
    factsFailed: Boolean,
    isPaused: Boolean,
): Boolean =
    uiState.canLoadMore && !uiState.isLoading && uiState.errorMessage == null &&
        !isLoadingFacts && !factsFailed && !isPaused

internal data class CatalogAutoLoad(
    val isPaused: Boolean,
    val resume: () -> Unit,
)

/**
 * Loads pages while the end of the grid is near, or all the way while sorting. With a filter or a
 * sort on, it pauses once [CATALOG_AUTO_LOAD_BUDGET] titles were checked without user action.
 */
@Composable
internal fun rememberCatalogAutoLoad(
    gridState: LazyGridState,
    uiState: CatalogUiState,
    filterState: CatalogFilterState,
    threshold: Int,
    loadMore: () -> Unit = CatalogRepository::loadMore,
): CatalogAutoLoad {
    val itemCount = uiState.items.size
    var baseline by remember(filterState.target, filterState.filter) { mutableIntStateOf(itemCount) }
    val currentItemCount by rememberUpdatedState(itemCount)
    LaunchedEffect(itemCount) {
        // Another list started from zero.
        if (itemCount < baseline) baseline = itemCount
    }
    val isPaused = filterState.filtersLocally && uiState.canLoadMore && itemCount - baseline >= CATALOG_AUTO_LOAD_BUDGET
    LaunchedEffect(gridState, threshold, isPaused, filterState.isLoadingFacts, filterState.result.items) {
        if (!isPaused || filterState.isLoadingFacts) return@LaunchedEffect
        // Let the last titles settle; from here on only the user moves the grid. Its position is compared
        // because a scrollbar or stick scroll is over before isScrollInProgress can be observed.
        repeat(2) { withFrameNanos { } }
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .drop(1)
            .collect { if (gridState.isNearEnd(threshold)) baseline = currentItemCount }
    }
    val mayLoad = mayAutoLoadCatalog(uiState, filterState.isLoadingFacts, filterState.factsFailed, isPaused)
    val loadsAll = filterState.filter.sort != CatalogSort.DEFAULT
    val shownCount = filterState.result.items.size
    LaunchedEffect(gridState, threshold, mayLoad, loadsAll, shownCount, uiState.nextSkip) {
        if (!mayLoad) return@LaunchedEffect
        if (loadsAll) {
            loadMore()
            return@LaunchedEffect
        }
        snapshotFlow {
            // Until the new titles are laid out, the grid still reports the end of the previous page.
            shownCount == 0 || (gridState.layoutInfo.totalItemsCount >= shownCount && gridState.isNearEnd(threshold))
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { loadMore() }
    }

    // Better matches are inserted above the first visible title, and the grid would keep that title in
    // place. While its first title is still at the very top, the view belongs at the new top.
    var shownFilter by remember(gridState) { mutableStateOf(filterState.filter) }
    var shownFirstKey by remember(gridState) { mutableStateOf<Any?>(filterState.result.items.firstOrNull()?.stableKey()) }
    LaunchedEffect(filterState.filter, filterState.result.items) {
        val filterChanged = shownFilter != filterState.filter
        val previousFirstKey = shownFirstKey
        shownFilter = filterState.filter
        shownFirstKey = filterState.result.items.firstOrNull()?.stableKey()
        if (filterChanged || (filterState.filter.isActive && gridState.isAtTop(previousFirstKey))) {
            gridState.requestScrollToItem(0)
        }
    }

    return CatalogAutoLoad(isPaused = isPaused, resume = { baseline = currentItemCount })
}

/** Whether the grid shows its top, or did until titles were inserted above [previousFirstKey]. */
private fun LazyGridState.isAtTop(previousFirstKey: Any?): Boolean {
    if (firstVisibleItemScrollOffset != 0) return false
    if (firstVisibleItemIndex == 0) return true
    return previousFirstKey != null &&
        layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex }?.key == previousFirstKey
}

private fun LazyGridState.isNearEnd(threshold: Int): Boolean {
    val layout = layoutInfo
    val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
    return layout.totalItemsCount > 0 && lastVisible >= layout.totalItemsCount - threshold
}
