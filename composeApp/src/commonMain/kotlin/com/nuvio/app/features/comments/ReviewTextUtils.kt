package com.nuvio.app.features.comments

/** Long reviews make large answers: well above the 1 MiB httpRequestRaw reads by default. */
internal const val REVIEWS_MAX_RESPONSE_BYTES = 4 * 1024 * 1024

/** What httpRequestRaw puts at the end of a body it cut at its limit. */
internal const val CUT_BODY_MARK = "\n...[truncated]"

internal val REAL_HTML_TAG_REGEX = Regex("</?[a-zA-Z][^>]*>")
private val NUMERIC_ENTITY_REGEX = Regex("&#(\\d+);")
private val HEX_ENTITY_REGEX = Regex("(?i)&#x([0-9a-f]+);")
private val LETTER_REGEX = Regex("\\p{L}")

private val NAMED_ENTITIES = mapOf(
    "&nbsp;" to " ",
    "&lt;" to "<",
    "&gt;" to ">",
    "&quot;" to "\"",
    "&apos;" to "'",
    "&rsquo;" to "’",
    "&lsquo;" to "‘",
    "&rdquo;" to "”",
    "&ldquo;" to "“",
    "&mdash;" to "—",
    "&ndash;" to "–",
    "&hellip;" to "...",
    "&bull;" to "•",
    "&middot;" to "·",
    "&copy;" to "©",
    "&reg;" to "®",
    "&trade;" to "™",
    "&laquo;" to "«",
    "&raquo;" to "»",
    "&iexcl;" to "¡",
    "&iquest;" to "¿",
    "&eacute;" to "é",
    "&Eacute;" to "É",
    "&egrave;" to "è",
    "&ecirc;" to "ê",
    "&aacute;" to "á",
    "&agrave;" to "à",
    "&acirc;" to "â",
    "&atilde;" to "ã",
    "&auml;" to "ä",
    "&iacute;" to "í",
    "&oacute;" to "ó",
    "&ocirc;" to "ô",
    "&otilde;" to "õ",
    "&ouml;" to "ö",
    "&uacute;" to "ú",
    "&uuml;" to "ü",
    "&ntilde;" to "ñ",
    "&ccedil;" to "ç",
    "&szlig;" to "ß",
    "&times;" to "×",
    "&divide;" to "÷",
    "&hearts;" to "♥",
)

internal fun decodeHtmlEntities(input: String): String {
    if ('&' !in input) return input
    var current = input
    repeat(2) {
        val decoded = decodeHtmlEntitiesOnce(current)
        if (decoded == current || '&' !in decoded) return decoded
        current = decoded
    }
    return current
}

private fun decodeHtmlEntitiesOnce(input: String): String {
    var result = input
    for ((entity, replacement) in NAMED_ENTITIES) {
        if (entity in result) {
            result = result.replace(entity, replacement)
        }
    }
    result = NUMERIC_ENTITY_REGEX.replace(result) { match ->
        match.groupValues[1].toIntOrNull()?.let(::codePointToUtf16) ?: match.value
    }
    result = HEX_ENTITY_REGEX.replace(result) { match ->
        match.groupValues[1].toIntOrNull(16)?.let(::codePointToUtf16) ?: match.value
    }
    if ("&amp;" in result) {
        result = result.replace("&amp;", "&")
    }
    return result
}

private fun codePointToUtf16(codePoint: Int): String? = when {
    codePoint in 0x20..0xFFFF && codePoint !in 0xD800..0xDFFF -> codePoint.toChar().toString()
    codePoint in 0x10000..0x10FFFF -> {
        val offset = codePoint - 0x10000
        val high = (0xD800 + (offset ushr 10)).toChar()
        val low = (0xDC00 + (offset and 0x3FF)).toChar()
        charArrayOf(high, low).concatToString()
    }
    else -> null
}

private val LANG_WORDS: Map<String, Set<String>> = mapOf(
    "en" to setOf(
        "the", "and", "that", "this", "with", "for", "are", "was", "were", "have",
        "has", "not", "but", "from", "they", "their", "about", "would", "which",
        "there", "been", "very", "just", "more", "some", "into", "really", "because",
        "story", "characters", "watch", "watching", "episode", "episodes", "though",
        "however", "while", "through", "still", "what", "when", "where", "your",
    ),
    "es" to setOf(
        "los", "las", "una", "por", "para", "como", "pero", "más", "muy", "esta",
        "este", "esto", "todo", "todos", "también", "tambien", "porque", "cuando",
        "donde", "tiene", "son", "fue", "sin", "sobre", "entre", "hasta", "desde",
        "mejor", "historia", "personajes", "capítulos", "capitulos", "aunque", "algo",
        "puede", "hace", "muy", "del", "sus", "nos", "ellos", "ella",
    ),
    "pt" to setOf(
        "não", "nao", "uma", "para", "com", "mais", "como", "mas", "muito", "isso",
        "este", "esta", "tudo", "também", "tambem", "porque", "quando", "onde",
        "tem", "são", "sao", "foi", "sem", "sobre", "entre", "até", "ate", "melhor",
        "história", "historia", "personagens", "episódios", "episodios", "você",
        "voce", "ainda", "apenas", "pelo", "pela", "nos", "eles", "elas", "mesmo",
    ),
    "fr" to setOf(
        "les", "des", "une", "qui", "dans", "pour", "pas", "sur", "plus", "avec",
        "tout", "mais", "comme", "sont", "cette", "bien", "très", "tres", "aussi",
        "même", "meme", "être", "etre", "fait", "sans", "entre", "histoire",
        "personnages", "épisodes", "episodes", "vraiment", "beaucoup", "donc",
        "nous", "vous", "elle", "elles", "mais", "est", "une", "aux", "ces",
    ),
    "de" to setOf(
        "der", "die", "das", "und", "ist", "nicht", "ein", "eine", "mit", "sich",
        "auf", "für", "fur", "sind", "auch", "aber", "noch", "nach", "wird", "bei",
        "einer", "oder", "wenn", "sehr", "mehr", "kann", "hier", "doch", "immer",
        "schon", "wirklich", "geschichte", "charaktere", "folgen", "einem", "einen",
        "über", "uber", "durch", "seine", "ihre",
    ),
    "it" to setOf(
        "che", "non", "una", "per", "con", "sono", "come", "più", "piu", "anche",
        "tutto", "tutti", "questo", "questa", "molto", "però", "pero", "essere",
        "stato", "dalla", "della", "degli", "delle", "nella", "senza", "storia",
        "personaggi", "episodi", "davvero", "quindi", "sempre", "questi", "queste",
        "solo", "molti", "molte", "bene", "cose",
    ),
)

/**
 * Lightweight word-based language guess among en, es, pt, fr, de, it.
 * Requires a clear lead over the runner-up; returns null when uncertain so excluded languages are not mis-translated.
 */
internal fun guessReviewLanguage(text: String): String? {
    if (text.isBlank()) return null
    val tokens = letterRuns(text.lowercase())
    if (tokens.size < 6) return null

    val scores = LANG_WORDS.mapValues { (_, vocab) ->
        tokens.count { it in vocab }
    }
    val ranked = scores.entries.sortedByDescending { it.value }
    val best = ranked[0]
    val second = ranked[1]

    if (best.value < 4) return null
    if (best.value * 2 < second.value * 3) return null
    return best.key
}

/**
 * The words of a text, as the regex \p{L}+ finds them. Not with Regex.findAll: on Android that makes a matcher for every word,
 * each with a native copy of the whole text that only the garbage collector frees.
 */
private fun letterRuns(text: String): List<String> {
    val runs = mutableListOf<String>()
    var start = -1
    var index = 0
    while (index < text.length) {
        val isPair = text[index].isHighSurrogate() && text.getOrNull(index + 1)?.isLowSurrogate() == true
        val end = if (isPair) index + 2 else index + 1
        // Kotlin tells no category for characters that take two places (𝓐); those are rare enough for a regex.
        val isLetter = if (isPair) LETTER_REGEX.matches(text.substring(index, end)) else text[index].isLetter()
        if (isLetter && start < 0) start = index
        if (!isLetter && start >= 0) {
            runs += text.substring(start, index)
            start = -1
        }
        index = end
    }
    if (start >= 0) runs += text.substring(start)
    return runs
}

/** Pure commonMain conversion from Unix epoch seconds to YYYY-MM-DD (UTC). */
internal fun epochSecondsToIsoDate(epochSeconds: Long): String {
    val z = floorDiv(epochSeconds, 86_400L) + 719_468L
    val era = (if (z >= 0) z else z - 146_096L) / 146_097L
    val doe = (z - era * 146_097L).toInt()
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val y = yoe + era * 400L
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = doy - (153 * mp + 2) / 5 + 1
    val m = mp + if (mp < 10) 3 else -9
    val year = y + if (m <= 2) 1 else 0
    return "${year.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
}

private fun floorDiv(a: Long, b: Long): Long {
    var q = a / b
    if ((a xor b) < 0 && q * b != a) q--
    return q
}
