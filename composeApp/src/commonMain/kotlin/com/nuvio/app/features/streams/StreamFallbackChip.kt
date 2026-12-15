package com.nuvio.app.features.streams

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioDesktopImageScaling

/**
 * A value the pack has no badge for. With a template for the pack in use it is drawn in the pack's own look
 * (its plate and lettering: the slot's own, or the pack's general look); otherwise it is the plain text chip.
 */
@Composable
internal fun StreamFallbackChip(text: String, slot: StreamBadgeSlot?, size: StreamBadgeChipSize = rememberStreamBadgeChipSize()) {
    StreamPackLabel(text = text, slot = slot, size = size) { StreamTextChip(text = text, size = size) }
}

/** Any label on the card (a source's own label, the service): the pack's look when there is one, else [plain]. */
@Composable
internal fun StreamPackLabel(
    text: String,
    slot: StreamBadgeSlot? = null,
    size: StreamBadgeChipSize = rememberStreamBadgeChipSize(),
    plain: @Composable () -> Unit,
) {
    val pack by BadgeTemplateRepository.current.collectAsState()
    val current = pack
    val template = current?.lookFor(slot)
    if (current == null || template == null) {
        plain()
        return
    }
    StreamTemplateChip(text = text.uppercase(), template = template, pack = current, size = size)
}

@Composable
private fun StreamTemplateChip(text: String, template: BadgeSlotTemplate, pack: BadgePackTemplate, size: StreamBadgeChipSize) {
    val m = remember(template, size, pack.capRatio) { template.metrics(size.imageHeight.value, pack.capRatio) }
    val density = LocalDensity.current
    val family = badgeTemplateFontFamily(pack.font)
    val fontSize = with(density) { m.fontSizeDp.dp.toSp() }
    val style = TextStyle(
        color = Color(template.bigColorArgb),
        fontFamily = family,
        fontWeight = if (family == null) FontWeight.Bold else null,
        fontSize = fontSize,
        lineHeight = fontSize,
    )
    val label: @Composable () -> Unit = {
        Text(
            text = text,
            style = style,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.capTopAt(m.capTopDp.dp, m.capHeightDp.dp),
        )
    }
    // the same box as an image badge, so a fallback lines up with the pack's badges beside it
    Box(
        modifier = Modifier
            .height(size.containerHeight)
            .padding(horizontal = size.horizontalPadding, vertical = size.verticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        if (template.isPlate) {
            Row(Modifier.height(size.imageHeight)) {
                PlatePart(template.left, Modifier.width(m.leftDp.dp).fillMaxHeight())
                Box(Modifier.fillMaxHeight()) {
                    PlatePart(template.mid, Modifier.matchParentSize())
                    val strip = template.strip
                    val aspect = template.stripAspect
                    if (strip != null && aspect != null) {
                        // the pattern at its own shape, cut to the value's width (the column above shows past its end)
                        Box(Modifier.matchParentSize().clipToBounds()) {
                            PlatePart(
                                strip,
                                Modifier
                                    .fillMaxHeight()
                                    .wrapContentWidth(Alignment.Start, unbounded = true)
                                    .aspectRatio(aspect, matchHeightConstraintsFirst = true),
                            )
                        }
                    }
                    // a striped middle is whole periods wide, so the stripes run straight into the right edge
                    val period = m.stripPeriodDp?.takeIf { strip != null && aspect != null }
                    Box(
                        Modifier
                            .then(if (period != null) Modifier.wholePeriodsWide(period.dp) else Modifier)
                            .fillMaxHeight()
                            .padding(start = m.textStartDp.dp, end = m.textEndDp.dp),
                    ) { label() }
                }
                PlatePart(template.right, Modifier.width(m.rightDp.dp).fillMaxHeight())
            }
        } else {
            Box(Modifier.height(size.imageHeight)) { label() }
        }
    }
}

@Composable
private fun PlatePart(url: String, modifier: Modifier) {
    NuvioAsyncImage(
        model = url,
        imageLoader = BadgeImageLoader.get(LocalPlatformContext.current),
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.FillBounds,
        desktopImageScaling = NuvioDesktopImageScaling.Disabled,
    )
}

/** Widens the content to a whole number of [period]s, keeping it centred. */
private fun Modifier.wholePeriodsWide(period: Dp): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints.copy(minWidth = 0))
    val width = wholePeriods(p.width, period.toPx())
    layout(width, p.height) { p.place((width - p.width) / 2, 0) }
}

/** Places the text so its capital letters start [top] below the box top and are [cap] tall. */
private fun Modifier.capTopAt(top: Dp, cap: Dp): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    val baseline = p[FirstBaseline].takeIf { it > 0 } ?: p.height
    val y = top.roundToPx() + cap.roundToPx() - baseline
    val height = if (constraints.hasBoundedHeight) constraints.maxHeight else p.height
    layout(p.width, height) { p.place(0, y) }
}
