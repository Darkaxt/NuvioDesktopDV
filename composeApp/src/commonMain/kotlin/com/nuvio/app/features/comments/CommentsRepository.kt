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
    private val fetchMyAnimeList: suspend (ResolvedAnimeIds, Map<Int, String>, Long) -> MalFetchResult = { ids, labels, timeout ->
        MyAnimeListReviewsSource.fetchReviews(ids.malIds, seasonLabels = labels, timeoutMs = timeout)
    },
    private val nowMs: () -> Long = { TraktPlatformClock.nowEpochMs() },
    private val sourceTimeoutMs: Long = SOURCE_TIMEOUT_MS,
) {
    private val log = Logger.withTag("CommentsRepository")

    private data class SourceCursors(
        val traktNextPage: Int? = 1,
        val aniListNextPage: Int? = 1,
    ) {
        val hasMore: Boolean get() = traktNextPage != null || aniListNextPage != null
    }

    private data class CachedPageEntry(
        val page: TraktCommentsPage,
        val afterCursors: SourceCursors,
        val hadSourceFailure: Boolean,
        val updatedAtMs: Long,
    )

    private data class TitleCache(
        val pages: Map<Int, CachedPageEntry> = emptyMap(),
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

        // Combined page N always starts from the cursor state stored after page N-1.
        val startingCursors = if (page <= 1 || forceRefresh) {
            SourceCursors(traktNextPage = if (traktConnected) 1 else null, aniListNextPage = 1)
        } else {
            stateMutex.withLock {
                cache[cacheKey]?.pages?.get(page - 1)?.afterCursors
                    ?: SourceCursors(traktNextPage = if (traktConnected) page else null, aniListNextPage = page)
            }
        }

        val outcome = fetchAnimeCombined(
            meta = meta,
            combinedPage = page,
            forceRefresh = forceRefresh,
            traktConnected = traktConnected,
            cursors = startingCursors,
        )

        // Do not store results under a profile that is no longer active.
        if (profileId == activeProfileId()) {
            stateMutex.withLock {
                val existing = cache[cacheKey] ?: TitleCache()
                val newEntry = CachedPageEntry(
                    page = outcome.page,
                    afterCursors = outcome.nextCursors,
                    hadSourceFailure = outcome.hadSourceFailure,
                    updatedAtMs = nowMs(),
                )
                val updatedPages = if (page == 1 && forceRefresh) {
                    mapOf(page to newEntry)
                } else {
                    existing.pages + (page to newEntry)
                }
                cache[cacheKey] = TitleCache(pages = updatedPages)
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
        combinedPage: Int,
        forceRefresh: Boolean,
        traktConnected: Boolean,
        cursors: SourceCursors,
    ): CombinedOutcome = coroutineScope {
        val isMovie = meta.type.trim().equals("movie", ignoreCase = true)
        val hasDirectTraktId = TraktCommentsRepository.resolveDirectPathId(meta) != null ||
            TraktCommentsRepository.resolveTmdbCandidate(meta) != null
        val traktPageToAsk = if (traktConnected) cursors.traktNextPage else null
        val aniListPageToAsk = cursors.aniListNextPage

        val traktDeferred = if (traktPageToAsk != null && hasDirectTraktId) {
            async {
                runSource(CommentSource.TRAKT) { fetchTrakt(meta, traktPageToAsk, forceRefresh) }
            }
        } else {
            null
        }

        // Lookup (ARM) and AniList together share one 8-second timeout budget.
        val aniListDeferred = async {
            fetchArmAndAniList(meta, aniListPageToAsk)
        }

        val aniListBundle = aniListDeferred.await()
        val resolvedIds = aniListBundle.resolvedIds

        // If title only had an anime id, use ARM's matching IMDb id for Trakt (never a TMDB season link).
        val traktResult = when {
            traktDeferred != null -> traktDeferred.await()
            traktPageToAsk != null && !hasDirectTraktId -> {
                val mappedImdb = resolvedIds.traktImdbId(isMovie = isMovie)
                if (!mappedImdb.isNullOrBlank()) {
                    runSource(CommentSource.TRAKT) {
                        fetchTrakt(meta.copy(imdbId = mappedImdb), traktPageToAsk, forceRefresh)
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

        // Under-5 rule counts combined page 1 of Trakt + AniList together, after both ended.
        var malError: Throwable? = null
        var malCount = 0
        if (combinedPage == 1 && combined.size < MAL_FALLBACK_THRESHOLD && resolvedIds.malIds.isNotEmpty()) {
            val cooldownError = checkRateLimitCooldown(CommentSource.MYANIMELIST)
            if (cooldownError != null) {
                malError = cooldownError
            } else {
                val seasonLabels = aniListPage?.seasonTitlesByMalId.orEmpty()
                    .ifEmpty { resolvedIds.fallbackSeasonLabelsByMalId() }
                val malResult = try {
                    fetchMyAnimeList(resolvedIds, seasonLabels, sourceTimeoutMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RateLimitedException) {
                    MalFetchResult(emptyList(), error = e, rateLimited = e)
                } catch (e: Exception) {
                    log.w(e) { "MyAnimeList comments failed" }
                    MalFetchResult(emptyList(), error = e)
                }
                malResult.rateLimited?.let { recordRateLimit(CommentSource.MYANIMELIST, it.retryAfterSeconds) }
                if (malResult.items.isNotEmpty()) {
                    combined += malResult.items
                    malCount = malResult.items.size
                }
                if (malResult.error != null) {
                    malError = malResult.error
                }
            }
        }

        val firstError = traktResult?.error ?: aniListBundle.error ?: malError
        if (combined.isEmpty() && firstError != null) {
            throw firstError
        }

        val nextTraktPage = when {
            traktPageToAsk == null -> null
            traktResult == null -> null
            traktResult.error != null -> traktPageToAsk // Retry the same Trakt page next time.
            traktPage != null && traktPage.currentPage < traktPage.pageCount && traktPage.items.isNotEmpty() -> traktPageToAsk + 1
            else -> null
        }
        val nextAniListPage = when {
            aniListPageToAsk == null -> null
            aniListBundle.error != null -> aniListPageToAsk // Retry the same AniList page next time.
            aniListPage?.hasNextPage == true -> aniListPageToAsk + 1
            else -> null
        }
        val nextCursors = SourceCursors(
            traktNextPage = nextTraktPage,
            aniListNextPage = nextAniListPage,
        )
        val pageCount = if (nextCursors.hasMore) combinedPage + 1 else if (combined.isNotEmpty()) combinedPage else 0
        val itemCount = (traktPage?.itemCount ?: 0) + (aniListPage?.itemCount ?: 0) + malCount

        CombinedOutcome(
            page = TraktCommentsPage(
                items = combined,
                currentPage = combinedPage,
                pageCount = pageCount,
                itemCount = itemCount.coerceAtLeast(combined.size),
            ),
            nextCursors = nextCursors,
            hadSourceFailure = firstError != null,
        )
    }

    private suspend fun fetchArmAndAniList(
        meta: MetaDetails,
        aniListPageToAsk: Int?,
    ): AniListBundle {
        // Keep resolved ARM ids outside withTimeout so a slow AniList never discards them.
        var resolvedIds = ResolvedAnimeIds(emptyList())
        return try {
            withTimeout(sourceTimeoutMs) {
                resolvedIds = resolveAnimeIds(meta)
                if (aniListPageToAsk == null || resolvedIds.isEmpty) {
                    return@withTimeout AniListBundle(resolvedIds = resolvedIds, page = null)
                }
                val cooldownError = checkRateLimitCooldown(CommentSource.ANILIST)
                if (cooldownError != null) {
                    return@withTimeout AniListBundle(resolvedIds = resolvedIds, page = null, error = cooldownError)
                }
                val aniPage = try {
                    fetchAniList(resolvedIds, aniListPageToAsk)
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
                resolvedIds = resolvedIds,
                page = null,
                error = IllegalStateException("AniList timed out", e),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "ARM lookup failed" }
            AniListBundle(resolvedIds = resolvedIds, page = null, error = e)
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
