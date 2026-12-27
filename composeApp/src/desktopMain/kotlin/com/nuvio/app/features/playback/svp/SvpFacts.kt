package com.nuvio.app.features.playback.svp

import com.nuvio.app.features.playback.animejanai.EnhancementStatus
import com.nuvio.app.features.player.InterpolationBackend

/**
 * Everything the player panel says about interpolation in this video. [SvpSession] changes these facts
 * and never writes status text itself; [toStatus] is the only place that does.
 */
internal data class SvpFacts(
    /** Null when the video has no interpolation planned. */
    val backend: InterpolationBackend? = null,
    val activity: Activity = Activity.WaitingForVideo,
    /** Turned off by the user, not by a failure. */
    val switchedOff: Boolean = false,
    /** Why it stopped for this video; kept until the user presses the switch. */
    val failure: String? = null,
    /** Why the planner leaves this picture alone. */
    val skipped: String? = null,
    val picture: Picture? = null,
    val targetFps: Double? = null,
    /** The measured frame drops after which a lower target is being chosen. */
    val loweringAfter: String? = null,
    val warning: String? = null,
) {
    data class Picture(val width: Int, val height: Int, val fps: Double?)

    enum class Activity { WaitingForVideo, TurningOn, Starting, Interpolating }

    private val stopped: Boolean get() = backend == null || failure != null || switchedOff || skipped != null

    val isActive: Boolean get() = !stopped && activity == Activity.Interpolating

    /** The user pressed the switch: a failure is forgotten, and turning on starts over. */
    fun onSwitched(on: Boolean): SvpFacts =
        if (on) SvpFacts(backend, Activity.TurningOn) else copy(switchedOff = true, failure = null, warning = null)

    fun toStatus(): EnhancementStatus {
        if (backend == null) return EnhancementStatus.Off
        val (kind, reason) = when {
            failure != null -> EnhancementStatus.Kind.Failed to failure
            switchedOff -> EnhancementStatus.Kind.Skipped to "Turned off"
            skipped != null -> EnhancementStatus.Kind.Skipped to skipped
            else -> when (activity) {
                Activity.WaitingForVideo -> EnhancementStatus.Kind.Pending to "Waiting for video"
                Activity.TurningOn -> EnhancementStatus.Kind.Pending to "Turning on"
                Activity.Starting -> EnhancementStatus.Kind.Pending to "Starting"
                Activity.Interpolating -> EnhancementStatus.Kind.Active to
                    (loweringAfter?.let { "Lowering the target after frame drops ($it)" } ?: "Interpolating with ${backend.label}")
            }
        }
        return EnhancementStatus(
            kind, reason,
            inputWidth = picture?.width, inputHeight = picture?.height, sourceFps = picture?.fps,
            outputFps = targetFps.takeIf { !stopped },
            warning = warning,
        )
    }
}
