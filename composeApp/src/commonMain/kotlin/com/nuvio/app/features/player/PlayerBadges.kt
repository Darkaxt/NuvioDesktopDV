package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.streams.CompiledStreamBadgeFilter
import com.nuvio.app.features.streams.StreamBadge
import com.nuvio.app.isDesktop
import com.nuvio.app.features.streams.StreamBadgeChipSize
import com.nuvio.app.features.streams.StreamBadgeImage
import com.nuvio.app.features.streams.isDrawable
import com.nuvio.app.features.streams.StreamBadgeMatcher
import com.nuvio.app.features.streams.StreamBadgeSettingsRepository
import com.nuvio.app.features.streams.StreamBadgeSlot
import com.nuvio.app.features.streams.dedupePerSlot
import com.nuvio.app.features.streams.slotOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlayerScreenRuntime.rememberPlayerBadges(): List<StreamBadge> {
    val settings by remember {
        StreamBadgeSettingsRepository.ensureLoaded()
        StreamBadgeSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    if (!settings.showInPlayer) return emptyList()
    val controller = playerController
    LaunchedEffect(controller, activeSourceUrl, selectedAudioIndex, controlsVisible, playbackSnapshot.isLoading) {
        if (controller != null && (controlsVisible || isDesktop) && !playbackSnapshot.isLoading) {
            streamMediaInfo = controller.getMediaInfo()
        }
    }
    val track = audioTracks.firstOrNull { it.index == selectedAudioIndex }
    val languageName = track?.language?.let(::languageLabelResForCode)?.let { stringResource(it) }
    val text = playbackMatchText(streamMediaInfo, listOfNotNull(track?.language, languageName))
    // Keep candidates separate so regex lookaheads in one don't bleed into another.
    // Collapse whitespace so \n in stream names doesn't break single-line regex patterns.
    val metaCandidates = listOfNotNull(
        activeSourceFilename?.trim()?.takeIf { it.isNotBlank() },
        activeStreamTitle.trim().takeIf { it.isNotBlank() }
    )
    // Refine decoder text with details the decoder can't report (Atmos in MKV, DTS-HD MA vs HRA,
    // HDR10+) before group exclusion runs, so those badges aren't lost.
    val playbackCandidate = refinePlaybackText(text, metaCandidates).takeIf { it.isNotBlank() }
    val rules = remember(settings.rules, settings.playerBadgeSource) {
        settings.rules.forPlayer(settings.playerBadgeSource)
    }
    // A large badge pack takes long to compile and match, so neither runs on the main thread.
    val filters by produceState<List<CompiledStreamBadgeFilter>?>(initialValue = null, rules) {
        value = withContext(Dispatchers.Default) { StreamBadgeMatcher.compile(rules) }
    }
    // Another stream starts without the last one's badges; new decoder details keep them until matched.
    return key(metaCandidates) {
        produceState(initialValue = emptyList<StreamBadge>(), filters, playbackCandidate) {
            val compiled = filters ?: return@produceState
            value = withContext(Dispatchers.Default) {
                orderPlayerBadges(
                    dedupePerSlot(
                        StreamBadgeMatcher.matchedPlayerBadges(playbackCandidate, metaCandidates, compiled)
                            .filter { it.isDrawable() },
                    ),
                )
            }
        }.value
    }
}

/**
 * The player shows what is being watched, never where it came from (owner's choice, 2026-12-17): the
 * video facts, then the audio facts, each in the stream card's order. Delivery (cached, Usenet, debrid),
 * tracker, network, container and other flags stay on the stream cards.
 */
private val playerVideoSlots = listOf(
    StreamBadgeSlot.RESOLUTION, StreamBadgeSlot.VISUAL, StreamBadgeSlot.SOURCE, StreamBadgeSlot.CODEC, StreamBadgeSlot.EDITION,
)
private val playerAudioSlots = listOf(StreamBadgeSlot.AUDIO, StreamBadgeSlot.CHANNELS, StreamBadgeSlot.LANG)

/** "video" or "audio" for a badge the player shows, null for one it leaves out. */
internal fun playerBadgeSection(badge: StreamBadge): String? = when (playerSlotOf(badge.group)) {
    in playerVideoSlots -> "video"
    in playerAudioSlots -> "audio"
    else -> null
}

/**
 * The card slot, except that a codec group naming audio ("Audio codec") is the audio slot: the cards
 * match codec before audio, which would put an audio codec among the video facts here.
 */
private fun playerSlotOf(group: String): StreamBadgeSlot {
    val slot = slotOf(group)
    return if (slot == StreamBadgeSlot.CODEC && "audio" in group.lowercase()) StreamBadgeSlot.AUDIO else slot
}

/** Keeps the media badges, video facts first, then audio, each in slot order (stable within a slot). */
internal fun orderPlayerBadges(badges: List<StreamBadge>): List<StreamBadge> {
    val order = playerVideoSlots + playerAudioSlots
    return badges
        .map { it to order.indexOf(playerSlotOf(it.group)) }
        .filter { (_, index) -> index >= 0 }
        .sortedBy { (_, index) -> index }
        .map { (badge, _) -> badge }
}

@Composable
internal fun PlayerBadges(
    badges: List<StreamBadge>,
    modifier: Modifier = Modifier,
) {
    Layout(
        content = { badges.forEach { StreamBadgeImage(badge = it, size = StreamBadgeChipSize.PLAYER) } },
        modifier = modifier,
    ) { measurables, constraints ->
        val gap = 4.dp.roundToPx()
        val placeables = measurables.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }
        var width = 0
        var visibleCount = 0
        for (placeable in placeables) {
            val next = if (visibleCount == 0) placeable.width else width + gap + placeable.width
            if (next > constraints.maxWidth) break
            width = next
            visibleCount++
        }
        val visible = placeables.take(visibleCount)
        val height = visible.maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            var x = 0
            visible.forEach { placeable ->
                placeable.placeRelative(x, (height - placeable.height) / 2)
                x += placeable.width + gap
            }
        }
    }
}
