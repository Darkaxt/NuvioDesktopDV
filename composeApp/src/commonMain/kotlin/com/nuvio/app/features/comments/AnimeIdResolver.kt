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

    internal fun parseExternalId(meta: MetaDetails): MediaExternalId? {
        val id = meta.id.trim()
        if (id.isNotEmpty()) {
            val parts = id.split(":")
            if (parts.size >= 2) {
                val prefix = parts[0].trim().lowercase()
                val rawValue = parts[1].trim()
                when (prefix) {
                    "kitsu" -> rawValue.toIntOrNull()?.let { return MediaExternalId.Kitsu(it) }
                    "mal", "myanimelist" -> rawValue.toIntOrNull()?.let { return MediaExternalId.MyAnimeList(it) }
                    "anilist" -> rawValue.toIntOrNull()?.let { return MediaExternalId.AniList(it) }
                    "tmdb" -> rawValue.toIntOrNull()?.let { return MediaExternalId.Tmdb(it) }
                }
            }
            if (id.startsWith("tt") && id.length >= 7) {
                return MediaExternalId.Imdb(id.substringBefore(":"))
            }
            if (parts.size == 1 && id.all { it.isDigit() }) {
                id.toIntOrNull()?.let { return MediaExternalId.Tmdb(it) }
            }
            for (part in parts) {
                val trimmed = part.trim()
                if (trimmed.startsWith("tt") && trimmed.length >= 7) {
                    return MediaExternalId.Imdb(trimmed)
                }
            }
        }
        val imdb = meta.imdbId?.trim()
        if (!imdb.isNullOrBlank() && imdb.startsWith("tt") && imdb.length >= 7) {
            return MediaExternalId.Imdb(imdb)
        }
        return null
    }

    internal fun selectArmEntries(
        entries: List<ArmEntry>,
        isMovie: Boolean,
        fromDirectAnimeId: Boolean = false,
    ): List<ArmEntry> {
        val valid = entries.filter { it.anilist != null || it.myanimelist != null }
        if (valid.isEmpty()) return emptyList()

        val filtered = if (isMovie) {
            valid.filter { entry ->
                entry.media.equals("MOVIE", ignoreCase = true) ||
                    (fromDirectAnimeId && entry.media.isNullOrBlank())
            }
        } else {
            val nonMovie = valid.filter { !it.media.equals("MOVIE", ignoreCase = true) }
            val regular = nonMovie.filter { entry ->
                val media = entry.media?.trim()?.uppercase()
                media.isNullOrEmpty() || (media != "SPECIAL" && media != "MUSIC")
            }
            if (regular.isNotEmpty()) regular else nonMovie
        }

        val sorted = filtered.sortedWith(compareBy(nullsLast()) { it.tmdbSeason })
        val seen = mutableSetOf<Pair<Int?, Int?>>()
        return sorted.filter { entry -> seen.add(entry.anilist to entry.myanimelist) }
    }

    internal suspend fun resolve(
        meta: MetaDetails,
        fetcher: suspend (String) -> String? = ::defaultArmFetch,
    ): ResolvedAnimeIds {
        val externalId = parseExternalId(meta) ?: return ResolvedAnimeIds(emptyList())
        val isMovie = meta.type.trim().equals("movie", ignoreCase = true)
        val cacheKey = "${externalId.cacheKey}|${if (isMovie) "movie" else "series"}"

        cacheMutex.withLock {
            sessionCache[cacheKey]?.let { return it }
        }

        val resolved = fetchAndSelect(externalId, isMovie, fetcher)
        cacheMutex.withLock {
            sessionCache[cacheKey] = resolved
        }
        return resolved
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

        val body = try {
            fetcher(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "ARM lookup failed for ${externalId.cacheKey}" }
            null
        }

        val rawEntries = if (!body.isNullOrBlank()) {
            parseArmBody(body, isSingleObject)
        } else {
            emptyList()
        }

        if (rawEntries.isNotEmpty()) {
            val selected = selectArmEntries(rawEntries, isMovie = isMovie, fromDirectAnimeId = isSingleObject)
            if (selected.isNotEmpty()) {
                return ResolvedAnimeIds(selected)
            }
        }

        // Fallback when ARM is unreachable or has no record for a direct AniList/MAL id.
        return when (externalId) {
            is MediaExternalId.AniList -> ResolvedAnimeIds(listOf(ArmEntry(anilist = externalId.id)))
            is MediaExternalId.MyAnimeList -> ResolvedAnimeIds(listOf(ArmEntry(myanimelist = externalId.id)))
            else -> ResolvedAnimeIds(emptyList())
        }
    }

    internal fun parseArmBody(body: String, isSingleObject: Boolean): List<ArmEntry> {
        val trimmed = body.trim()
        if (trimmed.isEmpty() || trimmed == "null" || trimmed == "[]") return emptyList()
        return try {
            if (isSingleObject && trimmed.startsWith("{")) {
                listOf(armJson.decodeFromString<ArmEntry>(trimmed))
            } else if (trimmed.startsWith("[")) {
                armJson.decodeFromString<List<ArmEntry>>(trimmed)
            } else if (trimmed.startsWith("{")) {
                listOf(armJson.decodeFromString<ArmEntry>(trimmed))
            } else {
                emptyList()
            }
        } catch (e: Exception) {
            log.w(e) { "Failed to parse ARM response" }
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
