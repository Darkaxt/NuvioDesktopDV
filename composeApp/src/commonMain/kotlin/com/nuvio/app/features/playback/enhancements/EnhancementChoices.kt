package com.nuvio.app.features.playback.enhancements

/** Groups of the player's Enhancements menu (docs/ENHANCEMENTS_MENU_SPEC.md). */
enum class EnhancementGroup { Motion, Upscaling, Image }

/** What the native player must be started with for a feature. */
enum class GraphicsPath {
    Ordinary, CopyBack, VulkanDecode, AnimeJaNai, Rtx;

    /** RTX's filter also takes the frames SVP made (both draw through Direct3D 11); the other paths need Vulkan. */
    fun worksWith(other: GraphicsPath): Boolean = this == other || setOf(this, other) == setOf(CopyBack, Rtx)
}

enum class EnhancementFeature(
    val id: String,
    val group: EnhancementGroup,
    /** Product name; the plain image options are named by string resources. */
    val label: String,
    val path: GraphicsPath? = null,
) {
    Svp("svp", EnhancementGroup.Motion, "SVP 4", GraphicsPath.CopyBack),
    OpticalFlow("optical_flow", EnhancementGroup.Motion, "NVIDIA Optical Flow", GraphicsPath.VulkanDecode),
    EwaLanczos("ewa_lanczos", EnhancementGroup.Upscaling, "EWA Lanczos Sharp"),
    Fsrcnnx("fsrcnnx", EnhancementGroup.Upscaling, "FSRCNNX"),
    RtxVsr("rtx_vsr", EnhancementGroup.Upscaling, "NVIDIA RTX VSR", GraphicsPath.Rtx),
    AnimeJaNai("animejanai", EnhancementGroup.Upscaling, "AnimeJaNai", GraphicsPath.AnimeJaNai),
    AntiRinging("anti_ringing", EnhancementGroup.Image, "Anti-ringing"),
    Debanding("debanding", EnhancementGroup.Image, "Debanding"),
    Sharpening("sharpening", EnhancementGroup.Image, "Sharpening"),
    RtxHdr("rtx_hdr", EnhancementGroup.Image, "NVIDIA RTX HDR", GraphicsPath.Rtx),
    ;

    /** One motion engine and one upscaler at a time, and graphics paths that work together. */
    fun conflictsWith(other: EnhancementFeature): Boolean = when {
        this == other -> false
        group == other.group && group != EnhancementGroup.Image -> true
        else -> path != null && other.path != null && !path.worksWith(other.path)
    }

    companion object {
        fun ofId(id: String): EnhancementFeature? = entries.firstOrNull { it.id == id }
    }
}

enum class EnhancementChoice { Auto, On, Off }

/** The user's choice per feature; a feature without an entry is on Auto. */
data class EnhancementChoices(
    private val values: Map<EnhancementFeature, EnhancementChoice> = emptyMap(),
    /** Interpolate to the display's refresh rate divided by this; 0 is Auto. */
    val targetDivisor: Int = 0,
    /**
     * The motion engine Auto uses for live action: SVP, or Optical Flow for someone whose earlier setting
     * was that engine, until SVP is chosen here.
     */
    val autoMotion: EnhancementFeature = EnhancementFeature.Svp,
) {
    operator fun get(feature: EnhancementFeature): EnhancementChoice = values[feature] ?: EnhancementChoice.Auto

    /** On or Auto. */
    fun uses(feature: EnhancementFeature): Boolean = this[feature] != EnhancementChoice.Off

    /** Motion and AnimeJaNai on Auto go by the title's Animation choice; otherwise it steers nothing. */
    val useAnimationChoice: Boolean
        get() = this[autoMotion] == EnhancementChoice.Auto || this[EnhancementFeature.AnimeJaNai] == EnhancementChoice.Auto

    /** The latest On wins: a conflicting On goes back to Auto. An Off is never touched. */
    fun choose(feature: EnhancementFeature, choice: EnhancementChoice): EnhancementChoices {
        val kept = if (choice == EnhancementChoice.On) {
            values.filterNot { (other, value) -> value == EnhancementChoice.On && other.conflictsWith(feature) }
        } else {
            values
        }
        return copy(
            values = kept - feature + if (choice == EnhancementChoice.Auto) emptyMap() else mapOf(feature to choice),
            autoMotion = if (feature == EnhancementFeature.Svp && choice != EnhancementChoice.Off) feature else autoMotion,
        )
    }

    fun chooseTarget(divisor: Int): EnhancementChoices = copy(targetDivisor = divisor.takeIf { it in 1..MAX_TARGET_DIVISOR } ?: 0)

    fun encode(): String = values.entries.sortedBy { it.key.ordinal }
        .map { "${it.key.id}=${it.value.name.lowercase()}" }
        .plus(if (targetDivisor == 0) emptyList() else listOf("$TARGET_RATE_ID=$targetDivisor"))
        .plus(if (autoMotion == EnhancementFeature.Svp) emptyList() else listOf("$AUTO_MOTION_ID=${autoMotion.id}"))
        .joinToString(";")

    companion object {
        const val MAX_TARGET_DIVISOR = 4
        const val TARGET_RATE_ID = "target_fps"
        private const val AUTO_MOTION_ID = "auto_motion"

        /** Unknown features and values (another version) are left out. */
        fun decode(text: String): EnhancementChoices = text.split(';').fold(EnhancementChoices()) { choices, entry ->
            val feature = EnhancementFeature.ofId(entry.substringBefore('='))
            val choice = EnhancementChoice.entries.firstOrNull { it.name.lowercase() == entry.substringAfter('=', "") }
            when {
                entry.startsWith("$TARGET_RATE_ID=") -> choices.chooseTarget(entry.substringAfter('=').toIntOrNull() ?: 0)
                entry == "$AUTO_MOTION_ID=${EnhancementFeature.OpticalFlow.id}" -> choices.copy(autoMotion = EnhancementFeature.OpticalFlow)
                feature == null || choice == null -> choices
                else -> choices.choose(feature, choice)
            }
        }

        /**
         * Takes over the switches that existed before this menu. SVP and AnimeJaNai kept RTX off for their
         * videos; an On would now win over them, so RTX stays On only where neither was in use. Automatic motion
         * with Optical Flow stays automatic: it left animation and unknown titles alone.
         */
        fun fromEarlierSwitches(
            svpAutomatic: Boolean,
            opticalFlow: Boolean,
            animeJaNaiAutomatic: Boolean,
            rtxVsr: Boolean,
            rtxHdr: Boolean,
        ): EnhancementChoices {
            var choices = EnhancementChoices()
            fun set(feature: EnhancementFeature, choice: EnhancementChoice) { choices = choices.choose(feature, choice) }
            if (!svpAutomatic) set(EnhancementFeature.Svp, EnhancementChoice.Off)
            if (svpAutomatic && opticalFlow) choices = choices.copy(autoMotion = EnhancementFeature.OpticalFlow)
            if (!animeJaNaiAutomatic) set(EnhancementFeature.AnimeJaNai, EnhancementChoice.Off)
            if (!svpAutomatic && !animeJaNaiAutomatic) {
                if (rtxVsr) set(EnhancementFeature.RtxVsr, EnhancementChoice.On)
                if (rtxHdr) set(EnhancementFeature.RtxHdr, EnhancementChoice.On)
            }
            return choices
        }
    }
}
