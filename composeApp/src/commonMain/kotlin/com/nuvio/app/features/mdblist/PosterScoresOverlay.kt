package com.nuvio.app.features.mdblist

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.poster.CustomPosterUrlResolver
import com.nuvio.app.core.ui.PosterScoreLabel
import com.nuvio.app.core.ui.PosterScoreLabels
import com.nuvio.app.features.catalog.CATALOG_SCORE_SOURCE_LIST
import com.nuvio.app.features.catalog.catalogScoreSourceLabel
import com.nuvio.app.features.details.components.ratingSiteLogo
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.rpdb.isEpisodeThumbnail
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource

internal val LocalPosterScoresSource = staticCompositionLocalOf<PosterScoresSource> { AppPosterScores }

/** Our own score labels over the portrait poster [posterUrl] of [item]; asks for its scores when they are missing. */
@Composable
internal fun BoxScope.PosterScoresOverlay(
    item: MetaPreview,
    posterUrl: String?,
    loadedAround: PosterScoresList,
    listScore: ListScore? = null,
) {
    if (item.posterShape != PosterShape.Poster) return
    val numbers = item.externalIds ?: rememberServerTitleNumbers(item.id)
    val title = remember(item, numbers) { mdbListRef(item.id, item.type, numbers) }
    PosterScoresOverlay(title, posterUrl, loadedAround, listScore)
}

/** The same places as RPDB's posters: not over the picture of an episode. */
@Composable
internal fun BoxScope.PosterScoresOverlay(
    item: ContinueWatchingItem,
    posterUrl: String?,
    loadedAround: PosterScoresList = PosterScoresList.Empty,
    bottomInset: Dp = 0.dp,
) {
    if (item.isEpisodeThumbnail(posterUrl)) return
    val numbers = rememberServerTitleNumbers(item.parentMetaId)
    val title = remember(item.parentMetaId, item.parentMetaType, numbers) { item.mdbListRef(numbers) }
    PosterScoresOverlay(title, posterUrl, loadedAround, listScore = null, bottomInset = bottomInset)
}

@Composable
private fun BoxScope.PosterScoresOverlay(
    title: MdbListTitleRef?,
    posterUrl: String?,
    loadedAround: PosterScoresList,
    listScore: ListScore?,
    bottomInset: Dp = 0.dp,
) {
    val source = LocalPosterScoresSource.current
    val sites = source.sites.collectAsState().value ?: return
    // Never double: an add-on or a library entry can bring a poster that already has scores printed on it.
    if (posterUrl != null && CustomPosterUrlResolver.isRatingPosterUrl(posterUrl)) return
    // Read as a whole and looked up here, so a card reused for another title never shows the scores of the last one.
    val state by source.state.collectAsState()
    if (title != null && sites.isNotEmpty()) {
        LaunchedEffect(source, title, loadedAround, state.session) {
            withContext(Dispatchers.Default) { source.show(listOf(title), loadedAround.refs) }
        }
    }
    val shown = posterScores(title?.let { state.scores[it] }?.scores.orEmpty(), sites, listScore)
    if (shown.isNotEmpty()) PosterScoreLabels(shown.map { it.label() }, bottomInset)
}

@Composable
private fun ListScore.label(): PosterScoreLabel {
    val site = catalogScoreSourceLabel(origin ?: CATALOG_SCORE_SOURCE_LIST)
    val logo = when {
        origin == null -> rememberVectorPainter(Icons.Rounded.Star)
        origin == MdbListMetadataService.PROVIDER_IMDB && !AppFeaturePolicy.imdbRatingLogoEnabled -> null
        else -> ratingSiteLogo(origin, percent)?.let { painterResource(it) }
    }
    return PosterScoreLabel(site, percent, logo, isMonochrome = origin == null)
}
