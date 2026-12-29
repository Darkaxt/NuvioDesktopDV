package com.nuvio.app.features.mdblist

import androidx.compose.runtime.Immutable
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.rpdb.PosterScoresChoice
import com.nuvio.app.features.rpdb.RpdbSettings
import com.nuvio.app.features.rpdb.RpdbSettingsRepository
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The number a list was sorted or filtered with; [origin] is an MDBList site, or null when the list itself gave it. */
data class ListScore(val origin: String?, val percent: Int)

/** The scores to show on a poster, the most important one first. */
internal fun posterScores(
    scores: Map<String, Int>,
    sites: List<String>,
    listScore: ListScore? = null,
): List<ListScore> =
    (listOfNotNull(listScore) + sites.filter { it != listScore?.origin }.mapNotNull { site ->
        scores[site]?.let { ListScore(site, it) }
    }).take(MAX_POSTER_SCORES)

/** The sites to show on posters; null when the app draws no labels of its own, and then nothing is asked either. */
internal fun posterScoreSites(settings: RpdbSettings, mdbList: MdbListSettings): List<String>? =
    if (settings.choice == PosterScoresChoice.OWN_LABELS && mdbList.isActive) {
        mdbList.enabledProvidersInPriorityOrder()
    } else {
        null
    }

/**
 * The loaded titles of a row, list or grid, for its posters to take along in a question. Equal for the same
 * list, so a recomposition asks nothing. The numbers are only read when a poster needs them, off the interface thread.
 */
@Immutable
class PosterScoresList private constructor(private val items: List<*>, refs: () -> List<MdbListTitleRef>) {
    internal val refs: List<MdbListTitleRef> by lazy(refs)

    override fun equals(other: Any?): Boolean = other is PosterScoresList && other.items === items

    // Lists compare by identity here, and their own hash would read every title.
    override fun hashCode(): Int = items.size

    companion object {
        val Empty = PosterScoresList(emptyList<MetaPreview>()) { emptyList() }

        fun of(items: List<MetaPreview>) = PosterScoresList(items) { items.mapNotNull { it.mdbListRef() } }

        fun <T> of(items: List<T>, preview: (T) -> MetaPreview) =
            PosterScoresList(items) { items.mapNotNull { preview(it).mdbListRef() } }

        fun ofContinueWatching(items: List<ContinueWatchingItem>) =
            PosterScoresList(items) { items.mapNotNull { mdbListRef(it.parentMetaId, it.parentMetaType) } }
    }
}

/** Where posters get their scores; the app has one, tests bring their own. */
internal interface PosterScoresSource {
    val sites: StateFlow<List<String>?>
    val state: StateFlow<MdbListScoresState>

    /** Asks for missing scores of [visible] titles, and keeps them on the screen until it is cancelled. */
    suspend fun show(visible: List<MdbListTitleRef>, loadedAround: List<MdbListTitleRef>): Nothing
}

internal object AppPosterScores : PosterScoresSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val sites: StateFlow<List<String>?> by lazy {
        MdbListSettingsRepository.ensureLoaded()
        RpdbSettingsRepository.ensureLoaded()
        combine(RpdbSettingsRepository.uiState, MdbListSettingsRepository.uiState, ::posterScoreSites).stateIn(
            scope,
            SharingStarted.Eagerly,
            posterScoreSites(RpdbSettingsRepository.snapshot(), MdbListSettingsRepository.snapshot()),
        )
    }

    override val state: StateFlow<MdbListScoresState>
        get() = MdbListScoresRepository.state

    override suspend fun show(visible: List<MdbListTitleRef>, loadedAround: List<MdbListTitleRef>): Nothing =
        MdbListScoresRepository.show(visible, loadedAround)
}

private const val MAX_POSTER_SCORES = 3
