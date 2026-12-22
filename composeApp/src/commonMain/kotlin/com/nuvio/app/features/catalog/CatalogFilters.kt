package com.nuvio.app.features.catalog

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** The score that came with the list itself; every other source is an MDBList provider id. */
const val CATALOG_SCORE_SOURCE_LIST = "list"

/** Titles checked without any user action before automatic loading pauses. */
const val CATALOG_AUTO_LOAD_BUDGET = 500

val CATALOG_SCORE_STEPS = (95 downTo 50 step 5).toList()

@Serializable
enum class CatalogAgeFilter(val ages: IntRange) {
    ANY(0..Int.MAX_VALUE),
    UP_TO_7(0..7),
    UP_TO_10(0..10),
    UP_TO_14(0..14),
    UP_TO_16(0..16),
    ADULTS(17..Int.MAX_VALUE),
}

@Serializable
enum class CatalogSort {
    DEFAULT,
    SCORE,
    NEWEST,
    OLDEST,
    TITLE,
}

@Serializable
data class CatalogFilter(
    val genre: String? = null,
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    val age: CatalogAgeFilter = CatalogAgeFilter.ANY,
    val scoreSource: String = CATALOG_SCORE_SOURCE_LIST,
    val minScore: Int? = null,
    val hideWatched: Boolean = false,
    val sort: CatalogSort = CatalogSort.DEFAULT,
) {
    val needsScore: Boolean
        get() = minScore != null || sort == CatalogSort.SCORE

    /** Whether anything is hidden or reordered. The score site alone changes nothing. */
    val isActive: Boolean
        get() = this != CatalogFilter(scoreSource = scoreSource)

    fun withYearFrom(year: Int?): CatalogFilter =
        copy(yearFrom = year, yearTo = yearTo?.takeIf { year == null || it >= year })

    fun withYearTo(year: Int?): CatalogFilter =
        copy(yearTo = year, yearFrom = yearFrom?.takeIf { year == null || it <= year })
}

/** What MDBList knows about a title: scores in percent by provider id, and its age rating. */
data class CatalogTitleFacts(
    val scores: Map<String, Int> = emptyMap(),
    val certification: String? = null,
)

data class CatalogFilterResult(
    val items: List<MetaPreview>,
    val checkedCount: Int,
    /** Titles hidden only because the data a filter needs does not exist. */
    val missingDataCount: Int = 0,
    /** Titles that pass everything else and still wait for MDBList. */
    val pending: List<MetaPreview> = emptyList(),
)

/** [canLoadFacts] tells whether a title missing from [facts] can still get them from MDBList. */
fun applyCatalogFilter(
    items: List<MetaPreview>,
    filter: CatalogFilter,
    facts: Map<String, CatalogTitleFacts> = emptyMap(),
    canLoadFacts: (MetaPreview) -> Boolean = { false },
    isWatched: (MetaPreview) -> Boolean = { false },
): CatalogFilterResult {
    if (!filter.isActive) return CatalogFilterResult(items = items, checkedCount = items.size)

    val matches = mutableListOf<Pair<MetaPreview, Int?>>()
    val pending = mutableListOf<MetaPreview>()
    var missing = 0
    for (item in items) {
        if (filter.hideWatched && isWatched(item)) continue
        if (filter.genre != null && item.genres.none { it.trim().equals(filter.genre, ignoreCase = true) }) continue
        if (filter.yearFrom != null || filter.yearTo != null) {
            val year = item.catalogYear()
            if (year == null) {
                missing++
                continue
            }
            if (year < (filter.yearFrom ?: year) || year > (filter.yearTo ?: year)) continue
        }

        // Everything the title itself answers comes first, so MDBList is asked about as few as possible.
        val fromList = filter.scoreSource == CATALOG_SCORE_SOURCE_LIST
        var score = if (fromList && filter.needsScore) item.catalogListScore() else null
        if (fromList && filter.minScore != null) {
            if (score == null) {
                missing++
                continue
            }
            if (score < filter.minScore) continue
        }
        val ownAge = if (filter.age == CatalogAgeFilter.ANY) null else item.catalogMinimumAge()
        if (ownAge != null && ownAge !in filter.age.ages) continue

        val needsAge = filter.age != CatalogAgeFilter.ANY && ownAge == null
        val needsSiteScore = filter.needsScore && !fromList
        if (needsAge || needsSiteScore) {
            val itemFacts = facts[item.stableKey()]
            if (itemFacts == null && canLoadFacts(item)) {
                pending += item
                continue
            }
            if (needsAge) {
                val age = itemFacts?.certification?.let(::certificationMinimumAge)
                if (age == null) {
                    missing++
                    continue
                }
                if (age !in filter.age.ages) continue
            }
            if (needsSiteScore) {
                score = itemFacts?.scores?.get(filter.scoreSource)
                if (filter.minScore != null) {
                    if (score == null) {
                        missing++
                        continue
                    }
                    if (score < filter.minScore) continue
                }
            }
        }
        matches += item to score
    }

    val sorted = when (filter.sort) {
        CatalogSort.DEFAULT -> matches
        CatalogSort.SCORE -> matches.sortedByDescending { it.second ?: -1 }
        CatalogSort.NEWEST -> matches.sortedByDescending { it.first.catalogReleaseKey().orEmpty() }
        CatalogSort.OLDEST -> matches.sortedWith(compareBy(nullsLast()) { it.first.catalogReleaseKey() })
        CatalogSort.TITLE -> matches.sortedBy { it.first.name.trim().lowercase() }
    }
    return CatalogFilterResult(
        items = sorted.map { it.first },
        checkedCount = items.size - pending.size,
        missingDataCount = missing,
        pending = pending,
    )
}

/** Genres of the loaded titles, for lists whose source has no genre parameter. */
fun catalogItemGenres(items: List<MetaPreview>): List<String> =
    items.asSequence()
        .flatMap { it.genres.asSequence() }
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinctBy(String::lowercase)
        .sortedBy(String::lowercase)
        .toList()

/** Every year down to 1990, then every fifth. */
fun catalogYearOptions(currentYear: Int): List<Int> =
    (currentYear + 1 downTo 1990).toList() + (1985 downTo 1920 step 5)

private val yearPattern = Regex("(?:18|19|20|21)\\d{2}")

/** The release year; a series counts by its first year. */
internal fun MetaPreview.catalogYear(): Int? =
    listOfNotNull(rawReleaseDate, releaseInfo).firstNotNullOfOrNull { yearPattern.find(it)?.value?.toInt() }

private fun MetaPreview.catalogReleaseKey(): String? =
    rawReleaseDate?.take(10)?.takeIf { yearPattern.matchesAt(it, 0) } ?: catalogYear()?.toString()

/** Lists rate from 0 to 10; zero means the title has no votes yet. */
internal fun MetaPreview.catalogListScore(): Int? =
    imdbRating?.trim()?.replace(',', '.')?.toDoubleOrNull()
        ?.takeIf { it > 0.0 && it <= 10.0 }
        ?.let { (it * 10).roundToInt() }

private val releaseInfoSeparator = Regex("[\\u2000-\\u200A\\u00A0]+|\\s{2,}|\\s*[•·|]\\s*")

/** Some add-ons put the age rating next to the year: "2015-2016   TV-14". */
internal fun MetaPreview.catalogMinimumAge(): Int? =
    ageRating?.let(::certificationMinimumAge)
        ?: releaseInfo?.split(releaseInfoSeparator)?.firstNotNullOfOrNull(::certificationMinimumAge)

private val namedCertifications = mapOf(
    "G" to 0, "TV-G" to 0, "TV-Y" to 0, "U" to 0, "UC" to 0, "TP" to 0, "ATP" to 0, "AL" to 0, "ALL" to 0, "L" to 0,
    "TV-Y7" to 7, "TV-Y7-FV" to 7,
    "PG" to 10, "TV-PG" to 10,
    "PG-13" to 13, "TV-14" to 14, "M" to 15,
    "R" to 17, "TV-MA" to 17,
    "NC-17" to 18, "X" to 18,
)

// "16", "16+", "+13", "FSK 12", "MA 15+", "K-16", "M/14", "12A", "R18".
private val numericCertification = Regex("(?:[A-Z]{1,4}[ /-]?)?\\+?(\\d{1,2})[+A]?")

internal fun certificationMinimumAge(certification: String): Int? {
    val normalized = certification.trim().uppercase()
    return namedCertifications[normalized]
        ?: numericCertification.matchEntire(normalized)?.groupValues?.get(1)?.toInt()?.takeIf { it <= 21 }
}
