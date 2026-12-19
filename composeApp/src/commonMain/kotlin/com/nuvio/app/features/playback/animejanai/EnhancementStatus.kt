package com.nuvio.app.features.playback.animejanai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Enhancement status for the player panel. */
data class EnhancementStatus(
    val kind: Kind,
    val reason: String? = null,
    val slot: Int? = null,
    val inputWidth: Int? = null,
    val inputHeight: Int? = null,
    val outputWidth: Int? = null,
    val outputHeight: Int? = null,
    /** Source and output frame rates (SVP). */
    val sourceFps: Double? = null,
    val outputFps: Double? = null,
    /** Advice from the latest evaluation (SVP fell behind at its lowest target). */
    val warning: String? = null,
) {
    enum class Kind { Off, Pending, Active, Skipped, PreparationRequired, Failed }

    companion object {
        val Off = EnhancementStatus(Kind.Off)
    }
}

/** Status of the currently attached player's enhancement session; null when none is attached. */
object ActivePlaybackEnhancement {
    val status = MutableStateFlow<StateFlow<EnhancementStatus>?>(null)

    /** SVP interpolation status of the attached player; null when none is attached. */
    val svpStatus = MutableStateFlow<StateFlow<EnhancementStatus>?>(null)

    /** Per-video interpolation switch of the attached player; null when none is attached. */
    val interpolationSwitch = MutableStateFlow<InterpolationSwitch?>(null)
}

/** Turns interpolation on or off for the current video only. */
interface InterpolationSwitch {
    /** On or off for the current video; null when the video has no interpolation plan. */
    val enabled: StateFlow<Boolean?>
    fun set(enabled: Boolean)
}
