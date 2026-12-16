package com.nuvio.app.features.streams

import com.nuvio.app.features.usenet.USENET_BADGE_SEASON_PACK
import com.nuvio.app.features.usenet.isLabelBadge

/** Where a pack badge goes on the stream card, decided by its group's name and id. */
internal enum class StreamBadgeSlot {
    SKIP, RESOLUTION, SUBS, LANG, CHANNELS, VISUAL, CODEC, AUDIO, SOURCE, EDITION, DELIVERY, CONTAINER, TRACKER, NETWORK, FLAGS,
}

// Packs name their groups freely ("Media Source", "gq", "Debrid & Delivery"), so the first keyword that
// matches decides. The order matters: "Audio channels" is CHANNELS, "Subtitles" is not LANG.
private val slotKeywords = listOf(
    StreamBadgeSlot.SKIP to Regex("live tv|^live"),
    StreamBadgeSlot.RESOLUTION to Regex("resolution|\\bres\\b"),
    StreamBadgeSlot.SUBS to Regex("subtitle|\\bsubs?\\b"),
    StreamBadgeSlot.LANG to Regex("language|\\blang|dub"),
    StreamBadgeSlot.CHANNELS to Regex("channel"),
    StreamBadgeSlot.VISUAL to Regex("hdr|dynamic|visual|picture|3d|video tech|video feature|frame ?rate|bit depth|color depth|imax"),
    StreamBadgeSlot.CODEC to Regex("codec|encoder"),
    StreamBadgeSlot.AUDIO to Regex("audio|sound"),
    StreamBadgeSlot.SOURCE to Regex("source|quality|release type|tier"),
    StreamBadgeSlot.EDITION to Regex("edition|cut|remaster|criterion|matte"),
    StreamBadgeSlot.DELIVERY to Regex("debrid|delivery|cach|instant|provider"),
    StreamBadgeSlot.CONTAINER to Regex("container|extension|box"),
    StreamBadgeSlot.TRACKER to Regex("tracker|indexer"),
    StreamBadgeSlot.NETWORK to Regex("stream|service|platform|network|studio"),
)

internal fun slotOf(group: String): StreamBadgeSlot {
    val text = group.lowercase()
    return slotKeywords.firstOrNull { (_, regex) -> regex.containsMatchIn(text) }?.first ?: StreamBadgeSlot.FLAGS
}

internal sealed interface CardItem {
    data class Badge(val badge: StreamBadge) : CardItem
    /** A value the pack has no badge for; [slot] picks the pack's fallback look, null for a plain chip. */
    data class Text(val text: String, val slot: StreamBadgeSlot? = null) : CardItem
}

/** The stream card's slots, each a pack badge or a generated text chip. */
internal data class StreamCardModel(
    val resolutionBadge: StreamBadge?,
    val resolutionText: String?,
    val resolutionTier: String?,
    val visual: List<CardItem>,
    val title: String,
    val seasonEpisode: String?,
    /** The addon's own description, kept when no title was parsed so nothing it says is lost. */
    val subtitle: String?,
    val titleChips: List<CardItem>,
    /** Video row groups (source, codec), shown with separators. */
    val video: List<List<CardItem>>,
    /** Audio row groups before the languages (codec and channels). */
    val audio: List<List<CardItem>>,
    val audioLangs: List<CardItem>,
    val subs: List<CardItem>,
    /** Release row groups (group, indexer, network). */
    val release: List<List<CardItem>>,
    val sizeBadges: List<CardItem>,
    val stats: List<String>,
    val innerAddon: CardItem?,
    val type: String?,
    val delivery: List<CardItem>,
    val service: String?,
    val readyPill: Boolean?,
    /** Nothing was parsed: the card shows the addon's own name and description. */
    val fallback: Boolean,
)

/** A text badge: a pack label drawn as its name on a filled plate, with no image. */
internal fun StreamBadge.isTextBadge(): Boolean =
    imageURL.isBlank() && tagStyle.equals("filled", ignoreCase = true) && name.isNotBlank()

/** Badges the card can draw: an image, or a text badge. */
internal fun StreamBadge.isDrawable(): Boolean = imageURL.isNotBlank() || isTextBadge()

/** What makes two badges the same picture: the image, or a text badge's name. */
private val StreamBadge.drawKey: String get() = imageURL.ifBlank { "text:" + name.trim().lowercase() }

/** Pack filters grouped by slot, for looking values up directly (languages, indexer, network). */
internal class StreamBadgeSlotIndex(filters: List<CompiledStreamBadgeFilter>) {
    private val bySlot = filters.filter { it.badge.isDrawable() }.groupBy { slotOf(it.badge.group) }
    val isEmpty: Boolean = bySlot.isEmpty()

    fun find(slot: StreamBadgeSlot, value: String?): StreamBadge? {
        if (value.isNullOrBlank()) return null
        val hits = bySlot[slot]?.filter { it.regex.containsMatchIn(value) }.orEmpty()
        // A loose pattern ("\bDD\b") also matches "DD+": the badge named like the value wins.
        return (hits.firstOrNull { it.badge.name.equals(value.trim(), ignoreCase = true) } ?: hits.firstOrNull())?.badge
    }
}

private val visualTagRegex = Regex("(?i)^(DV|HDR.*|10 ?bit|IMAX|3D|AI|HLG|SDR|H-OU|H-SBS)$")
private val sizeBadgeRegex = Regex("(?i)big ?file|\\d+\\s*gb")
private const val BIG_FILE_BYTES = 50_000_000_000L

/** A row says "Big file" when none of its drawable size badges matched and the file is 50 GB or more. */
internal fun needsBigFileText(badges: List<StreamBadge>, sizeBytes: Long?): Boolean =
    badges.none {
        it.isDrawable() && slotOf(it.group) == StreamBadgeSlot.DELIVERY && sizeBadgeRegex.containsMatchIn(it.name)
    } &&
        (sizeBytes ?: 0L) >= BIG_FILE_BYTES

/** The file size a row knows: the addon's byte count, else the size its description states. */
internal fun streamSizeBytes(stream: StreamItem, formatter: StreamCardFormatterKind): Long? =
    stream.behaviorHints.videoSize?.takeIf { it > 0L } ?: StreamCardFieldsReader.read(stream, formatter).sizeBytes

private val flagLanguages = mapOf(
    "🇬🇧" to "English", "🇺🇸" to "English", "🇪🇸" to "Spanish", "🇲🇽" to "Latino Spanish", "🇫🇷" to "French",
    "🇩🇪" to "German", "🇮🇹" to "Italian", "🇵🇹" to "Portuguese", "🇧🇷" to "Brazilian Portuguese", "🇯🇵" to "Japanese",
    "🇰🇷" to "Korean", "🇨🇳" to "Chinese", "🇹🇼" to "Taiwanese", "🇷🇺" to "Russian", "🇺🇦" to "Ukrainian",
    "🇵🇱" to "Polish", "🇳🇱" to "Dutch", "🇸🇪" to "Swedish", "🇳🇴" to "Norwegian", "🇩🇰" to "Danish",
    "🇫🇮" to "Finnish", "🇬🇷" to "Greek", "🇹🇷" to "Turkish", "🇸🇦" to "Arabic", "🇮🇱" to "Hebrew",
    "🇮🇳" to "Hindi", "🇹🇭" to "Thai", "🇻🇳" to "Vietnamese", "🇮🇩" to "Indonesian", "🇨🇿" to "Czech",
    "🇭🇺" to "Hungarian", "🇷🇴" to "Romanian", "🇧🇬" to "Bulgarian", "🇭🇷" to "Croatian", "🇷🇸" to "Serbian",
)

private fun languageName(value: String): String =
    flagLanguages[value] ?: if (value.startsWith("multi", ignoreCase = true)) "Multi Audio" else value

private fun normalizedName(name: String): String = name.lowercase().replace(Regex("\\s*\\d+$"), "").trim()

/** A badge named "remux" covers the value "bluray remux"; "dd+" does not cover "dd". */
private fun nameCovers(value: String, badgeName: String): Boolean =
    badgeName.isNotEmpty() && (value == badgeName || value.split(' ', '-', '.').contains(badgeName))

/**
 * One badge per fact within a slot: the same image twice, the same name twice ("REMUX" / "Remux 1"), or a
 * name another badge in the slot extends ("WEB" beside "WEB-DL" keeps WEB-DL). Different slots may repeat.
 */
internal fun dedupePerSlot(badges: List<StreamBadge>): List<StreamBadge> {
    val slots = badges.map { slotOf(it.group) }
    return badges.filterIndexed { i, badge ->
        val name = normalizedName(badge.name)
        badges.indices.none { j ->
            if (j == i || slots[j] != slots[i]) return@none false
            val other = badges[j]
            val otherName = normalizedName(other.name)
            val sameImage = badge.isDrawable() && other.drawKey == badge.drawKey && j < i
            sameImage || (otherName == name && j < i) || (otherName != name && otherName.startsWith("$name-"))
        }
    }
}

private var cachedIndexFilters: List<CompiledStreamBadgeFilter>? = null
private var cachedIndex = StreamBadgeSlotIndex(emptyList())

/** The slot index for [filters], kept while the compiled filters are the same list (cards share it). */
internal fun slotIndexFor(filters: List<CompiledStreamBadgeFilter>): StreamBadgeSlotIndex {
    if (cachedIndexFilters !== filters) {
        cachedIndex = StreamBadgeSlotIndex(filters)
        cachedIndexFilters = filters
    }
    return cachedIndex
}

internal object StreamCardModelBuilder {
    private val NO_PACK = StreamBadgeSlotIndex(emptyList())

    fun build(stream: StreamItem, fields: StreamCardFields, lookup: List<CompiledStreamBadgeFilter>): StreamCardModel =
        build(stream, fields, StreamBadgeSlotIndex(lookup))

    fun build(stream: StreamItem, fields: StreamCardFields, packLookup: StreamBadgeSlotIndex): StreamCardModel {
        // Rows that are not a release (an AIOStreams trailer or ratings row) get no pack badges: "UK" in a rating
        // line is not an audio language, "Trailer" is not a sample file.
        val fallback = fields.resolution == null && fields.quality == null
        val lookup = if (fallback) NO_PACK else packLookup
        val imageBadges = if (fallback) emptyList() else dedupePerSlot(stream.badges.filter { it.isDrawable() })
        val labelBadges = stream.badges.filter { it.isLabelBadge() }
        val bySlot = imageBadges.groupBy { slotOf(it.group) }
        fun slot(slot: StreamBadgeSlot) = bySlot[slot].orEmpty().map { CardItem.Badge(it) }
        // Every value the addon wrote stays: its pack badge when there is one, otherwise text ("DD", "DD+" beside an
        // Atmos badge). Badges the stream matched that no value names keep their place after the values.
        fun slotOr(slot: StreamBadgeSlot, texts: List<String?>): List<CardItem> {
            val badges = bySlot[slot].orEmpty()
            val values = texts.filterNot { it.isNullOrBlank() }.map { it!!.trim() }
            // Without the pack's filters a value cannot be told apart from a badge: badges win, as before.
            if (lookup.isEmpty && badges.isNotEmpty()) return badges.map { CardItem.Badge(it) }
            val used = mutableSetOf<StreamBadge>()
            val items = mutableListOf<CardItem>()
            values.forEach { value ->
                val key = normalizedName(value)
                val found = lookup.find(slot, value)
                    ?.let { hit -> badges.firstOrNull { it.drawKey == hit.drawKey || normalizedName(it.name) == normalizedName(hit.name) } ?: hit }
                    ?: badges.firstOrNull { badge -> nameCovers(key, normalizedName(badge.name)) }
                when {
                    found == null -> items += CardItem.Text(value, slot)
                    used.none { it.drawKey == found.drawKey } -> {
                        used += found
                        items += CardItem.Badge(found)
                    }
                }
            }
            return items + badges.filter { badge -> used.none { it.drawKey == badge.drawKey } }.map { CardItem.Badge(it) }
        }
        val badgeNames = imageBadges.map { it.name.lowercase() }
        fun saidByBadge(text: String) = badgeNames.any { it.contains(text.lowercase()) }

        val editionTexts = fields.nameTags.filterNot { visualTagRegex.matches(it) || saidByBadge(it) }
        val container = slot(StreamBadgeSlot.CONTAINER).ifEmpty { listOfNotNull(fields.container?.let { CardItem.Text(it, StreamBadgeSlot.CONTAINER) }) }
        val seasonPack = labelBadges.filter { it.name == USENET_BADGE_SEASON_PACK }.map { CardItem.Text(it.name) }

        fun langItems(values: List<String>): List<CardItem> = values.map { value ->
            val name = languageName(value)
            lookup.find(StreamBadgeSlot.LANG, name)?.let { CardItem.Badge(it) } ?: CardItem.Text(name, StreamBadgeSlot.LANG)
        }

        // AIOStreams appends the preset ("Meteor - Midnight"); the addon is the part before it.
        val innerName = fields.innerAddon?.substringBefore(" - ")?.trim()?.takeIf { it.isNotBlank() }
        val addonName = (innerName ?: stream.addonName).lowercase()
        fun isAddonBadge(badge: StreamBadge): Boolean {
            val name = badge.name.lowercase()
            return addonName.isNotBlank() && (name.contains(addonName) || addonName.contains(name))
        }
        val innerAddon = innerName?.takeUnless { it.equals(stream.addonName, ignoreCase = true) }?.let { inner ->
            imageBadges.firstOrNull { isAddonBadge(it) }?.let { CardItem.Badge(it) } ?: CardItem.Text(inner)
        }

        val indexer = lookup.find(StreamBadgeSlot.TRACKER, fields.indexer)?.let { listOf(CardItem.Badge(it)) }
            ?: slot(StreamBadgeSlot.TRACKER).filterNot { isAddonBadge(it.badge) }
                .ifEmpty { listOfNotNull(fields.indexer?.let { CardItem.Text(it, StreamBadgeSlot.TRACKER) }) }
        val network = slot(StreamBadgeSlot.NETWORK).ifEmpty {
            listOfNotNull(
                lookup.find(StreamBadgeSlot.NETWORK, fields.network)?.let { CardItem.Badge(it) }
                    ?: fields.network?.let { CardItem.Text(it, StreamBadgeSlot.NETWORK) },
            )
        }

        val deliveryBadges = bySlot[StreamBadgeSlot.DELIVERY].orEmpty()
        val sizeBadges = deliveryBadges.filter { sizeBadgeRegex.containsMatchIn(it.name) }.map { CardItem.Badge(it) }
            .ifEmpty {
                if (needsBigFileText(deliveryBadges, fields.sizeBytes)) listOf(CardItem.Text("Big file")) else emptyList()
            }
        // AVAILABLE, UNAVAILABLE and the "E02 FAILED" sibling labels describe delivery.
        val delivery = deliveryBadges.filterNot { sizeBadgeRegex.containsMatchIn(it.name) }.map { CardItem.Badge(it) } +
            labelBadges.filter { it.name != USENET_BADGE_SEASON_PACK }.map { CardItem.Text(it.name) }

        val stats = listOfNotNull(
            fields.size?.let { size -> "💾 $size" + (fields.folderSize?.let { " / $it" } ?: "") },
            fields.bitrate?.let { "📊 $it" },
            fields.duration?.let { "⏱️ $it" },
            fields.seeders?.let { "🌱 $it" },
            fields.age?.let { "🕰️ $it" },
        )

        return StreamCardModel(
            resolutionBadge = bySlot[StreamBadgeSlot.RESOLUTION]?.firstOrNull(),
            resolutionText = fields.resolution,
            resolutionTier = resolutionTier(fields.resolution),
            visual = slotOr(StreamBadgeSlot.VISUAL, fields.nameTags.filter { visualTagRegex.matches(it) }),
            title = fields.title ?: stream.streamLabel,
            seasonEpisode = fields.seasonEpisode,
            subtitle = stream.streamSubtitle?.takeIf { fields.title == null && it.isNotBlank() },
            titleChips = slotOr(StreamBadgeSlot.EDITION, editionTexts) + slot(StreamBadgeSlot.FLAGS) + container + seasonPack,
            video = listOf(slotOr(StreamBadgeSlot.SOURCE, listOf(fields.quality)), slotOr(StreamBadgeSlot.CODEC, listOf(fields.encode)))
                .filter { it.isNotEmpty() },
            audio = listOf(slotOr(StreamBadgeSlot.AUDIO, fields.audio) + slotOr(StreamBadgeSlot.CHANNELS, fields.channels))
                .filter { it.isNotEmpty() },
            audioLangs = if (fields.audioLangs.isNotEmpty()) langItems(fields.audioLangs) else slot(StreamBadgeSlot.LANG),
            subs = slot(StreamBadgeSlot.SUBS) + langItems(fields.subLangs),
            release = listOf(listOfNotNull(fields.group?.let { CardItem.Text(it) }), indexer, network).filter { it.isNotEmpty() },
            sizeBadges = sizeBadges,
            stats = stats,
            innerAddon = innerAddon,
            type = fields.type?.takeUnless { saidByBadge(it) },
            delivery = delivery,
            service = fields.service,
            readyPill = fields.ready,
            fallback = fallback,
        )
    }

    private fun resolutionTier(resolution: String?): String? {
        val r = resolution?.lowercase() ?: return null
        return when {
            "4k" in r || "2160" in r -> "UHD"
            "1440" in r -> "QHD"
            "1080" in r -> "FHD"
            "720" in r -> "HD"
            listOf("576", "480", "360", "240").any { it in r } -> "SD"
            else -> null
        }
    }
}
