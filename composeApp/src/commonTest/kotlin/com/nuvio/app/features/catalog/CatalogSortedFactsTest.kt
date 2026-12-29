package com.nuvio.app.features.catalog

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.mdblist.MdbListScoresState
import com.nuvio.app.features.mdblist.MdbListTitleRef
import com.nuvio.app.features.mdblist.MdbListTitleScores
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatalogSortedFactsTest {
    private val now = 1_800_000_000_000L
    private val item = MetaPreview(id = "tt1", type = "movie", name = "One")

    @Test
    fun aListKeepsTheNumbersItWasSortedWith() {
        val list = CatalogSortedFacts.newList()
        assertEquals(80, score(CatalogSortedFacts.ofList(list), state(80)))
        assertEquals(80, score(CatalogSortedFacts.ofList(list), state(95)))
        assertEquals(95, score(CatalogSortedFacts.ofList(CatalogSortedFacts.newList()), state(95)))
        // Another profile or account starts anew.
        assertEquals(95, score(CatalogSortedFacts.ofList(list), state(95).copy(session = 2)))
    }

    @Test
    fun oldAnswersAreAskedAgainButServeWhenThatFails() {
        val facts = CatalogSortedFacts()
        val old = state(80, now - MdbListTitleScores.FRESH_MS)
        assertTrue(facts.of(listOf(item), old, now).isEmpty())
        // Only for the title that failed.
        assertTrue(facts.of(listOf(item), old, now, setOf(MdbListTitleRef("imdb", "movie", "tt2"))).isEmpty())
        val served = facts.of(listOf(item), old, now, setOf(MdbListTitleRef("imdb", "movie", "tt1")))
        assertEquals(80, served["movie:tt1"]?.scores?.get("trakt"))
    }

    private fun score(facts: CatalogSortedFacts, state: MdbListScoresState) =
        facts.of(listOf(item), state, now)["movie:tt1"]?.scores?.get("trakt")

    private fun state(score: Int, askedAt: Long = now) = MdbListScoresState(
        session = 1,
        scores = mapOf(MdbListTitleRef("imdb", "movie", "tt1") to MdbListTitleScores(mapOf("trakt" to score), null, askedAt)),
    )
}
