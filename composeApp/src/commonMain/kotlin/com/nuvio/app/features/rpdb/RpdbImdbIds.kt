package com.nuvio.app.features.rpdb

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.app.features.tmdb.TmdbService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal data class RpdbTmdbTitle(val tmdbId: Int, val mediaType: String)

/**
 * The IMDb numbers of TMDB titles. RPDB matches some new TMDB titles to another show and returns
 * its poster and score; asked with the IMDb number it returns the right one.
 */
internal class RpdbImdbIds(
    private val scope: CoroutineScope,
    private val time: TimeSource = TimeSource.Monotonic,
    private val lookup: suspend (RpdbTmdbTitle) -> String?,
) {
    /** What TMDB answered; without a number it is only valid for a while, as the request may have failed. */
    internal class Answer(val imdbId: String?, private val receivedAt: TimeMark) {
        val isValid: Boolean
            get() = imdbId != null || receivedAt.elapsedNow() < 5.minutes
    }

    private val answers = MutableStateFlow<Map<RpdbTmdbTitle, Answer>>(emptyMap())
    private val requests = Semaphore(MAX_REQUESTS)

    fun known(title: RpdbTmdbTitle): Answer? = answers.value[title]?.takeIf { it.isValid }

    /** Null when TMDB lists none or does not answer in time. */
    suspend fun find(title: RpdbTmdbTitle): String? {
        known(title)?.let { return it.imdbId }
        // A blocked HTTP call cannot be cancelled, so it runs in [scope] and only the wait is limited.
        // A card that leaves while it waits for its turn sends nothing.
        return withTimeoutOrNull(WAIT_LIMIT_MS) {
            requests.acquire()
            scope.async {
                try {
                    val answer = known(title) ?: Answer(runCatching { lookup(title) }.getOrNull(), time.markNow())
                    answers.update { it + (title to answer) }
                    answer.imdbId
                } finally {
                    requests.release()
                }
            }.await()
        }
    }

    companion object {
        private const val MAX_REQUESTS = 8
        private const val WAIT_LIMIT_MS = 3_000L

        val shared = RpdbImdbIds(CoroutineScope(SupervisorJob() + Dispatchers.Default)) {
            TmdbService.tmdbToImdb(it.tmdbId, it.mediaType)
        }
    }
}

/** The id to ask RPDB with: the IMDb number of a TMDB title, else [id]; null while it is looked up. */
@Composable
internal fun rememberRpdbId(id: String, type: String, enabled: Boolean): String? {
    val title = remember(id, type, enabled) {
        if (enabled) RpdbPosterResolver.tmdbTitle(id, type) else null
    } ?: return id
    var rpdbId by remember(title) {
        mutableStateOf(RpdbImdbIds.shared.known(title)?.let { it.imdbId ?: id })
    }
    LaunchedEffect(title) {
        if (rpdbId == null) rpdbId = RpdbImdbIds.shared.find(title) ?: id
    }
    return rpdbId
}
