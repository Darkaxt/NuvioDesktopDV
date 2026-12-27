package com.nuvio.app.features.playback.enhancements

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.playback.enhancements.EnhancementChoice.Auto
import com.nuvio.app.features.playback.enhancements.EnhancementChoice.Off
import com.nuvio.app.features.playback.enhancements.EnhancementChoice.On
import com.nuvio.app.features.playback.enhancements.EnhancementFeature.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EnhancementResolverTest {
    private val liveAction = EnhancementFacts(liveAction = true)
    private val animation = EnhancementFacts(animation = true)

    private fun choices(vararg values: Pair<EnhancementFeature, EnhancementChoice>) =
        values.fold(EnhancementChoices()) { all, (feature, choice) -> all.choose(feature, choice) }

    private fun run(facts: EnhancementFacts, vararg values: Pair<EnhancementFeature, EnhancementChoice>) =
        EnhancementResolver.resolve(choices(*values), facts)

    @Test
    fun autoFollowsTheTitle() {
        assertEquals(setOf(Svp, EwaLanczos, AntiRinging), run(liveAction).running)
        assertEquals(setOf(AnimeJaNai, Debanding), run(animation).running)
        val unknown = run(EnhancementFacts())
        assertEquals(setOf(EwaLanczos, AntiRinging), unknown.running)
        assertNotNull(unknown.notes[Svp])
        assertNotNull(unknown.notes[AnimeJaNai])
    }

    @Test
    fun svpOffWithFsrcnnxOnRunsFsrcnnxAlone() {
        val result = run(liveAction, Svp to Off, Fsrcnnx to On)
        assertEquals(setOf(Fsrcnnx, AntiRinging), result.running)
        assertEquals(GraphicsPath.Ordinary, result.path)
        assertTrue(Svp in result.recommended, "the recommendation does not follow the choice")
    }

    @Test
    fun svpAndFsrcnnxRunTogether() {
        assertEquals(setOf(Svp, Fsrcnnx, AntiRinging), run(liveAction, Svp to On, Fsrcnnx to On).running)
    }

    @Test
    fun svpAndRtxRunTogetherInSvpsPlayer() {
        val result = run(liveAction, RtxVsr to On, RtxHdr to On)
        assertEquals(setOf(Svp, RtxVsr, RtxHdr), result.running)
        assertEquals(GraphicsPath.CopyBack, result.path)
        assertEquals(GraphicsPath.Rtx, run(liveAction, Svp to Off, RtxVsr to On).path)
        assertFalse(OpticalFlow.conflictsWith(EwaLanczos))
        assertTrue(OpticalFlow.conflictsWith(RtxHdr))
    }

    @Test
    fun theLatestOnWinsAndAnOffIsNeverTouched() {
        val all = choices(OpticalFlow to Off, AnimeJaNai to On, Svp to On, Fsrcnnx to On, RtxVsr to On)
        assertEquals(On, all[RtxVsr])
        assertEquals(Auto, all[Fsrcnnx])
        assertEquals(Auto, all[AnimeJaNai], "one upscaler, and SVP needs another player")
        assertEquals(On, all[Svp])
        assertEquals(Off, all[OpticalFlow])
        assertEquals(On, choices(RtxVsr to On, RtxHdr to On)[RtxVsr])
    }

    @Test
    fun onRunsWhereAutoStepsDownAndOnlyMissingRequirementsStopIt() {
        val costly = liveAction.copy(tooExpensive = setOf(EwaLanczos))
        assertFalse(EwaLanczos in run(costly).running)
        assertTrue(EwaLanczos in run(costly, EwaLanczos to On).running)
        assertTrue(AnimeJaNai in run(liveAction, AnimeJaNai to On).running)
        val missing = run(liveAction.copy(unavailable = mapOf(Svp to "SVP 4 is not installed")), Svp to On)
        assertFalse(Svp in missing.running)
        assertEquals("SVP 4 is not installed", missing.notes[Svp])
    }

    @Test
    fun choicesSurviveStorage() {
        val all = choices(Svp to Off, Fsrcnnx to On)
        assertEquals(all, EnhancementChoices.decode(all.encode()))
        assertEquals(choices(Svp to Off), EnhancementChoices.decode("svp=off;gone=on;debanding=maybe"))
        val rate = all.chooseTarget(2)
        assertEquals(rate, EnhancementChoices.decode(rate.encode()))
        assertEquals(2, rate.choose(Svp, On).targetDivisor)
        assertEquals(0, EnhancementChoices.decode("target_fps=9").targetDivisor)
    }

    @Test
    fun earlierSwitchesAreTakenOverOnce() {
        val automatic = EnhancementChoices.fromEarlierSwitches(true, false, true, rtxVsr = true, rtxHdr = true)
        assertEquals(EnhancementChoices(), automatic)
        val rtx = EnhancementChoices.fromEarlierSwitches(false, false, false, rtxVsr = true, rtxHdr = true)
        assertEquals(choices(Svp to Off, AnimeJaNai to Off, RtxVsr to On, RtxHdr to On), rtx)
        assertEquals(On, EnhancementChoices.fromEarlierSwitches(true, true, false, false, false)[OpticalFlow])

        val dir = Files.createTempDirectory("enhancement-choices")
        try {
            val file = dir.resolve("choices.properties")
            DesktopEnhancementChoices(DesktopStorage.Store(file)) { rtx }.choose(Fsrcnnx, On)
            val again = DesktopEnhancementChoices(DesktopStorage.Store(file)) { error("read again") }
            assertEquals(On, again.choices.value[Fsrcnnx])
            assertEquals(Auto, again.choices.value[RtxVsr])
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
