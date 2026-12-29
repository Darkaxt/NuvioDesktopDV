package com.nuvio.app.features.comments

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.trakt.TraktPlatformClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal sealed interface MediaExternalId {
    val cacheKey: String

    data class Kitsu(val id: Int) : MediaExternalId {
        override val cacheKey: String get() = "kitsu:$id"
    }

    data class MyAnimeList(val id: Int) : MediaExternalId {
        override val cacheKey: String get() = "mal:$id"
    }

    data class AniList(val id: Int) : MediaExternalId {
        override val cacheKey: String get() = "anilist:$id"
    }

    data class Imdb(val id: String) : MediaExternalId {
        override val cacheKey: String get() = "imdb:$id"
    }

    data class Tmdb(val id: Int) : MediaExternalId {
        override val cacheKey: String get() = "tmdb:$id"
    }
}

@Serializable
internal data class ArmEntry(
    @SerialName("anilist") val anilist: Int? = null,
    @SerialName("myanimelist") val myanimelist: Int? = null,
    @SerialName("kitsu") val kitsu: Int? = null,
    @SerialName("imdb") val imdb: String? = null,
    @SerialName("themoviedb") val themoviedb: Int? = null,
    @SerialName("media") val media: String? = null,
    @SerialName("themoviedb-season") val tmdbSeason: Int? = null,
)

/** The numbers a title itself is known by; null where it has none. */
internal data class KnownIds(
    val imdb: String? = null,
    val tmdb: Int? = null,
    val kitsu: Int? = null,
    val mal: Int? = null,
    val anilist: Int? = null,
) {
    /** True when [entry] names another number than the title. A missing number says nothing. */
    fun contradicts(entry: ArmEntry, isMovie: Boolean): Boolean {
        // TMDB counts films and series separately, and a season link always means the series.
        val sameTmdbKind = isMovie == (entry.tmdbSeason == null)
        return differs(imdb?.lowercase(), entry.imdb?.trim()?.lowercase()?.ifEmpty { null }) ||
            (sameTmdbKind && differs(tmdb, entry.themoviedb)) ||
            differs(kitsu, entry.kitsu) ||
            differs(mal, entry.myanimelist) ||
            differs(anilist, entry.anilist)
    }

    private fun <T : Any> differs(own: T?, other: T?): Boolean = own != null && other != null && own != other
}

// AniList gives at most this many seasons in one answer.
private const val ANILIST_SEASONS_PER_BATCH = 25

internal data class ResolvedAnimeIds(
    val entries: List<ArmEntry>,
    /** Set when a lookup failed on the way: the entries are usable, but may not be all. */
    val lookupError: Throwable? = null,
    val isMultiSeason: Boolean = entries.size > 1,
) {
    val anilistIds: List<Int> get() = entries.mapNotNull { it.anilist }.distinct()
    val malIds: List<Int> get() = entries.mapNotNull { it.myanimelist }.distinct()
    val isEmpty: Boolean get() = anilistIds.isEmpty() && malIds.isEmpty()

    /**
     * The seasons as AniList is asked for them, one batch after another: first those with an AniList number, then
     * those it can only find by their MyAnimeList number, as one question takes one kind of number.
     */
    fun aniListBatches(): List<ResolvedAnimeIds> {
        val byAniList = entries.filter { it.anilist != null }.distinctBy { it.anilist }
        val covered = entries.filter { it.anilist != null }.mapNotNull { it.myanimelist }.toSet()
        val byMyAnimeList = entries
            .filter { it.anilist == null && it.myanimelist != null && it.myanimelist !in covered }
            .distinctBy { it.myanimelist }
        return (byAniList.chunked(ANILIST_SEASONS_PER_BATCH) + byMyAnimeList.chunked(ANILIST_SEASONS_PER_BATCH))
            .map { copy(entries = it) }
    }

    /**
     * IMDb id from ARM that fits the title's kind, for Trakt lookup when the title only has an anime id.
     * Never uses a TMDB number from a season link.
     */
    fun traktImdbId(isMovie: Boolean): String? {
        return entries.firstOrNull { entry ->
            val imdb = entry.imdb?.trim()
            if (imdb.isNullOrBlank() || !imdb.startsWith("tt") || imdb.length < 7) return@firstOrNull false
            val entryIsMovie = entry.media.equals("MOVIE", ignoreCase = true)
            if (isMovie) entryIsMovie else !entryIsMovie
        }?.imdb?.trim()
    }

    fun fallbackSeasonLabelsByMalId(): Map<Int, String> {
        if (!isMultiSeason) return emptyMap()
        val resolvedEntries = entries
        return buildMap {
            resolvedEntries.forEachIndexed { index, entry ->
                val malId = entry.myanimelist ?: return@forEachIndexed
                val seasonNum = entry.tmdbSeason?.takeIf { it > 0 } ?: (index + 1)
                if (malId !in this) put(malId, "Season $seasonNum")
            }
        }
    }
}

private val armJson = Json { ignoreUnknownKeys = true }

object AnimeIdResolver {
    private val log = Logger.withTag("AnimeIdResolver")
    private val cacheMutex = Mutex()
    /** ARM's answers as they came: whether an entry fits is decided for each title. */
    private val sessionCache = mutableMapOf<String, List<ArmEntry>>()
    /** Until when ARM is not asked, after it refused (429). Answers from before and direct numbers go on. */
    private var pausedUntilMs = 0L

    internal var nowMs: () -> Long = { TraktPlatformClock.nowEpochMs() }
    internal var request: suspend (String) -> RawHttpResponse = { url ->
        httpRequestRaw(method = "GET", url = url, headers = mapOf("Accept" to "application/json"), body = "")
    }

    fun isAnimeCandidate(meta: MetaDetails): Boolean {
        val id = meta.id.trim().lowercase()
        if (
            id.startsWith("kitsu:") ||
            id.startsWith("mal:") ||
            id.startsWith("myanimelist:") ||
            id.startsWith("anilist:")
        ) {
            return true
        }
        if (meta.type.trim().equals("anime", ignoreCase = true)) return true
        if (allExternalIds(meta).any { it.isDirectAnimeId }) return true
        return (meta.genres + meta.animationGenres).any { genre ->
            val g = genre.trim()
            g.equals("anime", ignoreCase = true) || g.equals("animation", ignoreCase = true)
        }
    }

    internal fun parseExternalId(meta: MetaDetails): MediaExternalId? =
        parseExternalIds(meta).firstOrNull()

    /**
     * Ordered lookup candidates for ARM. Direct anime ids come first; when a title has both an IMDb id
     * and a TMDB id, IMDb is preferred and TMDB is only tried if IMDb gives nothing.
     */
    internal fun parseExternalIds(meta: MetaDetails): List<MediaExternalId> {
        val all = allExternalIds(meta)
        // Direct anime id is authoritative; do not mix with TMDB fallback.
        return all.filter { it.isDirectAnimeId }.ifEmpty { all }
    }

    private val MediaExternalId.isDirectAnimeId: Boolean
        get() = this is MediaExternalId.Kitsu || this is MediaExternalId.MyAnimeList || this is MediaExternalId.AniList

    /** The one entry a title's own AniList and MyAnimeList numbers stand for without any lookup. */
    private fun directEntry(known: KnownIds): ArmEntry? =
        ArmEntry(anilist = known.anilist, myanimelist = known.mal).takeIf { it.anilist != null || it.myanimelist != null }

    /** What the title's own AniList or MyAnimeList number gives without asking anybody. */
    internal fun directIds(meta: MetaDetails): ResolvedAnimeIds =
        ResolvedAnimeIds(listOfNotNull(directEntry(knownIds(meta))))

    internal fun knownIds(meta: MetaDetails): KnownIds {
        val all = allExternalIds(meta)
        return KnownIds(
            imdb = all.firstNotNullOfOrNull { (it as? MediaExternalId.Imdb)?.id },
            tmdb = all.firstNotNullOfOrNull { (it as? MediaExternalId.Tmdb)?.id },
            kitsu = all.firstNotNullOfOrNull { (it as? MediaExternalId.Kitsu)?.id },
            mal = all.firstNotNullOfOrNull { (it as? MediaExternalId.MyAnimeList)?.id },
            anilist = all.firstNotNullOfOrNull { (it as? MediaExternalId.AniList)?.id },
        )
    }

    /** What the title's id says comes first, then the numbers a media server gave with it. */
    private fun allExternalIds(meta: MetaDetails): List<MediaExternalId> {
        val candidates = mutableListOf<MediaExternalId>()
        // A media server's own id names nothing outside it, whatever it looks like.
        val id = meta.id.trim().takeUnless { ServerItemRef.isServerId(it) }.orEmpty()
        var tmdbCandidate: MediaExternalId.Tmdb? = null
        var imdbCandidate: MediaExternalId.Imdb? = null

        if (id.isNotEmpty()) {
            val parts = id.split(":")
            if (parts.size >= 2) {
                val prefix = parts[0].trim().lowercase()
                val rawValue = parts[1].trim()
                when (prefix) {
                    "kitsu" -> rawValue.toIntOrNull()?.let { candidates += MediaExternalId.Kitsu(it) }
                    "mal", "myanimelist" -> rawValue.toIntOrNull()?.let { candidates += MediaExternalId.MyAnimeList(it) }
                    "anilist" -> rawValue.toIntOrNull()?.let { candidates += MediaExternalId.AniList(it) }
                    "tmdb" -> rawValue.toIntOrNull()?.let { tmdbCandidate = MediaExternalId.Tmdb(it) }
                }
            }
            if (id.startsWith("tt") && id.length >= 7) {
                imdbCandidate = MediaExternalId.Imdb(id.substringBefore(":"))
            } else {
                // A number alone names no service, so it is nobody's: any guess can bring another title's reviews.
                for (part in parts) {
                    val trimmed = part.trim()
                    if (trimmed.startsWith("tt") && trimmed.length >= 7) {
                        imdbCandidate = MediaExternalId.Imdb(trimmed)
                        break
                    }
                }
            }
        }

        val given = meta.externalIds
        if (imdbCandidate == null) {
            imdbCandidate = listOfNotNull(meta.imdbId, given?.imdb).map(String::trim)
                .firstOrNull { it.startsWith("tt") && it.length >= 7 }
                ?.let { MediaExternalId.Imdb(it) }
        }
        if (tmdbCandidate == null) tmdbCandidate = given?.tmdb.toIdNumber()?.let { MediaExternalId.Tmdb(it) }
        // Kitsu is last, as it always needs the lookup.
        candidates += listOfNotNull(
            given?.anilist.toIdNumber()?.let { MediaExternalId.AniList(it) },
            given?.mal.toIdNumber()?.let { MediaExternalId.MyAnimeList(it) },
            given?.kitsu.toIdNumber()?.let { MediaExternalId.Kitsu(it) },
        ).filter { number -> candidates.none { it::class == number::class } }

        imdbCandidate?.let { candidates += it }
        tmdbCandidate?.let { candidates += it }
        return candidates
    }

    private fun Long?.toIdNumber(): Int? = this?.takeIf { it in 1..Int.MAX_VALUE }?.toInt()

    internal fun selectArmEntries(
        entries: List<ArmEntry>,
        isMovie: Boolean,
        externalId: MediaExternalId,
        known: KnownIds = KnownIds(),
    ): List<ArmEntry> {
        // A direct number is the title's own. Add-ons and ARM often disagree on the IMDb and TMDB numbers of films,
        // OVAs and later seasons, so those count only when they are what was looked up.
        val compared = if (externalId.isDirectAnimeId) known.copy(imdb = null, tmdb = null) else known
        val valid = entries.filter {
            (it.anilist != null || it.myanimelist != null) && !compared.contradicts(it, isMovie)
        }
        if (valid.isEmpty()) return emptyList()

        // Direct Kitsu/MAL/AniList id names one exact entry: never drop it by film/series filter.
        if (externalId.isDirectAnimeId) {
            // The answer may leave out a number the title has itself, also the one that was asked for; it still counts.
            val anilist = (externalId as? MediaExternalId.AniList)?.id ?: known.anilist
            val mal = (externalId as? MediaExternalId.MyAnimeList)?.id ?: known.mal
            return deduplicateEntries(
                valid.map { it.copy(anilist = it.anilist ?: anilist, myanimelist = it.myanimelist ?: mal) },
            )
        }

        val filtered = when (externalId) {
            is MediaExternalId.Tmdb -> {
                if (isMovie) {
                    // TMDB season links (including season 0) belong to TV shows, never TMDB films.
                    valid.filter { entry ->
                        entry.media.equals("MOVIE", ignoreCase = true) && entry.tmdbSeason == null
                    }
                } else {
                    val seriesOnly = valid.filter { entry ->
                        entry.tmdbSeason != null && !entry.media.equals("MOVIE", ignoreCase = true)
                    }
                    preferNonSpecial(seriesOnly)
                }
            }
            is MediaExternalId.Imdb -> {
                val imdbMatched = valid.filter { entry ->
                    entry.imdb.isNullOrBlank() || entry.imdb.equals(externalId.id, ignoreCase = true)
                }
                if (isMovie) {
                    imdbMatched.filter { entry ->
                        entry.media.equals("MOVIE", ignoreCase = true) || entry.media.isNullOrBlank()
                    }
                } else {
                    val nonMovie = imdbMatched.filter { !it.media.equals("MOVIE", ignoreCase = true) }
                    preferNonSpecial(nonMovie)
                }
            }
            else -> valid
        }

        val sorted = filtered.sortedWith(compareBy(nullsLast()) { it.tmdbSeason })
        return deduplicateEntries(sorted)
    }

    private fun preferNonSpecial(entries: List<ArmEntry>): List<ArmEntry> {
        val regular = entries.filter { entry ->
            val media = entry.media?.trim()?.uppercase()
            media.isNullOrEmpty() || (media != "SPECIAL" && media != "MUSIC")
        }
        return if (regular.isNotEmpty()) regular else entries
    }

    private fun deduplicateEntries(entries: List<ArmEntry>): List<ArmEntry> {
        val seen = mutableSetOf<Pair<Int?, Int?>>()
        return entries.filter { entry -> seen.add(entry.anilist to entry.myanimelist) }
    }

    internal suspend fun resolve(
        meta: MetaDetails,
        fetcher: suspend (String) -> String? = ::defaultArmFetch,
    ): ResolvedAnimeIds {
        val isMovie = meta.type.trim().equals("movie", ignoreCase = true)
        val known = knownIds(meta)

        var lastError: Throwable? = null
        for (externalId in parseExternalIds(meta)) {
            val entries = try {
                lookUp(externalId, fetcher)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.w(e) { "ARM lookup failed for ${externalId.cacheKey}" }
                lastError = e
                emptyList()
            }
            // A direct AniList/MAL id is used without ARM too. When IMDb gives nothing, TMDB is next.
            val selected = selectArmEntries(entries, isMovie, externalId, known)
                .ifEmpty { listOfNotNull(directEntry(known).takeIf { externalId.isDirectAnimeId }) }
            if (selected.isNotEmpty()) return ResolvedAnimeIds(selected, lookupError = lastError)
        }

        if (lastError != null) throw lastError
        return ResolvedAnimeIds(emptyList())
    }

    internal suspend fun clearCache() {
        cacheMutex.withLock {
            sessionCache.clear()
            pausedUntilMs = 0L
        }
    }

    private suspend fun lookUp(externalId: MediaExternalId, fetcher: suspend (String) -> String?): List<ArmEntry> {
        cacheMutex.withLock { sessionCache[externalId.cacheKey] }?.let { return it }
        val url = when (externalId) {
            is MediaExternalId.Kitsu -> "https://arm.haglund.dev/api/v2/ids?source=kitsu&id=${externalId.id}"
            is MediaExternalId.MyAnimeList -> "https://arm.haglund.dev/api/v2/ids?source=myanimelist&id=${externalId.id}"
            is MediaExternalId.AniList -> "https://arm.haglund.dev/api/v2/ids?source=anilist&id=${externalId.id}"
            is MediaExternalId.Imdb -> "https://arm.haglund.dev/api/v2/imdb?id=${externalId.id}"
            is MediaExternalId.Tmdb -> "https://arm.haglund.dev/api/v2/themoviedb?id=${externalId.id}"
        }
        checkPause()
        val body = try {
            fetcher(url)
        } catch (e: RateLimitedException) {
            val pauseMs = e.retryAfterSeconds?.times(1000L) ?: DEFAULT_RATE_LIMIT_COOLDOWN_MS
            cacheMutex.withLock { pausedUntilMs = maxOf(pausedUntilMs, nowMs() + pauseMs) }
            throw e
        }
        val entries = if (body.isNullOrBlank()) emptyList() else parseArmBody(body, externalId.isDirectAnimeId)
        // Only real answers (200 or 404/empty) are kept, never failures.
        cacheMutex.withLock { sessionCache[externalId.cacheKey] = entries }
        return entries
    }

    private suspend fun checkPause() {
        val remainingMs = cacheMutex.withLock { pausedUntilMs } - nowMs()
        if (remainingMs <= 0L) return
        val seconds = (remainingMs + 999L) / 1000L
        throw RateLimitedException("ARM rate limit active (${seconds}s remaining)", retryAfterSeconds = seconds)
    }

    internal fun parseArmBody(body: String, isSingleObject: Boolean): List<ArmEntry> {
        val trimmed = body.trim()
        if (trimmed.isEmpty() || trimmed == "null" || trimmed == "[]") return emptyList()
        return if (isSingleObject && trimmed.startsWith("{")) {
            listOf(armJson.decodeFromString<ArmEntry>(trimmed))
        } else if (trimmed.startsWith("[")) {
            armJson.decodeFromString<List<ArmEntry>>(trimmed)
        } else if (trimmed.startsWith("{")) {
            listOf(armJson.decodeFromString<ArmEntry>(trimmed))
        } else {
            emptyList()
        }
    }

    private suspend fun defaultArmFetch(url: String): String? {
        val response = request(url)
        if (response.status == 404) return null
        if (response.status == 429) {
            throw RateLimitedException("ARM rate limit exceeded", parseRetryAfterSeconds(response.headers))
        }
        if (response.status !in 200..299) {
            throw IllegalStateException("ARM request failed with HTTP ${response.status}")
        }
        return response.body
    }
}
