package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.PlayerPlaybackSnapshot

/**
 * The same video opened again (another kind of player for its enhancements). Until the new player has
 * loaded it, the app keeps seeing the state [before], so no progress is saved as zero.
 */
internal class ReopenedStream(val before: PlayerPlaybackSnapshot) {
    /** The new native player exists; until then the readings come from the old one or from none. */
    @Volatile var attached = false

    /** What to report instead of [current]; null once the new player has taken over. */
    fun heldSnapshot(current: PlayerPlaybackSnapshot): PlayerPlaybackSnapshot? {
        val loaded = attached && !current.isLoading && (before.durationMs <= 0 || current.durationMs > 0)
        return if (loaded) null else before.copy(isLoading = true, isPlaying = false)
    }
}

/** The player has a place in the video; stalls and streams without a length say nothing about that. */
internal fun hasStarted(property: (String) -> String): Boolean = property("time-pos").isNotBlank()

/** Where the video goes on; a live stream has no length and joins again at its live edge. */
internal fun resumePositionMs(before: PlayerPlaybackSnapshot): Long =
    if (before.durationMs > 0) before.positionMs.coerceAtLeast(0L) else 0L

/** mpv start options that keep the tracks and the speed; an external subtitle is added again after loading. */
internal fun resumeOptions(externalSubtitle: Boolean, property: (String) -> String): List<String> =
    listOf("aid", "sid", "speed", "sub-visibility").mapNotNull { name ->
        val value = if (name == "sid" && externalSubtitle) "no" else property(name).trim()
        if (value.isEmpty() || value == "auto") null else "$name=$value"
    }
