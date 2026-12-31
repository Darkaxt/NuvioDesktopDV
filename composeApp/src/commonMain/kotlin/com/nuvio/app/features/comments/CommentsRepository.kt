package com.nuvio.app.features.comments

import co.touchlab.kermit.Logger
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import com.nuvio.app.features.trakt.TraktCommentsRepository
import com.nuvio.app.features.trakt.TraktSignInUnavailableException
import com.nuvio.app.features.trakt.TraktPlatformClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val SOURCE_TIMEOUT_MS = 8_000L
internal val DEFAULT_RATE_LIMIT_COOLDOWN = 60.seconds
private const val MAL_FALLBACK_THRESHOLD = 5

// One hanging page can be that season's fault. After the second the service itself hangs.
private const val MAX_MAL_HANGS = 2

internal class CommentsRepositoryImpl(
    // Only whether there is a login: renewing it is part of Trakt's own request and time.
    private val isTraktConnected: suspend () -> Boolean = {
        TraktAuthRepository.ensureLoaded()
        TraktAuthRepository.isAuthenticated.value
    },
    private val activeProfileId: () -> Int = { ProfileRepository.activeProfileId },
    private val fetchTrakt: suspend (MetaDetails, Int, Boolean) -> TraktCommentsPage = { meta, page, force ->
        TraktCommentsRepository.getCommentsPage(meta, page = page, forceRefresh = force)
    },
    private val cachedTrakt: suspend (MetaDetails, Int) -> TraktCommentsPage? = TraktCommentsRepository::cachedPage,
    private val resolveAnimeIds: suspend (MetaDetails, Boolean) -> ResolvedAnimeIds = AnimeIdResolver::resolve,
    private val fetchAniList: suspend (ResolvedAnimeIds, Int) -> SourceReviewsPage = { ids, page ->
        AniListReviewsSource.fetchReviewsPage(
            anilistIds = ids.anilistIds,
            malIds = ids.malIds,
            page = page,
            multiSeason = ids.isMultiSeason,
        )
    },
    private val fetchMyAnimeList: suspend (List<MalPage>, Map<Int, String>, Long) -> MalFetchResult = { pending, labels, timeout ->
        MyAnimeListReviewsSource.fetchReviews(pending, seasonLabels = labels, timeoutMs = timeout)
    },
    private val nowMs: () -> Long = { TraktPlatformClock.nowEpochMs() },
    /** For the pauses after a refusal: a change of the device's clock neither ends nor prolongs them. */
    private val clock: TimeSource = TimeSource.Monotonic,
    private val sourceTimeoutMs: Long = SOURCE_TIMEOUT_MS,
) {
    private val log = Logger.withTag("CommentsRepository")

    private val stateMutex = Mutex()
    private val cache = CommentsPageCache { nowMs() }
    /** Until when a source that refused is left alone. */
    private val rateLimits = mutableMapOf<CommentSource, TimeMark>()

    suspend fun getCommentsPage(
        meta: MetaDetails,
        page: Int = 1,
        forceRefresh: Boolean = false,
        profileId: Int = activeProfileId(),
        onPartial: (List<TraktCommentReview>) -> Unit = {},
    ): TraktCommentsPage {
        if (!AnimeIdResolver.isAnimeCandidate(meta)) return getTraktOnlyPage(meta, page, forceRefresh)

        // Every page of MyAnimeList is tried once before one that failed is asked again by a retry.
        val malFailures = linkedMapOf<MalPage, Throwable>()
        val publish: suspend (List<TraktCommentReview>) -> Unit = { items ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (profileId == activeProfileId()) onPartial(items)
        }
        var result = getCombinedPage(meta, page, forceRefresh, profileId, malFailures, publish)
        // A page can end with nothing found while seasons are left. The title page would take that for "no reviews".
        while (result.items.isEmpty() && result.currentPage < result.pageCount && profileId == activeProfileId()) {
            val next = getCombinedPage(meta, result.currentPage + 1, forceRefresh = false, profileId, malFailures, publish)
            if (next.currentPage <= result.currentPage) break
            result = next
        }
        return result
    }

    /** Other titles have Trakt's comments only, but share its pause after too many requests. */
    private suspend fun getTraktOnlyPage(meta: MetaDetails, page: Int, forceRefresh: Boolean): TraktCommentsPage {
        val none = TraktCommentsPage(emptyList(), page, 0, 0)
        if (!isTraktConnected()) return none
        checkRateLimitCooldown(CommentSource.TRAKT)?.let { pause ->
            return (if (forceRefresh) null else cachedTrakt(meta, page)) ?: throw pause
        }
        return try {
            fetchTrakt(meta, page, forceRefresh)
        } catch (e: RateLimitedException) {
            recordRateLimit(CommentSource.TRAKT, e.retryAfterSeconds)
            throw e
        } catch (_: TraktSignInUnavailableException) {
            none
        }
    }

    private suspend fun getCombinedPage(
        meta: MetaDetails,
        requestedPage: Int,
        forceRefresh: Boolean,
        profileId: Int,
        malFailures: MutableMap<MalPage, Throwable>,
        publish: suspend (List<TraktCommentReview>) -> Unit,
    ): TraktCommentsPage {
        val traktConnected = isTraktConnected()
        // A number that became known since can rule out what was found without it.
        val knownIds = AnimeIdResolver.knownIds(meta)
        val cacheKey = "$profileId|${meta.type.lowercase()}|${meta.id}|$knownIds|$traktConnected"
        // Combined page N always starts from the position stored after page N-1.
        val (page, knownStart) = stateMutex.withLock {
            if (forceRefresh) cache.remove(cacheKey)
            val start = cache.startOf(cacheKey, requestedPage)
            cache.get(cacheKey, start.first)?.let { return it }
            start
        }
        val start = knownStart ?: SourceCursors(traktNextPage = if (traktConnected) 1 else null)

        val outcome = fetchAnimeCombined(meta, page, forceRefresh, start, malFailures, publish)

        // Do not store results under a profile that is no longer active.
        if (profileId == activeProfileId()) {
            stateMutex.withLock { cache.put(cacheKey, outcome.page, start, outcome.nextCursors, outcome.hadSourceFailure) }
        }
        return outcome.page
    }

    suspend fun clearCache() {
        stateMutex.withLock {
            cache.clear()
            rateLimits.clear()
        }
    }

    private data class CombinedOutcome(
        val page: TraktCommentsPage,
        val nextCursors: SourceCursors,
        val hadSourceFailure: Boolean,
    )

    private data class Lookup(
        val ids: ResolvedAnimeIds,
        val error: Throwable? = null,
    )

    private suspend fun fetchAnimeCombined(
        meta: MetaDetails,
        combinedPage: Int,
        forceRefresh: Boolean,
        cursors: SourceCursors,
        malFailures: MutableMap<MalPage, Throwable>,
        publish: suspend (List<TraktCommentReview>) -> Unit,
    ): CombinedOutcome = coroutineScope {
        val hasDirectTraktId = TraktCommentsRepository.resolveDirectPathId(meta) != null ||
            (AnimeIdResolver.knownIds(meta).tmdb != null && TraktCommentsRepository.resolveTmdbCandidate(meta) != null)
        val traktPageToAsk = cursors.traktNextPage
        val aniListToAsk = cursors.aniListNext
        // The title's own AniList or MyAnimeList number needs no lookup.
        val directIds = AnimeIdResolver.directIds(meta)

        val lookupDeferred = async { cursors.ids?.let { Lookup(it) } ?: lookUp(meta, directIds, isRetry = forceRefresh) }
        val traktDeferred = traktPageToAsk?.let { page ->
            async {
                // If title only had an anime id, use the list's matching IMDb id for Trakt.
                val target = if (hasDirectTraktId) meta else metaForTrakt(meta, lookupDeferred.await().ids)
                target?.let { runSource(CommentSource.TRAKT) { fetchTrakt(it, page, forceRefresh) } }
            }
        }
        val aniListDeferred = aniListToAsk?.let { at -> async { fetchAniListPart(directIds, lookupDeferred, at) } }

        val traktResult = traktDeferred?.await()
        val aniListResult = aniListDeferred?.await()
        val lookup = lookupDeferred.await()
        val traktPage = traktResult?.value
        val aniListPage = aniListResult?.value

        val combined = mutableListOf<TraktCommentReview>()
        if (traktPage != null) combined += traktPage.items
        if (aniListPage != null) combined += aniListPage.items

        // Under-5 rule counts combined page 1 of Trakt + AniList together, after both ended.
        val malUsed = cursors.malUsed ?: (combined.size < MAL_FALLBACK_THRESHOLD)
        val seasonTitles = cursors.seasonTitlesByMalId + aniListPage?.seasonTitlesByMalId.orEmpty()
        val malPending = cursors.malPending
            ?: lookup.ids.malIds.map { MalPage(it) }.takeIf { it.isNotEmpty() || lookup.error == null }
        val malResult = if (malUsed && !malPending.isNullOrEmpty()) {
            if (combined.isNotEmpty()) publish(combined.distinctBy { it.uniqueKey })
            fetchMyAnimeListPart(malPending, lookup.ids.fallbackSeasonLabelsByMalId() + seasonTitles, malFailures)
        } else {
            null
        }
        combined += malResult?.items.orEmpty()

        val firstError = traktResult?.error ?: aniListResult?.error ?: lookup.error ?: malResult?.error
        val nextCursors = SourceCursors(
            traktNextPage = when {
                traktPageToAsk == null -> null
                // Without the lookup it is not known yet whether Trakt has the title.
                traktResult == null -> traktPageToAsk.takeIf { lookup.error != null }
                traktResult.error != null -> traktPageToAsk // Retry the same Trakt page next time.
                traktPage != null && traktPage.currentPage < traktPage.pageCount && traktPage.items.isNotEmpty() ->
                    traktPageToAsk + 1
                else -> null
            },
            aniListNext = when {
                aniListToAsk == null -> null
                aniListResult?.error != null -> aniListToAsk // Retry the same AniList page next time.
                aniListPage == null -> null
                aniListPage.hasNextPage -> aniListToAsk.copy(page = aniListToAsk.page + 1)
                aniListToAsk.batch < aniListIds(directIds, lookup.ids).aniListBatches().lastIndex ->
                    AniListPosition(batch = aniListToAsk.batch + 1)
                else -> null
            },
            malUsed = malUsed,
            malPending = malResult?.pending ?: malPending,
            // A direct number alone may still get its other numbers from a later lookup.
            ids = lookup.ids.takeUnless { it.isEmpty || (lookup.error != null && !directIds.isEmpty) },
            seasonTitlesByMalId = seasonTitles,
        )

        // An error counts when nothing was found, unless a source got further and the next page goes on from there.
        val goesOn = (aniListPage != null && nextCursors.aniListNext != null) ||
            (malResult != null && malResult.gotFurther && !malFailures.serviceHangs && malResult.pending.any { it !in malFailures })
        if (combined.isEmpty() && firstError != null && !goesOn) throw firstError

        val itemCount = (traktPage?.itemCount ?: 0) + (aniListPage?.itemCount ?: 0) + malResult?.items.orEmpty().size
        CombinedOutcome(
            page = TraktCommentsPage(
                items = combined,
                currentPage = combinedPage,
                pageCount = if (nextCursors.hasMore) combinedPage + 1 else if (combined.isNotEmpty()) combinedPage else 0,
                itemCount = itemCount.coerceAtLeast(combined.size),
            ),
            nextCursors = nextCursors,
            hadSourceFailure = firstError != null,
        )
    }

    private fun metaForTrakt(meta: MetaDetails, ids: ResolvedAnimeIds): MetaDetails? =
        ids.traktImdbId(isMovie = meta.type.trim().equals("movie", ignoreCase = true))
            ?.takeIf { it.isNotBlank() }
            ?.let { meta.copy(imdbId = it) }

    /** Which numbers AniList is asked with: a direct AniList number never waits for the lookup. */
    private fun aniListIds(directIds: ResolvedAnimeIds, lookedUp: ResolvedAnimeIds): ResolvedAnimeIds =
        if (directIds.anilistIds.isNotEmpty()) directIds else lookedUp

    /** On a failure or timeout the title's own number is left, and the error says that the rest is missing. */
    private suspend fun lookUp(meta: MetaDetails, directIds: ResolvedAnimeIds, isRetry: Boolean): Lookup =
        try {
            val ids = withTimeout(sourceTimeoutMs) { resolveAnimeIds(meta, isRetry) }
            Lookup(ids, ids.lookupError)
        } catch (e: TimeoutCancellationException) {
            log.w { "Anime list timed out after ${sourceTimeoutMs}ms" }
            Lookup(directIds, IllegalStateException("The anime list timed out", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "Anime list lookup failed" }
            Lookup(directIds, e)
        }

    /** The lookup and AniList together share one 8-second budget. */
    private suspend fun fetchAniListPart(
        directIds: ResolvedAnimeIds,
        lookupDeferred: Deferred<Lookup>,
        at: AniListPosition,
    ): SourceOutcome<SourceReviewsPage> =
        try {
            withTimeout(sourceTimeoutMs) {
                val lookup = if (directIds.anilistIds.isNotEmpty()) Lookup(directIds) else lookupDeferred.await()
                val batch = lookup.ids.takeUnless { it.isEmpty }?.aniListBatches()?.getOrNull(at.batch)
                if (batch == null) {
                    SourceOutcome(error = lookup.error)
                } else {
                    runSource(CommentSource.ANILIST) { fetchAniList(batch, at.page) }
                }
            }
        } catch (e: TimeoutCancellationException) {
            log.w { "Anime list and AniList timed out after ${sourceTimeoutMs}ms" }
            SourceOutcome(error = IllegalStateException("AniList timed out", e))
        }

    /** A refusal (429) stops the questions; a failed page only makes room for the next one. */
    private val MalFetchResult.gotFurther: Boolean
        get() = finishedPages > 0 || (failed.isNotEmpty() && rateLimited == null)

    private val Map<MalPage, Throwable>.serviceHangs: Boolean
        get() = values.count { it is MalHangException } >= MAX_MAL_HANGS

    /**
     * MyAnimeList keeps its own time, as its finished pages count also when a later one is too slow. Pages in
     * [failures] are left out and stay pending; those that fail now are added.
     */
    private suspend fun fetchMyAnimeListPart(
        allPending: List<MalPage>,
        seasonLabels: Map<Int, String>,
        failures: MutableMap<MalPage, Throwable>,
    ): MalFetchResult {
        val (failedBefore, pending) = allPending.partition { it in failures }
        if (pending.isEmpty() || failures.serviceHangs) {
            return MalFetchResult(emptyList(), error = failures.values.first(), pending = allPending)
        }
        checkRateLimitCooldown(CommentSource.MYANIMELIST)?.let {
            return MalFetchResult(emptyList(), error = it, pending = allPending)
        }
        val result = try {
            fetchMyAnimeList(pending, seasonLabels, sourceTimeoutMs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RateLimitedException) {
            MalFetchResult(emptyList(), error = e, rateLimited = e, pending = pending)
        } catch (e: Exception) {
            log.w(e) { "MyAnimeList comments failed" }
            MalFetchResult(emptyList(), error = e, pending = pending)
        }
        result.rateLimited?.let { recordRateLimit(CommentSource.MYANIMELIST, it.retryAfterSeconds) }
        failures += result.failed
        return result.copy(pending = result.pending + failedBefore)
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
        val end = stateMutex.withLock { rateLimits[source] } ?: return null
        val remaining = -end.elapsedNow()
        if (!remaining.isPositive()) {
            stateMutex.withLock { rateLimits.remove(source) }
            return null
        }
        val remainingSec = remaining.inWholeSeconds.let { if (remaining > it.seconds) it + 1 else it }
        return RateLimitedException(
            "${source.displayName} rate limit active (${remainingSec}s remaining)",
            retryAfterSeconds = remainingSec,
        )
    }

    private suspend fun recordRateLimit(source: CommentSource, retryAfterSeconds: Long?) {
        val cooldown = retryAfterSeconds?.takeIf { it > 0 }?.seconds ?: DEFAULT_RATE_LIMIT_COOLDOWN
        stateMutex.withLock {
            rateLimits[source] = clock.markNow() + cooldown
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
        onPartial: (List<TraktCommentReview>) -> Unit = {},
    ): TraktCommentsPage = impl.getCommentsPage(
        meta = meta,
        page = page,
        forceRefresh = forceRefresh,
        profileId = profileId,
        onPartial = onPartial,
    )

    suspend fun clearCache() = impl.clearCache()
}
