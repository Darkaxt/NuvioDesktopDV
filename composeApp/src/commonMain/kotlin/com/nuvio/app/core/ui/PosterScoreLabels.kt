package com.nuvio.app.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A score as shown on a poster; the name of its site stands in for a missing [logo]. */
internal class PosterScoreLabel(
    val site: String,
    val percent: Int,
    val logo: Painter?,
    /** A symbol instead of a site's own logo, drawn in the colour of the text. */
    val isMonochrome: Boolean = false,
)

/**
 * [labels] along the lower edge of a poster, in their order; those that do not fit completely are left out.
 * Drawn over the poster without taking part in its layout, so neither the card nor its picture changes.
 */
@Composable
internal fun BoxScope.PosterScoreLabels(labels: List<PosterScoreLabel>, bottomInset: Dp = 0.dp) {
    if (labels.isEmpty()) return
    val measurer = rememberTextMeasurer()
    val description = labels.joinToString { "${it.site} ${it.percent}%" }
    Box(
        Modifier
            .matchParentSize()
            .semantics { contentDescription = description }
            .drawWithCache {
                // Follows an enlarged text as far as one label still fits on a narrow poster. The enlargement
                // every desktop text has is left out: it would cost a label on most posters.
                val textScale = (fontScale / NuvioDesktopFontScale).coerceIn(1f, MAX_TEXT_SCALE)
                val margin = 4.dp.toPx()
                val available = size.width - 2 * margin
                fun labelsAt(textPx: Float): List<DrawnLabel> {
                    val style = TextStyle(color = Color.White, fontSize = textPx.toSp(), fontWeight = FontWeight.Bold)
                    return labels.map { label ->
                        DrawnLabel(
                            logo = label.logo,
                            tint = if (label.isMonochrome) ColorFilter.tint(Color.White) else null,
                            logoSize = label.logo?.sizeAtHeight(textPx * 1.1f) ?: Size.Zero,
                            text = measurer.measure(
                                if (label.logo == null) "${label.site} ${label.percent}%" else "${label.percent}%",
                                style,
                                softWrap = false,
                                maxLines = 1,
                            ),
                            padding = textPx * 0.35f,
                            gap = textPx * 0.3f,
                        )
                    }
                }
                val normalPx = posterScoreTextSize(size.width.toDp()).toPx() * textScale
                val normal = labelsAt(normalPx)
                val shrinks = textScale == 1f && fitsTwoWhenSmaller(normal.map { it.width }, normalPx * 0.3f, available)
                val textPx = if (shrinks) normalPx * NARROW_TEXT_SCALE else normalPx
                val gap = textPx * 0.3f
                val drawn = if (shrinks) labelsAt(textPx) else normal
                val fitting = drawn.take(countFitting(drawn.map { it.width }, gap, available))
                val height = fitting.maxOfOrNull { it.text.size.height.toFloat() }?.plus(textPx * 0.2f) ?: 0f
                val top = size.height - margin - bottomInset.toPx() - height
                val left = (size.width - fitting.sumOf { it.width.toDouble() }.toFloat() - gap * (fitting.size - 1)) / 2
                onDrawBehind {
                    var x = left
                    fitting.forEach { label ->
                        val corner = CornerRadius(height * 0.3f)
                        val ground = Size(label.width, height)
                        drawRoundRect(LabelGround, Offset(x, top), ground, corner)
                        // Keeps the ground apart from a dark poster.
                        drawRoundRect(LabelEdge, Offset(x, top), ground, corner, Stroke(1.dp.toPx()))
                        var contentX = x + label.padding
                        label.logo?.let { logo ->
                            translate(contentX, top + (height - label.logoSize.height) / 2) {
                                with(logo) { draw(label.logoSize, colorFilter = label.tint) }
                            }
                            contentX += label.logoSize.width + label.gap
                        }
                        drawText(label.text, topLeft = Offset(contentX, top + (height - label.text.size.height) / 2))
                        x += label.width + gap
                    }
                }
            },
    )
}

private class DrawnLabel(
    val logo: Painter?,
    val tint: ColorFilter?,
    val logoSize: Size,
    val text: TextLayoutResult,
    val padding: Float,
    val gap: Float,
) {
    val width = 2 * padding + text.size.width + if (logo == null) 0f else logoSize.width + gap
}

/** How many of the first labels fit into [available] completely; a later, shorter one never takes a place before. */
internal fun countFitting(widths: List<Float>, gap: Float, available: Float): Int {
    var used = 0f
    widths.forEachIndexed { index, width ->
        used += width + if (index == 0) 0f else gap
        if (used > available) return index
    }
    return widths.size
}

/** Whether the second label misses its place on a narrow poster by so little that slightly smaller ones both fit. */
internal fun fitsTwoWhenSmaller(widths: List<Float>, gap: Float, available: Float): Boolean =
    widths.size > 1 && countFitting(widths, gap, available) == 1 &&
        countFitting(widths.map { it * NARROW_TEXT_SCALE }, gap * NARROW_TEXT_SCALE, available) > 1

private fun posterScoreTextSize(posterWidth: Dp): Dp = when {
    posterWidth < 120.dp -> 10.dp
    posterWidth < 160.dp -> 11.dp
    posterWidth < 220.dp -> 12.5.dp
    else -> 14.dp
}

private fun Painter.sizeAtHeight(height: Float): Size {
    val own = intrinsicSize
    val ratio = if (own.isSpecified && own.height > 0f) own.width / own.height else 1f
    return Size(height * ratio, height)
}

private const val MAX_TEXT_SCALE = 1.5f
private const val NARROW_TEXT_SCALE = 0.88f
private val LabelGround = Color(0xE60B0D12)
private val LabelEdge = Color(0x38FFFFFF)
