package com.nuvio.app.features.tmdb

/** TMDB translates the names of its genres; the number of "Animation" is the same in every language. */
private const val ANIMATION_GENRE_ID = 16

internal fun List<TmdbNamedItem>.includeAnimation(): Boolean = any { it.id == ANIMATION_GENRE_ID }

/** The names the app recognises anime by, from the add-on's [genres] that TMDB replaces and from TMDB's own number. */
internal fun animationGenres(genres: List<String>, enrichment: TmdbEnrichment): Set<String> = buildSet {
    genres.map(String::trim).filterTo(this) { it.equals("Anime", ignoreCase = true) || it.equals("Animation", ignoreCase = true) }
    if (enrichment.isAnimation) add("Animation")
}
