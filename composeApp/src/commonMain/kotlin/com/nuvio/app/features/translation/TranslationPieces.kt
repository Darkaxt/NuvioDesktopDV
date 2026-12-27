package com.nuvio.app.features.translation

internal data class TranslationPiece(val text: String, val translate: Boolean)

/**
 * Lines, emoji, handles, hashtags and addresses are kept as they are and only the text between them is translated:
 * the translator moves an emoji to another place in the sentence and may join lines. In a comment of a language
 * never written in Latin letters ([from]), whole sentences and quoted titles in Latin letters are another language
 * and stay too; a Latin name inside a sentence goes with it.
 */
internal fun translationPieces(text: String, from: String): List<TranslationPiece> {
    val kept = BooleanArray(text.length)
    text.forEachIndexed { index, char ->
        // The same joiner is part of older Malayalam spelling, where it belongs to the word.
        val isJoinedEmoji = char == JOINER && index > 0 && isEmojiPart(text[index - 1])
        kept[index] = char == '\n' || char == '\r' || isEmojiPart(char) || isJoinedEmoji
    }
    references(text).forEach { range -> range.forEach { kept[it] = true } }
    if (CommentLanguage.isNeverLatin(from)) keepLatinPassages(text, kept)

    val pieces = mutableListOf<TranslationPiece>()
    var start = 0
    fun close(end: Int) {
        if (end <= start) return
        val part = text.substring(start, end)
        if (kept[start] || part.none { it.isLetter() }) {
            pieces += TranslationPiece(part, translate = false)
        } else {
            val body = part.trim()
            val lead = part.indexOf(body)
            if (lead > 0) pieces += TranslationPiece(part.substring(0, lead), translate = false)
            pieces += TranslationPiece(body, translate = true)
            if (lead + body.length < part.length) pieces += TranslationPiece(part.substring(lead + body.length), translate = false)
        }
        start = end
    }
    for (index in 1 until text.length) if (kept[index] != kept[index - 1]) close(index)
    close(text.length)
    return pieces
}

/**
 * Where the handles, hashtags and addresses of [text] are. Chinese and Japanese have no spaces and others leave them
 * out as well, so each ends at the first character that cannot belong to it, not at the next space.
 */
internal fun references(text: String): List<IntRange> {
    val found = mutableListOf<IntRange>()
    var index = 0
    while (index < text.length) {
        val end = when {
            ADDRESSES.any { text.startsWith(it, index, ignoreCase = true) } -> addressEnd(text, index)
            (text[index] in HANDLE_SIGNS || text[index] in HASHTAG_SIGNS) && (index == 0 || !isNamePart(text[index - 1])) -> nameEnd(text, index)
            else -> index
        }
        if (end > index + 1) found += index until end
        index = maxOf(end, index + 1)
    }
    return found
}

/** A name also ends where Latin letters meet others: "#Dune" is the hashtag of "#Dune真的很好看". */
private fun nameEnd(text: String, start: Int): Int {
    var end = start + 1
    var latin: Boolean? = null
    while (end < text.length) {
        val char = text[end]
        if (char.isLetter()) {
            val isLatin = CommentLanguage.isLatin(char)
            if (latin != null && latin != isLatin) break
            latin = isLatin
        } else if (!isNamePart(char)) {
            val isInsideHandle = text[start] in HANDLE_SIGNS && char in ".-" && end > start + 1 &&
                end + 1 < text.length && text[end + 1].isLetterOrDigit()
            if (!isInsideHandle) break
        }
        end++
    }
    return end
}

private fun addressEnd(text: String, start: Int): Int {
    var end = start
    while (end < text.length) {
        val char = text[end]
        val isAscii = char in '!'..'~'
        // Other letters may start a part of the path, but do not continue a Latin word.
        if (!isAscii && (!isNamePart(char) || (char.isLetter() && !CommentLanguage.isLatin(char) && text[end - 1] in ASCII_WORD))) break
        end++
    }
    while (end > start && text[end - 1] in CLOSING) end--
    return end
}

private fun isNamePart(char: Char): Boolean =
    char.isLetterOrDigit() || char == '_' || char == JOINER || char == NON_JOINER || CommentLanguage.isVowelSign(char)

private val ASCII_WORD = (('a'..'z') + ('A'..'Z') + ('0'..'9')).toSet()

private fun keepLatinPassages(text: String, kept: BooleanArray) {
    fun keepIfLatin(range: IntRange) {
        val letters = range.filter { !kept[it] && text[it].isLetter() }
        if (letters.isNotEmpty() && letters.all { CommentLanguage.isLatin(text[it]) }) range.forEach { kept[it] = true }
    }
    QUOTES.findAll(text).forEach { keepIfLatin(it.range) }
    var start = 0
    text.indices.forEach { index ->
        if (kept[index]) {
            if (start < index) keepIfLatin(start until index)
            start = index + 1
        } else if (text[index] in SENTENCE_ENDS) {
            keepIfLatin(start..index)
            start = index + 1
        }
    }
    if (start < text.length) keepIfLatin(start until text.length)
}

private val QUOTES = Regex("\"[^\"\\n]+\"|“[^”\\n]+”|«[^»\\n]+»")
private val ADDRESSES = listOf("http://", "https://", "www.")
private const val HANDLE_SIGNS = "@＠"
private const val HASHTAG_SIGNS = "#＃"
private const val JOINER = '\u200D'
private const val NON_JOINER = '\u200C'
private const val CLOSING = ")]}\"'”’».,;:!?…"
private const val SENTENCE_ENDS = ".!?…।。！？"

/** Symbols and the surrogates emoji are made of; no language of the packs uses these. */
private fun isEmojiPart(char: Char): Boolean = when (char.code) {
    in 0x2600..0x27BF, in 0x2B00..0x2BFF, in 0xFE00..0xFE0F, in 0xD83C..0xD83E, in 0xDC00..0xDFFF, 0x20E3 -> true
    else -> false
}
