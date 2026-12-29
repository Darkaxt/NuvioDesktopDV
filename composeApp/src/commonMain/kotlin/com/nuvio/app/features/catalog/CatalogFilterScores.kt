package com.nuvio.app.features.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.mdblist.MdbListScoresRepository
import com.nuvio.app.features.mdblist.MdbListScoresState
import com.nuvio.app.features.mdblist.MdbListScoresStore
import com.nuvio.app.features.mdblist.MdbListTitleRef
import com.nuvio.app.features.mdblist.mdbListRef

/**
 * Asks about the [pending] titles of the list [items], as long as it is on the screen and its sort or filter needs
 * them. The first frame can still hold the previous list, whose titles are not worth a request ([isCurrentList]).
 */
@Composable
internal fun AskForCatalogScores(
    items: List<MetaPreview>,
    pending: List<MetaPreview>,
    state: MdbListScoresState,
    isCurrentList: () -> Boolean,
    request: (List<MdbListTitleRef>, MdbListScoresStore.FilterBar) -> Unit = MdbListScoresRepository::request,
    showFilterBar: suspend (MdbListScoresStore.FilterBar) -> Unit = { MdbListScoresRepository.showFilterBar(it) },
) {
    val bar = remember { MdbListScoresStore.FilterBar() }
    LaunchedEffect(bar) { showFilterBar(bar) }
    LaunchedEffect(items, pending, state.session, state.isLoading, state.failed) {
        // Without any the list says so too, or the titles it waited for before would still be asked about.
        if (pending.isEmpty() || isCurrentList()) request(pending.mapNotNull { it.mdbListRef() }, bar)
    }
}
