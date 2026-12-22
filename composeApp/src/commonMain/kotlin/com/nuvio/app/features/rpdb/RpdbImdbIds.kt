package com.nuvio.app.features.rpdb

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.app.features.tmdb.TmdbService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

internal data class RpdbTmdbTitle(val tmdbId: Int, val mediaType: String)

/**
 * The IMDb numbers of TMDB titles. RPDB matches some new TMDB titles to another show and returns
 * its poster and score; asked with the IMDb number it returns the right one.
 */
internal class RpdbImdbIds(
    private val lookup: suspend (RpdbTmdbTitle) -> String?,
) {
    private val known = MutableStateFlow<Map<RpdbTmdbTitle, String>>(emptyMap())
    private val requests = Semaphore(MAX_REQUESTS)

    fun cached(title: RpdbTmdbTitle): String? = known.value[title]

    /** Null when TMDB lists none or does not answer in time; that is asked again next time. */
    suspend fun find(title: RpdbTmdbTitle): String? {
        cached(title)?.let { return it }
        val imdbId = requests.withPermit { withTimeoutOrNull(LOOKUP_TIMEOUT_MS) { lookup(title) } } ?: return null
        known.update { it + (title to imdbId) }
        return imdbId
    }

    companion object {
        private const val MAX_REQUESTS = 8
        private const val LOOKUP_TIMEOUT_MS = 3_000L

        val shared = RpdbImdbIds { TmdbService.tmdbToImdb(it.tmdbId, it.mediaType) }
    }
}

/** The id to ask RPDB with: the IMDb number of a TMDB title, else [id]; null while it is looked up. */
@Composable
internal fun rememberRpdbId(id: String, type: String, enabled: Boolean): String? {
    val title = remember(id, type, enabled) {
        if (enabled) RpdbPosterResolver.tmdbTitle(id, type) else null
    } ?: return id
    var rpdbId by remember(title) { mutableStateOf(RpdbImdbIds.shared.cached(title)) }
    LaunchedEffect(title) {
        if (rpdbId == null) rpdbId = RpdbImdbIds.shared.find(title) ?: id
    }
    return rpdbId
}
