package com.nuvio.app.features.streams

import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.math.abs

/**
 * The same file listed by several addons: one may write the languages, subtitles or duration another leaves out.
 * Cards fill only those gaps, and only from a stream with the same file name and size. Facts about the copy itself
 * (indexer, seeders, age, cache state, service, addon, type) are never borrowed.
 */
internal class StreamReleaseIndex private constructor(private val byFile: Map<String, List<StreamCardFields>>) {

    fun enrich(fields: StreamCardFields): StreamCardFields {
        val key = fileKey(fields.filename) ?: return fields
        val siblings = byFile[key].orEmpty().filter { it !== fields && sameSize(it.sizeBytes, fields.sizeBytes) }
        if (siblings.isEmpty()) return fields
        fun <T> first(pick: (StreamCardFields) -> T?): T? = siblings.firstNotNullOfOrNull(pick)
        fun firstList(pick: (StreamCardFields) -> List<String>): List<String> =
            siblings.firstOrNull { pick(it).isNotEmpty() }?.let(pick).orEmpty()
        return fields.copy(
            audioLangs = fields.audioLangs.ifEmpty { firstList { it.audioLangs } },
            subLangs = fields.subLangs.ifEmpty { firstList { it.subLangs } },
            duration = fields.duration ?: first { it.duration },
            encode = fields.encode ?: first { it.encode },
            audio = fields.audio.ifEmpty { firstList { it.audio } },
            channels = fields.channels.ifEmpty { firstList { it.channels } },
            group = fields.group ?: first { it.group },
            network = fields.network ?: first { it.network },
            bitrate = fields.bitrate ?: first { it.bitrate },
        )
    }

    companion object {
        val EMPTY = StreamReleaseIndex(emptyMap())
        private val separators = Regex("[._\\s]+")

        // Only files listed more than once are read in full; a list of unique files costs one name lookup each.
        fun from(streams: List<StreamItem>, formatter: StreamCardFormatterKind): StreamReleaseIndex {
            val byFile = streams
                .groupBy { fileKey(StreamCardFieldsReader.filenameOf(it, formatter)) }
                .filter { (key, copies) -> key != null && copies.size > 1 }
                .map { (key, copies) -> key!! to copies.map { StreamCardFieldsReader.read(it, formatter) } }
                .toMap()
            return if (byFile.isEmpty()) EMPTY else StreamReleaseIndex(byFile)
        }

        /** "[Unfucked].So.What's.Wrong…" and "[Unfucked] So What's Wrong…" are the same file. */
        internal fun fileKey(filename: String?): String? =
            filename?.substringAfterLast('/')?.replace(separators, " ")?.trim()?.lowercase()?.takeIf { it.isNotBlank() }

        // Both unknown is fine; one known is not proof. "1.12 GB" from two addons may round differently.
        private fun sameSize(a: Long?, b: Long?): Boolean = when {
            a == null && b == null -> true
            a == null || b == null -> false
            else -> abs(a - b) <= maxOf(a, b) / 50
        }
    }
}

/** The release index of the stream list being shown; cards outside a list see none. */
internal val LocalStreamReleaseIndex = staticCompositionLocalOf<StreamReleaseIndex?> { null }
