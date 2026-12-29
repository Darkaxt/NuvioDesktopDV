package com.nuvio.app.features.trakt

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.comments.RateLimitedException
import com.nuvio.app.features.comments.parseRetryAfterSeconds
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.servers.ServerItemRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

private const val COMMENTS_SORT = "likes"
private const val COMMENTS_LIMIT = 100
private const val COMMENTS_CACHE_TTL_MS = 10 * 60_000L
private const val COMMENTS_CACHE_MAX_TITLES = 20
private val INLINE_SPOILER_REGEX = Regex(
    "(?is)\\[spoiler\\].*?\\[/spoiler\\]"
)
private val INLINE_SPOILER_TAG_REGEX = Regex("\\[/?spoiler\\]", RegexOption.IGNORE_CASE)
private val SPACES_IN_LINE_REGEX = Regex("[^\\S\\n]+")
private val EXTRA_BLANK_LINES_REGEX = Regex("\\n{3,}")

private val commentsJson = Json { ignoreUnknownKeys = true }

/** There is a login, but it could not be renewed now. */
internal class TraktSignInUnavailableException : IllegalStateException()

object TraktCommentsRepository {
    private val log = Logger.withTag("TraktComments")

    private data class TimedCache(
        val pages: Map<Int, List<TraktCommentReview>>,
        val pageCount: Int,
        val itemCount: Int,
        /** When its first page was fetched: all pages end together, as each begins where the one before ended. */
        val updatedAtMs: Long,
    )

    /** An age below 0 means that the clock was set back, and that nobody knows how old it is. */
    private fun TimedCache.isFresh(): Boolean = nowMs() - updatedAtMs in 0..COMMENTS_CACHE_TTL_MS

    private val loginScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Renewing the login goes on when the caller stops waiting: Trakt accepts the old refresh token only once. */
    internal var authorizedHeaders: suspend () -> Map<String, String>? = {
        loginScope.async { TraktAuthRepository.authorizedHeaders() }.await()
            ?: if (TraktAuthRepository.isAuthenticated.value) throw TraktSignInUnavailableException() else null
    }
    internal var request: suspend (String, Map<String, String>) -> RawHttpResponse = { url, headers ->
        httpRequestRaw(method = "GET", url = url, headers = mapOf("Accept" to "application/json") + headers, body = "")
    }
    internal var failureMessage: suspend (Int) -> String = { status ->
        getString(Res.string.details_comments_trakt_load_failed_with_code, status)
    }

    internal var nowMs: () -> Long = { TraktPlatformClock.nowEpochMs() }

    private val cacheMutex = Mutex()
    private val cache = mutableMapOf<String, TimedCache>()

    suspend fun getCommentsPage(
        meta: MetaDetails,
        page: Int = 1,
        forceRefresh: Boolean = false,
    ): TraktCommentsPage {
        val target = resolveCommentsTarget(meta)
            ?: return TraktCommentsPage(emptyList(), page, 0, 0)
        val cacheKey = "${target.type.apiValue}|${target.pathId}"

        if (forceRefresh) {
            cacheMutex.withLock { cache.remove(cacheKey) }
        }

        if (!forceRefresh) {
            cacheMutex.withLock {
                val cached = cache[cacheKey]
                if (
                    cached != null &&
                    cached.isFresh() &&
                    cached.pages.containsKey(page)
                ) {
                    return TraktCommentsPage(
                        items = cached.pages.getValue(page),
                        currentPage = page,
                        pageCount = cached.pageCount,
                        itemCount = cached.itemCount,
                    )
                }
            }
        }

        val headers = authorizedHeaders()
            ?: return TraktCommentsPage(emptyList(), page, 0, 0)

        val endpoint = when (target.type) {
            TraktCommentsType.MOVIE -> "movies"
            TraktCommentsType.SHOW -> "shows"
        }
        val url = "https://api.trakt.tv/$endpoint/${target.pathId}/comments/$COMMENTS_SORT?page=$page&limit=$COMMENTS_LIMIT"

        val response = try {
            request(url, headers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.e(e) { "Failed to load comments from $url" }
            throw e
        }

        if (!hasContent(response)) return TraktCommentsPage(emptyList(), page, 0, 0)

        val dtos = commentsJson.decodeFromString<List<TraktCommentDto>>(response.body)
        val pageCount = response.headers["X-Pagination-Page-Count"]?.toIntOrNull()
            ?: response.headers["x-pagination-page-count"]?.toIntOrNull()
            ?: page
        val itemCount = response.headers["X-Pagination-Item-Count"]?.toIntOrNull()
            ?: response.headers["x-pagination-item-count"]?.toIntOrNull()
            ?: dtos.size
        val selected = filterDisplayableComments(dtos).map(::toReviewModel)

        cacheMutex.withLock {
            val now = nowMs()
            // Pages after this one may no longer follow it, and expired ones must not count as new.
            cache.keys.filterNot { cache.getValue(it).isFresh() }.forEach(cache::remove)
            val kept = cache[cacheKey]
            cache[cacheKey] = TimedCache(
                pages = kept?.pages.orEmpty().filterKeys { it < page } + (page to selected),
                pageCount = pageCount,
                itemCount = itemCount,
                updatedAtMs = kept?.updatedAtMs ?: now,
            )
            while (cache.size > COMMENTS_CACHE_MAX_TITLES) cache.remove(cache.keys.first())
        }

        return TraktCommentsPage(
            items = selected,
            currentPage = page,
            pageCount = pageCount,
            itemCount = itemCount,
        )
    }

    /** False for "nothing there" (404 or empty). Any other failure throws, with Trakt's own waiting time for a 429. */
    private suspend fun hasContent(response: RawHttpResponse): Boolean {
        if (response.status == 404) return false
        if (response.status == 429) {
            throw RateLimitedException(failureMessage(429), parseRetryAfterSeconds(response.headers))
        }
        if (response.status !in 200..299) throw IllegalStateException(failureMessage(response.status))
        return response.body.isNotBlank()
    }

    /** What is still known without asking Trakt. */
    internal suspend fun cachedPage(meta: MetaDetails, page: Int): TraktCommentsPage? {
        val type = resolveCommentsType(meta) ?: return null
        val pathId = resolveDirectPathId(meta) ?: return null
        val cached = cacheMutex.withLock { cache["${type.apiValue}|$pathId"] } ?: return null
        if (!cached.isFresh()) return null
        return cached.pages[page]?.let { TraktCommentsPage(it, page, cached.pageCount, cached.itemCount) }
    }

    fun clearCache() {
        cache.clear()
    }

    private suspend fun resolveCommentsTarget(meta: MetaDetails): ResolvedCommentsTarget? {
        val type = resolveCommentsType(meta) ?: return null
        val directPathId = resolveDirectPathId(meta)
        if (!directPathId.isNullOrBlank()) {
            return ResolvedCommentsTarget(type, directPathId)
        }
        val tmdbId = resolveTmdbCandidate(meta) ?: return null
        return resolveViaTraktSearch(type, tmdbId)
    }

    internal fun resolveCommentsType(meta: MetaDetails): TraktCommentsType? {
        val normalized = meta.type.trim().lowercase()
        return when (normalized) {
            "movie" -> TraktCommentsType.MOVIE
            "series", "show", "tv", "tvshow", "anime" -> TraktCommentsType.SHOW
            else -> null
        }
    }

    internal fun resolveDirectPathId(meta: MetaDetails): String? {
        // A media server's own id names nothing outside it, whatever it looks like.
        val id = meta.id.trim().takeUnless { ServerItemRef.isServerId(it) }.orEmpty()
        if (id.startsWith("tt") && id.length >= 7) return id
        val parts = id.split(":")
        for (part in parts) {
            val trimmed = part.trim()
            if (trimmed.startsWith("tt") && trimmed.length >= 7) return trimmed
        }
        return listOfNotNull(meta.imdbId, meta.externalIds?.imdb).map(String::trim)
            .firstOrNull { it.startsWith("tt") && it.length >= 7 }
    }

    internal fun resolveTmdbCandidate(meta: MetaDetails): Int? {
        val id = meta.id.trim()
        val parts = id.split(":")
        if (parts.size > 1 && parts[0].trim().equals("tmdb", ignoreCase = true)) {
            val candidate = parts[1].trim()
            if (candidate.isNotEmpty() && candidate.all { it.isDigit() }) {
                return candidate.toIntOrNull()
            }
        }
        // A number that is known to be TMDB's counts before one that names no service.
        meta.externalIds?.tmdb?.takeIf { it in 1..Int.MAX_VALUE }?.let { return it.toInt() }
        return if (parts.size == 1 && id.isNotEmpty() && id.all { it.isDigit() }) id.toIntOrNull() else null
    }

    private suspend fun resolveViaTraktSearch(
        type: TraktCommentsType,
        tmdbId: Int,
    ): ResolvedCommentsTarget? {
        val headers = authorizedHeaders() ?: return null
        val url = "https://api.trakt.tv/search/tmdb/$tmdbId?type=${type.apiValue}"
        return try {
            val response = request(url, headers)
            if (!hasContent(response)) return null
            val results = commentsJson.decodeFromString<List<TraktCommentsSearchResultDto>>(response.body)
            val matched = results.firstOrNull {
                it.type.equals(type.apiValue, ignoreCase = true)
            }
            val ids = when (type) {
                TraktCommentsType.MOVIE -> matched?.movie?.ids
                TraktCommentsType.SHOW -> matched?.show?.ids
            }
            val pathId = ids?.bestPathId() ?: return null
            ResolvedCommentsTarget(type, pathId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "TMDB→Trakt lookup failed for tmdbId=$tmdbId" }
            throw e
        }
    }
}

private data class ResolvedCommentsTarget(
    val type: TraktCommentsType,
    val pathId: String,
)

private fun TraktCommentsIdsDto.bestPathId(): String? {
    return when {
        !imdb.isNullOrBlank() -> imdb
        trakt != null -> trakt.toString()
        !slug.isNullOrBlank() -> slug
        else -> null
    }
}

private fun filterDisplayableComments(comments: List<TraktCommentDto>): List<TraktCommentDto> {
    return comments.filter { !it.comment.isNullOrBlank() }
}

private fun containsInlineSpoilers(comment: String?): Boolean {
    if (comment.isNullOrBlank()) return false
    return INLINE_SPOILER_REGEX.containsMatchIn(comment)
}

private fun stripInlineSpoilerMarkup(comment: String?): String {
    if (comment.isNullOrBlank()) return ""
    return comment
        .replace(INLINE_SPOILER_TAG_REGEX, "")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .lines()
        .joinToString("\n") { it.replace(SPACES_IN_LINE_REGEX, " ").trim() }
        .replace(EXTRA_BLANK_LINES_REGEX, "\n\n")
        .trim()
}

internal fun toReviewModel(dto: TraktCommentDto): TraktCommentReview {
    val authorDisplayName = dto.user?.name
        ?.takeIf { it.isNotBlank() }
        ?: dto.user?.username?.takeIf { it.isNotBlank() }
        ?: runBlocking { getString(Res.string.trakt_user_fallback) }

    return TraktCommentReview(
        id = dto.id,
        authorDisplayName = authorDisplayName,
        authorUsername = dto.user?.username?.takeIf { it.isNotBlank() },
        comment = stripInlineSpoilerMarkup(dto.comment),
        spoiler = dto.spoiler == true,
        containsInlineSpoilers = containsInlineSpoilers(dto.comment),
        review = dto.review == true,
        likes = dto.likes ?: 0,
        rating = dto.userStats?.rating,
        createdAt = dto.createdAt,
        updatedAt = dto.updatedAt,
        language = dto.language,
    )
}
