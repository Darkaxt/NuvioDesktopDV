package com.nuvio.app.features.streams

import com.nuvio.app.features.addons.httpGetText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The look of a value a badge pack has no badge for (DD+, 2.0, a language), built offline per pack.
 * A plate slot draws the pack's own badge edges ([left], [right]) around a strip of its background ([mid]),
 * stretched under the value; a text slot draws the value in the pack's lettering only. A patterned plate (a
 * clapperboard's stripes) also has a long [strip] of its background, cut to the value's width instead of stretched.
 * Sizes are in the source badge's pixels, [h] tall.
 */
internal data class BadgeSlotTemplate(
    val isPlate: Boolean,
    val h: Int,
    val capTop: Int,
    val capHeight: Int,
    val bigColorArgb: Long,
    val left: String = "",
    val mid: String = "",
    val right: String = "",
    val leftW: Int = 0,
    val rightW: Int = 0,
    val textX: Int = 0,
    val textR: Int = 0,
    val strip: String? = null,
    /** The strip's width over its height, so it is drawn at its own shape and cut, never stretched. */
    val stripAspect: Float? = null,
    /** The strip's stripe period in source pixels; the edges continue the strip from phase 0. */
    val stripPeriod: Int? = null,
) {
    fun metrics(imageHeightDp: Float, capRatio: Float): BadgeTemplateMetrics {
        val s = imageHeightDp / h
        val cap = capHeight * s
        return BadgeTemplateMetrics(
            leftDp = leftW * s,
            rightDp = rightW * s,
            textStartDp = textX * s,
            textEndDp = textR * s,
            capTopDp = capTop * s,
            capHeightDp = cap,
            fontSizeDp = cap / capRatio,
            stripPeriodDp = stripPeriod?.let { it * s },
        )
    }
}

internal data class BadgeTemplateMetrics(
    val leftDp: Float,
    val rightDp: Float,
    val textStartDp: Float,
    val textEndDp: Float,
    val capTopDp: Float,
    val capHeightDp: Float,
    /** The font size whose capital letters are [capHeightDp] tall. */
    val fontSizeDp: Float,
    /** A striped plate's period at the drawn height: its middle is a whole number of these wide. */
    val stripPeriodDp: Float? = null,
)

/** [widthPx] rounded up to a whole number (at least one) of [periodPx], so the strip ends at phase 0. */
internal fun wholePeriods(widthPx: Int, periodPx: Float): Int {
    val periods = kotlin.math.ceil(widthPx / periodPx).toInt().coerceAtLeast(1)
    return kotlin.math.round(periods * periodPx).toInt()
}

/** One pack's fallback looks. [font] names a bundled font; [capRatio] is its cap height over its size. */
internal data class BadgePackTemplate(
    val font: String,
    val capRatio: Float,
    val slots: Map<StreamBadgeSlot, BadgeSlotTemplate>,
) {
    fun slot(slot: StreamBadgeSlot): BadgeSlotTemplate? = slots[slot]

    /** The look for a label: its own slot's, or the pack's general look for a slot (or label) the pack has none for. */
    fun lookFor(slot: StreamBadgeSlot?): BadgeSlotTemplate? = slot?.let { slots[it] } ?: general

    private val general: BadgeSlotTemplate? =
        GENERAL_ORDER.firstNotNullOfOrNull { slots[it] } ?: slots.values.firstOrNull()

    private companion object {
        // the most neutral looks first: an edition or source plate suits any word
        val GENERAL_ORDER = listOf(
            StreamBadgeSlot.EDITION, StreamBadgeSlot.SOURCE, StreamBadgeSlot.CODEC, StreamBadgeSlot.AUDIO,
            StreamBadgeSlot.VISUAL, StreamBadgeSlot.CHANNELS, StreamBadgeSlot.LANG,
        )
    }
}

internal object BadgeTemplates {
    /** Built by the template generator and published on its own branch of our repo. */
    const val BASE_URL = "https://raw.githubusercontent.com/Darkaxt/NuvioDesktopDV/badge-templates/"

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class IndexDto(val packs: Map<String, String> = emptyMap())

    @Serializable
    private data class PackDto(val font: String = "", val capRatio: Float = 0.7f, val slots: Map<String, SlotDto> = emptyMap())

    @Serializable
    private data class SlotDto(
        val kind: String = "",
        val h: Int = 0,
        val bigTop: Int = 0,
        val bigH: Int = 0,
        val bigColor: String = "",
        val left: String = "",
        val mid: String = "",
        val right: String = "",
        val leftW: Int = 0,
        val rightW: Int = 0,
        val textX: Int = 0,
        val textR: Int = 0,
        val strip: String = "",
        val stripW: Int = 0,
        val stripH: Int = 0,
        val stripPeriod: Int = 0,
    )

    fun parseIndex(payload: String): Map<String, String> = json.decodeFromString<IndexDto>(payload).packs

    fun parsePack(payload: String, base: String): BadgePackTemplate {
        val dto = json.decodeFromString<PackDto>(payload)
        val slots = dto.slots.mapNotNull { (name, s) ->
            val slot = StreamBadgeSlot.entries.firstOrNull { it.name == name } ?: return@mapNotNull null
            val color = parseColor(s.bigColor) ?: return@mapNotNull null
            if (s.h <= 0 || s.bigH <= 0) return@mapNotNull null
            val plate = s.kind == "plate"
            if (plate && (s.left.isBlank() || s.mid.isBlank() || s.right.isBlank())) return@mapNotNull null
            val hasStrip = plate && s.strip.isNotBlank() && s.stripW > 0 && s.stripH > 0
            slot to BadgeSlotTemplate(
                isPlate = plate,
                h = s.h,
                capTop = s.bigTop,
                capHeight = s.bigH,
                bigColorArgb = color,
                left = if (plate) base + s.left else "",
                mid = if (plate) base + s.mid else "",
                right = if (plate) base + s.right else "",
                leftW = s.leftW,
                rightW = s.rightW,
                textX = s.textX,
                textR = s.textR,
                strip = if (hasStrip) base + s.strip else null,
                stripAspect = if (hasStrip) s.stripW.toFloat() / s.stripH else null,
                stripPeriod = if (hasStrip && s.stripPeriod > 0) s.stripPeriod else null,
            )
        }.toMap()
        return BadgePackTemplate(font = dto.font, capRatio = dto.capRatio.takeIf { it > 0.2f } ?: 0.7f, slots = slots)
    }

    private fun parseColor(value: String): Long? {
        val hex = value.trim().removePrefix("#")
        val full = when (hex.length) {
            3 -> hex.map { "$it$it" }.joinToString("")
            6 -> hex
            else -> return null
        }
        return full.toLongOrNull(16)?.let { 0xFF000000 or it }
    }
}

/** The pack a template was selected for ("" for none) and its template, set together. */
internal data class BadgePackSelection(val url: String? = null, val template: BadgePackTemplate? = null)

/** The template of the pack in use, fetched once per pack and kept for the session. */
internal object BadgeTemplateRepository {
    private val _current = MutableStateFlow<BadgePackTemplate?>(null)
    val current: StateFlow<BadgePackTemplate?> = _current.asStateFlow()
    private val _selection = MutableStateFlow(BadgePackSelection())
    /** [current] with the pack it belongs to, so a reader can tell another pack's template from its own. */
    val selection: StateFlow<BadgePackSelection> = _selection.asStateFlow()

    private val mutex = Mutex()
    private var index: Map<String, String>? = null
    private val cache = mutableMapOf<String, BadgePackTemplate?>()
    private var currentUrl: String? = null

    /** Makes [packUrl]'s template current; a pack without one (or offline) leaves the plain chips. */
    suspend fun select(packUrl: String?) {
        val url = packUrl?.trim().orEmpty()
        mutex.withLock {
            if (url == currentUrl) return
            if (url.isEmpty()) {
                currentUrl = url
                publish(url, null)
                return
            }
            if (url !in cache) publish(null, null) // plain chips while the new pack's template downloads
            val result = if (url in cache) Result.success(cache[url]) else runCatching { load(url) }
            // a failed download is tried again the next time the streams open, not kept as "no template"
            result.onSuccess { cache[url] = it }
            currentUrl = if (result.isSuccess) url else null
            publish(currentUrl, result.getOrNull())
        }
    }

    private fun publish(url: String?, template: BadgePackTemplate?) {
        _current.value = template
        _selection.value = BadgePackSelection(url, template)
    }

    private suspend fun load(url: String): BadgePackTemplate? {
        val files = index ?: BadgeTemplates.parseIndex(httpGetText(BadgeTemplates.BASE_URL + "index.json")).also { index = it }
        val file = files[url] ?: return null
        return BadgeTemplates.parsePack(httpGetText(BadgeTemplates.BASE_URL + file), BadgeTemplates.BASE_URL)
    }
}
