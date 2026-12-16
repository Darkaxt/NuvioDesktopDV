package com.nuvio.app.features.streams

import com.nuvio.app.features.debrid.DebridProviders
import com.nuvio.app.features.debrid.DebridStreamAudioChannel
import com.nuvio.app.features.debrid.DebridStreamAudioTag
import com.nuvio.app.features.debrid.DebridStreamEncode
import com.nuvio.app.features.debrid.DebridStreamLanguage
import com.nuvio.app.features.debrid.DebridStreamMetadata
import com.nuvio.app.features.debrid.DebridStreamPreferences
import com.nuvio.app.features.debrid.DebridStreamQuality
import com.nuvio.app.features.debrid.DebridStreamResolution
import com.nuvio.app.features.debrid.DebridStreamVisualTag
import kotlin.math.roundToLong

/** What a stream card shows, read from the addon's description and the release facts. Blank means unknown. */
internal data class StreamCardFields(
    val title: String? = null,
    val seasonEpisode: String? = null,
    val resolution: String? = null,
    val nameTags: List<String> = emptyList(),
    val quality: String? = null,
    val encode: String? = null,
    val duration: String? = null,
    val audio: List<String> = emptyList(),
    val channels: List<String> = emptyList(),
    /** Flags ("🇬🇧"), language names or "Multi". */
    val audioLangs: List<String> = emptyList(),
    val subLangs: List<String> = emptyList(),
    val size: String? = null,
    val folderSize: String? = null,
    val sizeBytes: Long? = null,
    val bitrate: String? = null,
    val seeders: String? = null,
    val age: String? = null,
    val group: String? = null,
    val indexer: String? = null,
    val network: String? = null,
    val container: String? = null,
    val ready: Boolean? = null,
    val service: String? = null,
    val type: String? = null,
    val innerAddon: String? = null,
    val filename: String? = null,
)

internal object StreamCardFieldsReader {
    private val defaultPreferences = DebridStreamPreferences()
    private val containerRegex = Regex("\\.(mkv|mp4|avi|ts|m2ts|webm)$", RegexOption.IGNORE_CASE)
    private val seasonEpisodeRegex = Regex("(?i)(?:^|[^a-z0-9])S(\\d{1,2})E(\\d{1,3})")
    private val groupRegex = Regex("-([A-Za-z0-9]{2,20})(?:\\.[A-Za-z0-9]{2,4})?$")
    private val bracketGroupRegex = Regex("^\\[([^\\]]+)]")
    private val serviceRegex = Regex("\\(([^)]+)\\)")
    private val sizeRegex = Regex("([\\d.]+)\\s*([KMGT])i?B", RegexOption.IGNORE_CASE)
    private val seedersRegex = Regex("👤\\s*(\\d+)")
    private val indexerRegex = Regex("⚙\\uFE0F?\\s*([^\\n]+?)\\s*$", RegexOption.MULTILINE)
    private val plainSizeRegex = Regex("💾\\s*([\\d.]+\\s*[KMGT]i?B)", RegexOption.IGNORE_CASE)
    private val titleEndRegex = Regex("[.\\s_(\\[](?:19|20)\\d\\d|[.\\s_]S\\d{1,2}E\\d|[.\\s_]\\d{3,4}p", RegexOption.IGNORE_CASE)
    private val tokenSplitRegex = Regex("[^A-Za-z0-9+']+")
    private val editionTokens = listOf(
        "extended" to "Extended", "unrated" to "Unrated", "uncut" to "Uncut", "remastered" to "Remastered",
        "criterion" to "Criterion", "repack" to "Repack", "proper" to "Proper",
    )
    private val networkTokens = setOf("AMZN", "NF", "HMAX", "MAX", "ATVP", "DSNP", "HULU", "PCOK", "PMTP", "STAN", "CR", "iT")
    // Video and audio tags a filename can end with ("…HDR-DV.mkv"); never a release group.
    private val techTokens = setOf(
        "DV", "DOVI", "HDR", "HDR10", "HDR10+", "HDR10PLUS", "HLG", "SDR", "HEVC", "AVC", "X264", "X265", "H264", "H265",
        "AV1", "VP9", "AAC", "AC3", "EAC3", "DD", "DDP", "DTS", "TRUEHD", "ATMOS", "FLAC", "OPUS", "WEB", "DL", "WEBDL",
        "WEBRIP", "BLURAY", "REMUX", "HDTV", "UHD", "10BIT", "8BIT", "MKV", "MP4", "2160P", "1080P", "720P", "480P",
    )

    /** The file name [read] gives the card, without parsing anything else. */
    fun filenameOf(stream: StreamItem, formatter: StreamCardFormatterKind): String? {
        val description = stream.description.orEmpty()
        val formatted = formatter == StreamCardFormatterKind.NUVIODV_STANDARD && NuvioFormatter.isFormatted(description)
        val fromFormatter = if (formatted) NuvioFormatter.read(description)["📄"]?.takeIf { it.isNotBlank() } else null
        return fromFormatter ?: hintedFilename(stream)
    }

    private fun hintedFilename(stream: StreamItem): String? =
        stream.behaviorHints.filename ?: stream.clientResolve?.filename ?: stream.clientResolve?.stream?.raw?.filename

    fun read(stream: StreamItem, formatter: StreamCardFormatterKind): StreamCardFields {
        val description = stream.description.orEmpty()
        val formatted = formatter == StreamCardFormatterKind.NUVIODV_STANDARD && NuvioFormatter.isFormatted(description)
        // Facts read the stream's text; the formatter's stats lines are left out so an age of "3d" is not 3D.
        val factsStream = if (NuvioFormatter.isFormatted(description)) {
            stream.copy(description = NuvioFormatter.matchableText(description))
        } else {
            stream
        }
        val facts = DebridStreamMetadata.facts(factsStream, defaultPreferences)
        val filename = hintedFilename(stream)
        val releaseTexts = listOfNotNull(filename, stream.clientResolve?.torrentName, stream.debridCacheStatus?.cachedName) +
            description.lines()
        val base = StreamCardFields(
            title = stream.clientResolve?.stream?.raw?.parsed?.parsedTitle?.takeIf { it.isNotBlank() } ?: titleFrom(filename),
            seasonEpisode = releaseTexts.firstNotNullOfOrNull { text ->
                seasonEpisodeRegex.find(text)?.let { "S${it.groupValues[1]} · E${it.groupValues[2]}" }
            },
            resolution = when (facts.resolution) {
                DebridStreamResolution.UNKNOWN -> null
                DebridStreamResolution.P2160 -> "4K"
                else -> facts.resolution.label
            },
            nameTags = visualLabels(facts.visualTags) + editionLabels(releaseTexts + listOfNotNull(stream.name)),
            quality = facts.quality.takeUnless { it == DebridStreamQuality.UNKNOWN }?.label,
            encode = facts.encode.takeUnless { it == DebridStreamEncode.UNKNOWN }?.label,
            audio = withoutPrefixes(facts.audioTags.filter { it != DebridStreamAudioTag.UNKNOWN }.map { it.label }),
            channels = facts.audioChannels.filter { it != DebridStreamAudioChannel.UNKNOWN }.map { it.label },
            audioLangs = facts.languages.filter { it != DebridStreamLanguage.UNKNOWN }.map { it.label },
            sizeBytes = facts.size,
            size = facts.size?.let(::formatGigabytes),
            group = stream.clientResolve?.stream?.raw?.parsed?.group?.let(::releaseGroup)
                ?: releaseTexts.firstNotNullOfOrNull { text ->
                    (groupRegex.find(text.trim()) ?: bracketGroupRegex.find(text.trim()))?.groupValues?.get(1)?.let(::releaseGroup)
                }
                ?: releaseGroup(facts.releaseGroup),
            network = filename?.split(tokenSplitRegex)?.firstOrNull { it in networkTokens },
            container = filename?.let { containerRegex.find(it)?.groupValues?.get(1)?.uppercase() },
            ready = when (stream.debridCacheStatus?.state) {
                StreamDebridCacheState.CACHED -> true
                StreamDebridCacheState.NOT_CACHED -> false
                else -> null
            },
            service = stream.debridCacheStatus
                ?.takeIf { it.state == StreamDebridCacheState.CACHED || it.state == StreamDebridCacheState.NOT_CACHED }
                ?.let { status -> DebridProviders.shortName(status.providerId).ifBlank { status.providerName.trim() } }
                ?.takeIf { it.isNotBlank() },
            filename = filename,
        )
        return when {
            formatted -> withFormatter(base, stream, description)
            formatter == StreamCardFormatterKind.NUVIODV_STANDARD -> withPlainDescription(base, description)
            else -> base
        }
    }

    private fun withFormatter(base: StreamCardFields, stream: StreamItem, description: String): StreamCardFields {
        val v = NuvioFormatter.read(description)
        val (resolution, nameTags) = NuvioFormatter.nameParts(stream.name.orEmpty())
        fun text(marker: String) = v[marker]?.takeIf { it.isNotBlank() }
        fun list(marker: String, separator: Char) =
            v[marker]?.split(separator)?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val readyValue = v["⚡"] ?: v["❌"]
        val size = text("💾")
        val filename = text("📄") ?: base.filename
        return base.copy(
            title = text("🎬") ?: base.title,
            seasonEpisode = listOfNotNull(text("🍂"), text("📼")).joinToString(" · ").ifBlank { null } ?: base.seasonEpisode,
            resolution = resolution ?: base.resolution,
            nameTags = nameTags,
            quality = text("📀") ?: base.quality,
            encode = text("⚙") ?: base.encode,
            duration = text("⏱"),
            audio = list("🎶", '|').ifEmpty { base.audio },
            channels = list("🔊", '|').ifEmpty { base.channels },
            audioLangs = list("🗣", '/').ifEmpty { base.audioLangs },
            subLangs = list("💬", '/'),
            size = size ?: base.size,
            sizeBytes = base.sizeBytes ?: size?.let(::parseBytes),
            folderSize = text("📁"),
            bitrate = text("📊"),
            seeders = text("🌱"),
            age = text("🕰"),
            group = text("🏷")?.let(::releaseGroup) ?: base.group,
            indexer = text("📡")?.takeUnless { it.startsWith("DebridAccount", ignoreCase = true) },
            network = text("🎭") ?: base.network,
            container = filename?.let { containerRegex.find(it)?.groupValues?.get(1)?.uppercase() } ?: base.container,
            ready = when {
                "⚡" in v -> true
                "❌" in v -> false
                else -> base.ready
            },
            service = readyValue?.let { serviceRegex.find(it)?.groupValues?.get(1)?.trim() } ?: base.service,
            type = when {
                "☁" in v -> "Usenet"
                "🔗" in v -> "P2P"
                "🌍" in v -> "Web link"
                else -> null
            },
            innerAddon = text("🧩"),
            filename = filename,
        )
    }

    // Plain addons (Torrentio style): 👤 seeders, 💾 size, ⚙️ indexer, language flags and "Multi".
    private fun withPlainDescription(base: StreamCardFields, description: String): StreamCardFields {
        val flags = regionalFlags(description)
        val langs = (if (description.contains("multi", ignoreCase = true)) listOf("Multi") else emptyList()) + flags
        val size = plainSizeRegex.find(description)?.groupValues?.get(1)
        return base.copy(
            seeders = seedersRegex.find(description)?.groupValues?.get(1),
            indexer = if (seedersRegex.containsMatchIn(description)) indexerRegex.find(description)?.groupValues?.get(1) else null,
            audioLangs = langs.ifEmpty { base.audioLangs },
            size = size ?: base.size,
            sizeBytes = base.sizeBytes ?: size?.let(::parseBytes),
        )
    }

    private fun visualLabels(tags: List<DebridStreamVisualTag>): List<String> {
        val shown = tags.filterNot {
            it in setOf(DebridStreamVisualTag.HDR_DV, DebridStreamVisualTag.DV_ONLY, DebridStreamVisualTag.HDR_ONLY, DebridStreamVisualTag.UNKNOWN)
        }.toMutableList()
        if (DebridStreamVisualTag.HDR10_PLUS in shown) shown -= DebridStreamVisualTag.HDR10
        if (DebridStreamVisualTag.HDR10_PLUS in shown || DebridStreamVisualTag.HDR10 in shown) shown -= DebridStreamVisualTag.HDR
        return shown.map { it.label }
    }

    private fun editionLabels(texts: List<String>): List<String> {
        val words = texts.flatMap { it.lowercase().split(tokenSplitRegex) }.toSet()
        val joined = texts.joinToString(" ").lowercase()
        val editions = editionTokens.filter { (token, _) -> token in words }.map { it.second }.toMutableList()
        if ("director's cut" in joined || "directors cut" in joined || "directors.cut" in joined) editions.add(0, "Director's Cut")
        if ("open matte" in joined || "open.matte" in joined) editions += "Open Matte"
        return editions
    }

    // "DL.2160p" from "WEB-DL.2160p.HDR-DV" is tags, not a group: reject a value made only of video tags.
    private fun releaseGroup(value: String): String? =
        value.trim().takeIf { group ->
            group.isNotBlank() && group.uppercase().replace("-", "") !in techTokens &&
                !group.uppercase().split(groupSeparators).filter { it.isNotEmpty() }.all { it in techTokens } &&
                !isDottedTagRun(group)
        }

    private val groupSeparators = Regex("[.\\s_-]+")
    private val dottedSeparators = Regex("[.\\s_]+")
    private val techPartRegex = Regex("(?:DDP?|AAC|AC3|EAC3|DTS|H|X)\\d*|\\d+|DUAL|MULTI")

    // A run of filename tags caught as the group ("dl.dual.ddp5.1.atmos", "dl.hdr.h.265.master5.mkv");
    // a dotted name with no tag in it ("YTS.MX") is still a group.
    private fun isDottedTagRun(group: String): Boolean {
        val parts = group.uppercase().split(dottedSeparators).filter { it.isNotEmpty() }
        return parts.size > 1 && parts.any { it in techTokens || techPartRegex.matches(it) }
    }

    /** Drops a label another label extends ("DTS" beside "DTS-HD MA", "DD" beside "DD+"). */
    private fun withoutPrefixes(labels: List<String>): List<String> =
        labels.filterNot { label -> labels.any { other -> other != label && other.startsWith(label) } }

    private fun titleFrom(filename: String?): String? {
        val name = filename?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: return null
        val end = titleEndRegex.find(name)?.range?.first ?: return null
        return name.substring(0, end).replace('.', ' ').replace('_', ' ').trim().takeIf { it.isNotBlank() }
    }

    internal fun parseBytes(text: String): Long? {
        val match = sizeRegex.find(text) ?: return null
        val number = match.groupValues[1].toDoubleOrNull() ?: return null
        val unit = when (match.groupValues[2].uppercase()) {
            "K" -> 1e3
            "M" -> 1e6
            "G" -> 1e9
            else -> 1e12
        }
        return (number * unit).roundToLong()
    }

    internal fun formatGigabytes(bytes: Long): String {
        val gb = bytes / 1e9
        return if (gb >= 1.0) {
            val tenths = (gb * 10).roundToLong()
            "${tenths / 10}.${tenths % 10} GB"
        } else {
            "${(bytes / 1e6).roundToLong()} MB"
        }
    }
}
