package com.nuvio.app.features.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.mdblist.MdbListScoresRepository
import com.nuvio.app.features.mdblist.MdbListScoresState
import com.nuvio.app.features.mdblist.MdbListScoresStore
import com.nuvio.app.features.mdblist.MdbListTitleRef

/**
 * Asks about the [titles] that the list [items] of [bar] still needs, as long as it is on the screen and its sort or
 * filter needs them. The first frame can still hold the previous list, whose titles are not worth a request ([isCurrentList]).
 */
@Composable
internal fun AskForCatalogScores(
    bar: MdbListScoresStore.FilterBar,
    items: List<MetaPreview>,
    titles: List<MdbListTitleRef>,
    state: MdbListScoresState,
    isCurrentList: () -> Boolean,
    request: (List<MdbListTitleRef>, MdbListScoresStore.FilterBar) -> Unit = MdbListScoresRepository::request,
    showFilterBar: suspend (MdbListScoresStore.FilterBar) -> Unit = { MdbListScoresRepository.showFilterBar(it) },
) {
    LaunchedEffect(bar) { showFilterBar(bar) }
    LaunchedEffect(items, titles, state.session, state.lists[bar]) {
        // Without any the list says so too, or the titles it waited for before would still be asked about.
        if (titles.isEmpty() || isCurrentList()) request(titles, bar)
    }
}
