package com.nuvio.app.features.comments

import co.touchlab.kermit.Logger
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.trakt.CommentSource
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

private const val GOOD_CACHE_TTL_MS = 10 * 60_000L
private const val PARTIAL_FAILURE_CACHE_TTL_MS = 60_000L
private const val SOURCE_TIMEOUT_MS = 8_000L
private const val DEFAULT_RATE_LIMIT_COOLDOWN_MS = 60_000L
private const val MAL_FALLBACK_THRESHOLD = 5

internal class CommentsRepositoryImpl(
    private val isTraktConnected: suspend () -> Boolean = { TraktAuthRepository.authorizedHeaders() != null },
    private val activeProfileId: () -> Int = { ProfileRepository.activeProfileId },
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
    private val fetchMyAnimeList: suspend (ResolvedAnimeIds, Map<Int, String>) -> List<TraktCommentReview> = { ids, labels ->
        MyAnimeListReviewsSource.fetchReviews(ids.malIds, seasonLabels = labels)
    },
    private val nowMs: () -> Long = { TraktPlatformClock.nowEpochMs() },
    private val sourceTimeoutMs: Long = SOURCE_TIMEOUT_MS,
) {
    private val log = Logger.withTag("CommentsRepository")

    private data class CachedPageEntry(
        val page: TraktCommentsPage,
        val hadSourceFailure: Boolean,
        val updatedAtMs: Long,
    )

    private data class SourceCursors(
        val traktHasMore: Boolean = true,
        val aniListHasMore: Boolean = true,
    )

    private data class TitleCache(
        val pages: Map<Int, CachedPageEntry> = emptyMap(),
        val cursors: SourceCursors = SourceCursors(),
    )

    private val stateMutex = Mutex()
    private val cache = mutableMapOf<String, TitleCache>()
    private val rateLimitUntilMs = mutableMapOf<CommentSource, Long>()

    suspend fun getCommentsPage(
        meta: MetaDetails,
        page: Int = 1,
        forceRefresh: Boolean = false,
        profileId: Int = activeProfileId(),
    ): TraktCommentsPage {
        // Non-anime titles stay completely as they are: direct TraktCommentsRepository call.
        if (!AnimeIdResolver.isAnimeCandidate(meta)) {
            if (!isTraktConnected()) return TraktCommentsPage(emptyList(), page, 0, 0)
            return fetchTrakt(meta, page, forceRefresh)
        }

        val traktConnected = isTraktConnected()
        val cacheKey = "$profileId|${meta.type.lowercase()}|${meta.id}|$traktConnected"
        if (forceRefresh) {
            stateMutex.withLock { cache.remove(cacheKey) }
        } else {
            stateMutex.withLock {
                val entry = cache[cacheKey]?.pages?.get(page)
                if (entry != null) {
                    val ttl = if (entry.hadSourceFailure) PARTIAL_FAILURE_CACHE_TTL_MS else GOOD_CACHE_TTL_MS
                    if (nowMs() - entry.updatedAtMs <= ttl) {
                        return entry.page
                    }
                }
            }
        }

        val currentCursors = if (page == 1 || forceRefresh) {
            SourceCursors(traktHasMore = traktConnected, aniListHasMore = true)
        } else {
            stateMutex.withLock {
                cache[cacheKey]?.cursors ?: SourceCursors(traktHasMore = traktConnected, aniListHasMore = true)
            }
        }

        val outcome = fetchAnimeCombined(
            meta = meta,
            page = page,
            forceRefresh = forceRefresh,
            traktConnected = traktConnected,
            cursors = currentCursors,
        )

        // Do not store results under a profile that is no longer active.
        if (profileId == activeProfileId()) {
            stateMutex.withLock {
                val existing = cache[cacheKey] ?: TitleCache()
                val updatedPages = if (page == 1 && forceRefresh) {
                    mapOf(page to CachedPageEntry(outcome.page, outcome.hadSourceFailure, nowMs()))
                } else {
                    existing.pages + (page to CachedPageEntry(outcome.page, outcome.hadSourceFailure, nowMs()))
                }
                cache[cacheKey] = TitleCache(pages = updatedPages, cursors = outcome.nextCursors)
            }
        }
        return outcome.page
    }

    suspend fun clearCache() {
        stateMutex.withLock {
            cache.clear()
            rateLimitUntilMs.clear()
        }
    }

    private data class CombinedOutcome(
        val page: TraktCommentsPage,
        val nextCursors: SourceCursors,
        val hadSourceFailure: Boolean,
    )

    private data class AniListBundle(
        val resolvedIds: ResolvedAnimeIds,
        val page: SourceReviewsPage?,
        val error: Throwable? = null,
    )

    private suspend fun fetchAnimeCombined(
        meta: MetaDetails,
        page: Int,
        forceRefresh: Boolean,
        traktConnected: Boolean,
        cursors: SourceCursors,
    ): CombinedOutcome = coroutineScope {
        val isMovie = meta.type.trim().equals("movie", ignoreCase = true)
        val hasDirectTraktId = TraktCommentsRepository.resolveDirectPathId(meta) != null ||
            TraktCommentsRepository.resolveTmdbCandidate(meta) != null
        val shouldQueryTrakt = traktConnected && (page == 1 || cursors.traktHasMore)
        val shouldQueryAniList = page == 1 || cursors.aniListHasMore

        val traktDeferred = if (shouldQueryTrakt && hasDirectTraktId) {
            async {
                runSource(CommentSource.TRAKT) { fetchTrakt(meta, page, forceRefresh) }
            }
        } else {
            null
        }

        // Lookup (ARM) and AniList together share one 8-second timeout budget.
        val aniListDeferred = async {
            fetchArmAndAniList(meta, page, shouldQueryAniList)
        }

        val aniListBundle = aniListDeferred.await()
        val resolvedIds = aniListBundle.resolvedIds

        // If title only had an anime id, use ARM's matching IMDb id for Trakt (never a TMDB season link).
        val traktResult = when {
            traktDeferred != null -> traktDeferred.await()
            shouldQueryTrakt && !hasDirectTraktId -> {
                val mappedImdb = resolvedIds.traktImdbId(isMovie = isMovie)
                if (!mappedImdb.isNullOrBlank()) {
                    runSource(CommentSource.TRAKT) {
                        fetchTrakt(meta.copy(imdbId = mappedImdb), page, forceRefresh)
                    }
                } else {
                    null
                }
            }
            else -> null
        }

        val traktPage = traktResult?.value
        val aniListPage = aniListBundle.page

        val combined = mutableListOf<TraktCommentReview>()
        if (traktPage != null) combined += traktPage.items
        if (aniListPage != null) combined += aniListPage.items

        // Under-5 rule counts page 1 of Trakt + AniList together, after both ended.
        var malError: Throwable? = null
        var malCount = 0
        if (page == 1 && combined.size < MAL_FALLBACK_THRESHOLD && resolvedIds.malIds.isNotEmpty()) {
            val seasonLabels = aniListPage?.seasonTitlesByMalId.orEmpty()
                .ifEmpty { resolvedIds.fallbackSeasonLabelsByMalId() }
            val malResult = runSource(CommentSource.MYANIMELIST) {
                fetchMyAnimeList(resolvedIds, seasonLabels)
            }
            if (malResult.value != null) {
                combined += malResult.value
                malCount = malResult.value.size
            } else {
                malError = malResult.error
            }
        }

        val firstError = traktResult?.error ?: aniListBundle.error ?: malError
        if (combined.isEmpty() && firstError != null) {
            throw firstError
        }

        val nextTraktHasMore = when {
            !traktConnected -> false
            traktResult == null -> cursors.traktHasMore && hasDirectTraktId
            traktResult.error != null -> cursors.traktHasMore
            else -> traktPage != null && traktPage.currentPage < traktPage.pageCount && traktPage.items.isNotEmpty()
        }
        val nextAniListHasMore = when {
            !shouldQueryAniList -> false
            aniListBundle.error != null -> cursors.aniListHasMore
            else -> aniListPage?.hasNextPage == true
        }
        val hasMoreOverall = nextTraktHasMore || nextAniListHasMore
        val pageCount = if (hasMoreOverall) page + 1 else if (combined.isNotEmpty()) page else 0
        val itemCount = (traktPage?.itemCount ?: 0) + (aniListPage?.itemCount ?: 0) + malCount

        CombinedOutcome(
            page = TraktCommentsPage(
                items = combined,
                currentPage = page,
                pageCount = pageCount,
                itemCount = itemCount.coerceAtLeast(combined.size),
            ),
            nextCursors = SourceCursors(
                traktHasMore = nextTraktHasMore,
                aniListHasMore = nextAniListHasMore,
            ),
            hadSourceFailure = firstError != null,
        )
    }

    private suspend fun fetchArmAndAniList(
        meta: MetaDetails,
        page: Int,
        shouldQueryAniList: Boolean,
    ): AniListBundle {
        return try {
            withTimeout(sourceTimeoutMs) {
                val resolvedIds = resolveAnimeIds(meta)
                if (!shouldQueryAniList || resolvedIds.isEmpty) {
                    return@withTimeout AniListBundle(resolvedIds = resolvedIds, page = null)
                }
                val cooldownError = checkRateLimitCooldown(CommentSource.ANILIST)
                if (cooldownError != null) {
                    return@withTimeout AniListBundle(resolvedIds = resolvedIds, page = null, error = cooldownError)
                }
                val aniPage = try {
                    fetchAniList(resolvedIds, page)
                } catch (e: RateLimitedException) {
                    recordRateLimit(CommentSource.ANILIST, e.retryAfterSeconds)
                    return@withTimeout AniListBundle(resolvedIds = resolvedIds, page = null, error = e)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.w(e) { "AniList comments failed" }
                    return@withTimeout AniListBundle(resolvedIds = resolvedIds, page = null, error = e)
                }
                AniListBundle(resolvedIds = resolvedIds, page = aniPage)
            }
        } catch (e: TimeoutCancellationException) {
            log.w { "ARM/AniList comments timed out after ${sourceTimeoutMs}ms" }
            AniListBundle(
                resolvedIds = ResolvedAnimeIds(emptyList()),
                page = null,
                error = IllegalStateException("AniList timed out", e),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "ARM lookup failed" }
            AniListBundle(resolvedIds = ResolvedAnimeIds(emptyList()), page = null, error = e)
        }
    }

    private data class SourceOutcome<T>(
        val value: T? = null,
        val error: Throwable? = null,
    )

    private suspend fun <T> runSource(
        source: CommentSource,
        block: suspend () -> T,
    ): SourceOutcome<T> {
        checkRateLimitCooldown(source)?.let { return SourceOutcome(error = it) }
        return try {
            val result = withTimeout(sourceTimeoutMs) { block() }
            SourceOutcome(value = result)
        } catch (e: TimeoutCancellationException) {
            log.w { "${source.displayName} comments timed out after ${sourceTimeoutMs}ms" }
            SourceOutcome(error = IllegalStateException("${source.displayName} timed out", e))
        } catch (e: RateLimitedException) {
            recordRateLimit(source, e.retryAfterSeconds)
            log.w { "${source.displayName} rate-limited" }
            SourceOutcome(error = e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "${source.displayName} comments failed" }
            SourceOutcome(error = e)
        }
    }

    private suspend fun checkRateLimitCooldown(source: CommentSource): RateLimitedException? {
        val until = stateMutex.withLock { rateLimitUntilMs[source] } ?: return null
        val remainingMs = until - nowMs()
        if (remainingMs <= 0L) {
            stateMutex.withLock { rateLimitUntilMs.remove(source) }
            return null
        }
        val remainingSec = (remainingMs + 999L) / 1000L
        return RateLimitedException(
            "${source.displayName} rate limit active (${remainingSec}s remaining)",
            retryAfterSeconds = remainingSec,
        )
    }

    private suspend fun recordRateLimit(source: CommentSource, retryAfterSeconds: Long?) {
        val cooldownMs = (retryAfterSeconds?.takeIf { it > 0 }?.times(1000L)) ?: DEFAULT_RATE_LIMIT_COOLDOWN_MS
        stateMutex.withLock {
            rateLimitUntilMs[source] = nowMs() + cooldownMs
        }
    }
}

object CommentsRepository {
    private val impl = CommentsRepositoryImpl()

    suspend fun getCommentsPage(
        meta: MetaDetails,
        page: Int = 1,
        forceRefresh: Boolean = false,
        profileId: Int = ProfileRepository.activeProfileId,
    ): TraktCommentsPage = impl.getCommentsPage(
        meta = meta,
        page = page,
        forceRefresh = forceRefresh,
        profileId = profileId,
    )

    suspend fun clearCache() = impl.clearCache()
}
