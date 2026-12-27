package com.nuvio.app.features.playback.enhancements

import com.nuvio.app.features.playback.enhancements.EnhancementFeature.*
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.desktop.ReopenedStream
import com.nuvio.app.features.player.desktop.hasStarted
import com.nuvio.app.features.player.desktop.resumeOptions
import com.nuvio.app.features.player.desktop.resumePositionMs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EnhancementPlaybackTest {
    private val base = BaseImageOptions("spline36", "yes")
    private fun options(running: Set<EnhancementFeature>, original: Boolean = false) =
        ImageOptions.of(running, base, { it.id }, original)

    @Test
    fun imageOptionsReturnToThePlayersOwnWhenEverythingIsOff() {
        assertEquals("spline36", options(emptySet())["scale"])
        assertEquals("", options(emptySet())["glsl-shaders"])
        val all = options(setOf(Fsrcnnx, AntiRinging, Sharpening, Debanding))
        assertEquals("ewa_lanczossharp", all["scale"])
        assertEquals("fsrcnnx;sharpening", all["glsl-shaders"])
        assertEquals("yes", all["deband"])
        assertEquals(options(emptySet()), options(setOf(EwaLanczos, Debanding), original = true))
    }

    @Test
    fun onlyAnotherKindOfPlayerNeedsReopening() {
        val svpPlayer = EnhancementStartPlan(path = GraphicsPath.CopyBack)
        assertFalse(svpPlayer.needsReopenFor(setOf(Svp, Fsrcnnx)))
        assertFalse(svpPlayer.needsReopenFor(setOf(Fsrcnnx)), "turning SVP off is live")
        assertTrue(svpPlayer.needsReopenFor(setOf(AnimeJaNai)))
        assertTrue(EnhancementStartPlan().needsReopenFor(setOf(Svp)))
        val rtx = EnhancementStartPlan(path = GraphicsPath.Rtx, rtxVsr = true)
        assertTrue(rtx.needsReopenFor(emptySet()))
        assertTrue(rtx.needsReopenFor(setOf(RtxVsr, RtxHdr)))
        assertTrue(rtx.needsReopenFor(setOf(Svp, RtxVsr)))
        val both = EnhancementStartPlan(path = GraphicsPath.CopyBack, rtxVsr = true)
        assertFalse(both.needsReopenFor(setOf(Svp, RtxVsr)))
        assertFalse(both.needsReopenFor(setOf(RtxVsr)), "turning SVP off is live here too")
        assertTrue(both.needsReopenFor(setOf(Svp)))
    }

    @Test
    fun aRefusedSettingIsNotTakenForApplied() {
        var accepts = false
        val sent = mutableListOf<String>()
        val options = AppliedOptions { _, value -> sent += value; if (accepts) 0 else -4 }
        options.apply(mapOf("glsl-shaders" to "a"), retry = false)
        options.apply(mapOf("glsl-shaders" to "a"), retry = false)
        assertEquals(listOf("a"), sent, "not at every tick")
        assertEquals(setOf("glsl-shaders"), options.refused)
        accepts = true
        options.apply(mapOf("glsl-shaders" to "a"), retry = true)
        assertEquals(emptySet(), options.refused)
        accepts = false
        options.apply(mapOf("glsl-shaders" to ""), retry = false)
        accepts = true
        options.apply(mapOf("glsl-shaders" to "a"), retry = false)
        assertEquals(emptySet(), options.refused, "still what the player has")
    }

    @Test
    fun aRefusedPlayerFallsBackStepByStepToTheOrdinaryOne() {
        val enhancements = PlayerEnhancements(store = null, reopen = {})
        val both = EnhancementStartPlan(path = GraphicsPath.CopyBack, rtxVsr = true)
        val svpOnly = assertNotNull(enhancements.planAfterRefusal(both, "refused"))
        assertEquals(EnhancementStartPlan(path = GraphicsPath.CopyBack), svpOnly)
        val ordinary = assertNotNull(enhancements.planAfterRefusal(svpOnly, "refused"))
        assertEquals(EnhancementStartPlan(), ordinary)
        assertNull(enhancements.planAfterRefusal(ordinary, "refused"))
    }

    @Test
    fun aChoiceTakenBackCancelsTheReopening() {
        val store = object : EnhancementChoiceStore {
            override val choices = MutableStateFlow(EnhancementChoices())
            override fun choose(feature: EnhancementFeature, choice: EnhancementChoice) { choices.value = choices.value.choose(feature, choice) }
            override fun chooseTargetRate(divisor: Int) = Unit
        }
        val enhancements = PlayerEnhancements(store = store, reopen = {})
        store.choose(RtxVsr, EnhancementChoice.On)
        assertTrue(assertNotNull(enhancements.planToReopen()).rtxVsr)
        store.choose(RtxHdr, EnhancementChoice.On)
        assertTrue(enhancements.latestPlan(EnhancementStartPlan(path = GraphicsPath.Rtx, rtxVsr = true)).rtxHdr, "chosen while the old player closed")
        val opticalFlow = EnhancementStartPlan(path = GraphicsPath.VulkanDecode)
        assertEquals(GraphicsPath.Rtx, enhancements.latestPlan(opticalFlow).path)
        store.choose(RtxVsr, EnhancementChoice.Off)
        store.choose(RtxHdr, EnhancementChoice.Off)
        assertNull(enhancements.planToReopen())
        assertEquals(GraphicsPath.Ordinary, enhancements.latestPlan(opticalFlow).path, "an engine turned off meanwhile is not started")
    }

    @Test
    fun anotherLoadOrAJumpStartsTheMeasurementAgain() {
        val watch = LoadWatch()
        assertTrue(watch.changed("ewa"))
        assertFalse(watch.changed("ewa"))
        assertTrue(watch.changed("fsrcnnx"))
        assertTrue(watch.jumped(10.0, 1.0, 0))
        assertFalse(watch.jumped(11.0, 1.0, 1_000))
        assertFalse(watch.jumped(12.5, 1.5, 2_000))
        assertTrue(watch.jumped(60.0, 1.0, 3_000), "a seek between two readings")
    }

    @Test
    fun onlyAPlaceInTheVideoCountsAsStarted() {
        assertFalse(hasStarted { "" })
        assertTrue(hasStarted { if (it == "time-pos") "812.4" else "" }, "a live channel that buffers has no length but a place")
    }

    private fun PerformanceWindow.play(seconds: Int, lostPerSecond: Int, gpu: Double): PerformanceReport? {
        var report: PerformanceReport? = null
        for (second in 0..seconds) {
            report = add(PerformanceSample(second * 1000L, second.toLong() * lostPerSecond, 0, 165.0, gpu))
        }
        return report
    }

    @Test
    fun adviceNeedsLostFramesAndABusyGraphicsCard() {
        fun judged(seconds: Int, lost: Int, gpu: Double) = PerformanceWindow().run { drawingIsTooSlow(assertNotNull(play(seconds, lost, gpu))) }
        assertTrue(judged(12, 20, 5.0))
        assertFalse(judged(12, 0, 5.0), "a long frame time without losses")
        assertFalse(judged(12, 20, 1.0), "losses the drawing did not cause")
        assertFalse(judged(4, 20, 5.0), "too short to judge")
        fun fine(seconds: Int, lost: Int) = PerformanceWindow().run { isFine(assertNotNull(play(seconds, lost, 5.0))) }
        assertTrue(fine(12, 0), "a warning ends after a whole clean window")
        assertFalse(fine(4, 0) || fine(12, 20))
        fun room(lost: Int, gpu: Double) = PerformanceWindow().run { hasRoom(assertNotNull(play(12, lost, gpu))) }
        assertTrue(room(0, 1.5))
        assertFalse(room(1, 1.5))
        assertFalse(room(0, 4.0))
    }

    @Test
    fun aRestartedCounterStartsTheWindowAgain() {
        val window = PerformanceWindow()
        window.play(12, 20, 5.0)
        assertNull(window.add(PerformanceSample(13_000, 0, 0, 165.0, 5.0)))
    }

    @Test
    fun drawingTimeComesFromTheNewFramesPasses() {
        assertEquals(2.5, PerformanceWindow.gpuMillis("""{"fresh":[{"avg":1000000},{"avg":1500000}],"redraw":[{"avg":9000000}]}"""))
        assertNull(PerformanceWindow.gpuMillis(""))
    }

    @Test
    fun aReopenedVideoKeepsItsPlaceUntilTheNewPlayerHasLoadedIt() {
        val before = PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, durationMs = 100_000, positionMs = 40_000)
        val reopened = ReopenedStream(before)
        val oldPlayer = before.copy(positionMs = 40_250)
        assertEquals(40_000, assertNotNull(reopened.heldSnapshot(oldPlayer)).positionMs)
        reopened.attached = true
        val loading = assertNotNull(reopened.heldSnapshot(PlayerPlaybackSnapshot(isLoading = true)))
        assertTrue(loading.isLoading && !loading.isPlaying)
        assertNull(reopened.heldSnapshot(before))
        assertEquals(0L, resumePositionMs(before.copy(durationMs = 0)))
    }

    @Test
    fun tracksAndSpeedAreKept() {
        val properties = mapOf("aid" to "2", "sid" to "auto", "speed" to "1.250000", "sub-visibility" to "yes")
        assertEquals(listOf("aid=2", "speed=1.250000", "sub-visibility=yes"), resumeOptions(false, properties::getValue))
        assertTrue("sid=no" in resumeOptions(true, properties::getValue))
    }
}
