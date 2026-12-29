package com.nuvio.app.features.comments

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.servers.ServerItemRef

internal sealed interface MediaExternalId {
    data class Kitsu(val id: Int) : MediaExternalId
    data class MyAnimeList(val id: Int) : MediaExternalId
    data class AniList(val id: Int) : MediaExternalId
    data class Imdb(val id: String) : MediaExternalId
    data class Tmdb(val id: Int) : MediaExternalId
}

/** The numbers a title itself is known by; null where it has none. */
internal data class KnownIds(
    val imdb: String? = null,
    val tmdb: Int? = null,
    val kitsu: Int? = null,
    val mal: Int? = null,
    val anilist: Int? = null,
) {
    /**
     * True when [entry] names other numbers than the title. A missing number says nothing, and of several one is enough.
     * TMDB counts films and series separately: a number of the other kind says nothing either.
     */
    fun contradicts(entry: AnimeEntry, isMovie: Boolean): Boolean {
        val entryTmdb = if (isMovie) entry.tmdbFilms else entry.tmdbSeries
        return (imdb != null && entry.imdb.isNotEmpty() && entry.imdb.none { sameImdb(it, imdb) }) ||
            (tmdb != null && entryTmdb.isNotEmpty() && tmdb !in entryTmdb) ||
            differs(kitsu, entry.kitsu) ||
            differs(mal, entry.myanimelist) ||
            differs(anilist, entry.anilist)
    }

    private fun sameImdb(one: String, other: String): Boolean = imdbNumber(one).let { it != null && it == imdbNumber(other) }

    private fun differs(own: Int?, other: Int?): Boolean = own != null && other != null && own != other
}

// AniList gives at most this many seasons in one answer.
private const val ANILIST_SEASONS_PER_BATCH = 25

internal data class ResolvedAnimeIds(
    val entries: List<AnimeEntry>,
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
     * IMDb id from the list that fits the title's kind, for Trakt lookup when the title only has an anime id.
     * An entry with several IMDb ids does not say which one is this title.
     */
    fun traktImdbId(isMovie: Boolean): String? {
        return entries.firstOrNull { entry ->
            entry.imdb.size == 1 && entry.isFilm() == isMovie
        }?.imdb?.single()
    }

    fun fallbackSeasonLabelsByMalId(): Map<Int, String> {
        if (!isMultiSeason) return emptyMap()
        val resolvedEntries = entries
        return buildMap {
            resolvedEntries.forEachIndexed { index, entry ->
                val malId = entry.myanimelist ?: return@forEachIndexed
                // Season 0 is a special: no number is right for it.
                val isSpecial = entry.season == null && (entry.tvdbSeason != null || entry.tmdbSeason != null)
                if (malId !in this && !isSpecial) put(malId, "Season ${entry.season ?: (index + 1)}")
            }
        }
    }
}

/** True for what is shown as a film; the list calls some of them OVA or special and gives their film number at TMDB. */
private fun AnimeEntry.isFilm(): Boolean = kind == AnimeKind.MOVIE || tmdbFilms.isNotEmpty()

object AnimeIdResolver {
    internal var list = AnimeListStore()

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
     * The numbers to look up in the list, in order. Direct anime ids come first; when a title has both an IMDb id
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
    private fun directEntry(known: KnownIds): AnimeEntry? =
        AnimeEntry(anilist = known.anilist, myanimelist = known.mal).takeIf { it.anilist != null || it.myanimelist != null }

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

    internal fun selectEntries(
        entries: List<AnimeEntry>,
        isMovie: Boolean,
        externalId: MediaExternalId,
        known: KnownIds = KnownIds(),
    ): List<AnimeEntry> {
        // A direct number is the title's own. Add-ons and the list often disagree on the IMDb and TMDB numbers of films,
        // OVAs and later seasons, so those count only when they are what was looked up.
        val compared = if (externalId.isDirectAnimeId) known.copy(imdb = null, tmdb = null) else known
        val valid = entries.filter {
            (it.anilist != null || it.myanimelist != null) && !compared.contradicts(it, isMovie)
        }

        // Direct Kitsu/MAL/AniList id names one exact entry: never drop it by film/series filter.
        if (externalId.isDirectAnimeId) {
            // The entry may leave out a number the title has itself; it still counts.
            return deduplicateEntries(
                valid.map { it.copy(anilist = it.anilist ?: known.anilist, myanimelist = it.myanimelist ?: known.mal) },
            )
        }

        val ofKind = when (externalId) {
            // The number itself says which kind it is. Films that TMDB has among a series' specials are not the series.
            is MediaExternalId.Tmdb -> valid.filter {
                if (isMovie) externalId.id in it.tmdbFilms else externalId.id in it.tmdbSeries && it.kind != AnimeKind.MOVIE
            }
            else -> valid.filter {
                when (it.kind) {
                    AnimeKind.MOVIE -> isMovie
                    null -> if (isMovie) it.tmdbSeries.isEmpty() else it.tmdbFilms.isEmpty()
                    else -> !isMovie || it.tmdbFilms.isNotEmpty()
                }
            }
        }
        val sorted = (if (isMovie) ofKind else preferNonSpecial(ofKind)).sortedWith(compareBy(nullsLast()) { it.season })
        return deduplicateEntries(sorted)
    }

    private fun preferNonSpecial(entries: List<AnimeEntry>): List<AnimeEntry> {
        val regular = entries.filter { it.kind != AnimeKind.SPECIAL }
        return regular.ifEmpty { entries }
    }

    private fun deduplicateEntries(entries: List<AnimeEntry>): List<AnimeEntry> {
        val seen = mutableSetOf<Pair<Int?, Int?>>()
        return entries.filter { entry -> seen.add(entry.anilist to entry.myanimelist) }
    }

    /**
     * The title's entries in the list. One with an AniList or MyAnimeList number of its own does not wait for the list:
     * without it that number is given alone, with [ResolvedAnimeIds.lookupError] set.
     */
    internal suspend fun resolve(meta: MetaDetails, isRetry: Boolean = false): ResolvedAnimeIds {
        val wanted = parseExternalIds(meta)
        if (wanted.isEmpty()) return ResolvedAnimeIds(emptyList())
        val isMovie = meta.type.trim().equals("movie", ignoreCase = true)
        val known = knownIds(meta)
        val direct = directEntry(known)

        // When IMDb gives nothing, TMDB is next.
        val found = list.find(waits = direct == null, isRetry = isRetry) { list ->
            wanted.firstNotNullOfOrNull { id -> selectEntries(list.find(id), isMovie, id, known).ifEmpty { null } }.orEmpty()
        }
        return ResolvedAnimeIds(
            entries = found.orEmpty().ifEmpty { listOfNotNull(direct) },
            lookupError = if (found == null) IllegalStateException("The anime list is not there yet") else null,
        )
    }
}
