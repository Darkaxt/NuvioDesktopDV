package com.nuvio.app.features.mdblist

import com.nuvio.app.features.details.MetaExternalRating
import com.nuvio.app.features.mdblist.MdbListMetadataService.PROVIDER_AUDIENCE
import com.nuvio.app.features.mdblist.MdbListMetadataService.PROVIDER_IMDB
import com.nuvio.app.features.mdblist.MdbListMetadataService.PROVIDER_LETTERBOXD
import com.nuvio.app.features.mdblist.MdbListMetadataService.PROVIDER_MAL
import com.nuvio.app.features.mdblist.MdbListMetadataService.PROVIDER_METACRITIC
import com.nuvio.app.features.mdblist.MdbListMetadataService.PROVIDER_TMDB
import com.nuvio.app.features.mdblist.MdbListMetadataService.PROVIDER_TOMATOES
import com.nuvio.app.features.mdblist.MdbListMetadataService.PROVIDER_TRAKT
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.math.abs
import kotlin.math.roundToInt

private val ratingJson = Json { ignoreUnknownKeys = true }

/** The scores and the age rating of a title, with its IMDb and TMDB numbers by provider. */
internal data class MdbListTitleAnswer(
    val ids: Map<String, String>,
    val ratings: List<MetaExternalRating>,
    val ageRating: String?,
)

internal fun parseMdbListTitleAnswers(payload: String): List<MdbListTitleAnswer> =
    ratingJson.decodeFromString<List<MediaRatings>>(payload).map { it.toAnswer() }

/** The ratings of the scores server: MDBList's own form, with "certified" instead of its keywords. */
internal fun parseMdbListServerRatings(ratings: JsonArray): List<MetaExternalRating> =
    MediaRatings(ratings = ratingJson.decodeFromJsonElement<List<SourceRating>>(ratings)).toRatings()

private fun MediaRatings.toAnswer(): MdbListTitleAnswer {
    val imdb = ids?.get("imdb")?.contentOrNull ?: imdbId ?: imdbid
    val tmdb = ids?.get("tmdb")?.contentOrNull
    return MdbListTitleAnswer(
        ids = listOfNotNull(imdb?.let { "imdb" to it.lowercase() }, tmdb?.let { "tmdb" to it }).toMap(),
        ratings = toRatings(),
        ageRating = certification?.takeIf(String::isNotBlank),
    )
}

/** How many percent one point on the scale of [source] is. */
private fun percentPerPoint(source: String): Int = when (source) {
    PROVIDER_IMDB, PROVIDER_MAL -> 10
    PROVIDER_LETTERBOXD -> 20
    else -> 1
}

internal fun mdbListTitleScores(
    ratings: List<MetaExternalRating>,
    ageRating: String?,
    givenAtEpochMs: Long,
): MdbListTitleScores {
    val percents = ratings.associate { it.source to (it.value * percentPerPoint(it.source)).roundToInt() }
    return MdbListTitleScores(
        scores = percents,
        ageRating = ageRating,
        givenAtEpochMs = givenAtEpochMs,
        exact = ratings.filter { abs(percents.getValue(it.source).onScaleOf(it.source) - it.value) > 1e-6 }
            .associate { it.source to it.value },
        certified = ratings.filter { it.isCertified }.mapTo(mutableSetOf()) { it.source },
    )
}

private fun Int.onScaleOf(source: String): Double = toDouble() / percentPerPoint(source)

/** The scores of [providers], in that order and on the scale of each site, as the title page shows them. */
internal fun MdbListTitleScores.ratings(providers: List<String>): List<MetaExternalRating> =
    providers.mapNotNull { source ->
        val percent = scores[source] ?: return@mapNotNull null
        MetaExternalRating(source, exact[source] ?: percent.onScaleOf(source), source in certified)
    }

@Serializable
private data class MediaRatings(
    @SerialName("imdb_id") val imdbId: String? = null,
    val imdbid: String? = null,
    val ids: Map<String, JsonPrimitive>? = null,
    val ratings: List<SourceRating>? = null,
    val keywords: List<JsonElement>? = null,
    val certification: String? = null,
) {
    fun toRatings(): List<MetaExternalRating> {
        val keywordNames = keywords.orEmpty().mapNotNull { keyword ->
            val name = when (keyword) {
                is JsonObject -> keyword["name"] as? JsonPrimitive
                is JsonPrimitive -> keyword
                else -> null
            }
            name?.contentOrNull?.substringAfterLast('.')
        }.toSet()
        return ratings.orEmpty().mapNotNull { rating ->
            val source = when (rating.source) {
                "popcorn", "audience", "tomatoesaudience" -> PROVIDER_AUDIENCE
                "myanimelist", "mal" -> PROVIDER_MAL
                PROVIDER_IMDB, PROVIDER_TMDB, PROVIDER_TOMATOES, PROVIDER_METACRITIC,
                PROVIDER_TRAKT, PROVIDER_LETTERBOXD -> rating.source
                else -> return@mapNotNull null
            }
            val maximum = when (source) {
                PROVIDER_IMDB, PROVIDER_MAL -> 10.0
                PROVIDER_LETTERBOXD -> 5.0
                else -> 100.0
            }
            val rawValue = rating.value?.takeIf { it >= 0 } ?: return@mapNotNull null
            val value = if (source == PROVIDER_LETTERBOXD && rating.score != null) rating.score / 20.0 else rawValue
            if (value !in 0.0..maximum) return@mapNotNull null
            MetaExternalRating(
                source = source,
                value = value,
                isCertified = when (source) {
                    PROVIDER_TOMATOES -> rating.certified == true || "certified-fresh" in keywordNames
                    PROVIDER_AUDIENCE -> rating.certified == true || "certified-hot" in keywordNames
                    else -> false
                },
            )
        }.distinctBy { it.source }
    }
}

@Serializable
private data class SourceRating(
    val source: String,
    val value: Double? = null,
    val score: Double? = null,
    val certified: Boolean? = null,
)
