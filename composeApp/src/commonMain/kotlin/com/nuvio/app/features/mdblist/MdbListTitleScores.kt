package com.nuvio.app.features.mdblist

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tracking.TrackingExternalIds

/** A title as MDBList is asked about it: its IMDb number, or its TMDB number with film or series. */
internal data class MdbListTitleRef(
    val idProvider: String,
    val mediaType: String,
    val id: String,
)

/** What MDBList answered about a title: scores in percent by provider id, and its age rating. */
internal data class MdbListTitleScores(
    val scores: Map<String, Int> = emptyMap(),
    val ageRating: String? = null,
    /** When MDBList gave this answer; never later than that. */
    val givenAtEpochMs: Long,
    /** The scores that whole percents cannot hold, on the scale of their site. */
    val exact: Map<String, Double> = emptyMap(),
    /** "Certified Fresh" and "Verified Hot" of Rotten Tomatoes. */
    val certified: Set<String> = emptySet(),
) {
    /** A time ahead of the clock means that the clock was set back; such an answer is asked for again. */
    fun isFresh(nowEpochMs: Long): Boolean =
        nowEpochMs - givenAtEpochMs in -CLOCK_TOLERANCE_MS until FRESH_MS

    companion object {
        const val FRESH_MS = 24 * 60 * 60_000L
        const val CLOCK_TOLERANCE_MS = 5 * 60_000L
    }
}

/** Adds [answers]; an older answer never replaces a newer one. */
internal fun Map<MdbListTitleRef, MdbListTitleScores>.withAnswers(
    answers: Map<MdbListTitleRef, MdbListTitleScores>,
    nowEpochMs: Long,
): Map<MdbListTitleRef, MdbListTitleScores> {
    if (answers.isEmpty()) return this
    val merged = toMutableMap()
    answers.forEach { (ref, answer) ->
        val known = merged[ref]
        val isNewer = known == null || answer.givenAtEpochMs >= known.givenAtEpochMs ||
            known.givenAtEpochMs > nowEpochMs + MdbListTitleScores.CLOCK_TOLERANCE_MS
        if (isNewer) merged[ref] = answer
    }
    return merged
}

private val imdbIdPattern = Regex("(?:imdb:)?(tt[0-9]+)(?::.*)?", RegexOption.IGNORE_CASE)
private val tmdbIdPattern = Regex("tmdb:([0-9]+)", RegexOption.IGNORE_CASE)

/**
 * Null without a sure number. The number that opens the title comes first, as its page and the hero know that one too;
 * titles of media servers, which open by an id of the server, bring theirs in [MetaPreview.externalIds].
 */
internal fun MetaPreview.mdbListRef(): MdbListTitleRef? = mdbListRef(id, type, externalIds ?: ServerTitleNumbers.of(id))

internal fun mdbListRef(id: String, type: String, externalIds: TrackingExternalIds? = null): MdbListTitleRef? {
    val mediaType = when (type.trim().lowercase()) {
        "movie", "film" -> "movie"
        "series", "show", "tv" -> "show"
        "collection" -> return null
        else -> null
    }
    fun imdb(value: String?) = value?.let(::imdbId)?.let { MdbListTitleRef("imdb", mediaType ?: "show", it) }
    // A TMDB number means one title as a film and another one as a series.
    fun tmdb(value: String?) = value?.let { number -> mediaType?.let { MdbListTitleRef("tmdb", it, number) } }
    return imdb(id)
        ?: tmdb(tmdbIdPattern.matchEntire(id.trim())?.groupValues?.get(1))
        ?: imdb(externalIds?.imdb)
        ?: tmdb(externalIds?.tmdb?.takeIf { it > 0 }?.toString())
}

private fun imdbId(value: String): String? =
    imdbIdPattern.matchEntire(value.trim())?.groupValues?.get(1)?.lowercase()
