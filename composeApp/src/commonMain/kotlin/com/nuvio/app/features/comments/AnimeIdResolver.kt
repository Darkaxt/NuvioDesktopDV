package com.nuvio.app.features.comments

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.details.MetaDetails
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

internal data class ResolvedAnimeIds(
    val entries: List<ArmEntry>,
) {
    val anilistIds: List<Int> get() = entries.mapNotNull { it.anilist }.distinct()
    val malIds: List<Int> get() = entries.mapNotNull { it.myanimelist }.distinct()
    val isMultiSeason: Boolean get() = entries.size > 1
    val isEmpty: Boolean get() = anilistIds.isEmpty() && malIds.isEmpty()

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
    private val sessionCache = mutableMapOf<String, ResolvedAnimeIds>()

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
        return meta.genres.any { genre ->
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
        val candidates = mutableListOf<MediaExternalId>()
        val id = meta.id.trim()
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
            } else if (parts.size == 1 && id.all { it.isDigit() }) {
                id.toIntOrNull()?.let { tmdbCandidate = MediaExternalId.Tmdb(it) }
            } else {
                for (part in parts) {
                    val trimmed = part.trim()
                    if (trimmed.startsWith("tt") && trimmed.length >= 7) {
                        imdbCandidate = MediaExternalId.Imdb(trimmed)
                        break
                    }
                }
            }
        }

        if (imdbCandidate == null) {
            val imdb = meta.imdbId?.trim()
            if (!imdb.isNullOrBlank() && imdb.startsWith("tt") && imdb.length >= 7) {
                imdbCandidate = MediaExternalId.Imdb(imdb)
            }
        }

        if (candidates.isNotEmpty()) {
            // Direct anime id is authoritative; do not mix with TMDB fallback.
            return candidates
        }
        imdbCandidate?.let { candidates += it }
        tmdbCandidate?.let { candidates += it }
        return candidates
    }

    internal fun selectArmEntries(
        entries: List<ArmEntry>,
        isMovie: Boolean,
        externalId: MediaExternalId,
    ): List<ArmEntry> {
        val valid = entries.filter { it.anilist != null || it.myanimelist != null }
        if (valid.isEmpty()) return emptyList()

        // Direct Kitsu/MAL/AniList id names one exact entry: never drop it by film/series filter.
        if (
            externalId is MediaExternalId.Kitsu ||
            externalId is MediaExternalId.MyAnimeList ||
            externalId is MediaExternalId.AniList
        ) {
            return deduplicateEntries(valid)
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
        val candidates = parseExternalIds(meta)
        if (candidates.isEmpty()) return ResolvedAnimeIds(emptyList())
        val isMovie = meta.type.trim().equals("movie", ignoreCase = true)

        var lastError: Throwable? = null
        for (externalId in candidates) {
            val cacheKey = "${externalId.cacheKey}|${if (isMovie) "movie" else "series"}"
            cacheMutex.withLock {
                sessionCache[cacheKey]?.let { cached ->
                    if (!cached.isEmpty || candidates.size == 1) return cached
                    // Cached empty for IMDb: try next candidate (e.g. TMDB).
                    return@withLock
                }
            }
            val alreadyCachedEmpty = cacheMutex.withLock { sessionCache[cacheKey]?.isEmpty == true }
            if (alreadyCachedEmpty) continue

            val resolved = try {
                val result = fetchAndSelect(externalId, isMovie, fetcher)
                // Only cache real answers (200 or 404/empty), never failures.
                cacheMutex.withLock { sessionCache[cacheKey] = result }
                result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.w(e) { "ARM lookup failed for ${externalId.cacheKey}" }
                lastError = e
                // Direct AniList/MAL id can still be used without ARM, but do NOT cache the failure.
                when (externalId) {
                    is MediaExternalId.AniList -> return ResolvedAnimeIds(listOf(ArmEntry(anilist = externalId.id)))
                    is MediaExternalId.MyAnimeList -> return ResolvedAnimeIds(listOf(ArmEntry(myanimelist = externalId.id)))
                    else -> continue
                }
            }

            if (!resolved.isEmpty) return resolved
        }

        if (lastError != null) throw lastError
        return ResolvedAnimeIds(emptyList())
    }

    internal suspend fun clearCache() {
        cacheMutex.withLock { sessionCache.clear() }
    }

    private suspend fun fetchAndSelect(
        externalId: MediaExternalId,
        isMovie: Boolean,
        fetcher: suspend (String) -> String?,
    ): ResolvedAnimeIds {
        val url = when (externalId) {
            is MediaExternalId.Kitsu -> "https://arm.haglund.dev/api/v2/ids?source=kitsu&id=${externalId.id}"
            is MediaExternalId.MyAnimeList -> "https://arm.haglund.dev/api/v2/ids?source=myanimelist&id=${externalId.id}"
            is MediaExternalId.AniList -> "https://arm.haglund.dev/api/v2/ids?source=anilist&id=${externalId.id}"
            is MediaExternalId.Imdb -> "https://arm.haglund.dev/api/v2/imdb?id=${externalId.id}"
            is MediaExternalId.Tmdb -> "https://arm.haglund.dev/api/v2/themoviedb?id=${externalId.id}"
        }
        val isSingleObject = externalId is MediaExternalId.Kitsu ||
            externalId is MediaExternalId.MyAnimeList ||
            externalId is MediaExternalId.AniList

        val body = fetcher(url)
        val rawEntries = if (!body.isNullOrBlank()) parseArmBody(body, isSingleObject) else emptyList()
        val selected = selectArmEntries(rawEntries, isMovie = isMovie, externalId = externalId)
        if (selected.isNotEmpty()) {
            return ResolvedAnimeIds(selected)
        }
        return when (externalId) {
            is MediaExternalId.AniList -> ResolvedAnimeIds(listOf(ArmEntry(anilist = externalId.id)))
            is MediaExternalId.MyAnimeList -> ResolvedAnimeIds(listOf(ArmEntry(myanimelist = externalId.id)))
            else -> ResolvedAnimeIds(emptyList())
        }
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
        val response = httpRequestRaw(
            method = "GET",
            url = url,
            headers = mapOf("Accept" to "application/json"),
            body = "",
        )
        if (response.status == 404) return null
        if (response.status !in 200..299) {
            throw IllegalStateException("ARM request failed with HTTP ${response.status}")
        }
        return response.body
    }
}
