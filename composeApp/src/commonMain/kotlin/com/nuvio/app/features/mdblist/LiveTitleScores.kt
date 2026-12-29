package com.nuvio.app.features.mdblist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaExternalRating
import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** What the store has about [titles], which are on the screen and follow every new answer. */
@Composable
internal fun rememberLiveScores(titles: List<MdbListTitleRef>): Map<MdbListTitleRef, MdbListTitleScores> {
    val session by remember { MdbListScoresRepository.state.map { it.session }.distinctUntilChanged() }
        .collectAsState(MdbListScoresRepository.state.value.session)
    if (titles.isNotEmpty()) {
        LaunchedEffect(titles, session) {
            withContext(Dispatchers.Default) { MdbListScoresRepository.show(titles, emptyList()) }
        }
    }
    val scores by remember(titles) {
        MdbListScoresRepository.scores.map { it.of(titles) }.distinctUntilChanged()
    }.collectAsState(MdbListScoresRepository.scores.value.of(titles))
    return scores
}

private fun Map<MdbListTitleRef, MdbListTitleScores>.of(titles: List<MdbListTitleRef>) =
    titles.mapNotNull { title -> get(title)?.let { title to it } }.toMap()

/** The ratings of [item] that the store has already; nothing is asked, and the title does not count as opened. */
@Composable
internal fun rememberStoredRatings(item: MetaPreview): List<MetaExternalRating> {
    val settings by remember {
        MdbListSettingsRepository.ensureLoaded()
        MdbListSettingsRepository.uiState
    }.collectAsState()
    val title = remember(item) { item.mdbListRef() }
    val state by LocalPosterScoresSource.current.state.collectAsState()
    if (title == null || !settings.isActive) return emptyList()
    return state.scores[title]?.ratings(settings.enabledProvidersInPriorityOrder()).orEmpty()
}

/**
 * The title of an open page with the newest scores, also those that come after it was loaded. The page asks
 * for new scores when it is opened, and not again on the way back to it.
 */
@Composable
internal fun MetaDetails?.withLiveScores(itemId: String): MetaDetails? {
    val meta = this
    val settings by remember {
        MdbListSettingsRepository.ensureLoaded()
        MdbListSettingsRepository.uiState
    }.collectAsState()
    val title = remember(meta?.id, meta?.type, meta?.imdbId, meta?.externalIds, itemId, settings) {
        meta?.takeIf { MdbListMetadataService.shouldFetchForMeta(it, itemId, settings) }
            ?.let { MdbListMetadataService.titleRef(it, itemId) }
    }
    var wasOpened by rememberSaveable(itemId) { mutableStateOf(false) }
    LaunchedEffect(title) {
        if (title == null || wasOpened) return@LaunchedEffect
        wasOpened = true
        withContext(Dispatchers.Default) { MdbListScoresRepository.answer(title, opened = true) }
    }
    val scores = rememberLiveScores(remember(title) { listOfNotNull(title) })[title]
    return remember(meta, scores, settings) {
        if (scores == null) meta else meta?.copy(externalRatings = scores.ratings(settings.enabledProvidersInPriorityOrder()))
    }
}
