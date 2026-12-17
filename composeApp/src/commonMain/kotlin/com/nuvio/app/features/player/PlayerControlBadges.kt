package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.nuvio.app.features.streams.BADGE_TEMPLATE_FONTS
import com.nuvio.app.features.streams.BadgePackTemplate
import com.nuvio.app.features.streams.BadgeTemplateRepository
import com.nuvio.app.features.streams.StreamBadgeSlot
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.usenet.isLabelBadge
import com.nuvio.app.features.usenet.usenetBadgeText

/** The art height of a badge in the Windows player's stream rows (controls.css .stream-badge-chip-img). */
private const val PLAYER_ROW_BADGE_HEIGHT = 16f

/**
 * The template of the pack in use, for the Windows player's rows. The player can open its sources without the stream
 * picker ever showing, so it selects the pack itself; a template selected for another pack is never used (plain
 * chips until this pack's template arrives).
 */
@Composable
internal fun playerBadgePack(packUrl: String?): BadgePackTemplate? {
    LaunchedEffect(packUrl) { BadgeTemplateRepository.select(packUrl) }
    val selection by BadgeTemplateRepository.selection.collectAsState()
    return selection.template.takeIf { selection.url == packUrl?.trim().orEmpty() }
}

/** A row's badges as the native rows draw them: the pack's matches, its labels and "Big file" in the pack's look. */
@Composable
internal fun playerControlBadges(stream: StreamItem, bigFile: Boolean, pack: BadgePackTemplate?): List<PlayerControlSourceBadgeItem> {
    val items = stream.badges.map { badge ->
        val label = badge.isLabelBadge()
        val name = if (label) usenetBadgeText(badge.name) else badge.name
        PlayerControlSourceBadgeItem(
            name = name,
            imageURL = badge.imageURL,
            tagColor = badge.tagColor,
            tagStyle = badge.tagStyle,
            textColor = badge.textColor,
            borderColor = badge.borderColor,
            look = if (label) pack?.playerLook(name, null) else null,
        )
    }
    if (!bigFile) return items
    return items + PlayerControlSourceBadgeItem(name = BIG_FILE, tagStyle = "filled", look = pack?.playerLook(BIG_FILE, null))
}

private const val BIG_FILE = "Big file"

/** The card's template chip for [text] (StreamFallbackChip), measured for the native rows. */
internal fun BadgePackTemplate.playerLook(text: String, slot: StreamBadgeSlot?): PlayerControlBadgeLook? {
    val t = lookFor(slot) ?: return null
    val m = t.metrics(PLAYER_ROW_BADGE_HEIGHT, capRatio)
    return PlayerControlBadgeLook(
        text = text.uppercase(),
        font = font.takeIf { it in BADGE_TEMPLATE_FONTS }.orEmpty(),
        color = "#" + (t.bigColorArgb and 0xFFFFFF).toString(16).padStart(6, '0'),
        plate = t.isPlate,
        left = t.left,
        mid = t.mid,
        right = t.right,
        strip = t.strip.orEmpty(),
        stripAspect = t.stripAspect,
        stripPeriod = m.stripPeriodDp,
        leftWidth = m.leftDp,
        rightWidth = m.rightDp,
        textStart = m.textStartDp,
        textEnd = m.textEndDp,
        capTop = m.capTopDp,
        capHeight = m.capHeightDp,
        fontSize = m.fontSizeDp,
    )
}
