package com.nuvio.app.features.streams

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import com.nuvio.app.core.ui.NuvioDesktopAnimation
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioDesktopImageScaling
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.usenet.usenetBadgeText
import kotlin.math.round
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.streams_size
import nuvio.composeapp.generated.resources.unit_bytes_gb
import nuvio.composeapp.generated.resources.unit_bytes_mb
import org.jetbrains.compose.resources.stringResource

private const val STREAM_SIZE_PLACEHOLDER = "\uE000"

internal val LocalStreamSizeLabelFormat = staticCompositionLocalOf<(String) -> String> {
    { sizeLabel -> "SIZE $sizeLabel" }
}

@Composable
internal fun rememberStreamSizeLabelFormat(): (String) -> String {
    val template = stringResource(Res.string.streams_size, STREAM_SIZE_PLACEHOLDER)
    return remember(template) {
        { sizeLabel -> template.replace(STREAM_SIZE_PLACEHOLDER, sizeLabel) }
    }
}

// Text badges (labels, file size) are as tall as the visible badge art, not its padded chip, so they line up.
internal object StreamBadgeChipDefaults {
    val shape = RoundedCornerShape(NuvioTokens.Radius.sm)
    val fileSizeHorizontalPadding = NuvioTokens.Space.s6
    val fileSizeFontSize: TextUnit = NuvioTokens.Type.labelSm
    val fileSizeLineHeight: TextUnit = NuvioTokens.LineHeight.bodySm
    val fileSizeLetterSpacing: TextUnit = NuvioTokens.LetterSpacing.none
}

internal data class StreamBadgeChipSize(
    val containerHeight: Dp,
    val imageHeight: Dp,
    val minImageWidth: Dp,
    val maxImageWidth: Dp,
    val horizontalPadding: Dp,
    val verticalPadding: Dp,
) {
    companion object {
        // The Website size matches nuviobadges.com (22px tall, at most 140px wide); other sizes scale from it.
        fun stream(size: StreamBadgeSize): StreamBadgeChipSize {
            val height = size.imageHeightDp.toFloat()
            return StreamBadgeChipSize(
                containerHeight = (height + 6f).dp,
                imageHeight = height.dp,
                minImageWidth = (height * 46f / 22f).dp,
                maxImageWidth = (height * 140f / 22f).dp,
                horizontalPadding = 4.dp,
                verticalPadding = 3.dp,
            )
        }

        val STREAM = stream(StreamBadgeSize.WEBSITE)

        val PLAYER = StreamBadgeChipSize(
            containerHeight = 17.dp,
            imageHeight = 13.dp,
            minImageWidth = 28.dp,
            maxImageWidth = 78.dp,
            horizontalPadding = 3.dp,
            verticalPadding = 2.dp,
        )
    }
}

/** The stream badge size chosen in Settings > Streams > Badge size. */
@Composable
internal fun rememberStreamBadgeChipSize(): StreamBadgeChipSize {
    val settings by StreamBadgeSettingsRepository.uiState.collectAsState()
    return remember(settings.badgeSize) { StreamBadgeChipSize.stream(settings.badgeSize) }
}

private fun StreamBadgeChipSize.textScale(): Float = imageHeight.value / StreamBadgeChipSize.STREAM.imageHeight.value

@Composable
internal fun StreamBadgeChip(
    imageURL: String,
    name: String,
    tagColor: String,
    tagStyle: String,
    borderColor: String,
    size: StreamBadgeChipSize,
    modifier: Modifier = Modifier,
) {
    val backgroundColorArgb = if (tagStyle.equals("filled", ignoreCase = true)) {
        tagColor.toBadgeColorArgbOrNull()
    } else {
        null
    }
    val outlineColorArgb = borderColor.toBadgeColorArgbOrNull()
    val shape = StreamBadgeChipDefaults.shape
    var chipModifier = modifier.height(size.containerHeight)
    if (backgroundColorArgb != null) {
        chipModifier = chipModifier.background(Color(backgroundColorArgb), shape)
    }
    if (outlineColorArgb != null) {
        chipModifier = chipModifier.border(NuvioTokens.Border.thin, Color(outlineColorArgb), shape)
    }

    Box(
        modifier = chipModifier
            .padding(horizontal = size.horizontalPadding, vertical = size.verticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        val platformContext = LocalPlatformContext.current
        NuvioAsyncImage(
            model = imageURL,
            imageLoader = BadgeImageLoader.get(platformContext),
            contentDescription = name,
            modifier = Modifier
                .height(size.imageHeight)
                .widthIn(min = size.minImageWidth, max = size.maxImageWidth)
                .clip(shape),
            contentScale = ContentScale.Fit,
            // Badge art is several times larger than the chip. Decoding at the drawn size downsamples it once
            // with mipmaps, instead of squeezing the full image at every draw, which looked pixelated.
            desktopImageScaling = NuvioDesktopImageScaling.Disabled,
            desktopAnimation = NuvioDesktopAnimation.Always,
        )
    }
}

@Composable
internal fun StreamBadgeImage(
    badge: StreamBadge,
    size: StreamBadgeChipSize = rememberStreamBadgeChipSize(),
) {
    StreamBadgeChip(
        imageURL = badge.imageURL,
        name = badge.name,
        tagColor = badge.tagColor,
        tagStyle = badge.tagStyle,
        borderColor = badge.borderColor,
        size = size,
    )
}

/** A badge a source draws as its name, in its colours, rather than as an image. */
@Composable
internal fun StreamLabelBadge(badge: StreamBadge, size: StreamBadgeChipSize = rememberStreamBadgeChipSize()) {
    val background = badge.tagColor.toBadgeColorArgbOrNull()?.let { Color(it) } ?: MaterialTheme.nuvio.colors.surfacePopover
    val textColor = badge.textColor.toBadgeColorArgbOrNull()?.let { Color(it) } ?: MaterialTheme.nuvio.colors.textPrimary
    val shape = StreamBadgeChipDefaults.shape
    Box(
        modifier = Modifier
            .height(size.imageHeight)
            .clip(shape)
            .background(background)
            .padding(horizontal = StreamBadgeChipDefaults.fileSizeHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = usenetBadgeText(badge.name),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = StreamBadgeChipDefaults.fileSizeFontSize * size.textScale(),
                lineHeight = StreamBadgeChipDefaults.fileSizeLineHeight * size.textScale(),
                fontWeight = FontWeight.Bold,
                letterSpacing = StreamBadgeChipDefaults.fileSizeLetterSpacing,
            ),
            color = textColor,
            maxLines = 1,
        )
    }
}

@Composable
internal fun StreamFileSizeBadge(stream: StreamItem, size: StreamBadgeChipSize = rememberStreamBadgeChipSize()) {
    val tokens = MaterialTheme.nuvio
    val bytes = stream.behaviorHints.videoSize ?: return
    val gib = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    val sizeLabel = if (gib >= 1.0) {
        val roundedGiB = round(gib * 10.0) / 10.0
        "$roundedGiB ${stringResource(Res.string.unit_bytes_gb)}"
    } else {
        val mib = bytes.toDouble() / (1024.0 * 1024.0)
        "${round(mib).toInt()} ${stringResource(Res.string.unit_bytes_mb)}"
    }

    val badgeShape = StreamBadgeChipDefaults.shape
    Box(
        modifier = Modifier
            .height(size.imageHeight)
            .clip(badgeShape)
            .background(tokens.colors.surfacePopover)
            .border(tokens.borders.thin, tokens.colors.borderSubtle, badgeShape)
            .padding(horizontal = StreamBadgeChipDefaults.fileSizeHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = LocalStreamSizeLabelFormat.current(sizeLabel),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = StreamBadgeChipDefaults.fileSizeFontSize * size.textScale(),
                lineHeight = StreamBadgeChipDefaults.fileSizeLineHeight * size.textScale(),
                fontWeight = FontWeight.Bold,
                letterSpacing = StreamBadgeChipDefaults.fileSizeLetterSpacing,
            ),
            color = tokens.colors.textPrimary,
        )
    }
}

private fun String.toBadgeColorArgbOrNull(): Long? {
    val hex = trim().removePrefix("#")
    val argb = when (hex.length) {
        6 -> "FF$hex"
        8 -> hex
        else -> return null
    }
    return argb.toLongOrNull(16)
}
