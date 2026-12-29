package com.nuvio.app.features.comments

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// The numbers come from Fribb/anime-lists, https://github.com/Fribb/anime-lists
internal const val ANIME_LIST_URL = "https://raw.githubusercontent.com/Fribb/anime-lists/master/anime-list-mini.json"

internal enum class AnimeKind { TV, MOVIE, OVA, ONA, SPECIAL }

/** One season, film or special, with its numbers at each service. */
internal data class AnimeEntry(
    val anilist: Int? = null,
    val myanimelist: Int? = null,
    val kitsu: Int? = null,
    val kind: AnimeKind? = null,
    val tvdbSeason: Int? = null,
    val tmdbSeason: Int? = null,
    /** TMDB counts series and films separately: the same number means two titles. */
    val tmdbSeries: List<Int> = emptyList(),
    val tmdbFilms: List<Int> = emptyList(),
    val imdb: List<String> = emptyList(),
) {
    /** TVDB's seasons first: TMDB often has several seasons as one. Null when neither names one; 0 is no season. */
    val season: Int? get() = tvdbSeason?.takeIf { it > 0 } ?: tmdbSeason?.takeIf { it > 0 }
}

/** "tt0213338" as 213338, or null when it is no IMDb number. */
internal fun imdbNumber(id: String): Int? =
    id.trim().takeIf { it.startsWith("tt", ignoreCase = true) }?.drop(2)
        ?.takeIf { digits -> digits.isNotEmpty() && digits.all { it in '0'..'9' } }
        ?.toIntOrNull()?.takeIf { it > 0 }

private fun imdbId(number: Int): String = "tt" + number.toString().padStart(7, '0')

/**
 * The list in the form it is kept in, on the device and in memory: one array of bytes that is read from start to end
 * for a question. That takes a few milliseconds and spares weak devices some hundred thousand objects.
 */
internal class AnimeList private constructor(private val bytes: ByteArray, val size: Int) {
    val byteCount: Int get() = bytes.size

    fun toByteArray(): ByteArray = bytes

    /** Every entry with this number. */
    fun find(id: MediaExternalId): List<AnimeEntry> {
        val wanted = when (id) {
            is MediaExternalId.AniList -> id.id
            is MediaExternalId.MyAnimeList -> id.id
            is MediaExternalId.Kitsu -> id.id
            is MediaExternalId.Tmdb -> id.id
            is MediaExternalId.Imdb -> imdbNumber(id.id)
        }
        // 0 stands for "none" in the array.
        if (wanted == null || wanted <= 0) return emptyList()
        val found = mutableListOf<AnimeEntry>()
        val reader = Reader(HEADER.size)
        reader.next() // The number of entries.
        repeat(size) {
            val start = reader.at
            val anilist = reader.next()
            val myanimelist = reader.next()
            val kitsu = reader.next()
            var hit = when (id) {
                is MediaExternalId.AniList -> anilist == wanted
                is MediaExternalId.MyAnimeList -> myanimelist == wanted
                is MediaExternalId.Kitsu -> kitsu == wanted
                else -> false
            }
            repeat(3) { reader.next() } // Kind and seasons.
            if (reader.nextHas(wanted) && id is MediaExternalId.Tmdb) hit = true
            if (reader.nextHas(wanted) && id is MediaExternalId.Tmdb) hit = true
            if (reader.nextHas(wanted) && id is MediaExternalId.Imdb) hit = true
            if (hit) found += Reader(start).entry()
        }
        return found
    }

    private inner class Reader(var at: Int) {
        fun next(): Int {
            var value = 0
            var shift = 0
            while (true) {
                val byte = bytes[at++].toInt()
                value = value or ((byte and 0x7F) shl shift)
                if (byte >= 0) return value
                shift += 7
            }
        }

        /** Reads one group of numbers; true when [wanted] is one of them. */
        fun nextHas(wanted: Int): Boolean {
            var has = false
            repeat(next()) { if (next() == wanted) has = true }
            return has
        }

        private fun number(): Int? = next().takeIf { it > 0 }
        private fun numbers(): List<Int> = List(next()) { next() }

        fun entry() = AnimeEntry(
            anilist = number(),
            myanimelist = number(),
            kitsu = number(),
            kind = number()?.let { AnimeKind.entries[it - 1] },
            tvdbSeason = number()?.minus(1),
            tmdbSeason = number()?.minus(1),
            tmdbSeries = numbers(),
            tmdbFilms = numbers(),
            imdb = numbers().map(::imdbId),
        )
    }

    /** Puts a list together, one entry after the other. */
    class Builder {
        private var body = ByteArray(64 * 1024)
        private var length = 0
        var size = 0
            private set
        /** Entries that an IMDb or TMDB number leads to. */
        var linked = 0
            private set

        /** Only what can lead to reviews is kept: a number at a review service, and another one to find it by. */
        fun add(entry: AnimeEntry) {
            if (entry.anilist == null && entry.myanimelist == null) return
            val isLinked = entry.imdb.isNotEmpty() || entry.tmdbSeries.isNotEmpty() || entry.tmdbFilms.isNotEmpty()
            if (!isLinked && listOfNotNull(entry.anilist, entry.myanimelist, entry.kitsu).size < 2) return
            write(entry.anilist ?: 0)
            write(entry.myanimelist ?: 0)
            write(entry.kitsu ?: 0)
            write(entry.kind?.let { it.ordinal + 1 } ?: 0)
            write(entry.tvdbSeason?.plus(1) ?: 0)
            write(entry.tmdbSeason?.plus(1) ?: 0)
            write(entry.tmdbSeries)
            write(entry.tmdbFilms)
            write(entry.imdb.mapNotNull(::imdbNumber))
            size++
            if (isLinked) linked++
        }

        private fun write(numbers: List<Int>) {
            write(numbers.size)
            numbers.forEach(::write)
        }

        private fun write(number: Int) {
            if (length + MAX_NUMBER_BYTES > body.size) body = body.copyOf(body.size * 2)
            length = body.putNumber(length, number)
        }

        fun build(): AnimeList {
            val count = ByteArray(MAX_NUMBER_BYTES)
            val countLength = count.putNumber(0, size)
            val end = HEADER.size + countLength + length
            val bytes = ByteArray(end + CHECKSUM_BYTES)
            HEADER.copyInto(bytes)
            count.copyInto(bytes, HEADER.size, 0, countLength)
            body.copyInto(bytes, HEADER.size + countLength, 0, length)
            val sum = checksum(bytes, end)
            repeat(CHECKSUM_BYTES) { bytes[end + it] = (sum ushr (8 * it)).toByte() }
            return AnimeList(bytes, size)
        }
    }

    companion object {
        // The last byte is the version of the form: a copy in another form counts as none.
        private val HEADER = byteArrayOf('N'.code.toByte(), 'A'.code.toByte(), 'L'.code.toByte(), 1)
        private const val CHECKSUM_BYTES = 4
        private const val MAX_NUMBER_BYTES = 5

        /** The list from a kept copy, or null when it is cut off, damaged or in another form. */
        fun fromByteArray(bytes: ByteArray): AnimeList? {
            val end = bytes.size - CHECKSUM_BYTES
            if (end <= HEADER.size || HEADER.indices.any { bytes[it] != HEADER[it] }) return null
            val sum = checksum(bytes, end)
            if ((0 until CHECKSUM_BYTES).any { bytes[end + it] != (sum ushr (8 * it)).toByte() }) return null
            var size = 0
            var shift = 0
            var at = HEADER.size
            do {
                val byte = bytes[at++].toInt()
                size = size or ((byte and 0x7F) shl shift)
                shift += 7
            } while (byte < 0)
            return AnimeList(bytes, size)
        }

        /** Writes seven bits at a time, the lowest first; every byte but the last has its highest bit set. */
        private fun ByteArray.putNumber(start: Int, number: Int): Int {
            var at = start
            var rest = number
            while (rest ushr 7 != 0) {
                this[at++] = (rest or 0x80).toByte()
                rest = rest ushr 7
            }
            this[at++] = rest.toByte()
            return at
        }

        // CRC-32.
        private val crcTable = IntArray(256) { index ->
            var value = index
            repeat(8) { value = if (value and 1 != 0) (value ushr 1) xor 0xEDB88320.toInt() else value ushr 1 }
            value
        }

        private fun checksum(bytes: ByteArray, end: Int): Int {
            var sum = -1
            for (at in 0 until end) sum = crcTable[(sum xor bytes[at].toInt()) and 0xFF] xor (sum ushr 8)
            return sum.inv()
        }
    }
}

/**
 * Reads the list as it is published while it comes in, one entry at a time. An entry that makes no sense is left out;
 * a list that is no list, or ends too early, is refused by [finish].
 */
internal class AnimeListParser {
    private val builder = AnimeList.Builder()
    private var entry = ByteArray(4 * 1024)
    private var entryLength = 0
    private var depth = 0
    private var inText = false
    private var isEscaped = false
    private var hasStarted = false
    private var hasEnded = false

    fun feed(chunk: ByteArray, length: Int) {
        var entryStart = 0
        for (at in 0 until length) {
            val char = chunk[at].toInt()
            if (depth == 0) {
                when {
                    char == OPEN_LIST && !hasStarted -> hasStarted = true
                    char == CLOSE_LIST && hasStarted -> hasEnded = true
                    char == OPEN_OBJECT -> {
                        if (!hasStarted || hasEnded) throw IllegalStateException("The anime list has an unknown form")
                        depth = 1
                        entryStart = at
                    }
                }
                continue
            }
            when {
                isEscaped -> isEscaped = false
                inText -> if (char == BACKSLASH) isEscaped = true else if (char == QUOTE) inText = false
                char == QUOTE -> inText = true
                char == OPEN_OBJECT || char == OPEN_LIST -> depth++
                char == CLOSE_OBJECT || char == CLOSE_LIST -> {
                    depth--
                    if (depth == 0) {
                        append(chunk, entryStart, at + 1)
                        readEntry()
                    }
                }
            }
        }
        if (depth > 0) append(chunk, entryStart, length)
    }

    fun finish(minEntries: Int, minLinked: Int): AnimeList {
        if (!hasEnded || depth > 0) throw IllegalStateException("The anime list is cut off")
        if (builder.size < minEntries || builder.linked < minLinked) {
            throw IllegalStateException("The anime list has only ${builder.size} entries, ${builder.linked} with IMDb or TMDB")
        }
        return builder.build()
    }

    private fun append(chunk: ByteArray, from: Int, to: Int) {
        val length = entryLength + to - from
        if (length > MAX_ENTRY_BYTES) throw IllegalStateException("The anime list has an unknown form")
        if (length > entry.size) entry = entry.copyOf(maxOf(length, entry.size * 2))
        chunk.copyInto(entry, entryLength, from, to)
        entryLength = length
    }

    private fun readEntry() {
        val text = entry.decodeToString(0, entryLength)
        entryLength = 0
        val published = try {
            json.decodeFromString<PublishedEntry>(text)
        } catch (_: IllegalArgumentException) {
            return
        }
        builder.add(published.toEntry())
    }

    /** Only the fields that are used, and each in any form: a number, a text, a list of them or nothing. */
    @Serializable
    private class PublishedEntry(
        val type: JsonElement? = null,
        @SerialName("anilist_id") val anilist: JsonElement? = null,
        @SerialName("mal_id") val myanimelist: JsonElement? = null,
        @SerialName("kitsu_id") val kitsu: JsonElement? = null,
        @SerialName("imdb_id") val imdb: JsonElement? = null,
        @SerialName("themoviedb_id") val tmdb: JsonElement? = null,
        val season: JsonElement? = null,
    ) {
        fun toEntry(): AnimeEntry {
            // A TMDB number that does not say whether it is a series or a film is of no use.
            val tmdbKinds = tmdb as? JsonObject
            val seasons = season as? JsonObject
            return AnimeEntry(
                anilist = anilist.numbers().firstOrNull(),
                myanimelist = myanimelist.numbers().firstOrNull(),
                kitsu = kitsu.numbers().firstOrNull(),
                kind = type.texts().firstOrNull()?.let { name -> AnimeKind.entries.find { it.name.equals(name, ignoreCase = true) } },
                tvdbSeason = seasons?.get("tvdb").season(),
                tmdbSeason = seasons?.get("tmdb").season(),
                tmdbSeries = tmdbKinds?.get("tv").numbers(),
                tmdbFilms = tmdbKinds?.get("movie").numbers(),
                imdb = imdb.texts().filter { imdbNumber(it) != null },
            )
        }

        private fun JsonElement?.texts(): List<String> = when (this) {
            is JsonPrimitive -> listOfNotNull(contentOrNull?.trim())
            is JsonArray -> flatMap { it.texts() }
            else -> emptyList()
        }

        private fun JsonElement?.numbers(): List<Int> = texts().mapNotNull { it.toIntOrNull() }.filter { it > 0 }

        private fun JsonElement?.season(): Int? = texts().firstOrNull()?.toIntOrNull()?.takeIf { it in 0..MAX_SEASON }
    }

    private companion object {
        const val OPEN_LIST = '['.code
        const val CLOSE_LIST = ']'.code
        const val OPEN_OBJECT = '{'.code
        const val CLOSE_OBJECT = '}'.code
        const val QUOTE = '"'.code
        const val BACKSLASH = '\\'.code
        const val MAX_ENTRY_BYTES = 256 * 1024
        const val MAX_SEASON = 10_000
        val json = Json { ignoreUnknownKeys = true }
    }
}
