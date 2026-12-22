package com.nuvio.app.features.rpdb

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape

@Composable
fun MetaPreview.rpdbPosterSelection(): RpdbPosterSelection {
    RpdbSettingsRepository.ensureLoaded()
    val settings by RpdbSettingsRepository.uiState.collectAsState()
    val rpdbId = rememberRpdbId(id, type, enabled = settings.enabled && posterShape == PosterShape.Poster)
        ?: return RpdbPosterSelection(primaryUrl = null)
    return RpdbPosterResolver.resolve(rpdbId, type, posterShape, poster, settings)
}
