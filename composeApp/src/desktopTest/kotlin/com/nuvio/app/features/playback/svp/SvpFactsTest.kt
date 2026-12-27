package com.nuvio.app.features.playback.svp

import com.nuvio.app.features.playback.animejanai.EnhancementStatus
import com.nuvio.app.features.playback.animejanai.EnhancementStatus.Kind
import com.nuvio.app.features.player.InterpolationBackend
import kotlin.test.Test
import kotlin.test.assertEquals

class SvpFactsTest {
    private val picture = SvpFacts.Picture(3840, 2160, 23.976)
    private val starting = SvpFacts(InterpolationBackend.Svp, SvpFacts.Activity.Starting, picture = picture, targetFps = 60.0, warning = "w")
    private val running = starting.copy(activity = SvpFacts.Activity.Interpolating)
    private val lowering = running.copy(loweringAfter = "9 drops")
    private val name = InterpolationBackend.Svp.label

    private fun status(kind: Kind, reason: String, seen: Boolean = true, output: Double? = null, warning: String? = null) =
        EnhancementStatus(
            kind, reason,
            inputWidth = 3840.takeIf { seen }, inputHeight = 2160.takeIf { seen }, sourceFps = 23.976.takeIf { seen },
            outputFps = output, warning = warning,
        )

    @Test
    fun `every state has its status`() {
        val waiting = SvpFacts(InterpolationBackend.Svp)
        listOf(
            SvpFacts() to EnhancementStatus.Off,
            waiting to status(Kind.Pending, "Waiting for video", seen = false),
            waiting.copy(switchedOff = true) to status(Kind.Skipped, "Turned off", seen = false),
            waiting.copy(skipped = "Already smooth", picture = picture) to status(Kind.Skipped, "Already smooth"),
            starting to status(Kind.Pending, "Starting", output = 60.0, warning = "w"),
            running to status(Kind.Active, "Interpolating with $name", output = 60.0, warning = "w"),
            lowering to status(Kind.Active, "Lowering the target after frame drops (9 drops)", output = 60.0, warning = "w"),
            running.copy(failure = "Stopped") to status(Kind.Failed, "Stopped", warning = "w"),
            // The user's switch: off keeps the picture facts, on starts over, and both forget a failure.
            running.onSwitched(false) to status(Kind.Skipped, "Turned off"),
            running.copy(failure = "Stopped").onSwitched(false) to status(Kind.Skipped, "Turned off"),
            running.copy(failure = "Stopped").onSwitched(true) to status(Kind.Pending, "Turning on", seen = false),
        ).forEach { (facts, expected) -> assertEquals(expected, facts.toStatus(), "$facts") }
    }

    @Test
    fun `only a running filter counts as active`() {
        assertEquals(listOf(true, true, false, false, false), listOf(running, lowering, starting, running.copy(failure = "x"), running.onSwitched(false)).map { it.isActive })
    }
}
