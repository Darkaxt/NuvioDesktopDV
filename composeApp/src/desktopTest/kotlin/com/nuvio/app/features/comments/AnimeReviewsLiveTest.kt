package com.nuvio.app.features.comments

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.trakt.CommentSource
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Live check against ARM, AniList and MyAnimeList; opt-in via NUVIO_ANIME_REVIEWS_LIVE=true.
 */
class AnimeReviewsLiveTest {

    @Test
    fun liveSourcesReturnParsedReviews() = runBlocking {
        assumeTrue(System.getenv("NUVIO_ANIME_REVIEWS_LIVE") == "true")

        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
        )

        val cases = listOf(
            "Kitsu 7442 (Attack on Titan)" to MetaDetails(id = "kitsu:7442", type = "anime", name = "Attack on Titan"),
            "IMDb tt0213338 (Cowboy Bebop)" to MetaDetails(id = "tt0213338", type = "series", name = "Cowboy Bebop", genres = listOf("Animation")),
            "TMDB film 378064 (A Silent Voice)" to MetaDetails(id = "tmdb:378064", type = "movie", name = "A Silent Voice", genres = listOf("Animation")),
            "MAL 400 (Outlaw Star - needs MAL fallback)" to MetaDetails(id = "mal:400", type = "anime", name = "Outlaw Star"),
        )

        var fullPrinted = 0
        for ((label, meta) in cases) {
            val page = repo.getCommentsPage(meta, page = 1, forceRefresh = true)
            println("=== $label: ${page.items.size} reviews ===")
            page.items.take(5).forEach { r ->
                val snippet = r.comment.replace('\n', ' ').take(80)
                println(
                    "  [${r.source.displayName}] author=${r.authorDisplayName} | date=${r.createdAt} | " +
                        "votes=${r.likes} | score=${r.rating} | season=${r.seasonLabel} | " +
                        "lang=${r.language} | spoiler=${r.hasSpoilerContent} | \"$snippet\"",
                )
            }
            // Print full cleaned text for at least 10 reviews across the live cases to verify zero leftover marks.
            page.items.take(3).forEach { r ->
                fullPrinted++
                println("--- FULL REVIEW #$fullPrinted [${r.source.displayName}] ${r.authorDisplayName} ---")
                println(r.comment)
            }
            assertTrue(page.items.isNotEmpty(), "Expected reviews for $label")
        }
    }

    @Test
    fun livePagingReachesTheLastMyAnimeListPageWithoutRepeats() = runBlocking {
        assumeTrue(System.getenv("NUVIO_ANIME_REVIEWS_LIVE") == "true")

        val repo = CommentsRepositoryImpl(isTraktConnected = { false }, activeProfileId = { 1 })
        val meta = MetaDetails(id = "mal:400", type = "anime", name = "Outlaw Star")
        val pages = mutableListOf(repo.getCommentsPage(meta, page = 1))
        while (pages.last().currentPage < pages.last().pageCount && pages.size < 10) {
            pages += repo.getCommentsPage(meta, page = pages.last().currentPage + 1)
        }
        val mal = pages.flatMap { it.items }.filter { it.source == CommentSource.MYANIMELIST }
        println("=== Outlaw Star: ${pages.map { it.items.size }} reviews per page, ${mal.size} from MyAnimeList ===")
        // More than the three pages of 20 that one page of comments asks for.
        assertTrue(mal.size > 60, "only ${mal.size} reviews")
        assertEquals(mal.size, mal.map { it.uniqueKey }.distinct().size)
        assertEquals(pages.last().currentPage, pages.last().pageCount)
    }
}
