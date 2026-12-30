package com.nuvio.app.features.mdblist

import com.nuvio.app.core.ui.countFitting
import com.nuvio.app.core.ui.fitsTwoWhenSmaller
import com.nuvio.app.features.catalog.CatalogFilter
import com.nuvio.app.features.catalog.CatalogSort
import com.nuvio.app.features.catalog.CatalogSortedFacts
import com.nuvio.app.features.catalog.CatalogTitleFacts
import com.nuvio.app.features.catalog.catalogListScores
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.rpdb.PosterScoresChoice
import com.nuvio.app.features.rpdb.RpdbSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class PosterScoresTest {
    private val sites = listOf("imdb", "tmdb", "trakt", "mal")
    private val scores = mapOf("trakt" to 71, "tmdb" to 72, "imdb" to 73, "mal" to 74, "metacritic" to 75)

    @Test
    fun theSitesOfTheSettingsInTheirOrderAndNoMoreThanThree() {
        assertEquals(
            listOf(ListScore("imdb", 73), ListScore("tmdb", 72), ListScore("trakt", 71)),
            posterScores(scores, sites),
        )
        assertEquals(listOf(ListScore("mal", 74)), posterScores(mapOf("mal" to 74, "metacritic" to 75), sites))
        assertEquals(emptyList(), posterScores(emptyMap(), sites))
    }

    @Test
    fun theSortedNumberComesFirstExactlyAsUsedAndItsSiteOnlyOnce() {
        assertEquals(
            listOf(ListScore("trakt", 60), ListScore("imdb", 73), ListScore("tmdb", 72)),
            posterScores(scores, sites, ListScore("trakt", 60)),
        )
        // The number of an add-on's own list says nothing about any site.
        assertEquals(
            listOf(ListScore(null, 81), ListScore("imdb", 73), ListScore("tmdb", 72)),
            posterScores(scores, sites, ListScore(null, 81)),
        )
        // Sorted by a site that is no longer shown otherwise.
        assertEquals(ListScore("metacritic", 75), posterScores(scores, sites, ListScore("metacritic", 75)).first())
    }

    @Test
    fun onlyOurOwnLabelsWithAWorkingMdbListShowOrAskAnything() {
        val active = MdbListSettings(enabled = true, apiKey = "made-up", useTmdb = false)
        assertEquals(
            active.enabledProvidersInPriorityOrder(),
            posterScoreSites(RpdbSettings(choice = PosterScoresChoice.OWN_LABELS), active),
        )
        assertNull(posterScoreSites(RpdbSettings(enabled = true), active))
        assertNull(posterScoreSites(RpdbSettings(choice = PosterScoresChoice.OFF), active))
        assertNull(posterScoreSites(RpdbSettings(choice = PosterScoresChoice.OWN_LABELS), active.copy(enabled = false)))
        assertNull(posterScoreSites(RpdbSettings(choice = PosterScoresChoice.OWN_LABELS), active.copy(apiKey = "")))
    }

    @Test
    fun labelsGetSmallerOnlyWhereThatMakesRoomForTheSecondOne() {
        assertEquals(true, fitsTwoWhenSmaller(listOf(50f, 45f, 40f), gap = 3f, available = 93f))
        // Both fit already, both still would not, or there is only one.
        assertEquals(false, fitsTwoWhenSmaller(listOf(50f, 45f, 40f), gap = 3f, available = 98f))
        assertEquals(false, fitsTwoWhenSmaller(listOf(50f, 45f), gap = 3f, available = 72f))
        assertEquals(false, fitsTwoWhenSmaller(listOf(100f), gap = 3f, available = 93f))
    }

    @Test
    fun onlyLabelsThatFitCompletelyAreCounted() {
        assertEquals(0, countFitting(listOf(50f), 4f, 49f))
        assertEquals(1, countFitting(listOf(50f, 40f, 10f), 4f, 80f))
        assertEquals(2, countFitting(listOf(50f, 40f, 10f), 4f, 94f))
        assertEquals(3, countFitting(listOf(50f, 40f, 10f), 4f, 108f))
        assertEquals(0, countFitting(emptyList(), 4f, 80f))
    }

    @Test
    fun theSameListIsEqualSoARecompositionAsksNothing() {
        val items = listOf(film(1), film(2))
        assertEquals(PosterScoresList.of(items), PosterScoresList.of(items))
        assertNotEquals(PosterScoresList.of(items), PosterScoresList.of(items.toMutableList().apply { add(film(3)) }))
        assertEquals(imdbTitles(1..2), PosterScoresList.of(items).refs)
    }

    /** One title in two lists: each poster shows the number of its own list, whatever a title page brings later. */
    @Test
    fun twoListsKeepTheirOwnNumbersAfterAVisitToTheTitlePage() {
        val title = film(1).copy(imdbRating = "8.4")
        val ref = imdbTitles(1..1).single()
        val before = MdbListScoresState(scores = mapOf(ref to MdbListTitleScores(mapOf("trakt" to 60), null, 1_000)))
        val after = before.copy(scores = mapOf(ref to MdbListTitleScores(mapOf("trakt" to 65), null, 2_000)))
        val byTrakt = CatalogFilter(scoreSource = "trakt", sort = CatalogSort.SCORE)
        val byList = CatalogFilter(minScore = 50)
        val sorted = CatalogSortedFacts()
        fun shown(filter: CatalogFilter, facts: Map<String, CatalogTitleFacts>, origin: String?) =
            catalogListScores(listOf(title), filter, facts, origin).values.single()

        for (state in listOf(before, after)) {
            val facts = sorted.of(listOf(title), state, 2_000)
            assertEquals(ListScore("trakt", 60), shown(byTrakt, facts, null))
            assertEquals(ListScore(null, 84), shown(byList, facts, null))
            assertEquals(ListScore("tmdb", 84), shown(byList, facts, "tmdb"))
        }
        // Sorted anew, the list uses the newer number.
        assertEquals(ListScore("trakt", 65), shown(byTrakt, CatalogSortedFacts().of(listOf(title), after, 2_000), null))
        assertEquals(emptyMap(), catalogListScores(listOf(title), CatalogFilter(genre = "Drama"), emptyMap(), "tmdb"))
    }

    private fun film(number: Int) = MetaPreview(id = "tt$number", type = "movie", name = "Film $number")
}
