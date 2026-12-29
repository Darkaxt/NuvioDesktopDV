package com.nuvio.app.features.mdblist

import com.nuvio.app.features.details.MetaDetails

object MdbListMetadataService {
    const val PROVIDER_IMDB = "imdb"
    const val PROVIDER_TMDB = "tmdb"
    const val PROVIDER_TOMATOES = "tomatoes"
    const val PROVIDER_METACRITIC = "metacritic"
    const val PROVIDER_TRAKT = "trakt"
    const val PROVIDER_LETTERBOXD = "letterboxd"
    const val PROVIDER_AUDIENCE = "audience"
    const val PROVIDER_MAL = "mal"

    val PROVIDER_PRIORITY_ORDER = listOf(
        PROVIDER_IMDB,
        PROVIDER_TMDB,
        PROVIDER_TOMATOES,
        PROVIDER_METACRITIC,
        PROVIDER_TRAKT,
        PROVIDER_LETTERBOXD,
        PROVIDER_AUDIENCE,
        PROVIDER_MAL,
    )

    private val imdbRegex = Regex("tt\\d+")

    fun shouldFetchForMeta(
        meta: MetaDetails,
        fallbackItemId: String,
        settings: MdbListSettings,
    ): Boolean {
        if (!settings.isActive) return false
        if (settings.enabledProvidersInPriorityOrder().isEmpty()) return false
        return titleRef(meta, fallbackItemId) != null
    }

    suspend fun enrichMeta(
        meta: MetaDetails,
        fallbackItemId: String,
        settings: MdbListSettings,
        /** The page of this one title was opened, so its scores should be new. */
        opened: Boolean = false,
    ): MetaDetails {
        if (!shouldFetchForMeta(meta, fallbackItemId, settings)) {
            return meta.copy(externalRatings = emptyList())
        }
        val scores = titleRef(meta, fallbackItemId)?.let { MdbListScoresRepository.answer(it, opened) }
        return meta.copy(externalRatings = scores?.ratings(settings.enabledProvidersInPriorityOrder()).orEmpty())
    }

    fun clearCache() {
        MdbListScoresRepository.clear()
    }

    /** The title as its posters are asked about too, so that a poster and the title's page show the same scores. */
    internal fun titleRef(meta: MetaDetails, fallbackItemId: String): MdbListTitleRef? =
        mdbListRef(fallbackItemId, meta.type)
            ?: mdbListRef(meta.id, meta.type)
            ?: meta.externalIds?.let { mdbListRef("", meta.type, it) }
            ?: (extractImdbId(fallbackItemId) ?: extractImdbId(meta.id) ?: extractImdbId(meta.imdbId))?.let { imdbRef(meta, it) }

    private fun imdbRef(meta: MetaDetails, imdbId: String) =
        MdbListTitleRef("imdb", toMdbListMediaType(meta.type), imdbId)

    private fun extractImdbId(value: String?): String? {
        if (value.isNullOrBlank()) return null
        return imdbRegex.find(value)?.value
    }

    private fun toMdbListMediaType(metaType: String): String {
        val normalized = metaType.trim().lowercase()
        return if (normalized == "movie") "movie" else "show"
    }
}
