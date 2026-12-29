package com.nuvio.app.features.rpdb

data class RpdbSettings(
    /** RPDB's posters are used; only with [PosterScoresChoice.RATING_SERVICE]. */
    val enabled: Boolean = false,
    val apiKey: String = "",
    val choice: PosterScoresChoice = if (enabled) PosterScoresChoice.RATING_SERVICE else PosterScoresChoice.OFF,
) {
    val effectiveApiKey: String
        get() = apiKey.trim().ifBlank { RPDB_PUBLIC_API_KEY }

    val usesPublicApiKey: Boolean
        get() = apiKey.isBlank()
}

internal const val RPDB_PUBLIC_API_KEY = "t0-free-rpdb"
