package com.nuvio.app.features.streams

/** Which AIOStreams formatter the stream card reads descriptions with (Settings > Streams). */
enum class StreamCardFormatterKind {
    /** The owner's AIOStreams templates: emoji-marked description lines. */
    NUVIODV_STANDARD,

    /** Descriptions are not read; the card uses release facts only. */
    NONE,
}

/**
 * Reads descriptions written by the NuvioDV standard AIOStreams formatter. Each value follows its emoji
 * marker and runs to the next marker on the same line. Emoji variation selectors are ignored, so a
 * formatter that drops them still reads.
 */
internal object NuvioFormatter {
    private const val VARIATION_SELECTOR = "\uFE0F"
    private const val ADDON_MARKER = "🧩"

    // 📼 and 📡 each have two meanings; the reader tells them apart by line (see [read]).
    private val markers = listOf(
        "🎬", "🍂", "📼", "📀", "⚙", "⏱", "🎶", "🔊", "🗣", "💬", "💾", "📁", "📊", "🌱", "🕰", "🏷", "📡",
        "🎭", "⚡", "❌", "📌", "☁", "🔗", "🌍", "🟥", "🛡", "🕵", "🧩", "💡", "📄",
    ).sortedByDescending { it.length }

    // Lines whose words are release details (the addon line, the quality line, the audio line). The other
    // lines carry stats (age "3d", sizes, indexer names) that would match the wrong badges.
    private val matchableLineMarkers = listOf("🧩", "📀", "🎶")

    fun isFormatted(description: String?): Boolean = description?.contains(ADDON_MARKER) == true

    /** The part of [description] that badge patterns may match: all of it unless it is formatter output. */
    fun matchableText(description: String): String {
        if (!isFormatted(description)) return description
        return description.lines().filter { line -> matchableLineMarkers.any { it in line } }.joinToString("\n")
    }

    /** Marker → value for every marker in [description], plus "live" when 📡 sits on the addon line. */
    fun read(description: String): Map<String, String> {
        val values = linkedMapOf<String, String>()
        description.replace(VARIATION_SELECTOR, "").lines().forEach { line ->
            val found = mutableListOf<Pair<Int, String>>()
            var index = 0
            while (index < line.length) {
                val marker = markers.firstOrNull { line.startsWith(it, index) }
                if (marker != null) {
                    found += index to marker
                    index += marker.length
                } else {
                    index++
                }
            }
            found.forEachIndexed { position, (start, marker) ->
                val end = found.getOrNull(position + 1)?.first ?: line.length
                val value = line.substring(start + marker.length, end).trim()
                val key = if (marker == "📡" && ADDON_MARKER in line) "live" else marker
                values.putIfAbsent(key, value)
            }
        }
        return values
    }

    /** Resolution and tags from the formatter's name line ("🍿 4K • 🌈 DV • 🖍️ 10bit"), emoji removed. */
    fun nameParts(name: String): Pair<String?, List<String>> {
        val parts = name.split('•').map { it.trim() }.filter { it.isNotEmpty() }
        val stripEmoji = { part: String -> part.replace(leadingSymbolRegex, "").trim() }
        val resolution = parts.firstOrNull()?.let(stripEmoji)?.takeUnless { it.isBlank() || it.equals("Unknown", true) }
        return resolution to parts.drop(1).map(stripEmoji).filter { it.isNotEmpty() }
    }

    private val leadingSymbolRegex = Regex("^[^\\p{L}\\p{N}]+")
}

/** Regional-indicator flag pairs in [text], in order. */
internal fun regionalFlags(text: String): List<String> {
    val flags = mutableListOf<String>()
    var index = 0
    while (index + 3 < text.length) {
        if (text.isRegionalIndicatorAt(index) && text.isRegionalIndicatorAt(index + 2)) {
            flags += text.substring(index, index + 4)
            index += 4
        } else {
            index++
        }
    }
    return flags
}

private fun String.isRegionalIndicatorAt(index: Int): Boolean =
    this[index] == '\uD83C' && this[index + 1] in '\uDDE6'..'\uDDFF'
