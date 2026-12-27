package com.nuvio.app.features.translation

/** Which language a comment is in: Trakt's tag, unless the letters it is written in say otherwise. */
internal object CommentLanguage {
    private enum class Script(val ranges: List<IntRange>, val languages: Set<String>, val fallback: String?) {
        Latin(listOf(0x41..0x5A, 0x61..0x7A, 0xC0..0x24F, 0x1E00..0x1EFF), emptySet(), null),
        Cyrillic(listOf(0x400..0x52F), setOf("ru", "uk", "bg", "sr", "be"), "ru"),
        Greek(listOf(0x370..0x3FF), setOf("el"), "el"),
        Hebrew(listOf(0x590..0x5FF), setOf("he"), "he"),
        Arabic(listOf(0x600..0x6FF, 0x750..0x77F, 0xFB50..0xFDFF, 0xFE70..0xFEFF), setOf("ar", "fa", "ur", "ug"), "ar"),
        Devanagari(listOf(0x900..0x97F), setOf("hi", "mr"), "hi"),
        Bengali(listOf(0x980..0x9FF), setOf("bn"), "bn"),
        Gujarati(listOf(0xA80..0xAFF), setOf("gu"), "gu"),
        Tamil(listOf(0xB80..0xBFF), setOf("ta"), "ta"),
        Telugu(listOf(0xC00..0xC7F), setOf("te"), "te"),
        Kannada(listOf(0xC80..0xCFF), setOf("kn"), "kn"),
        Malayalam(listOf(0xD00..0xD7F), setOf("ml"), "ml"),
        Thai(listOf(0xE00..0xE7F), setOf("th"), "th"),
        Hangul(listOf(0x1100..0x11FF, 0xAC00..0xD7AF), setOf("ko"), "ko"),
        Kana(listOf(0x3040..0x30FF), setOf("ja"), "ja"),
        Han(listOf(0x3400..0x4DBF, 0x4E00..0x9FFF), setOf("zh-Hans", "zh-Hant", "ja"), "zh-Hans"),
    }

    /** Languages that are never written in Latin letters; Serbian is written in both. */
    private val notLatin = Script.entries.flatMap { it.languages }.toSet() - "sr"

    /** The translator's code for a language tag; null without one. */
    fun packCode(tag: String?): String? {
        val parts = tag?.trim()?.lowercase()?.replace('_', '-')?.split('-')?.filter { it.isNotEmpty() } ?: return null
        return when (val primary = parts.firstOrNull() ?: return null) {
            "zh" -> if (parts.any { it == "hant" || it == "tw" || it == "hk" || it == "mo" }) "zh-Hant" else "zh-Hans"
            "no", "nn" -> "nb"
            "iw" -> "he"
            "in" -> "id"
            "fil" -> "tl"
            else -> primary
        }
    }

    /** True for one language in two spellings of its tag ("pt" and "pt-BR", "zh-Hans" and "zh-Hant"). */
    fun same(a: String, b: String): Boolean = packCode(a)?.substringBefore('-') == packCode(b)?.substringBefore('-')

    /** Null when it cannot be told, or when the text is a transcription no translator reads. */
    fun of(tag: String?, text: String): String? {
        val counts = IntArray(Script.entries.size)
        text.split(' ', '\n', '\t').filterNot { it.startsWith("http") || it.startsWith("@") }.forEach { word ->
            word.forEach { letter -> Script.entries.indexOfFirst { script -> script.ranges.any { letter.code in it } }.let { if (it >= 0) counts[it]++ } }
        }
        // Japanese mixes both; Chinese has no kana.
        if (counts[Script.Kana.ordinal] > 0) {
            counts[Script.Kana.ordinal] += counts[Script.Han.ordinal]
            counts[Script.Han.ordinal] = 0
        }
        val most = counts.max()
        if (most == 0) return null
        val script = Script.entries[counts.indexOfFirst { it == most }]
        val tagged = packCode(tag)
        return when {
            script == Script.Latin -> tagged?.takeIf { it !in notLatin }
            tagged in script.languages -> tagged
            else -> script.fallback
        }
    }
}
