package com.nuvio.app.features.playback.classification

import com.nuvio.app.core.sync.AccountWrites
import com.nuvio.app.features.player.desktop.DesktopHostOs

/** AnimeJaNai/SVP enhancements are Windows-only, so the toggle is shown only there. */
internal actual fun platformAnimationToggleRepository(): AnimationToggleRepository? =
    if (DesktopHostOs.current == DesktopHostOs.WINDOWS) DesktopAnimationToggles.repository else null

/**
 * Toggle state of the playing [title] for a stream start, classified from the facts the player
 * published. When nothing classifies the title yet (no explicit choice, no metadata), waits up to
 * [FACTS_WAIT_MILLIS] for the player's metadata so the title never needs a second start.
 */
internal suspend fun playbackToggleState(
    profileId: String,
    title: com.nuvio.app.features.player.ActivePlaybackTitle.Value,
): kotlinx.coroutines.flow.StateFlow<AnimationToggleState> {
    val account = AccountWrites.ticket()
    val toggles = DesktopAnimationToggles.repository
    toggles.load(profileId)
    val canonical = CanonicalTitle.of(title.parentMetaId, title.parentMetaType)
    val state = toggles.state(profileId, canonical, title.facts)
    if (title.facts == null && state.value.explicitValue == null && state.value.classification.animationEvidence == null) {
        val deadline = System.currentTimeMillis() + FACTS_WAIT_MILLIS
        while (System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(100)
            val latest = com.nuvio.app.features.player.ActivePlaybackTitle.current
            if (latest == null || latest.parentMetaId != title.parentMetaId) break
            val facts = latest.facts ?: continue
            toggles.observeFacts(profileId, canonical, facts, account)
            break
        }
    }
    return state
}

private const val FACTS_WAIT_MILLIS = 3_000L
