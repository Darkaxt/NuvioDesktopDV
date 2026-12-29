package com.nuvio.app.features.comments

import com.nuvio.app.features.trakt.TraktCommentsPage

private const val GOOD_CACHE_TTL_MS = 10 * 60_000L
private const val PARTIAL_FAILURE_CACHE_TTL_MS = 60_000L
private const val MAX_CACHED_TITLES = 20

/** Where AniList goes on: the batch of seasons, and the page of their reviews. */
internal data class AniListPosition(val batch: Int = 0, val page: Int = 1)

/** Where each source goes on after a combined page. A source without a position has ended. */
internal data class SourceCursors(
    val traktNextPage: Int?,
    val aniListNext: AniListPosition? = AniListPosition(),
    /** Decided once, by the under-5 rule on combined page 1. */
    val malUsed: Boolean? = null,
    /** Null until the title's MyAnimeList numbers are known. */
    val malPending: List<MalPage>? = null,
    /** The numbers paging began with, so that a position always means the same season. */
    val ids: ResolvedAnimeIds? = null,
    val seasonTitlesByMalId: Map<Int, String> = emptyMap(),
) {
    val hasMore: Boolean
        get() = traktNextPage != null || aniListNext != null || (malUsed == true && malPending?.isEmpty() != true)
}

/**
 * The combined pages of the titles seen last. Reviews are long, so expired ones are removed on every use and only
 * [MAX_CACHED_TITLES] titles are kept; the few numbers that say where paging goes on stay for the session.
 * Not thread-safe: the owner locks.
 */
internal class CommentsPageCache(private val nowMs: () -> Long) {
    private class Entry(val page: TraktCommentsPage, val isPartial: Boolean, val updatedAtMs: Long)

    private val pages = mutableMapOf<String, Map<Int, Entry>>()
    private val positions = mutableMapOf<String, Map<Int, SourceCursors>>()

    val titleCount: Int get() = pages.size

    /** The number and start of [page], or of the first page before it whose start is known. Null start: page 1. */
    fun startOf(key: String, page: Int): Pair<Int, SourceCursors?> {
        val before = positions[key]?.filterKeys { it < page }?.maxByOrNull { it.key } ?: return 1 to null
        return before.key + 1 to before.value
    }

    fun get(key: String, page: Int): TraktCommentsPage? {
        removeExpired()
        val title = pages.remove(key) ?: return null
        pages[key] = title // Now the one used last.
        return title[page]?.page
    }

    /** Pages after [page] began where its previous version ended, so they go. */
    fun put(
        key: String,
        page: TraktCommentsPage,
        start: SourceCursors,
        end: SourceCursors,
        isPartial: Boolean,
    ) {
        val number = page.currentPage
        val earlier = positions[key].orEmpty().filterKeys { it < number }
        // The page before was fetched again in the meantime: this one no longer follows it.
        if (number > 1 && earlier[number - 1] != start) return
        positions[key] = earlier + (number to end)
        val title = pages.remove(key).orEmpty().filterKeys { it < number }
        pages[key] = title + (number to Entry(page, isPartial, nowMs()))
        removeExpired()
        while (pages.size > MAX_CACHED_TITLES) pages.remove(pages.keys.first())
    }

    fun remove(key: String) {
        pages.remove(key)
        positions.remove(key)
    }

    fun clear() {
        pages.clear()
        positions.clear()
    }

    private fun removeExpired() {
        val now = nowMs()
        for (key in pages.keys.toList()) {
            val title = pages.getValue(key)
            val fresh = title.filterValues {
                // Below 0 the clock was set back, and how old the page is cannot be told.
                now - it.updatedAtMs in 0..if (it.isPartial) PARTIAL_FAILURE_CACHE_TTL_MS else GOOD_CACHE_TTL_MS
            }
            if (fresh.isEmpty()) pages.remove(key) else if (fresh.size < title.size) pages[key] = fresh
        }
    }
}
