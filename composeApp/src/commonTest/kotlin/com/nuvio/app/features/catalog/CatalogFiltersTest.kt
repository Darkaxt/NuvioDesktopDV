package com.nuvio.app.features.catalog

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonExtraProperty
import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CatalogFiltersTest {
    private val goblin = title("tt1", "Goblin", releaseInfo = "2016-2017  TV-14", rating = "8.6", genres = listOf("Drama"))
    private val weakHero = title("tt2", "Weak Hero", releaseInfo = "2022-2025  TV-MA", rating = "8.7", genres = listOf("Action"))
    private val lovelyRunner = title("tt3", "Lovely Runner", releaseInfo = "2024", rating = "8.8", genres = listOf("Drama", "Comedy"))
    private val upcoming = title("tt4", "Upcoming", releaseInfo = null, rating = "0")
    private val all = listOf(goblin, weakHero, lovelyRunner, upcoming)

    @Test
    fun anUntouchedFilterReturnsTheListItself() {
        val result = applyCatalogFilter(all, CatalogFilter(scoreSource = "trakt"))
        assertSame(all, result.items)
        assertEquals(0, result.missingDataCount)
    }

    @Test
    fun aSeriesCountsByItsFirstYearAndUnknownYearsAreHidden() {
        val result = applyCatalogFilter(all, CatalogFilter(yearFrom = 2016, yearTo = 2022))
        assertEquals(listOf(goblin, weakHero), result.items)
        assertEquals(1, result.missingDataCount)
        assertEquals(4, result.checkedCount)
    }

    @Test
    fun yearBoundsNeverCross() {
        assertEquals(CatalogFilter(yearFrom = 2020), CatalogFilter(yearTo = 2010).withYearFrom(2020))
        assertEquals(CatalogFilter(yearTo = 2010), CatalogFilter(yearFrom = 2020).withYearTo(2010))
        assertEquals(CatalogFilter(yearFrom = 2010, yearTo = 2020), CatalogFilter(yearFrom = 2010).withYearTo(2020))
    }

    @Test
    fun genresOfTheLoadedTitlesFilterListsWithoutAGenreParameter() {
        assertEquals(listOf("Action", "Comedy", "Drama"), catalogItemGenres(all))
        assertEquals(listOf(goblin, lovelyRunner), applyCatalogFilter(all, CatalogFilter(genre = "drama")).items)
    }

    @Test
    fun certificationsOfDifferentCountriesBecomeAges() {
        val expected = mapOf(
            "TV-Y7" to 7, "PG" to 10, "pg-13" to 13, "TV-14" to 14, "TV-MA" to 17, "R" to 17, "NC-17" to 18,
            "FSK 16" to 16, "MA 15+" to 15, "K-12" to 12, "M/14" to 14, "12A" to 12, "16+" to 16, "+13" to 13, "0" to 0,
        )
        assertEquals(expected, expected.mapValues { (name, _) -> certificationMinimumAge(name) })
        listOf("NR", "Not Rated", "", "2024", "S2 E5", "99").forEach { assertNull(certificationMinimumAge(it), it) }
    }

    @Test
    fun anAgeRatingIsReadFromTheTitleThenFromMdbList() {
        val filter = CatalogFilter(age = CatalogAgeFilter.UP_TO_14)
        val waiting = applyCatalogFilter(all, filter, canLoadFacts = { true })
        assertEquals(listOf(goblin), waiting.items)
        assertEquals(listOf(lovelyRunner, upcoming), waiting.pending)
        assertEquals(2, waiting.checkedCount)

        val facts = mapOf(
            lovelyRunner.stableKey() to CatalogTitleFacts(certification = "TV-14"),
            upcoming.stableKey() to CatalogTitleFacts(),
        )
        val done = applyCatalogFilter(all, filter, facts = facts, canLoadFacts = { true })
        assertEquals(listOf(goblin, lovelyRunner), done.items)
        assertEquals(1, done.missingDataCount)
        assertTrue(done.pending.isEmpty())
        assertEquals(listOf(weakHero), applyCatalogFilter(all, CatalogFilter(age = CatalogAgeFilter.ADULTS)).items)
    }

    @Test
    fun theListScoreNeedsNoRequestAndAZeroMeansNoVotes() {
        val result = applyCatalogFilter(all, CatalogFilter(minScore = 87), canLoadFacts = { true })
        assertEquals(listOf(weakHero, lovelyRunner), result.items)
        assertTrue(result.pending.isEmpty())
        assertEquals(1, result.missingDataCount)
    }

    @Test
    fun mdbListIsAskedOnlyAboutTitlesThatPassEverythingElse() {
        val filter = CatalogFilter(yearFrom = 2020, hideWatched = true, scoreSource = "trakt", minScore = 80)
        val result = applyCatalogFilter(all, filter, canLoadFacts = { true }, isWatched = { it == weakHero })
        assertEquals(listOf(lovelyRunner), result.pending)

        val facts = mapOf(lovelyRunner.stableKey() to CatalogTitleFacts(scores = mapOf("trakt" to 79)))
        assertTrue(applyCatalogFilter(all, filter, facts = facts, isWatched = { it == weakHero }).items.isEmpty())
    }

    @Test
    fun withoutMdbListATitleLacksDataInsteadOfWaiting() {
        val result = applyCatalogFilter(all, CatalogFilter(scoreSource = "trakt", minScore = 80), canLoadFacts = { false })
        assertTrue(result.pending.isEmpty())
        assertEquals(4, result.missingDataCount)
    }

    @Test
    fun sortingKeepsUnknownsLast() {
        assertEquals(listOf(lovelyRunner, weakHero, goblin, upcoming), sorted(CatalogSort.SCORE))
        assertEquals(listOf(lovelyRunner, weakHero, goblin, upcoming), sorted(CatalogSort.NEWEST))
        assertEquals(listOf(goblin, weakHero, lovelyRunner, upcoming), sorted(CatalogSort.OLDEST))
        assertEquals(listOf(goblin, lovelyRunner, upcoming, weakHero), sorted(CatalogSort.TITLE))
    }

    @Test
    fun savedChoicesSurviveUnknownValuesAndBrokenPayloads() {
        val filters = mapOf("addon:x" to CatalogFilter(genre = "Drama", minScore = 80, sort = CatalogSort.NEWEST))
        assertEquals(filters, decodeCatalogFilters(encodeCatalogFilters(filters)))
        assertEquals(
            mapOf("a" to CatalogFilter(minScore = 70)),
            decodeCatalogFilters("""{"a":{"minScore":70,"sort":"REMOVED","other":1}}"""),
        )
        assertTrue(decodeCatalogFilters("not json").isEmpty())
    }

    @Test
    fun theSavedKeyNeverContainsTheAddonAddress() {
        val key = addonTarget.filterKey(manifest)
        assertEquals("addon:org.example:series:korean:", key)
        assertFalse("secret" in key || "secret" in addonTarget.filterKey(null))
    }

    @Test
    fun aGenreGoesToTheAddonOnlyWhileItOffersIt() {
        val parameter = addonTarget.genreParameter(manifest)
        assertEquals(addonTarget.copy(genre = "Drama"), addonTarget.withGenre("Drama", parameter))
        assertSame<CatalogTarget>(addonTarget, addonTarget.withGenre("Removed", parameter))
        assertNull(addonTarget.copy(catalogId = "other").genreParameter(manifest))
    }

    @Test
    fun aFailedPageOrMissingScoresStopAutomaticLoading() {
        val ready = CatalogUiState(items = all, nextSkip = 20)
        assertTrue(mayAutoLoadCatalog(ready, isLoadingFacts = false, factsFailed = false, isPaused = false))
        assertFalse(mayAutoLoadCatalog(ready.copy(errorMessage = "x"), false, false, false))
        assertFalse(mayAutoLoadCatalog(ready.copy(isLoading = true), false, false, false))
        assertFalse(mayAutoLoadCatalog(ready, isLoadingFacts = true, factsFailed = false, isPaused = false))
        assertFalse(mayAutoLoadCatalog(ready, isLoadingFacts = false, factsFailed = true, isPaused = false))
        assertFalse(mayAutoLoadCatalog(ready, isLoadingFacts = false, factsFailed = false, isPaused = true))
    }

    private fun sorted(sort: CatalogSort) = applyCatalogFilter(all, CatalogFilter(sort = sort)).items

    private val addonTarget = CatalogTarget.Addon("https://example.org/secret/manifest.json", "series", "korean")
    private val manifest = AddonManifest(
        id = "org.example",
        name = "Example",
        description = "",
        version = "1",
        resources = emptyList(),
        types = listOf("series"),
        catalogs = listOf(
            AddonCatalog("series", "korean", "Korean Shows", listOf(AddonExtraProperty("genre", options = listOf("All", "Drama")))),
        ),
        transportUrl = "https://example.org/secret/manifest.json",
    )

    private fun title(
        id: String,
        name: String,
        releaseInfo: String?,
        rating: String?,
        genres: List<String> = emptyList(),
    ) = MetaPreview(id = id, type = "series", name = name, releaseInfo = releaseInfo, imdbRating = rating, genres = genres)
}
