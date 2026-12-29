package com.nuvio.app.features.comments

import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview

private val MAL_REVIEW_SPLIT_REGEX = Regex("(?=<div\\s+class=\"review-element\\b)")
private val MAL_REVIEW_ID_REGEX = Regex("(?:data-id=\"(\\d+)\"|reviews\\.php\\?id=(\\d+)|id=\"review-(\\d+)\")")
private val MAL_USERNAME_REGEX = Regex("(?is)<div\\s+class=\"username\"[^>]*>.*?<a[^>]*>([^<]+)</a>")
private val MAL_DATE_REGEX = Regex("(?is)<div\\s+class=\"update_at\"[^>]*>([^<]+)</div>")
private val MAL_RATING_REGEX = Regex("(?is)<div\\s+class=\"rating[^\"]*\"[^>]*>.*?<span\\s+class=\"num\"[^>]*>(\\d+)</span>")
private val MAL_HELPFUL_COUNT_REGEX = Regex("(?is)js-helpful-count[^>]*>\\s*(\\d+)")
private val MAL_REACTIONS_COUNT_REGEX = Regex("\"count\"\\s*:\\s*(\\d+)")
private val MAL_SPOILER_TAG_REGEX = Regex("(?is)<div\\s+class=\"[^\"]*\\btag\\b[^\"]*\\bspoiler\\b[^\"]*\"")
private val MAL_TEXT_BLOCK_REGEX = Regex("(?is)<div\\s+class=\"text\"[^>]*>(.*?)</div>")
private val MAL_TOGGLE_BTN_REGEX = Regex("(?is)<a\\s+class=\"[^\"]*js-toggle-review-button[^\"]*\"[^>]*>.*?</a>")
private val MAL_HTML_BR_REGEX = Regex("(?i)<br\\s*/?>")
private val MAL_HTML_TAG_REGEX = Regex("<[^>]+>")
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
    suspend fun fetchReviews(
        malIds: List<Int>,
        seasonLabels: Map<Int, String> = emptyMap(),
    ): List<TraktCommentReview> {
        if (malIds.isEmpty()) return emptyList()
        val combined = mutableListOf<TraktCommentReview>()
        for (malId in malIds.take(3)) {
            val url = "https://myanimelist.net/anime/$malId/x/reviews"
            val response = httpRequestRaw(
                method = "GET",
                url = url,
                headers = mapOf(
                    "Accept" to "text/html,application/xhtml+xml",
                    "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                ),
                body = "",
            )
            if (response.status == 429) {
                throw RateLimitedException("MyAnimeList rate limit exceeded (HTTP 429)")
            }
            if (response.status == 404) continue
            if (response.status !in 200..299) {
                throw IllegalStateException("MyAnimeList request failed with HTTP ${response.status}")
            }
            combined += parseMyAnimeListReviewsHtml(response.body, seasonLabel = seasonLabels[malId])
        }
        return combined.sortedByDescending { it.likes }
    }

    internal fun parseMyAnimeListReviewsHtml(
        html: String,
        seasonLabel: String? = null,
    ): List<TraktCommentReview> {
        if ("review-element" !in html) return emptyList()
        val blocks = MAL_REVIEW_SPLIT_REGEX.split(html)
            .filter { it.startsWith("<div class=\"review-element") }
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
                language = "en",
                source = CommentSource.MYANIMELIST,
                seasonLabel = seasonLabel,
            )
        }
        return reviews
    }

    private fun extractReviewText(block: String): String? {
        val rawHtml = MAL_TEXT_BLOCK_REGEX.find(block)?.groupValues?.get(1) ?: return null
        val cleaned = rawHtml
            .replace(MAL_TOGGLE_BTN_REGEX, "")
            .replace(MAL_HTML_BR_REGEX, "\n")
            .replace(MAL_HTML_TAG_REGEX, "")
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
        val match = MAL_REVIEW_ID_REGEX.find(block)
        val parsed = match?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toLongOrNull()
        if (parsed != null) return parsed
        return ((author.hashCode().toLong() shl 32) xor text.take(128).hashCode().toLong()) and Long.MAX_VALUE
    }

    private fun extractHelpfulCount(block: String): Int {
        MAL_HELPFUL_COUNT_REGEX.find(block)?.groupValues?.get(1)?.toIntOrNull()?.let { return it.coerceAtLeast(0) }
        val counts = MAL_REACTIONS_COUNT_REGEX.findAll(block).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        return counts.sum().coerceAtLeast(0)
    }

    internal fun parseMalDate(raw: String): String {
        val match = MAL_DATE_PARTS_REGEX.find(raw) ?: return raw
        val month = MAL_MONTHS[match.groupValues[1].lowercase()] ?: return raw
        val day = match.groupValues[2].padStart(2, '0')
        val year = match.groupValues[3]
        return "$year-$month-$day"
    }
}
