package com.nuvio.app.features.playback.enhancements

/** The decoded picture and the area it is drawn in; the drawn size is 0 while unknown. */
data class StreamFacts(
    val width: Int,
    val height: Int,
    val drawnWidth: Int = 0,
    val drawnHeight: Int = 0,
    val hdr: Boolean = false,
    val sourceFps: Double? = null,
) {
    private val scaleX get() = drawnWidth.toDouble() / width
    private val scaleY get() = drawnHeight.toDouble() / height
    val sized: Boolean get() = width > 0 && height > 0 && drawnWidth > 0 && drawnHeight > 0
    val scale: Double get() = minOf(scaleX, scaleY)
    /** The player's enlarging scaler draws the picture. */
    val enlarged: Boolean get() = scale >= 0.999 && maxOf(scaleX, scaleY) > 1.001
}

/** What is known about the title, the computer and this playback when the features are resolved. */
data class EnhancementFacts(
    /** From the title's Animation choice or its metadata; both false when unknown. */
    val animation: Boolean = false,
    val liveAction: Boolean = false,
    /** Features this computer or stream cannot run, with the reason. */
    val unavailable: Map<EnhancementFeature, String> = emptyMap(),
    /** Features that cost too much in this video (live measurement). */
    val tooExpensive: Set<EnhancementFeature> = emptySet(),
    /** An integrated graphics processor on mpv's fast profile: Auto adds no image processing. */
    val fastProfile: Boolean = false,
    /** Null until the first picture is decoded. */
    val stream: StreamFacts? = null,
    /** Features the player or their own engine stopped in this video, with the reason. */
    val stopped: Map<EnhancementFeature, String> = emptyMap(),
    /** Features that prepare something first and leave the picture to others meanwhile. */
    val waiting: Set<EnhancementFeature> = emptySet(),
)

data class EnhancementDecision(
    /** Features the player is set up for. */
    val running: Set<EnhancementFeature>,
    /** Why a feature that is On or on Auto does not run. */
    val notes: Map<EnhancementFeature, String>,
    val recommended: Set<EnhancementFeature>,
    /** Members of [running] that do nothing at the moment. */
    val idle: Set<EnhancementFeature> = emptySet(),
    /** Members of [running] that suit the picture as it is now; a refused one stays, to be tried again. */
    val fitting: Set<EnhancementFeature> = running,
) {
    val active: Set<EnhancementFeature> get() = running - idle
    val path: GraphicsPath get() = pathOf(running) ?: GraphicsPath.Ordinary
}

/** The player [features] need; with SVP and RTX together that is SVP's, which RTX joins. */
internal fun pathOf(features: Set<EnhancementFeature>): GraphicsPath? {
    val paths = features.mapNotNull { it.path }
    return paths.firstOrNull { it != GraphicsPath.Rtx } ?: paths.firstOrNull()
}

/** Decides what runs (spec E1-E4, E7). Pure, so every rule is covered by a host test. */
object EnhancementResolver {
    /** Sources at or above this rate are not interpolated. */
    const val HIGH_FRAME_RATE = 47.0
    /** FSRCNNX's own condition for running, on both axes. */
    private const val FSRCNNX_SCALE = 1.3
    /** Below this player_bridge.cpp leaves RTX VSR out. */
    private const val RTX_SCALE = 1.1
    private const val NOT_ENLARGED = "The picture is not enlarged here"

    /** Why [feature] has nothing to do with this picture at its present size; null when it has, or not known yet. */
    fun unsuitable(feature: EnhancementFeature, stream: StreamFacts?): String? {
        if (stream == null) return null
        return when (feature) {
            EnhancementFeature.Svp, EnhancementFeature.OpticalFlow ->
                "The video already has a high frame rate".takeIf { (stream.sourceFps ?: 0.0) >= HIGH_FRAME_RATE }
            EnhancementFeature.AnimeJaNai -> when {
                maxOf(stream.width, stream.height) >= 3840 || minOf(stream.width, stream.height) >= 2160 -> "The video is 4K already"
                stream.hdr -> "Not available for HDR and Dolby Vision"
                else -> NOT_ENLARGED.takeIf { stream.sized && stream.scale <= 1.0 }
            }
            EnhancementFeature.EwaLanczos, EnhancementFeature.AntiRinging -> NOT_ENLARGED.takeIf { stream.sized && !stream.enlarged }
            EnhancementFeature.Fsrcnnx -> "Works where the picture is enlarged more than 1.3 times".takeIf { stream.sized && stream.scale <= FSRCNNX_SCALE }
            EnhancementFeature.RtxVsr -> NOT_ENLARGED.takeIf { stream.sized && stream.scale < RTX_SCALE }
            EnhancementFeature.RtxHdr -> "The video is HDR already".takeIf { stream.hdr }
            EnhancementFeature.Debanding, EnhancementFeature.Sharpening -> null
        }
    }

    /** A window size can change at any time, so a player set up for [feature] is kept for it. */
    private fun mayFitLater(feature: EnhancementFeature, stream: StreamFacts?): Boolean =
        feature.path != null && unsuitable(feature, stream?.copy(drawnWidth = 0, drawnHeight = 0)) == null

    fun resolve(choices: EnhancementChoices, facts: EnhancementFacts): EnhancementDecision {
        val notes = mutableMapOf<EnhancementFeature, String>()
        val running = linkedSetOf<EnhancementFeature>()
        val idle = mutableSetOf<EnhancementFeature>()
        fun fitting() = running.filterTo(linkedSetOf()) { unsuitable(it, facts.stream) == null }
        fun use(feature: EnhancementFeature) {
            running += feature
            val reason = unsuitable(feature, facts.stream) ?: facts.stopped[feature]
            if (reason != null) notes[feature] = reason
            if (reason != null || feature in facts.waiting) idle += feature
        }
        EnhancementFeature.entries.filter { choices[it] == EnhancementChoice.On }.forEach { feature ->
            val reason = facts.unavailable[feature]
            if (reason != null) notes[feature] = reason else use(feature)
        }
        // Later candidates build on earlier ones (anti-ringing belongs to the scaler).
        for (feature in AUTO_ORDER) {
            if (choices[feature] != EnhancementChoice.Auto) continue
            // An upscaler that does nothing leaves the picture to the player's own scaler.
            val rival = running.firstOrNull { it.conflictsWith(feature) && !(feature.path == null && it in idle) }
            val unsuitable = unsuitable(feature, facts.stream)
            when {
                rival != null -> notes[feature] = "${rival.label} is used"
                !suits(feature, choices, facts) -> unsuitedNote(feature, choices, facts)?.let { notes[feature] = it }
                facts.unavailable[feature] != null -> notes[feature] = facts.unavailable.getValue(feature)
                feature in facts.tooExpensive -> notes[feature] = "Left out: with it, frames were lost in this video"
                unsuitable != null && !mayFitLater(feature, facts.stream) -> notes[feature] = unsuitable
                feature == EnhancementFeature.AntiRinging && !hasScaler(fitting()) -> Unit
                else -> use(feature)
            }
        }
        return EnhancementDecision(running, notes, recommended(choices, facts), idle, fitting())
    }

    /** What Auto would run if every feature were on Auto. */
    private fun recommended(choices: EnhancementChoices, facts: EnhancementFacts): Set<EnhancementFeature> {
        val chosen = linkedSetOf<EnhancementFeature>()
        AUTO_ORDER.forEach { feature ->
            val fits = suits(feature, choices, facts) && facts.unavailable[feature] == null && feature !in facts.tooExpensive &&
                facts.stopped[feature] == null && unsuitable(feature, facts.stream) == null
            if (fits && chosen.none { it.conflictsWith(feature) } && (feature != EnhancementFeature.AntiRinging || hasScaler(chosen))) {
                chosen += feature
            }
        }
        return chosen
    }

    private fun hasScaler(running: Set<EnhancementFeature>): Boolean =
        EnhancementFeature.EwaLanczos in running || EnhancementFeature.Fsrcnnx in running

    private fun unsuitedNote(feature: EnhancementFeature, choices: EnhancementChoices, facts: EnhancementFacts): String? = when {
        feature == EnhancementFeature.Svp && choices.autoMotion != feature -> "Auto uses ${choices.autoMotion.label} here"
        feature != choices.autoMotion && feature != EnhancementFeature.AnimeJaNai -> null
        !facts.animation && !facts.liveAction -> "Not known whether this title is animation"
        feature == EnhancementFeature.AnimeJaNai -> "Auto uses it for animation"
        else -> "Auto uses it for live action"
    }

    private fun suits(feature: EnhancementFeature, choices: EnhancementChoices, facts: EnhancementFacts): Boolean = when (feature) {
        EnhancementFeature.AnimeJaNai -> facts.animation
        EnhancementFeature.Svp, EnhancementFeature.OpticalFlow -> facts.liveAction && feature == choices.autoMotion
        EnhancementFeature.EwaLanczos, EnhancementFeature.AntiRinging -> !facts.fastProfile
        EnhancementFeature.Debanding -> facts.animation && !facts.fastProfile
        else -> false
    }

    private val AUTO_ORDER = listOf(
        EnhancementFeature.AnimeJaNai,
        EnhancementFeature.Svp,
        EnhancementFeature.OpticalFlow,
        EnhancementFeature.Fsrcnnx,
        EnhancementFeature.RtxVsr,
        EnhancementFeature.EwaLanczos,
        EnhancementFeature.AntiRinging,
        EnhancementFeature.Debanding,
        EnhancementFeature.Sharpening,
        EnhancementFeature.RtxHdr,
    )
}
