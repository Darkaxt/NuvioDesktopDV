package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.playback.classification.continueWatchingTitleFacts
import com.nuvio.app.features.playback.classification.toTitleFacts
import com.nuvio.app.features.streams.StreamCardFormatterKind
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.streamSizeBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// NuvioDV's own parts of the player screen; PlayerScreenRuntimeUi.kt belongs to upstream and only calls them.

@Composable
internal fun PlayerScreenRuntime.rememberEnhancementState(): PlayerControlEnhancementState {
    val controls = if (enhancementPanelSupported) {
        rememberPlayerEnhancementControls(
            visible = showEnhancementPanel,
            parentMetaId = parentMetaId,
            parentMetaType = parentMetaType,
            title = title,
            meta = playerMeta,
        )
    } else {
        null
    }
    SideEffect {
        enhancementAnimationToggle = controls?.toggleAnimation
    }
    return controls?.state ?: PlayerControlEnhancementState()
}

/**
 * Parent movie/series identity for platform enhancement eligibility (episodes inherit). Cleared when
 * this player leaves, so other surfaces (trailers) see an unknown title. Classification facts travel
 * with it so a title is classified without visiting its details.
 */
@Composable
internal fun PublishActivePlaybackTitle(parentMetaId: String, parentMetaType: String, playerMeta: MetaDetails?) {
    val playingFacts = remember(playerMeta, parentMetaId, parentMetaType) {
        playerMeta?.takeIf { it.id == parentMetaId }?.toTitleFacts()
            ?: continueWatchingTitleFacts(parentMetaId, parentMetaType)
    }
    DisposableEffect(parentMetaId, parentMetaType, playingFacts) {
        val playing = ActivePlaybackTitle.Value(parentMetaId, parentMetaType, playingFacts)
        ActivePlaybackTitle.current = playing
        onDispose {
            if (ActivePlaybackTitle.current == playing) ActivePlaybackTitle.current = null
        }
    }
}

// The Windows player's rows say "Big file" like the stream card. Sizes are read off the main thread once per list;
// they are weighed against each row's current badges, so a late badge match is never paired with old flags.
@Composable
internal fun rememberStreamSizes(streams: List<StreamItem>, formatter: StreamCardFormatterKind): List<Long?> {
    val computed by produceState<Pair<List<StreamItem>, List<Long?>>?>(initialValue = null, streams, formatter) {
        value = streams to withContext(Dispatchers.Default) { streams.map { streamSizeBytes(it, formatter) } }
    }
    // Sizes read for an earlier list are dropped until this list's sizes arrive.
    return computed?.takeIf { it.first == streams }?.second ?: List(streams.size) { null }
}
