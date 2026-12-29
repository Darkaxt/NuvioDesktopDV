package com.nuvio.app.features.comments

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

internal class RateLimitedException(message: String) : IllegalStateException(message)

internal data class SourceReviewsPage(
    val items: List<TraktCommentReview>,
    val pageCount: Int,
    val itemCount: Int,
)

internal data class CleanedReviewText(
    val text: String,
    val containsInlineSpoilers: Boolean,
)

private const val ANILIST_ENDPOINT = "https://graphql.anilist.co"
private const val ANILIST_PER_PAGE = 25

private val aniListJson = Json { ignoreUnknownKeys = true }

private val ANILIST_SPOILER_REGEX = Regex("~!([\\s\\S]*?)!~")
private val ANILIST_CENTER_REGEX = Regex("~~~([\\s\\S]*?)~~~")
private val ANILIST_MEDIA_TAG_REGEX = Regex("(?i)\\b(?:img\\d*%?|youtube|webm)\\([^)]*\\)")
private val MD_IMAGE_REGEX = Regex("!\\[[^\\]]*]\\([^)]*\\)")
private val MD_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]*\\)")
private val HTML_LINE_BREAK_REGEX = Regex("(?i)<br\\s*/?>")
private val HTML_BLOCK_END_REGEX = Regex("(?i)</(?:p|div|h[1-6]|li|blockquote|tr)>")
private val HTML_TAG_REGEX = Regex("<[^>]+>")
private val MD_HEADING_REGEX = Regex("(?m)^#{1,6}\\s+")
private val MD_BLOCKQUOTE_REGEX = Regex("(?m)^>\\s?")
private val MD_HR_REGEX = Regex("(?m)^\\s*(?:[-*_]\\s*){3,}$")
private val MD_BOLD_STAR_REGEX = Regex("\\*\\*([^*\\n]+)\\*\\*")
private val MD_BOLD_UNDER_REGEX = Regex("__([^_\\n]+)__")
private val MD_STRIKE_REGEX = Regex("~~([^~\\n]+)~~")
private val MD_ITALIC_STAR_REGEX = Regex("(?<!\\w)\\*([^\\s*][^*\\n]*?[^\\s*]|[^\\s*])\\*(?!\\w)")
private val MD_ITALIC_UNDER_REGEX = Regex("(?<!\\w)_([^\\s_][^_\\n]*?[^\\s_]|[^\\s_])_(?!\\w)")
private val SPACES_IN_LINE_REGEX = Regex("[^\\S\\n]+")
private val EXTRA_BLANK_LINES_REGEX = Regex("\\n{3,}")
private val NUMERIC_ENTITY_REGEX = Regex("&#(\\d+);")
private val HEX_ENTITY_REGEX = Regex("(?i)&#x([0-9a-f]+);")

@Serializable
private data class AniListGraphQlResponse(
    val data: AniListDataDto? = null,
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
    ): SourceReviewsPage {
        val useAniListIds = anilistIds.isNotEmpty()
        val ids = if (useAniListIds) anilistIds else malIds
        if (ids.isEmpty()) return SourceReviewsPage(emptyList(), 0, 0)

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
        val response = httpRequestRaw(
            method = "POST",
            url = ANILIST_ENDPOINT,
            headers = mapOf(
                "Content-Type" to "application/json",
                "Accept" to "application/json",
            ),
            body = aniListJson.encodeToString(payload),
        )
        if (response.status == 429) {
            throw RateLimitedException("AniList rate limit exceeded (HTTP 429)")
        }
        if (response.status !in 200..299) {
            throw IllegalStateException("AniList request failed with HTTP ${response.status}")
        }
        return parseAniListReviewsResponse(response.body, page = page, multiSeason = multiSeason)
    }

    internal fun parseAniListReviewsResponse(
        body: String,
        page: Int,
        multiSeason: Boolean,
    ): SourceReviewsPage {
        val parsed = aniListJson.decodeFromString<AniListGraphQlResponse>(body)
        val mediaList = parsed.data?.Page?.media.orEmpty()
        if (mediaList.isEmpty()) return SourceReviewsPage(emptyList(), 0, 0)

        val showSeasonLabel = multiSeason || mediaList.size > 1
        val items = mutableListOf<TraktCommentReview>()
        var maxPageCount = 0
        var totalItems = 0

        for (media in mediaList) {
            val seasonTitle = if (showSeasonLabel) {
                media.title?.english?.takeIf { it.isNotBlank() }
                    ?: media.title?.romaji?.takeIf { it.isNotBlank() }
                    ?: media.title?.native?.takeIf { it.isNotBlank() }
            } else {
                null
            }
            val connection = media.reviews ?: continue
            val pageInfo = connection.pageInfo
            if (pageInfo != null) {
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
                    language = "en",
                    source = CommentSource.ANILIST,
                    seasonLabel = seasonTitle,
                )
            }
        }

        val sorted = items.sortedByDescending { it.likes }
        return SourceReviewsPage(
            items = sorted,
            pageCount = maxPageCount,
            itemCount = totalItems.coerceAtLeast(sorted.size),
        )
    }

    internal fun cleanAniListReviewBody(raw: String): CleanedReviewText {
        var text = raw.replace("\r\n", "\n").replace('\r', '\n')
        val hasSpoilers = ANILIST_SPOILER_REGEX.containsMatchIn(text)
        text = text.replace(ANILIST_SPOILER_REGEX, "$1")
        text = text.replace(ANILIST_CENTER_REGEX, "$1")
        text = text.replace(ANILIST_MEDIA_TAG_REGEX, "")
        text = text.replace(MD_IMAGE_REGEX, "")
        text = text.replace(MD_LINK_REGEX, "$1")
        text = text.replace(HTML_LINE_BREAK_REGEX, "\n")
        text = text.replace(HTML_BLOCK_END_REGEX, "\n")
        text = text.replace(HTML_TAG_REGEX, "")
        text = decodeHtmlEntities(text)
        text = text.replace(MD_HR_REGEX, "")
        text = text.replace(MD_HEADING_REGEX, "")
        text = text.replace(MD_BLOCKQUOTE_REGEX, "")
        text = text.replace(MD_BOLD_STAR_REGEX, "$1")
        text = text.replace(MD_BOLD_UNDER_REGEX, "$1")
        text = text.replace(MD_STRIKE_REGEX, "$1")
        text = text.replace(MD_ITALIC_STAR_REGEX, "$1")
        text = text.replace(MD_ITALIC_UNDER_REGEX, "$1")
        val normalized = text
            .lines()
            .joinToString("\n") { it.replace(SPACES_IN_LINE_REGEX, " ").trim() }
            .replace(EXTRA_BLANK_LINES_REGEX, "\n\n")
            .trim()
        return CleanedReviewText(text = normalized, containsInlineSpoilers = hasSpoilers)
    }

    private fun buildQuery(useAniListIds: Boolean): String {
        val filterArg = if (useAniListIds) "id_in: \$ids" else "idMal_in: \$ids"
        return """
            query (${"$"}ids: [Int], ${"$"}page: Int, ${"$"}perPage: Int) {
              Page(page: 1, perPage: 25) {
                media($filterArg) {
                  id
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

internal fun decodeHtmlEntities(input: String): String {
    if ('&' !in input) return input
    var result = input
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&mdash;", "—")
        .replace("&ndash;", "–")
        .replace("&hellip;", "...")
    result = NUMERIC_ENTITY_REGEX.replace(result) { match ->
        val code = match.groupValues[1].toIntOrNull()
        if (code != null && code in 32..0xFFFF) code.toChar().toString() else match.value
    }
    result = HEX_ENTITY_REGEX.replace(result) { match ->
        val code = match.groupValues[1].toIntOrNull(16)
        if (code != null && code in 32..0xFFFF) code.toChar().toString() else match.value
    }
    return result
}

/** Pure commonMain conversion from Unix epoch seconds to YYYY-MM-DD (UTC). */
internal fun epochSecondsToIsoDate(epochSeconds: Long): String {
    val z = floorDiv(epochSeconds, 86_400L) + 719_468L
    val era = (if (z >= 0) z else z - 146_096L) / 146_097L
    val doe = (z - era * 146_097L).toInt()
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val y = yoe + era * 400L
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = doy - (153 * mp + 2) / 5 + 1
    val m = mp + if (mp < 10) 3 else -9
    val year = y + if (m <= 2) 1 else 0
    return "${year.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
}

private fun floorDiv(a: Long, b: Long): Long {
    var q = a / b
    if ((a xor b) < 0 && q * b != a) q--
    return q
}
