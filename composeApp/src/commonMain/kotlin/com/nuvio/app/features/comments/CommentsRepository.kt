package com.nuvio.app.features.comments

import co.touchlab.kermit.Logger
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import com.nuvio.app.features.trakt.TraktCommentsRepository
import com.nuvio.app.features.trakt.TraktPlatformClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

private const val COMMENTS_CACHE_TTL_MS = 10 * 60_000L
private const val SOURCE_TIMEOUT_MS = 8_000L
private const val MAL_FALLBACK_THRESHOLD = 5

internal class CommentsRepositoryImpl(
    private val isTraktConnected: suspend () -> Boolean = { TraktAuthRepository.authorizedHeaders() != null },
    private val fetchTrakt: suspend (MetaDetails, Int, Boolean) -> TraktCommentsPage = { meta, page, force ->
        TraktCommentsRepository.getCommentsPage(meta, page = page, forceRefresh = force)
    },
    private val resolveAnimeIds: suspend (MetaDetails) -> ResolvedAnimeIds = { meta ->
        AnimeIdResolver.resolve(meta)
    },
    private val fetchAniList: suspend (ResolvedAnimeIds, Int) -> SourceReviewsPage = { ids, page ->
        AniListReviewsSource.fetchReviewsPage(
            anilistIds = ids.anilistIds,
            malIds = ids.malIds,
            page = page,
            multiSeason = ids.isMultiSeason,
        )
    },
    private val fetchMyAnimeList: suspend (ResolvedAnimeIds) -> List<TraktCommentReview> = { ids ->
        MyAnimeListReviewsSource.fetchReviews(ids.malIds)
    },
    private val nowMs: () -> Long = { TraktPlatformClock.nowEpochMs() },
    private val sourceTimeoutMs: Long = SOURCE_TIMEOUT_MS,
) {
    private val log = Logger.withTag("CommentsRepository")

    private data class TimedCache(
        val pages: Map<Int, TraktCommentsPage>,
        val updatedAtMs: Long,
    )

    private val cacheMutex = Mutex()
    private val cache = mutableMapOf<String, TimedCache>()

    suspend fun getCommentsPage(
        meta: MetaDetails,
        page: Int = 1,
        forceRefresh: Boolean = false,
    ): TraktCommentsPage {
        val traktConnected = isTraktConnected()
        val animeCandidate = AnimeIdResolver.isAnimeCandidate(meta)
        if (!traktConnected && !animeCandidate) {
            return TraktCommentsPage(emptyList(), page, 0, 0)
        }

        val cacheKey = "${meta.type.lowercase()}|${meta.id}|$traktConnected"
        if (forceRefresh) {
            cacheMutex.withLock { cache.remove(cacheKey) }
        } else {
            cacheMutex.withLock {
                val cached = cache[cacheKey]
                if (cached != null && nowMs() - cached.updatedAtMs <= COMMENTS_CACHE_TTL_MS) {
                    cached.pages[page]?.let { return it }
                }
            }
        }

        val result = if (!animeCandidate) {
            fetchTraktOnly(meta, page, forceRefresh)
        } else {
            fetchAnimeCombined(meta, page, forceRefresh, traktConnected)
        }

        cacheMutex.withLock {
            val cached = cache[cacheKey]
            val existingPages = if (cached != null && nowMs() - cached.updatedAtMs <= COMMENTS_CACHE_TTL_MS) {
                cached.pages
            } else {
                emptyMap()
            }
            cache[cacheKey] = TimedCache(
                pages = existingPages + (page to result),
                updatedAtMs = nowMs(),
            )
        }
        return result
    }

    suspend fun clearCache() {
        cacheMutex.withLock { cache.clear() }
    }

    private suspend fun fetchTraktOnly(
        meta: MetaDetails,
        page: Int,
        forceRefresh: Boolean,
    ): TraktCommentsPage {
        return try {
            withTimeout(sourceTimeoutMs) {
                fetchTrakt(meta, page, forceRefresh)
            }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException("Trakt comments timed out", e)
        }
    }

    private suspend fun fetchAnimeCombined(
        meta: MetaDetails,
        page: Int,
        forceRefresh: Boolean,
        traktConnected: Boolean,
    ): TraktCommentsPage = coroutineScope {
        val traktDeferred = if (traktConnected) {
            async {
                runSource("Trakt") { fetchTrakt(meta, page, forceRefresh) }
            }
        } else {
            null
        }

        val resolvedIdsResult = runSource("ARM") { resolveAnimeIds(meta) }
        val resolvedIds = resolvedIdsResult.value ?: ResolvedAnimeIds(emptyList())

        val aniListDeferred = if (!resolvedIds.isEmpty) {
            async {
                runSource("AniList") { fetchAniList(resolvedIds, page) }
            }
        } else {
            null
        }

        val traktResult = traktDeferred?.await()
        val aniListResult = aniListDeferred?.await()

        val traktPage = traktResult?.value
        val aniListPage = aniListResult?.value

        val combined = mutableListOf<TraktCommentReview>()
        if (traktPage != null) combined += traktPage.items
        if (aniListPage != null) combined += aniListPage.items

        var malError: Throwable? = null
        if (page == 1 && combined.size < MAL_FALLBACK_THRESHOLD && resolvedIds.malIds.isNotEmpty()) {
            val malResult = runSource("MyAnimeList") { fetchMyAnimeList(resolvedIds) }
            if (malResult.value != null) {
                combined += malResult.value
            } else {
                malError = malResult.error
            }
        }

        val firstError = traktResult?.error ?: aniListResult?.error ?: malError ?: resolvedIdsResult.error
        if (combined.isEmpty() && firstError != null) {
            throw firstError
        }

        val pageCount = maxOf(
            traktPage?.pageCount ?: 0,
            aniListPage?.pageCount ?: 0,
            if (combined.isNotEmpty()) page else 0,
        )
        val itemCount = (traktPage?.itemCount ?: 0) + (aniListPage?.itemCount ?: 0) +
            if (page == 1 && combined.size > ((traktPage?.items?.size ?: 0) + (aniListPage?.items?.size ?: 0))) {
                combined.size - (traktPage?.items?.size ?: 0) - (aniListPage?.items?.size ?: 0)
            } else {
                0
            }

        TraktCommentsPage(
            items = combined,
            currentPage = page,
            pageCount = pageCount,
            itemCount = itemCount.coerceAtLeast(combined.size),
        )
    }

    private data class SourceOutcome<T>(
        val value: T? = null,
        val error: Throwable? = null,
    )

    private suspend fun <T> runSource(name: String, block: suspend () -> T): SourceOutcome<T> {
        return try {
            val result = withTimeout(sourceTimeoutMs) { block() }
            SourceOutcome(value = result)
        } catch (e: TimeoutCancellationException) {
            log.w { "$name comments timed out after ${sourceTimeoutMs}ms" }
            SourceOutcome(error = IllegalStateException("$name timed out", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "$name comments failed" }
            SourceOutcome(error = e)
        }
    }
}

object CommentsRepository {
    private val impl = CommentsRepositoryImpl()

    suspend fun getCommentsPage(
        meta: MetaDetails,
        page: Int = 1,
        forceRefresh: Boolean = false,
    ): TraktCommentsPage = impl.getCommentsPage(meta, page = page, forceRefresh = forceRefresh)

    suspend fun clearCache() = impl.clearCache()
}
