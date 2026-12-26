package com.nuvio.app.features.trakt

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tracking.TrackingRefreshIntent
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.normalizeWatchedMarkedAtEpochMs
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Instant

private const val TRAKT_API_URL = "https://api.trakt.tv"

internal fun interface TraktWriteHttp {
    suspend fun send(method: String, url: String, headers: Map<String, String>, body: String): RawHttpResponse
}

internal data class TraktPlaybackTarget(val contentId: String, val season: Int?, val episode: Int?)

internal object TraktHistoryService {
    private val log = Logger.withTag("TraktHistory")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    internal var http = TraktWriteHttp { method, url, headers, body ->
        httpRequestRaw(method = method, url = url, headers = headers, body = body)
    }
    internal var headers: suspend () -> Map<String, String>? = { TraktAuthRepository.authorizedHeaders() }
    internal var traktEpisode: suspend (WatchedItem) -> TraktEpisodeResolution = { item ->
        TraktEpisodeMappingService.resolveTraktEpisode(
            contentId = item.id,
            contentType = item.type,
            videoId = item.videoId,
            season = item.season,
            episode = item.episode,
        )
    }
    internal var imdbForTmdb: suspend (Int, String) -> String? = { tmdb, type ->
        runCatching { TmdbService.tmdbToImdb(tmdbId = tmdb, mediaType = type) }.getOrNull()
    }
    internal var now: () -> Long = TraktPlatformClock::nowEpochMs

    /** The account a change is for. The profile can switch while it runs; the change stays with this one. */
    private class Account(
        val session: TraktSyncRepository.Session,
        val headers: Map<String, String>,
        private val snapshotAtStart: TraktSyncSnapshot,
        private val projectionAtStart: TraktSnapshotProjection,
    ) {
        /** The account's latest snapshot, or the one from the start after a switch. */
        fun snapshot(): TraktSyncSnapshot {
            val latest = TraktSyncRepository.state.value.snapshot
            return if (TraktSyncRepository.isCurrent(session)) latest else snapshotAtStart
        }

        fun projection(): TraktSnapshotProjection {
            val latest = TraktSyncRepository.projection.value
            return if (TraktSyncRepository.isCurrent(session)) latest else projectionAtStart
        }

        suspend fun refresh(intent: TrackingRefreshIntent) {
            if (TraktSyncRepository.isCurrent(session)) TraktSyncRepository.refresh(intent)
        }

        fun refreshAsync() {
            if (TraktSyncRepository.isCurrent(session)) {
                TraktSyncRepository.refreshAsync(TrackingRefreshIntent.INVALIDATED)
            }
        }
    }

    private suspend fun currentAccount(session: TraktSyncRepository.Session = TraktSyncRepository.session()): Account? {
        if (!TraktSyncRepository.isCurrent(session)) return null
        TraktSyncRepository.awaitLoaded()
        val snapshot = TraktSyncRepository.state.value.snapshot
        val projection = TraktSyncRepository.projection.value
        val authorization = headers() ?: return null
        // A switch until here may have handed over the other profile's data.
        return Account(session, authorization, snapshot, projection).takeIf { TraktSyncRepository.isCurrent(session) }
    }

    suspend fun addToHistory(items: Collection<WatchedItem>) {
        val account = currentAccount() ?: return
        val targets = resolveTargets(items)
        if (targets.size < items.size) account.refreshAsync()
        if (targets.isEmpty()) return
        val body = json.encodeToString(TraktHistoryRequestDto.from(targets, withWatchedAt = true))
        val response = post(account, "/sync/history", body) ?: return
        val result = response.decode<TraktHistoryResultDto>()
        val added = result?.added
        val confirmed = response.status in 200..299 && result?.notFound.isEmpty() &&
            (added?.movies ?: 0) + (added?.episodes ?: 0) > 0
        if (!confirmed) {
            log.w { "Trakt did not confirm the watched items (${response.status})" }
            account.refreshAsync()
            return
        }
        commitAndRefresh(
            account,
            TraktMutationReceipt.HistoryAdded(
                movies = targets.filter { it.episode == null }.map { it.media },
                shows = targets.showReceipts(),
                watchedAtMs = targets.maxOf { it.watchedAtMs },
            ),
        )
    }

    suspend fun removeFromHistory(items: Collection<WatchedItem>) {
        val account = currentAccount() ?: return
        val targets = resolveTargets(items)
        if (targets.size < items.size) account.refreshAsync()
        if (targets.isEmpty()) return
        val body = json.encodeToString(TraktHistoryRequestDto.from(targets, withWatchedAt = false))
        val response = post(account, "/sync/history/remove", body) ?: return
        val result = response.decode<TraktHistoryResultDto>()
        val deleted = result?.deleted
        val confirmed = response.status in 200..299 && result?.notFound.isEmpty() &&
            (deleted?.movies ?: 0) + (deleted?.episodes ?: 0) > 0
        if (!confirmed) {
            log.w { "Trakt did not confirm removing the watched items (${response.status})" }
            account.refreshAsync()
            return
        }
        commitAndRefresh(
            account,
            TraktMutationReceipt.HistoryRemoved(
                movies = targets.filter { it.episode == null }.map { it.media.ids },
                shows = targets.showReceipts(),
            ),
        )
    }

    /** All of [targets] go to the account of [session], also when the profile switches meanwhile. */
    suspend fun removePlayback(
        targets: Collection<TraktPlaybackTarget>,
        session: TraktSyncRepository.Session = TraktSyncRepository.session(),
    ) {
        if (targets.isEmpty()) return
        val account = currentAccount(session) ?: return
        targets.forEach { target ->
            try {
                removePlayback(account, target.contentId, target.season, target.episode)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                log.e(error) { "Failed to remove Trakt progress for ${target.contentId}" }
            }
        }
    }

    private suspend fun removePlayback(account: Account, contentId: String, season: Int?, episode: Int?) {
        account.refresh(TrackingRefreshIntent.INVALIDATED)
        val target = parseTraktContentIds(contentId).toSyncIds() ?: return
        val canonical = traktCanonicalContentId(contentId)
        val contentType = if (season != null) {
            "series"
        } else {
            account.projection().progress
                .firstOrNull { traktCanonicalContentId(it.parentMetaId) == canonical }
                ?.contentType
        }
        val isMovie = contentType?.equals("movie", ignoreCase = true)
        val mappedEpisode = if (season != null && episode != null) {
            (
                traktEpisode(
                    WatchedItem(id = contentId, type = "series", name = contentId, season = season, episode = episode, markedAtEpochMs = 0L),
                ) as? TraktEpisodeResolution.Mapped
            )?.entry?.let { it.season to it.episode }
        } else {
            null
        }
        val matches = account.snapshot().playback.filter { item ->
            val movieMatch = isMovie != false && item.movie?.ids?.matchesTarget(target, typeKnown = isMovie != null) == true
            val showMatch = isMovie != true &&
                item.show?.ids?.matchesTarget(target, typeKnown = isMovie != null) == true &&
                item.episode.matchesEpisode(season, episode, mappedEpisode)
            movieMatch || showMatch
        }
        val removed = linkedSetOf<Long>()
        matches.forEach { item ->
            if (item.id <= 0L) return@forEach
            val response = try {
                http.send("DELETE", "$TRAKT_API_URL/sync/playback/${item.id}", account.headers, "")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                log.w { "Failed to delete Trakt playback ${item.id}: ${error.message}" }
                null
            }
            if (response != null && (response.status in 200..299 || response.status == 404)) removed += item.id
        }
        if (removed.isNotEmpty()) commitAndRefresh(account, TraktMutationReceipt.PlaybackRemoved(removed))
    }

    private suspend fun commitAndRefresh(account: Account, receipt: TraktMutationReceipt) {
        TraktSyncRepository.commit(receipt, account.session)
        account.refreshAsync()
    }

    private suspend fun post(account: Account, path: String, body: String): RawHttpResponse? =
        try {
            http.send("POST", "$TRAKT_API_URL$path", jsonHeaders(account.headers), body)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log.w { "Trakt history request failed: ${error.message}" }
            account.refreshAsync()
            null
        }

    private suspend fun resolveTargets(items: Collection<WatchedItem>): List<TraktHistoryTarget> =
        items.mapNotNull { item ->
            val type = item.type.trim().lowercase()
            val isMovie = type == "movie" || type == "film"
            if (!isMovie && (item.season == null || item.episode == null)) return@mapNotNull null
            val ids = resolveIds(item, if (isMovie) "movie" else "series") ?: return@mapNotNull null
            val media = TraktSyncMedia(ids, item.name.takeIf(String::isNotBlank), extractTraktYear(item.releaseInfo))
            val watchedAtMs = normalizeWatchedMarkedAtEpochMs(item.markedAtEpochMs).takeIf { it >= 10_000_000_000L } ?: now()
            if (isMovie) return@mapNotNull TraktHistoryTarget(media, null, watchedAtMs)
            val episode = when (val resolution = traktEpisode(item)) {
                TraktEpisodeResolution.Unchanged -> item.season!! to item.episode!!
                is TraktEpisodeResolution.Mapped -> resolution.entry.season to resolution.entry.episode
                TraktEpisodeResolution.Unavailable -> {
                    log.w { "Skipping ${item.id} S${item.season}E${item.episode}: its Trakt episode is unknown" }
                    return@mapNotNull null
                }
            }
            TraktHistoryTarget(media, episode, watchedAtMs)
        }

    private suspend fun resolveIds(item: WatchedItem, type: String): TraktSyncIds? {
        val ids = parseTraktContentIds(item.id).toSyncIds()
            ?: item.videoId?.takeIf { it.isNotBlank() && it != item.id }?.let { parseTraktContentIds(it).toSyncIds() }
            ?: return null
        val tmdb = ids.tmdb
        if (tmdb == null || !ids.imdb.isNullOrBlank()) return ids
        return imdbForTmdb(tmdb, type)?.let { ids.copy(imdb = it) } ?: ids
    }

    private fun jsonHeaders(headers: Map<String, String>): Map<String, String> =
        mapOf("Accept" to "application/json", "Content-Type" to "application/json") + headers

    private inline fun <reified T> RawHttpResponse.decode(): T? =
        body.takeIf(String::isNotBlank)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }
}

internal data class TraktHistoryTarget(
    val media: TraktSyncMedia,
    val episode: Pair<Int, Int>?,
    val watchedAtMs: Long,
)

internal fun TraktExternalIds.toSyncIds(): TraktSyncIds? =
    TraktSyncIds(trakt = trakt, slug = slug?.takeIf(String::isNotBlank), imdb = imdb?.takeIf(String::isNotBlank), tmdb = tmdb)
        .takeIf(TraktSyncIds::hasAnyId)

internal fun traktUtcDateTime(epochMs: Long): String = Instant.fromEpochMilliseconds(epochMs).toString()

private fun List<TraktHistoryTarget>.showReceipts(): List<TraktReceiptShow> =
    filter { it.episode != null }
        .groupBy { it.media.ids }
        .map { (_, targets) -> TraktReceiptShow(targets.first().media, targets.mapNotNull { it.episode }.distinct()) }

private fun TraktSyncIds.matchesTarget(target: TraktSyncIds, typeKnown: Boolean): Boolean =
    if (typeKnown) matches(target) else !imdb.isNullOrBlank() && imdb.equals(target.imdb, ignoreCase = true)

private fun TraktSyncPlaybackEpisode?.matchesEpisode(
    season: Int?,
    episode: Int?,
    traktEpisode: Pair<Int, Int>?,
): Boolean {
    if (season == null || episode == null) return true
    val current = this?.let { it.season to it.number } ?: return false
    return current == (season to episode) || current == traktEpisode
}

internal fun TraktHistoryNotFoundDto?.isEmpty(): Boolean =
    this == null || movies.isNullOrEmpty() && shows.isNullOrEmpty() && seasons.isNullOrEmpty() && episodes.isNullOrEmpty()

@Serializable
internal data class TraktHistoryRequestDto(
    @SerialName("movies") val movies: List<TraktHistoryMediaDto>? = null,
    @SerialName("shows") val shows: List<TraktHistoryMediaDto>? = null,
) {
    companion object {
        fun from(targets: List<TraktHistoryTarget>, withWatchedAt: Boolean): TraktHistoryRequestDto {
            fun watchedAt(target: TraktHistoryTarget) =
                if (withWatchedAt) traktUtcDateTime(target.watchedAtMs) else null
            val movies = targets.filter { it.episode == null }.map { target ->
                TraktHistoryMediaDto(
                    title = target.media.title,
                    year = target.media.year,
                    ids = target.media.ids.toDto(),
                    watchedAt = watchedAt(target),
                )
            }
            val shows = targets.filter { it.episode != null }.groupBy { it.media.ids }.map { (ids, showTargets) ->
                TraktHistoryMediaDto(
                    title = showTargets.first().media.title,
                    year = showTargets.first().media.year,
                    ids = ids.toDto(),
                    seasons = showTargets.groupBy { it.episode!!.first }.map { (season, seasonTargets) ->
                        TraktHistorySeasonDto(
                            number = season,
                            episodes = seasonTargets.map { target ->
                                TraktHistoryEpisodeDto(number = target.episode!!.second, watchedAt = watchedAt(target))
                            },
                        )
                    },
                )
            }
            return TraktHistoryRequestDto(
                movies = movies.takeIf { it.isNotEmpty() },
                shows = shows.takeIf { it.isNotEmpty() },
            )
        }
    }
}

@Serializable
internal data class TraktHistoryMediaDto(
    @SerialName("title") val title: String? = null,
    @SerialName("year") val year: Int? = null,
    @SerialName("ids") val ids: TraktSyncIdsDto,
    @SerialName("watched_at") val watchedAt: String? = null,
    @SerialName("seasons") val seasons: List<TraktHistorySeasonDto>? = null,
)

@Serializable
internal data class TraktHistorySeasonDto(
    @SerialName("number") val number: Int,
    @SerialName("episodes") val episodes: List<TraktHistoryEpisodeDto>? = null,
)

@Serializable
internal data class TraktHistoryEpisodeDto(
    @SerialName("number") val number: Int,
    @SerialName("watched_at") val watchedAt: String? = null,
)

@Serializable
internal data class TraktHistoryCountsDto(
    @SerialName("movies") val movies: Int? = null,
    @SerialName("shows") val shows: Int? = null,
    @SerialName("seasons") val seasons: Int? = null,
    @SerialName("episodes") val episodes: Int? = null,
)

@Serializable
internal data class TraktHistoryNotFoundDto(
    @SerialName("movies") val movies: List<kotlinx.serialization.json.JsonElement>? = null,
    @SerialName("shows") val shows: List<kotlinx.serialization.json.JsonElement>? = null,
    @SerialName("seasons") val seasons: List<kotlinx.serialization.json.JsonElement>? = null,
    @SerialName("episodes") val episodes: List<kotlinx.serialization.json.JsonElement>? = null,
)

@Serializable
internal data class TraktHistoryResultDto(
    @SerialName("added") val added: TraktHistoryCountsDto? = null,
    @SerialName("deleted") val deleted: TraktHistoryCountsDto? = null,
    @SerialName("not_found") val notFound: TraktHistoryNotFoundDto? = null,
)
