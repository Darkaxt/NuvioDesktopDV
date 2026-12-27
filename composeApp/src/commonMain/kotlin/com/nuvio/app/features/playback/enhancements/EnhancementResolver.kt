package com.nuvio.app.features.playback.enhancements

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
)

data class EnhancementDecision(
    val running: Set<EnhancementFeature>,
    /** Why a feature that is On or on Auto does not run. */
    val notes: Map<EnhancementFeature, String>,
    val recommended: Set<EnhancementFeature>,
) {
    val path: GraphicsPath get() = pathOf(running) ?: GraphicsPath.Ordinary
}

/** The player [features] need; with SVP and RTX together that is SVP's, which RTX joins. */
internal fun pathOf(features: Set<EnhancementFeature>): GraphicsPath? {
    val paths = features.mapNotNull { it.path }
    return paths.firstOrNull { it != GraphicsPath.Rtx } ?: paths.firstOrNull()
}

/** Decides what runs (spec E1-E4, E7). Pure, so every rule is covered by a host test. */
object EnhancementResolver {
    fun resolve(choices: EnhancementChoices, facts: EnhancementFacts): EnhancementDecision {
        val notes = mutableMapOf<EnhancementFeature, String>()
        val running = linkedSetOf<EnhancementFeature>()
        EnhancementFeature.entries.filter { choices[it] == EnhancementChoice.On }.forEach { feature ->
            val reason = facts.unavailable[feature]
            if (reason != null) notes[feature] = reason else running += feature
        }
        // Later candidates build on earlier ones (anti-ringing belongs to the scaler).
        for (feature in AUTO_ORDER) {
            if (choices[feature] != EnhancementChoice.Auto) continue
            val rival = running.firstOrNull { it.conflictsWith(feature) }
            when {
                rival != null -> notes[feature] = "${rival.label} is used"
                !suits(feature, facts) -> unsuitedNote(feature, facts)?.let { notes[feature] = it }
                facts.unavailable[feature] != null -> notes[feature] = facts.unavailable.getValue(feature)
                feature in facts.tooExpensive -> notes[feature] = "Too expensive for this video"
                feature == EnhancementFeature.AntiRinging && !hasScaler(running) -> Unit
                else -> running += feature
            }
        }
        return EnhancementDecision(running, notes, recommended(facts))
    }

    /** What Auto would run if every feature were on Auto. */
    private fun recommended(facts: EnhancementFacts): Set<EnhancementFeature> {
        val chosen = linkedSetOf<EnhancementFeature>()
        AUTO_ORDER.forEach { feature ->
            val fits = suits(feature, facts) && facts.unavailable[feature] == null && feature !in facts.tooExpensive
            if (fits && chosen.none { it.conflictsWith(feature) } && (feature != EnhancementFeature.AntiRinging || hasScaler(chosen))) {
                chosen += feature
            }
        }
        return chosen
    }

    private fun hasScaler(running: Set<EnhancementFeature>): Boolean =
        EnhancementFeature.EwaLanczos in running || EnhancementFeature.Fsrcnnx in running

    private fun unsuitedNote(feature: EnhancementFeature, facts: EnhancementFacts): String? = when {
        feature != EnhancementFeature.Svp && feature != EnhancementFeature.AnimeJaNai -> null
        !facts.animation && !facts.liveAction -> "Not known whether this title is animation"
        feature == EnhancementFeature.Svp -> "Auto uses it for live action"
        else -> "Auto uses it for animation"
    }

    private fun suits(feature: EnhancementFeature, facts: EnhancementFacts): Boolean = when (feature) {
        EnhancementFeature.AnimeJaNai -> facts.animation
        EnhancementFeature.Svp -> facts.liveAction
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
