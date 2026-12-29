package com.nuvio.app.features.rpdb

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.nuvio.app.core.poster.CustomPosterUrlResolver
import com.nuvio.app.core.poster.reapplyCustomPosterUrl
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape

@Composable
fun MetaPreview.rpdbPosterSelection(): RpdbPosterSelection {
    RpdbSettingsRepository.ensureLoaded()
    val settings by RpdbSettingsRepository.uiState.collectAsState()
    val rpdbId = rememberRpdbId(id, type, enabled = settings.enabled && posterShape == PosterShape.Poster)
        ?: return RpdbPosterSelection(primaryUrl = null)
    return remember(this, rpdbId, settings) { resolveRpdbPosterSelection(settings, rpdbId) }
}

/** As [withChosenPosters], for the choice in use. */
@Composable
internal fun MetaPreview.chosenPosters(): MetaPreview {
    RpdbSettingsRepository.ensureLoaded()
    val choice = RpdbSettingsRepository.uiState.collectAsState().value.choice
    return remember(this, choice) { withChosenPosters(choice) }
}

internal fun MetaPreview.resolveRpdbPosterSelection(settings: RpdbSettings, rpdbId: String = id): RpdbPosterSelection {
    val item = withChosenPosters(settings.choice)
    // An own address of a rating service goes before RPDB on its screens.
    if (item.hasOwnRatingPoster()) return RpdbPosterSelection(item.poster, item.rawPosterUrl)
    return RpdbPosterResolver.resolve(rpdbId, type, posterShape, item.poster, settings)
}

/** Without the posters of an own rating service's address, which a list loaded before a change of the choice still has. */
internal fun MetaPreview.withChosenPosters(choice: PosterScoresChoice): MetaPreview =
    if (choice != PosterScoresChoice.RATING_SERVICE && hasOwnRatingPoster()) reapplyCustomPosterUrl("") else this

private fun MetaPreview.hasOwnRatingPoster(): Boolean =
    rawPosterUrl != null && listOfNotNull(poster, landscapePoster).any(CustomPosterUrlResolver::isRatingPosterUrl)
