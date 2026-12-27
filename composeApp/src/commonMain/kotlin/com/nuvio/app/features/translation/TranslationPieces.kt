package com.nuvio.app.features.translation

internal data class TranslationPiece(val text: String, val translate: Boolean)

/**
 * Lines, emoji, handles, hashtags and addresses are kept as they are and only the text between them is translated:
 * the translator moves an emoji to another place in the sentence and may join lines. In a comment of a language
 * never written in Latin letters ([from]), whole sentences and quoted titles in Latin letters are another language
 * and stay too; a Latin name inside a sentence goes with it.
 */
internal fun translationPieces(text: String, from: String): List<TranslationPiece> {
    val kept = BooleanArray(text.length) { text[it] == '\n' || text[it] == '\r' || isEmojiPart(text[it]) }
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

/** Where the handles, hashtags and addresses of [text] are, without the punctuation around them. */
internal fun references(text: String): List<IntRange> = WORDS.findAll(text).mapNotNull { word ->
    val first = word.range.first + word.value.takeWhile { it in OPENING }.length
    val last = word.range.last - word.value.takeLastWhile { it in CLOSING }.length
    val isReference = last > first && REFERENCES.any { text.startsWith(it, first, ignoreCase = true) }
    if (isReference) first..last else null
}.toList()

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

private val WORDS = Regex("\\S+")
private val QUOTES = Regex("\"[^\"\\n]+\"|“[^”\\n]+”|«[^»\\n]+»")
private val REFERENCES = listOf("@", "#", "http://", "https://", "www.")
private const val OPENING = "([{\"'“‘«"
private const val CLOSING = ")]}\"'”’».,;:!?…"
private const val SENTENCE_ENDS = ".!?…।。！？"

/** Symbols, their joiners and the surrogates emoji are made of; no language of the packs uses these. */
private fun isEmojiPart(char: Char): Boolean = when (char.code) {
    in 0x2600..0x27BF, in 0x2B00..0x2BFF, in 0xFE00..0xFE0F, in 0xD83C..0xD83E, in 0xDC00..0xDFFF, 0x200D, 0x20E3 -> true
    else -> false
}
