package com.nuvio.app.features.comments

import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.math.roundToInt

internal class RateLimitedException(
    message: String,
    val retryAfterSeconds: Long? = null,
) : IllegalStateException(message)

internal data class SourceReviewsPage(
    val items: List<TraktCommentReview>,
    val hasNextPage: Boolean = false,
    val pageCount: Int = 0,
    val itemCount: Int = 0,
    val seasonTitlesByMalId: Map<Int, String> = emptyMap(),
)

internal data class CleanedReviewText(
    val text: String,
    val containsInlineSpoilers: Boolean,
)

private const val ANILIST_ENDPOINT = "https://graphql.anilist.co"
private const val ANILIST_PER_PAGE = 25

private val aniListJson = Json { ignoreUnknownKeys = true }

private val ANILIST_MEDIA_TAG_REGEX = Regex("(?i)\\b(?:img\\d*%?|youtube|webm)\\([^)]*\\)")
private val MD_IMAGE_REGEX = Regex("!\\[[^\\]]*]\\([^)]*\\)")
private val MD_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]*\\)")
private val HTML_LINE_BREAK_REGEX = Regex("(?i)<br\\s*/?>")
private val HTML_BLOCK_END_REGEX = Regex("(?i)</(?:p|div|h[1-6]|li|blockquote|tr)>")
// Group 1 keeps the quote marks in front of a heading for MD_BLOCKQUOTE_REGEX.
private val MD_HEADING_SPACE_REGEX = Regex("(?m)^([> \\t]*)#{1,6}[ \\t]+")
private val MD_HEADING_TIGHT_REGEX = Regex("(?m)^([> \\t]*)#{1,6}(?=[\\p{L}*_~(\\[])")
private val MD_BLOCKQUOTE_REGEX = Regex("(?m)^[ \\t]*>\\s?")
private val MD_HR_REGEX = Regex("(?m)^\\s*(?:[-*_]\\s*){3,}$")
private val MD_ITALIC_STAR_REGEX = Regex("(?<![\\p{L}\\p{N}*])\\*([^\\s*](?:[^*]{0,4000}?[^\\s*])?)\\*(?![\\p{L}\\p{N}*])")
private val MD_ITALIC_UNDER_REGEX = Regex("(?<![\\p{L}\\p{N}_])_([^\\s_](?:[^_]{0,4000}?[^\\s_])?)_(?![\\p{L}\\p{N}_])")
private val LEFTOVER_LEADING_MARKS_REGEX = Regex("(?<![\\p{L}\\p{N}_*])[_*]{2,}(?=[\\p{L}\\p{N}])")
private val LEFTOVER_TRAILING_MARKS_REGEX = Regex("(?<=[\\p{L}\\p{N}:.!?)])[_*]{2,}(?![\\p{L}\\p{N}_*])")
private val PARAGRAPH_SPLIT_REGEX = Regex("\\n\\s*\\n+")
private val SPACES_IN_LINE_REGEX = Regex("[^\\S\\n]+")
private val EXTRA_BLANK_LINES_REGEX = Regex("\\n{3,}")

@Serializable
private data class AniListGraphQlResponse(
    val data: AniListDataDto? = null,
    val errors: List<AniListErrorDto>? = null,
)

@Serializable
private data class AniListErrorDto(
    val message: String? = null,
)

@Serializable
private data class AniListDataDto(
    val Page: AniListPageDto? = null,
)

@Serializable
private data class AniListPageDto(
    val media: List<AniListMediaDto> = emptyList(),
)

@Serializable
private data class AniListMediaDto(
    val id: Int = 0,
    val idMal: Int? = null,
    val title: AniListTitleDto? = null,
    val reviews: AniListReviewsConnectionDto? = null,
)

@Serializable
private data class AniListTitleDto(
    val english: String? = null,
    val romaji: String? = null,
    val native: String? = null,
)

@Serializable
private data class AniListReviewsConnectionDto(
    val pageInfo: AniListPageInfoDto? = null,
    val nodes: List<AniListReviewNodeDto> = emptyList(),
)

@Serializable
private data class AniListPageInfoDto(
    val currentPage: Int = 1,
    val lastPage: Int = 1,
    val hasNextPage: Boolean = false,
    val total: Int = 0,
)

@Serializable
private data class AniListReviewNodeDto(
    val id: Long = 0,
    val summary: String? = null,
    val body: String? = null,
    val score: Int? = null,
    val rating: Int? = null,
    val ratingAmount: Int? = null,
    val createdAt: Long? = null,
    val user: AniListUserDto? = null,
)

@Serializable
private data class AniListUserDto(
    val name: String? = null,
)

internal object AniListReviewsSource {
    suspend fun fetchReviewsPage(
        anilistIds: List<Int>,
        malIds: List<Int>,
        page: Int,
        multiSeason: Boolean,
        request: suspend (String) -> RawHttpResponse = ::post,
    ): SourceReviewsPage {
        val useAniListIds = anilistIds.isNotEmpty()
        val ids = if (useAniListIds) anilistIds else malIds
        if (ids.isEmpty()) return SourceReviewsPage(emptyList())

        val query = buildQuery(useAniListIds)
        val payload = buildJsonObject {
            put("query", JsonPrimitive(query))
            put(
                "variables",
                JsonObject(
                    mapOf(
                        "ids" to buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } },
                        "page" to JsonPrimitive(page),
                        "perPage" to JsonPrimitive(ANILIST_PER_PAGE),
                    ),
                ),
            )
        }
        val response = request(aniListJson.encodeToString(payload))
        if (response.status == 429) {
            val retryAfter = parseRetryAfterSeconds(response.headers)
            throw RateLimitedException("AniList rate limit exceeded (HTTP 429)", retryAfterSeconds = retryAfter)
        }
        if (response.status !in 200..299) {
            throw IllegalStateException("AniList request failed with HTTP ${response.status}")
        }
        if (response.body.endsWith(CUT_BODY_MARK)) {
            // Too many long reviews for one answer: ask for half of the seasons at a time.
            if (ids.size == 1) throw IllegalStateException("AniList answer is too large")
            return ids.chunked((ids.size + 1) / 2)
                .map { half ->
                    fetchReviewsPage(
                        anilistIds = if (useAniListIds) half else emptyList(),
                        malIds = if (useAniListIds) emptyList() else half,
                        page = page,
                        multiSeason = multiSeason,
                        request = request,
                    )
                }
                .reduce { first, second ->
                    SourceReviewsPage(
                        items = (first.items + second.items).sortedByDescending { it.likes },
                        hasNextPage = first.hasNextPage || second.hasNextPage,
                        pageCount = maxOf(first.pageCount, second.pageCount),
                        itemCount = first.itemCount + second.itemCount,
                        seasonTitlesByMalId = first.seasonTitlesByMalId + second.seasonTitlesByMalId,
                    )
                }
        }
        return parseAniListReviewsResponse(response.body, page = page, multiSeason = multiSeason)
    }

    private suspend fun post(payload: String): RawHttpResponse = httpRequestRaw(
        method = "POST",
        url = ANILIST_ENDPOINT,
        headers = mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json",
        ),
        body = payload,
        maxResponseBodyBytes = REVIEWS_MAX_RESPONSE_BYTES,
    )

    internal fun parseAniListReviewsResponse(
        body: String,
        page: Int,
        multiSeason: Boolean,
    ): SourceReviewsPage {
        val parsed = aniListJson.decodeFromString<AniListGraphQlResponse>(body)
        if (!parsed.errors.isNullOrEmpty()) {
            val message = parsed.errors.firstNotNullOfOrNull { it.message?.takeIf(String::isNotBlank) }
                ?: "AniList GraphQL error"
            throw IllegalStateException(message)
        }
        val pageDto = parsed.data?.Page
            ?: throw IllegalStateException("AniList response missing data.Page")
        val mediaList = pageDto.media
        if (mediaList.isEmpty()) return SourceReviewsPage(emptyList())

        val showSeasonLabel = multiSeason || mediaList.size > 1
        val items = mutableListOf<TraktCommentReview>()
        val seasonTitlesByMalId = mutableMapOf<Int, String>()
        var anyHasNextPage = false
        var maxPageCount = 0
        var totalItems = 0

        for (media in mediaList) {
            val mediaTitle = media.title?.english?.takeIf { it.isNotBlank() }
                ?: media.title?.romaji?.takeIf { it.isNotBlank() }
                ?: media.title?.native?.takeIf { it.isNotBlank() }
            if (showSeasonLabel && media.idMal != null && !mediaTitle.isNullOrBlank()) {
                seasonTitlesByMalId[media.idMal] = mediaTitle
            }
            val seasonLabel = if (showSeasonLabel) mediaTitle else null
            val connection = media.reviews ?: continue
            val pageInfo = connection.pageInfo
            if (pageInfo != null) {
                if (pageInfo.hasNextPage) anyHasNextPage = true
                val lastPage = if (pageInfo.hasNextPage) maxOf(pageInfo.lastPage, page + 1) else pageInfo.lastPage
                if (lastPage > maxPageCount) maxPageCount = lastPage
                totalItems += pageInfo.total
            }

            for (node in connection.nodes) {
                val rawText = node.body?.takeIf { it.isNotBlank() }
                    ?: node.summary?.takeIf { it.isNotBlank() }
                    ?: continue
                val cleaned = cleanAniListReviewBody(rawText)
                if (cleaned.text.isBlank()) continue
                val ratingOutOf10 = node.score
                    ?.takeIf { it > 0 }
                    ?.let { (it / 10.0).roundToInt().coerceIn(1, 10) }
                val author = node.user?.name?.takeIf { it.isNotBlank() } ?: "AniList user"

                items += TraktCommentReview(
                    id = node.id,
                    authorDisplayName = author,
                    comment = cleaned.text,
                    spoiler = false,
                    containsInlineSpoilers = cleaned.containsInlineSpoilers,
                    review = true,
                    likes = (node.rating ?: 0).coerceAtLeast(0),
                    rating = ratingOutOf10,
                    createdAt = node.createdAt?.let(::epochSecondsToIsoDate),
                    language = guessReviewLanguage(cleaned.text),
                    source = CommentSource.ANILIST,
                    seasonLabel = seasonLabel,
                )
            }
        }

        val sorted = items.sortedByDescending { it.likes }
        return SourceReviewsPage(
            items = sorted,
            hasNextPage = anyHasNextPage,
            pageCount = if (anyHasNextPage) maxOf(maxPageCount, page + 1) else maxOf(maxPageCount, if (sorted.isNotEmpty()) page else 0),
            itemCount = totalItems.coerceAtLeast(sorted.size),
            seasonTitlesByMalId = seasonTitlesByMalId,
        )
    }

    internal fun cleanAniListReviewBody(raw: String): CleanedReviewText {
        var text = raw.replace("\r\n", "\n").replace('\r', '\n')
        val spoilerUnwrapped = unwrapDelimited(text, "~!", "!~")
        val hasSpoilers = spoilerUnwrapped.second
        text = unwrapDelimited(spoilerUnwrapped.first, "~~~", "~~~").first
        text = text.replace(ANILIST_MEDIA_TAG_REGEX, "")
        text = text.replace(MD_IMAGE_REGEX, "")
        text = text.replace(MD_LINK_REGEX, "$1")
        text = text.replace(HTML_LINE_BREAK_REGEX, "\n")
        text = text.replace(HTML_BLOCK_END_REGEX, "\n")
        text = text.replace(REAL_HTML_TAG_REGEX, "")
        text = decodeHtmlEntities(text)
        text = text.replace(MD_HR_REGEX, "")
        text = text.replace(MD_HEADING_SPACE_REGEX, "$1")
        text = text.replace(MD_HEADING_TIGHT_REGEX, "$1")
        text = text.replace(MD_BLOCKQUOTE_REGEX, "")
        val paragraphs = PARAGRAPH_SPLIT_REGEX.split(text).map(::cleanInlineMarkdownParagraph)
        val normalized = paragraphs
            .joinToString("\n\n")
            .lines()
            .joinToString("\n") { it.replace(SPACES_IN_LINE_REGEX, " ").trim() }
            .replace(EXTRA_BLANK_LINES_REGEX, "\n\n")
            .trim()
        return CleanedReviewText(text = normalized, containsInlineSpoilers = hasSpoilers)
    }

    private fun cleanInlineMarkdownParagraph(paragraph: String): String {
        var current = paragraph
        for (round in 1..4) {
            var next = unwrapDelimited(current, "**", "**").first
            next = unwrapDelimited(next, "__", "__").first
            next = unwrapDelimited(next, "~~", "~~").first
            next = next
                .replace(MD_ITALIC_STAR_REGEX, "$1")
                .replace(MD_ITALIC_UNDER_REGEX, "$1")
            if (next == current) break
            current = next
        }
        return current
            .replace(LEFTOVER_LEADING_MARKS_REGEX, "")
            .replace(LEFTOVER_TRAILING_MARKS_REGEX, "")
    }

    /**
     * Iterative O(N) delimiter unwrapping with O(1) stack depth (safe on 20,000+ char reviews with unclosed marks).
     * Returns (unwrappedText, matchedAtLeastOnce). Leaves empty runs like "****" untouched.
     */
    private fun unwrapDelimited(text: String, open: String, close: String): Pair<String, Boolean> {
        var searchFrom = 0
        var firstOpen = text.indexOf(open, searchFrom)
        if (firstOpen < 0) return text to false

        val sb = StringBuilder(text.length)
        var cursor = 0
        var matched = false
        val sameCharDelim = open == close && open.length == 2 && open[0] == open[1]

        while (firstOpen >= 0) {
            val innerStart = firstOpen + open.length
            var closeIdx = text.indexOf(close, innerStart)
            if (closeIdx < 0) break

            // Leave empty delimiter runs (e.g. "****" in censored words) untouched.
            if (closeIdx == innerStart) {
                var runEnd = innerStart
                while (runEnd < text.length && text[runEnd] == open[0]) runEnd++
                sb.append(text, cursor, runEnd)
                cursor = runEnd
                searchFrom = runEnd
                firstOpen = text.indexOf(open, searchFrom)
                continue
            }

            // For triple runs like "___word_ (_word___)", keep the inner single delimiter for the italic pass.
            if (sameCharDelim && closeIdx + close.length < text.length && text[closeIdx + close.length] == close[0]) {
                closeIdx++
            }

            sb.append(text, cursor, firstOpen)
            sb.append(text, innerStart, closeIdx)
            matched = true
            cursor = closeIdx + close.length
            searchFrom = cursor
            firstOpen = text.indexOf(open, searchFrom)
        }

        if (!matched) return text to false
        sb.append(text, cursor, text.length)
        return sb.toString() to true
    }

    internal fun buildQuery(useAniListIds: Boolean): String {
        val filterArg = if (useAniListIds) "id_in: \$ids" else "idMal_in: \$ids"
        return """
            query (${"$"}ids: [Int], ${"$"}page: Int, ${"$"}perPage: Int) {
              Page(page: 1, perPage: 25) {
                media($filterArg, type: ANIME) {
                  id
                  idMal
                  title { english romaji native }
                  reviews(sort: RATING_DESC, page: ${"$"}page, perPage: ${"$"}perPage) {
                    pageInfo { currentPage lastPage hasNextPage total }
                    nodes {
                      id
                      summary
                      body(asHtml: false)
                      score
                      rating
                      ratingAmount
                      createdAt
                      user { name }
                    }
                  }
                }
              }
            }
        """.trimIndent()
    }
}

internal fun parseRetryAfterSeconds(headers: Map<String, String>): Long? {
    val raw = headers.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }?.value?.trim()
    return raw?.toLongOrNull()?.takeIf { it > 0 }
}
