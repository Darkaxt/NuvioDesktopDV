package com.nuvio.app.features.home.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioPosterShape
import com.nuvio.app.core.ui.desktopCatalogShelfPosterBaseWidthDp
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LocalLibraryMembershipLookup
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.mdblist.ListScore
import com.nuvio.app.features.mdblist.PosterScoresList
import com.nuvio.app.features.mdblist.PosterScoresOverlay
import com.nuvio.app.features.rpdb.chosenPosters
import com.nuvio.app.features.rpdb.rpdbPosterSelection
import com.nuvio.app.isDesktop

@Composable
fun HomePosterCard(
    item: MetaPreview,
    modifier: Modifier = Modifier,
    useLandscapeBackdropMode: Boolean = false,
    isWatched: Boolean = false,
    isInLibrary: Boolean? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    showLandscapeOverlay: Boolean = true,
    /** The loaded titles of its row or list, whose scores are asked for together with this one's. */
    scoresAround: PosterScoresList = PosterScoresList.Empty,
    /** The number its list was sorted or filtered with. */
    listScore: ListScore? = null,
) {
    @Suppress("NAME_SHADOWING")
    val item = item.chosenPosters()
    val posterCardStyle = rememberPosterCardStyleUiState()
    val isLandscapeMode = useLandscapeBackdropMode || posterCardStyle.catalogLandscapeModeEnabled
    // Landscape cards do not use it, and it can cost a request.
    val rpdbPoster = if (isLandscapeMode) null else item.rpdbPosterSelection()
    val effectiveLandscapePoster = if (posterCardStyle.alwaysShowLandscapeClearlogo) null else item.landscapePoster
    val imageUrl = if (isLandscapeMode) {
        effectiveLandscapePoster ?: item.banner ?: item.poster
    } else rpdbPoster?.primaryUrl
    val fallbackImageUrl = if (isLandscapeMode && !effectiveLandscapePoster.isNullOrBlank()) {
        // Landscape custom poster -> fall back to original backdrop, then portrait
        item.banner ?: item.rawPosterUrl
    } else if (isLandscapeMode) item.rawPosterUrl
    else rpdbPoster?.fallbackUrl ?: item.rawPosterUrl
    val detailLine = if (isLandscapeMode || posterCardStyle.hideLabelsEnabled) {
        null
    } else {
        androidx.compose.runtime.remember(item.releaseInfo) {
            item.releaseInfo?.let { formatReleaseDateForDisplay(it) }
        }
    }

    val sharedHoverSource = if (isDesktop && posterCardStyle.hoverPreviewEnabled) {
        remember { MutableInteractionSource() }
    } else {
        null
    }

    HomePosterHoverPreview(
        item = item,
        isWatched = isWatched,
        onClick = onClick,
        onLongClick = onLongClick,
        anchorInteractionSource = sharedHoverSource,
    ) { hoverModifier ->
        NuvioPosterCard(
            title = item.name,
            imageUrl = imageUrl,
            modifier = modifier.then(hoverModifier),
            fallbackImageUrl = fallbackImageUrl,
            basePosterWidthDp = desktopCatalogShelfPosterBaseWidthDp(posterCardStyle.widthDp),
            shape = if (isLandscapeMode) NuvioPosterShape.Landscape else item.posterShape.toNuvioPosterShape(),
            detailLine = detailLine,
            showTitleBelow = !posterCardStyle.hideLabelsEnabled,
            bottomLeftLogoUrl = if (isLandscapeMode && showLandscapeOverlay && effectiveLandscapePoster.isNullOrBlank()) item.logo else null,
            bottomLeftText = if (isLandscapeMode && showLandscapeOverlay && effectiveLandscapePoster.isNullOrBlank() && item.logo.isNullOrBlank() && !posterCardStyle.hideLabelsEnabled) item.name else null,
            isWatched = isWatched,
            isInLibrary = isInLibrary ?: LocalLibraryMembershipLookup.current.contains(item.id, item.type),
            onClick = onClick,
            onLongClick = onLongClick,
            hoverInteractionSource = sharedHoverSource,
            pictureOverlay = if (isLandscapeMode) null else {
                { PosterScoresOverlay(item, imageUrl, scoresAround, listScore) }
            },
        )
    }
}

private fun PosterShape.toNuvioPosterShape(): NuvioPosterShape =
    when (this) {
        PosterShape.Poster -> NuvioPosterShape.Poster
        PosterShape.Square -> NuvioPosterShape.Square
        PosterShape.Landscape -> NuvioPosterShape.Landscape
    }
