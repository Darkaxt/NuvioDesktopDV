package com.nuvio.app.features.rpdb

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.nuvio.app.core.poster.CustomPosterUrlResolver
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.watchprogress.ContinueWatchingItem

internal fun ContinueWatchingItem.resolveRpdbPortraitSelection(
    sourcePoster: String?,
    settings: RpdbSettings,
    rpdbId: String = parentMetaId,
): RpdbPosterSelection {
    if (isEpisodeThumbnail(sourcePoster)) return RpdbPosterSelection(primaryUrl = sourcePoster)
    if (settings.choice == PosterScoresChoice.RATING_SERVICE && rawPosterUrl != null && sourcePoster != null &&
        CustomPosterUrlResolver.isRatingPosterUrl(sourcePoster)
    ) {
        // An own address of a rating service goes before RPDB.
        return RpdbPosterSelection(sourcePoster, rawPosterUrl)
    }
    return RpdbPosterResolver.resolve(rpdbId, parentMetaType, PosterShape.Poster, sourcePoster, settings)
}

internal fun ContinueWatchingItem.isEpisodeThumbnail(sourcePoster: String?): Boolean {
    val source = sourcePoster?.trim()?.takeIf(String::isNotBlank)
    return source != null && source == episodeThumbnail?.trim()
}

@Composable
internal fun ContinueWatchingItem.rpdbPortraitSelection(sourcePoster: String?): RpdbPosterSelection {
    RpdbSettingsRepository.ensureLoaded()
    val settings by RpdbSettingsRepository.uiState.collectAsState()
    val rpdbId = rememberRpdbId(
        id = parentMetaId,
        type = parentMetaType,
        enabled = settings.enabled && !isEpisodeThumbnail(sourcePoster),
    ) ?: return RpdbPosterSelection(primaryUrl = null)
    return resolveRpdbPortraitSelection(sourcePoster, settings, rpdbId)
}
