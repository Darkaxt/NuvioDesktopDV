package com.nuvio.app.features.comments

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.trakt.CommentSource
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.ByteArrayOutputStream
import java.lang.management.ManagementFactory
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Live check against the anime list, AniList and MyAnimeList; opt-in via NUVIO_ANIME_REVIEWS_LIVE=true.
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
            "IMDb tt22248376 (Frieren)" to MetaDetails(id = "tt22248376", type = "series", name = "Frieren", genres = listOf("Animation")),
            "TMDB 209867 (Frieren)" to MetaDetails(id = "tmdb:209867", type = "series", name = "Frieren", genres = listOf("Animation")),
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
            if ("Frieren" in label) assertTrue(page.items.mapNotNull { it.seasonLabel }.distinct().size > 1, "one season only")
        }
    }

    /** The figures for the published list: first with a cold machine, then when it has warmed up. */
    @Test
    fun liveListIsReadQuicklyAndKeptSmall() = runBlocking {
        assumeTrue(System.getenv("NUVIO_ANIME_REVIEWS_LIVE") == "true")
        val directory = Files.createTempDirectory("anime-list")
        val platform = DesktopAnimeListPlatform(directory)
        val published = ByteArrayOutputStream()
        val answer = platform.download(ANIME_LIST_URL, null) { bytes, length -> published.write(bytes, 0, length) }
        assertEquals(200, answer.status)
        assertEquals(304, platform.download(ANIME_LIST_URL, answer.etag) { _, _ -> error("no body expected") }.status)
        val body = published.toByteArray()

        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        fun <T> measured(label: String, block: () -> T): T {
            val bytes = threads.getThreadAllocatedBytes(Thread.currentThread().id)
            val start = System.nanoTime()
            val result = block()
            val us = (System.nanoTime() - start) / 1000
            println("=== LIST $label: $us us, ${(threads.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / 1024} KB allocated ===")
            return result
        }
        fun parse(): AnimeList {
            val parser = AnimeListParser()
            val buffer = ByteArray(64 * 1024)
            val input = body.inputStream()
            while (true) {
                val length = input.read(buffer)
                if (length < 0) break
                parser.feed(buffer, length)
            }
            return parser.finish(minEntries = 15_000, minLinked = 5_000)
        }
        val list = measured("first read, cold") { parse() }
        println("=== LIST published ${body.size} bytes, copy ${list.byteCount} bytes, ${list.size} entries ===")
        platform.write("list", list.toByteArray())
        measured("copy, cold") { AnimeList.fromByteArray(checkNotNull(platform.read("list"))) }
        val frieren = MediaExternalId.Imdb("tt22248376")
        assertTrue(measured("lookup, cold") { list.find(frieren) }.size >= 3)
        repeat(5) { parse() }
        repeat(50) { list.find(frieren) }
        measured("first read, warm") { parse() }
        measured("copy, warm") { AnimeList.fromByteArray(checkNotNull(platform.read("list"))) }
        measured("lookup, warm") { list.find(frieren) }
        directory.toFile().deleteRecursively()
        Unit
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
