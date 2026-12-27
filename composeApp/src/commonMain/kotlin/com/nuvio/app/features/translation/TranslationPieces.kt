package com.nuvio.app.features.translation

internal data class TranslationPiece(val text: String, val translate: Boolean)

/**
 * Lines and emoji are kept as they are and only the text between them is translated: the translator moves an emoji
 * to another place in the sentence and may join lines.
 */
internal fun translationPieces(text: String): List<TranslationPiece> {
    val pieces = mutableListOf<TranslationPiece>()
    var start = 0
    var fixed = false
    fun close(end: Int) {
        if (end <= start) return
        val part = text.substring(start, end)
        if (fixed || part.none { it.isLetter() || it.code >= 0x900 }) {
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
    text.forEachIndexed { index, char ->
        val isFixed = char == '\n' || char == '\r' || isEmojiPart(char)
        if (isFixed != fixed) {
            close(index)
            fixed = isFixed
        }
    }
    close(text.length)
    return pieces
}

/** Symbols, their joiners and the surrogates emoji are made of; no language of the packs uses these. */
private fun isEmojiPart(char: Char): Boolean = when (char.code) {
    in 0x2600..0x27BF, in 0x2B00..0x2BFF, in 0xFE00..0xFE0F, in 0xD83C..0xD83E, in 0xDC00..0xDFFF, 0x200D, 0x20E3 -> true
    else -> false
}
