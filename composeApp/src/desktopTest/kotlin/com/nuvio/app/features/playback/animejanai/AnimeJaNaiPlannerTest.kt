package com.nuvio.app.features.playback.animejanai

import com.nuvio.app.features.player.AnimeJaNaiProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimeJaNaiPlannerTest {
    private val start = AjnStartFacts(
        softwareDecoding = false,
        unavailableReason = null,
        preparing = false,
        installing = false,
        titleKnown = true,
    )

    @Test
    fun startSkipsOnlyWhilePreparationOrInstallOwnTheGpu() {
        // RTX VSR/HDR are not start facts: AnimeJaNai takes priority and the player turns them off.
        assertNull(AnimeJaNaiPlanner.startSkipReason(start))
        // Ordinary playback starts (null plan) while a background preparation is running.
        assertEquals(AnimeJaNaiPlanner.PREPARING_REASON, AnimeJaNaiPlanner.startSkipReason(start.copy(preparing = true)))
        assertEquals("The AnimeJaNai runtime is being installed", AnimeJaNaiPlanner.startSkipReason(start.copy(installing = true)))
        assertEquals("Software decoding is selected", AnimeJaNaiPlanner.startSkipReason(start.copy(softwareDecoding = true)))
        assertEquals("TensorRT missing", AnimeJaNaiPlanner.startSkipReason(start.copy(unavailableReason = "TensorRT missing")))
        assertEquals("Title is unknown", AnimeJaNaiPlanner.startSkipReason(start.copy(titleKnown = false)))
    }

    private val engines = listOf(EngineFile("aji.engine", 100, 1))

    private fun decide(
        width: Int = 960,
        height: Int = 540,
        gamma: String = "bt.1886",
        output: Pair<Int, Int> = 2560 to 1440,
        animation: Boolean = true,
        prepared: List<EngineFile>? = engines,
        breaches: Map<String, String> = emptyMap(),
    ): AjnStreamDecision = AnimeJaNaiPlanner.decide(
        listOf(EngineKey.of(1002, width, height, 23.976)),
        AjnStreamFacts(width, height, gamma, output.first, output.second, animation),
        { prepared },
        { _, _ -> breaches },
    )

    @Test
    fun subFourKUpscalesNativeFourKAndHdrAreSkipped() {
        assertIs<AjnStreamDecision.Insert>(decide())
        assertIs<AjnStreamDecision.Insert>(decide(width = 1920, height = 1080, output = 3840 to 2160))
        assertEquals("Source is 4K or larger", assertIs<AjnStreamDecision.Skip>(decide(width = 3840, height = 2160, output = 3840 to 2160)).reason)
        assertEquals("HDR/Dolby Vision is not verified for AnimeJaNai", assertIs<AjnStreamDecision.Skip>(decide(gamma = "PQ")).reason)
    }

    @Test
    fun noUpscaleSkipIsMarkedForReevaluationAndUnknownOutputWaits() {
        val small = assertIs<AjnStreamDecision.Skip>(decide(width = 1920, height = 1080, output = 1280 to 720))
        assertTrue(small.forOutput)
        assertIs<AjnStreamDecision.AwaitOutput>(decide(output = 0 to 0))
        assertEquals("Animation is Off", assertIs<AjnStreamDecision.Skip>(decide(animation = false)).reason)
    }

    @Test
    fun builtEngineIsUsedWithoutBenchmarkAndMissingEngineIsPrepared() {
        // A stale/incompatible engine is dropped by the index lookup, which then reports none.
        assertTrue(assertIs<AjnStreamDecision.PreparationRequired>(decide(prepared = null)).reason.startsWith("No engine"))
        assertEquals(EngineKey(1002, 960, 540, 24), assertIs<AjnStreamDecision.Insert>(decide()).key)
    }

    @Test
    fun liveBreachesSkipOnlyTheirOutputClass() {
        val breached = mapOf(AnimeJaNaiBudgets.outputClass(1440) to "12 dropped")
        assertEquals("Off at this output size after frame drops (12 dropped)", assertIs<AjnStreamDecision.Skip>(decide(breaches = breached)).reason)
        assertIs<AjnStreamDecision.Insert>(decide(breaches = breached, output = 1920 to 1080))
    }

    private val balanced = EngineKey(1002, 1920, 1080, 24)
    private val performance = balanced.copy(slot = 1003)
    private val selection = listOf(balanced, performance)
    private val facts = AjnStreamFacts(1920, 1080, "bt.1886", 3840, 2160, true)
    private val balancedEngines = listOf(EngineFile("aji-balanced.engine", 100, 1))
    private val performanceEngines = listOf(EngineFile("aji-performance.engine", 50, 1))
    private val breached = mapOf("2160" to "12 dropped")

    private fun choose(
        balancedBreaches: Map<String, String> = emptyMap(),
        performanceBreaches: Map<String, String> = emptyMap(),
        balancedPrepared: Boolean = true,
        performancePrepared: Boolean = true,
    ): AjnStreamDecision = AnimeJaNaiPlanner.decide(
        selection,
        facts,
        { key -> if (key == balanced) balancedEngines.takeIf { balancedPrepared } else performanceEngines.takeIf { performancePrepared } },
        { key, _ -> if (key == balanced) balancedBreaches else performanceBreaches },
    )

    @Test
    fun selectionPrefersTheChosenProfileAndFallsBackToTheCheaperOne() {
        assertEquals(balanced, assertIs<AjnStreamDecision.Insert>(choose()).key)
        val fallback = assertIs<AjnStreamDecision.Insert>(choose(balancedBreaches = breached))
        assertEquals(performance, fallback.key)
        assertEquals(performanceEngines, fallback.engines)
        // Only the preferred profile is built in advance: it is used without the fallback.
        assertEquals(balanced, assertIs<AjnStreamDecision.Insert>(choose(performancePrepared = false)).key)
        assertTrue(assertIs<AjnStreamDecision.Skip>(choose(breached, breached)).reason.startsWith("Off at this output size"))
    }

    @Test
    fun missingEnginesAreQueuedForPreparation() {
        assertEquals(balanced, assertIs<AjnStreamDecision.PreparationRequired>(choose(balancedPrepared = false, performancePrepared = false)).key)
        // Preferred breached here and the cheaper one not built yet: build the cheaper one.
        assertEquals(performance, assertIs<AjnStreamDecision.PreparationRequired>(choose(balancedBreaches = breached, performancePrepared = false)).key)
    }

    @Test
    fun liveDowngradeChoosesOnlyAPreparedUnbreachedCheaperProfile() {
        fun downgrade(entry: Map<String, String> = emptyMap(), prepared: Boolean = true, active: EngineKey = balanced) =
            AnimeJaNaiPlanner.downgrade(
                selection, active, "2160",
                { key -> if (key == balanced) balancedEngines else performanceEngines.takeIf { prepared } },
                { key, _ -> if (key == balanced) emptyMap() else entry },
            )
        assertEquals(performance, downgrade()?.key)
        assertNull(downgrade(prepared = false))
        assertNull(downgrade(mapOf("2160" to "drops")))
        assertEquals(performance, downgrade(mapOf("1080" to "drops"))?.key)
        // Already on the cheapest profile: off.
        assertNull(downgrade(active = performance))
    }

    @Test
    fun profileSelectionSlots() {
        assertEquals(listOf(1002, 1003), AnimeJaNaiProfile.selectionSlots(AnimeJaNaiProfile.Balanced.slot))
        assertEquals(listOf(1003), AnimeJaNaiProfile.selectionSlots(AnimeJaNaiProfile.Performance.slot))
        assertEquals(listOf(4242), AnimeJaNaiProfile.selectionSlots(4242))
        assertEquals(AnimeJaNaiProfile.Balanced, AnimeJaNaiProfile.Default)
        assertEquals(AnimeJaNaiProfile.Performance, AnimeJaNaiProfile.fromStorage("performance"))
    }
}
