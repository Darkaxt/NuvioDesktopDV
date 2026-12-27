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
