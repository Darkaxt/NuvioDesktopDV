package com.nuvio.app.features.comments

import co.touchlab.kermit.Logger
import com.nuvio.app.core.network.Byparr
import com.nuvio.app.core.network.PublicMetadataResponse
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/** One page of one season's reviews. */
internal data class MalPage(val malId: Int, val page: Int = 1)

/** A page used up a whole time limit alone. */
internal class MalHangException(cause: Throwable) : IllegalStateException("MyAnimeList timed out", cause)

internal data class MalFetchResult(
    val items: List<TraktCommentReview>,
    val error: Throwable? = null,
    val rateLimited: RateLimitedException? = null,
    /** What is still to be asked, the next page first. Empty after the last page of the last season. */
    val pending: List<MalPage> = emptyList(),
    val finishedPages: Int = 0,
    /** The pages that failed, or did not end within a time of their own. They are still in [pending]. */
    val failed: Map<MalPage, Throwable> = emptyMap(),
)

// Pages asked for one page of comments, so the fallback stays fast and polite to MyAnimeList.
private const val MAX_MAL_PAGES = 3

// The link to the next page, which the last page does not have.
private const val MAL_NEXT_PAGE_MARK = "review-more-reviews"

private val MAL_REVIEW_SPLIT_REGEX = Regex("(?=<div\\b[^>]*\\bclass=\"[^\"]*\\breview-element\\b)")
private val MAL_PERMALINK_ID_REGEX = Regex("reviews\\.php\\?id=(\\d+)")
private val MAL_REACTION_ID_AFTER_CLASS_REGEX = Regex("(?is)<div\\b[^>]*\\bjs-icon-reaction\\b[^>]*\\bdata-id=\"(\\d+)\"")
private val MAL_REACTION_ID_BEFORE_CLASS_REGEX = Regex("(?is)<div\\b[^>]*\\bdata-id=\"(\\d+)\"[^>]*\\bjs-icon-reaction\\b")
private val MAL_GIFT_RID_REGEX = Regex("data-ga-click-param=\"rid:(\\d+)\"")
private val MAL_USERNAME_REGEX = Regex("(?is)<div\\b[^>]*\\bclass=\"[^\"]*\\busername\\b[^\"]*\"[^>]*>.*?<a\\b[^>]*>([^<]+)</a>")
private val MAL_DATE_REGEX = Regex("(?is)<div\\b[^>]*\\bclass=\"[^\"]*\\bupdate_at\\b[^\"]*\"[^>]*>([^<]+)</div>")
private val MAL_RATING_REGEX = Regex("(?is)<div\\b[^>]*\\bclass=\"[^\"]*\\brating\\b[^\"]*\"[^>]*>.*?<span\\b[^>]*\\bclass=\"[^\"]*\\bnum\\b[^\"]*\"[^>]*>(\\d+)</span>")
private val MAL_DATA_REACTIONS_REGEX = Regex("(?is)\\bdata-reactions\\s*=\\s*(['\"])(.*?)\\1")
private val MAL_REACTIONS_NUM_REGEX = Regex("\"num\"\\s*:\\s*\"?(\\d+)\"?")
private val MAL_HELPFUL_COUNT_REGEX = Regex("(?is)js-helpful-count[^>]*>\\s*(\\d+)")
private val MAL_SPOILER_TAG_REGEX = Regex("(?is)<div\\b[^>]*\\bclass=\"[^\"]*\\btag\\b[^\"]*\\bspoiler\\b[^\"]*\"")
private val MAL_TEXT_BLOCK_REGEX = Regex("(?is)<div\\b[^>]*\\bclass=\"[^\"]*\\btext\\b[^\"]*\"[^>]*>(.*?)</div>")
private val MAL_JS_VISIBLE_SPAN_REGEX = Regex("(?is)<span\\b[^>]*\\bclass=\"[^\"]*\\bjs-visible\\b[^\"]*\"[^>]*>.*?</span>")
private val MAL_TOGGLE_BTN_REGEX = Regex("(?is)<a\\b[^>]*\\bclass=\"[^\"]*js-toggle-review-button[^\"]*\"[^>]*>.*?</a>")
private val MAL_HTML_BR_REGEX = Regex("(?i)<br\\s*/?>")
private val MAL_SPACES_REGEX = Regex("[^\\S\\n]+")
private val MAL_EXTRA_BLANK_LINES_REGEX = Regex("\\n{3,}")
private val MAL_DATE_PARTS_REGEX = Regex("([A-Za-z]{3})\\s+(\\d{1,2}),\\s+(\\d{4})")

private val MAL_MONTHS = mapOf(
    "jan" to "01",
    "feb" to "02",
    "mar" to "03",
    "apr" to "04",
    "may" to "05",
    "jun" to "06",
    "jul" to "07",
    "aug" to "08",
    "sep" to "09",
    "oct" to "10",
    "nov" to "11",
    "dec" to "12",
)

internal object MyAnimeListReviewsSource {
    private val log = Logger.withTag("MyAnimeListReviews")

    /** Asks for the first pages of [pending], one after another, and keeps the finished ones on error, 429 or timeout. */
    suspend fun fetchReviews(
        pending: List<MalPage>,
        seasonLabels: Map<Int, String> = emptyMap(),
        timeoutMs: Long = 8_000L,
        fetcher: suspend (MalPage) -> String? = ::defaultFetchPage,
    ): MalFetchResult {
        val queue = ArrayDeque(pending)
        val failed = linkedMapOf<MalPage, Throwable>()
        val combined = mutableListOf<TraktCommentReview>()
        var firstError: Throwable? = null
        var rateLimited: RateLimitedException? = null
        var asked = 0
        var finished = 0

        try {
            withTimeout(timeoutMs) {
                while (asked < MAX_MAL_PAGES && queue.isNotEmpty()) {
                    // Stays first until it is finished: a timeout or 429 goes on from here.
                    val next = queue.first()
                    asked++
                    val html = try {
                        fetcher(next)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: RateLimitedException) {
                        rateLimited = e
                        if (firstError == null) firstError = e
                        break
                    } catch (e: Exception) {
                        log.w(e) { "Failed to load MyAnimeList reviews for $next" }
                        if (firstError == null) firstError = e
                        // Asked again after the others, so one broken season does not hide them.
                        failed[queue.removeFirst()] = e
                        continue
                    }
                    queue.removeFirst()
                    finished++
                    if (html.isNullOrBlank()) continue
                    val isCut = html.endsWith(CUT_BODY_MARK)
                    if (isCut && firstError == null) firstError = IllegalStateException("MyAnimeList page is too large")
                    // The last review of a cut page is not whole.
                    val whole = if (isCut) html.substringBeforeLast("review-element") else html
                    val reviews = parseMyAnimeListReviewsHtml(whole, seasonLabel = seasonLabels[next.malId])
                    combined += reviews
                    if (reviews.isNotEmpty() && MAL_NEXT_PAGE_MARK in html) queue.addFirst(next.copy(page = next.page + 1))
                }
            }
        } catch (e: TimeoutCancellationException) {
            log.w { "MyAnimeList reviews timed out after ${timeoutMs}ms (kept ${combined.size} reviews)" }
            val error = MalHangException(e)
            if (firstError == null) firstError = error
            // A page that shared its time with others before it may just have started late.
            if (asked == 1) queue.firstOrNull()?.let { failed[it] = error }
        }

        return MalFetchResult(
            items = combined.sortedByDescending { it.likes },
            error = firstError,
            rateLimited = rateLimited,
            pending = queue + failed.keys.filter { it !in queue },
            finishedPages = finished,
            failed = failed,
        )
    }

    internal fun parseMyAnimeListReviewsHtml(
        html: String,
        seasonLabel: String? = null,
    ): List<TraktCommentReview> {
        if ("review-element" !in html) return emptyList()
        val blocks = MAL_REVIEW_SPLIT_REGEX.split(html)
            .filter { it.startsWith("<div") && "review-element" in it.take(160) }
        if (blocks.isEmpty()) return emptyList()

        val reviews = mutableListOf<TraktCommentReview>()
        for (block in blocks) {
            val rawText = extractReviewText(block) ?: continue
            val author = MAL_USERNAME_REGEX.find(block)?.groupValues?.get(1)?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: "MyAnimeList user"
            val id = extractReviewId(block, author, rawText)
            val rating = MAL_RATING_REGEX.find(block)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 10)
            val likes = extractHelpfulCount(block)
            val isSpoiler = MAL_SPOILER_TAG_REGEX.containsMatchIn(block)
            val createdAt = MAL_DATE_REGEX.find(block)?.groupValues?.get(1)?.trim()?.let(::parseMalDate)

            reviews += TraktCommentReview(
                id = id,
                authorDisplayName = decodeHtmlEntities(author),
                comment = rawText,
                spoiler = isSpoiler,
                containsInlineSpoilers = false,
                review = true,
                likes = likes,
                rating = rating,
                createdAt = createdAt,
                language = guessReviewLanguage(rawText),
                source = CommentSource.MYANIMELIST,
                seasonLabel = seasonLabel,
            )
        }
        return reviews
    }

    private suspend fun defaultFetchPage(at: MalPage): String? {
        val firstPage = "https://myanimelist.net/anime/${at.malId}/x/reviews"
        val url = if (at.page == 1) firstPage else "$firstPage?p=${at.page}"
        val response = Byparr.client.get(url, followRedirects = at.page == 1) {
            val direct = httpRequestRaw(
                method = "GET",
                url = url,
                headers = mapOf(
                    "Accept" to "text/html,application/xhtml+xml",
                    "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                ),
                body = "",
                // Past its last page MyAnimeList sends to the first one, whose reviews are shown already.
                followRedirects = at.page == 1,
                maxResponseBodyBytes = REVIEWS_MAX_RESPONSE_BYTES,
            )
            PublicMetadataResponse(direct.status, direct.url, direct.body, direct.headers)
        }
        return reviewPageBody(at, response)
    }

    internal fun reviewPageBody(at: MalPage, response: PublicMetadataResponse): String? {
        if (at.page > 1 && response.status in 300..399) return null
        if (response.status == 429) {
            val retryAfter = parseRetryAfterSeconds(response.headers)
            throw RateLimitedException("MyAnimeList rate limit exceeded (HTTP 429)", retryAfterSeconds = retryAfter)
        }
        if (response.status == 404) return null
        if (response.status !in 200..299) {
            throw IllegalStateException("MyAnimeList request failed with HTTP ${response.status}")
        }
        return response.body
    }

    private fun extractReviewText(block: String): String? {
        val rawHtml = MAL_TEXT_BLOCK_REGEX.find(block)?.groupValues?.get(1) ?: return null
        val cleaned = rawHtml
            .replace(MAL_JS_VISIBLE_SPAN_REGEX, "")
            .replace(MAL_TOGGLE_BTN_REGEX, "")
            .replace(MAL_HTML_BR_REGEX, "\n")
            .replace(REAL_HTML_TAG_REGEX, "")
            .let(::decodeHtmlEntities)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
            .joinToString("\n") { it.replace(MAL_SPACES_REGEX, " ").trim() }
            .replace(MAL_EXTRA_BLANK_LINES_REGEX, "\n\n")
            .trim()
        return cleaned.takeIf { it.isNotBlank() }
    }

    private fun extractReviewId(block: String, author: String, text: String): Long {
        MAL_PERMALINK_ID_REGEX.find(block)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
        MAL_REACTION_ID_AFTER_CLASS_REGEX.find(block)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
        MAL_REACTION_ID_BEFORE_CLASS_REGEX.find(block)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
        MAL_GIFT_RID_REGEX.find(block)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
        return ((author.hashCode().toLong() shl 32) xor text.take(128).hashCode().toLong()) and Long.MAX_VALUE
    }

    private fun extractHelpfulCount(block: String): Int {
        val reactionsAttr = MAL_DATA_REACTIONS_REGEX.find(block)?.groupValues?.get(2)
        if (reactionsAttr != null) {
            val decoded = decodeHtmlEntities(reactionsAttr)
            MAL_REACTIONS_NUM_REGEX.find(decoded)?.groupValues?.get(1)?.toIntOrNull()?.let {
                return it.coerceAtLeast(0)
            }
        }
        MAL_HELPFUL_COUNT_REGEX.find(block)?.groupValues?.get(1)?.toIntOrNull()?.let {
            return it.coerceAtLeast(0)
        }
        return 0
    }

    internal fun parseMalDate(raw: String): String {
        val match = MAL_DATE_PARTS_REGEX.find(raw) ?: return raw
        val month = MAL_MONTHS[match.groupValues[1].lowercase()] ?: return raw
        val day = match.groupValues[2].padStart(2, '0')
        val year = match.groupValues[3]
        return "$year-$month-$day"
    }
}
