package com.nuvio.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Animation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.nuvio.app.core.ui.PosterZoomOverlayAction
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.playback.classification.AnimationToggleBinding
import com.nuvio.app.features.playback.classification.AnimationToggleSurface
import com.nuvio.app.features.playback.classification.continueWatchingTitleFacts
import com.nuvio.app.features.playback.classification.label
import com.nuvio.app.features.playback.classification.rememberAnimationToggle
import com.nuvio.app.features.playback.classification.toTitleFacts
import com.nuvio.app.features.rpdb.RpdbPosterSelection
import com.nuvio.app.features.rpdb.rpdbPortraitSelection
import com.nuvio.app.features.watchprogress.ContinueWatchingItem

// NuvioDV's own parts of the main screen; MainAppContent.kt belongs to upstream and only calls them.

@Composable
internal fun rememberPosterAnimationAction(preview: MetaPreview): PosterZoomOverlayAction? =
    rememberAnimationToggle(
        metaId = preview.id,
        metaType = preview.type,
        displayTitle = preview.name,
        facts = remember(preview) { preview.toTitleFacts() },
        surface = AnimationToggleSurface.PosterSheet,
    )?.overlayAction()

/** Episodes edit their series value (parentMetaId/parentMetaType). */
@Composable
internal fun rememberContinueWatchingAnimationAction(item: ContinueWatchingItem, enabled: Boolean): PosterZoomOverlayAction? {
    if (!enabled) return null
    return rememberAnimationToggle(
        metaId = item.parentMetaId,
        metaType = item.parentMetaType,
        displayTitle = item.title,
        facts = remember(item.parentMetaId, item.parentMetaType) {
            continueWatchingTitleFacts(item.parentMetaId, item.parentMetaType)
        },
        surface = AnimationToggleSurface.ContinueWatchingSheet,
    )?.overlayAction()
}

@Composable
private fun AnimationToggleBinding.overlayAction(): PosterZoomOverlayAction =
    PosterZoomOverlayAction(icon = Icons.Default.Animation, label = label(), onSelected = this::toggle)

@Composable
internal fun ContinueWatchingItem.resumePromptPoster(): RpdbPosterSelection =
    rpdbPortraitSelection(poster ?: imageUrl)
