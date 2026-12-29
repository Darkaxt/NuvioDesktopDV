package com.nuvio.app.features.tmdb

import com.nuvio.app.features.comments.AnimeIdResolver
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.playback.classification.toTitleFacts
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** TMDB's translated genre names must not hide that a title is animated. */
class TranslatedGenreTvAuditTest {
    private fun enrichment(isAnimation: Boolean, vararg genres: String) = TmdbEnrichment(
        localizedTitle = null, description = null, genres = genres.toList(), backdrop = null, logo = null, poster = null,
        people = emptyList(), director = emptyList(), writer = emptyList(), releaseInfo = null, rating = null,
        runtimeMinutes = null, ageRating = null, status = null, countries = emptyList(), language = null,
        productionCompanies = emptyList(), networks = emptyList(), isAnimation = isAnimation,
    )

    private fun enriched(genres: List<String>, enrichment: TmdbEnrichment) = TmdbMetadataService.applyEnrichment(
        meta = MetaDetails(id = "tt0388629", type = "series", name = "Title", genres = genres),
        enrichment = enrichment,
        episodeMap = emptyMap(),
        settings = TmdbSettings(enabled = true),
    )

    @Test
    fun addonsAnimationGenreOutlivesTheTranslatedNames() {
        val meta = enriched(listOf("Animation"), enrichment(isAnimation = false, "Comedia"))
        assertEquals(listOf("Comedia"), meta.genres)
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta))
        assertTrue(AnimeIdResolver.isAnimeCandidate(enriched(listOf("Anime"), enrichment(isAnimation = false, "Comedia"))))
    }

    @Test
    fun tmdbsOwnAnimationGenreCountsInEveryLanguage() {
        val meta = enriched(emptyList(), enrichment(isAnimation = true, "Animación"))
        assertEquals(listOf("Animación"), meta.genres)
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta))
        assertTrue("Animation" in meta.toTitleFacts().genres)

        val alone = TmdbMetadataService.buildStandaloneMeta("series", "tmdb:37854", 37854, enrichment(isAnimation = true, "动画"))
        assertTrue(AnimeIdResolver.isAnimeCandidate(alone))
    }

    @Test
    fun otherTitlesAreStillNoAnime() {
        val meta = enriched(listOf("Drama"), enrichment(isAnimation = false, "Comedia"))
        assertFalse(AnimeIdResolver.isAnimeCandidate(meta))
        assertEquals(setOf("Comedia"), meta.toTitleFacts().genres)
    }

    @Test
    fun genreNumberIsReadFromTmdbsAnswer() {
        val genres = Json.decodeFromString<List<TmdbNamedItem>>("""[{"id":16,"name":"Animación"},{"id":35,"name":"Comedia"}]""")
        assertTrue(genres.includeAnimation())
        assertFalse(genres.drop(1).includeAnimation())
    }
}
