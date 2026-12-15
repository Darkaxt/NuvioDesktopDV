package com.nuvio.app.features.streams

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.SkeletonBlock
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioFocusBorder
import com.nuvio.app.core.ui.secondaryClickAt
import com.nuvio.app.features.usenet.isLabelBadge
import com.nuvio.app.features.usenet.usenetBadgeText
import com.nuvio.app.isDesktop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.stream_card_audio
import nuvio.composeapp.generated.resources.stream_card_not_ready
import nuvio.composeapp.generated.resources.stream_card_ready
import nuvio.composeapp.generated.resources.stream_card_release
import nuvio.composeapp.generated.resources.stream_card_subs
import nuvio.composeapp.generated.resources.stream_card_video
import org.jetbrains.compose.resources.stringResource

internal val LocalStreamHighlight = staticCompositionLocalOf<(StreamItem) -> String?> { { null } }

internal data class SharedStream(
    val label: String,
    val stream: StreamItem,
)

internal val LocalSharedStream = staticCompositionLocalOf<SharedStream?> { null }

// Below this width (the player's source panel) the source column folds into the stats row.
private val NarrowCardWidth = 700.dp
private val TileWidth = 72.dp
private val StatsWidth = 128.dp
private val SourceWidth = 112.dp
private val RowLabelWidth = 58.dp

private val TierGold = Color(0xFFE6B450)
private val TierBlue = Color(0xFF6EA8FE)

/**
 * A stream laid out from its release facts and its AIOStreams description: a resolution tile, the title
 * line, Video / Audio / Release rows, a stats column and a source column, with the badge pack's images in
 * the slots (spec NUVIODV_STREAM_CARD_SPEC.md).
 */
@Composable
internal fun StreamCard(
    stream: StreamItem,
    enabled: Boolean,
    showAddonLogo: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onSecondaryClick: ((Offset) -> Unit)? = null,
    modifier: Modifier = Modifier,
    isCurrent: Boolean = false,
    currentLabel: String? = null,
    outlined: Boolean = false,
) {
    val settings by StreamBadgeSettingsRepository.uiState.collectAsState()
    val lookup = rememberStreamBadgeSlotIndex(settings.rules)
    val releaseIndex = LocalStreamReleaseIndex.current
    val model = remember(stream, settings.cardFormatter, lookup, releaseIndex) {
        val fields = StreamCardFieldsReader.read(stream, settings.cardFormatter)
        StreamCardModelBuilder.build(stream, releaseIndex?.enrich(fields) ?: fields, lookup)
    }
    val partyLabel = if (isCurrent) null else LocalStreamHighlight.current(stream)
    val cardShape = RoundedCornerShape(12.dp)
    var cardPositionInRoot by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .shadow(
                elevation = 2.dp,
                shape = cardShape,
                ambientColor = Color.Black.copy(alpha = 0.04f),
                spotColor = Color.Black.copy(alpha = 0.04f),
            )
            .clip(cardShape)
            .background(
                if (isCurrent) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                } else {
                    Color.White.copy(alpha = 0.05f)
                },
            )
            .then(
                if (isCurrent || outlined) {
                    Modifier.border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.52f),
                        shape = cardShape,
                    )
                } else {
                    Modifier
                },
            )
            .then(
                if (isDesktop) {
                    Modifier.onGloballyPositioned { coordinates ->
                        cardPositionInRoot = coordinates.positionInRoot()
                    }
                } else {
                    Modifier
                },
            )
            .nuvioFocusBorder(cardShape)
            .combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = if (isDesktop) null else onLongClick,
            )
            .secondaryClickAt(
                if (isDesktop && enabled && onSecondaryClick != null) {
                    { localPosition -> onSecondaryClick(cardPositionInRoot + localPosition) }
                } else {
                    null
                },
            )
            .padding(14.dp),
    ) {
        val narrow = maxWidth < NarrowCardWidth
        val labels: @Composable () -> Unit = {
            if (isCurrent && !currentLabel.isNullOrBlank()) CurrentStreamBadge(label = currentLabel)
            if (partyLabel != null) {
                Text(
                    text = partyLabel,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!model.fallback) {
                ResolutionTile(model)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (model.fallback) {
                    FallbackBody(stream, labels)
                } else {
                    StructuredBody(model, labels)
                }
                if (narrow) {
                    NarrowStatsRow(stream, model, showAddonLogo)
                }
            }
            if (!narrow) {
                StatsColumn(model)
                SourceColumn(stream, model, showAddonLogo)
            }
        }
    }
}

// A large pack takes long to compile, so a card never compiles it on the main thread: it uses the filters
// the stream presentation compiled already, or compiles them in the background and fills its slots after.
@Composable
private fun rememberStreamBadgeSlotIndex(rules: StreamBadgeRules): StreamBadgeSlotIndex {
    StreamBadgePresentation.compiledLookupFiltersOrNull(rules)?.let { return slotIndexFor(it) }
    val filters by produceState<List<CompiledStreamBadgeFilter>?>(initialValue = null, rules) {
        value = withContext(Dispatchers.Default) { StreamBadgePresentation.lookupFilters(rules) }
    }
    return slotIndexFor(filters ?: emptyList())
}

@Composable
private fun ResolutionTile(model: StreamCardModel) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.width(TileWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val badge = model.resolutionBadge
        if (badge != null) {
            StreamBadgeImage(badge = badge)
        } else {
            val color = when (model.resolutionTier) {
                "UHD" -> TierGold
                "QHD", "FHD" -> TierBlue
                null -> tokens.colors.textMuted
                else -> tokens.colors.textSecondary
            }
            Text(
                text = model.resolutionText ?: "?",
                color = color,
                fontSize = if ((model.resolutionText?.length ?: 1) > 3) 17.sp else 20.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
            model.resolutionTier?.let { tier ->
                Text(text = tier, color = color.copy(alpha = 0.8f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        model.visual.forEach { CardItemChip(it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StructuredBody(model: StreamCardModel, labels: @Composable () -> Unit) {
    val tokens = MaterialTheme.nuvio
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = model.title,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 20.sp,
                letterSpacing = 0.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
        )
        model.seasonEpisode?.let { Text(text = it, fontSize = 12.sp, color = tokens.colors.textSecondary) }
        model.titleChips.forEach { CardItemChip(it) }
        labels()
    }
    model.subtitle?.let { subtitle ->
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 18.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    CardRow(stringResource(Res.string.stream_card_video), model.video)
    val audioGroups = model.audio + listOf(model.audioLangs).filter { it.isNotEmpty() }
    if (audioGroups.isNotEmpty() || model.subs.isNotEmpty()) {
        CardRow(stringResource(Res.string.stream_card_audio), audioGroups, hasTrailing = model.subs.isNotEmpty()) {
            if (model.subs.isNotEmpty()) {
                if (audioGroups.isNotEmpty()) Separator()
                Text(text = stringResource(Res.string.stream_card_subs), fontSize = 11.sp, color = tokens.colors.textMuted)
                model.subs.forEach { CardItemChip(it) }
            }
        }
    }
    CardRow(stringResource(Res.string.stream_card_release), model.release)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardRow(
    label: String,
    groups: List<List<CardItem>>,
    hasTrailing: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    if (groups.isEmpty() && !hasTrailing) return
    val tokens = MaterialTheme.nuvio
    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            modifier = Modifier.width(RowLabelWidth).padding(top = 3.dp),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = tokens.colors.textMuted,
            maxLines = 1,
        )
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            groups.forEachIndexed { index, group ->
                if (index > 0) Separator()
                group.forEach { CardItemChip(it) }
            }
            trailing()
        }
    }
}

@Composable
private fun Separator() {
    Text(text = "·", fontSize = 12.sp, color = MaterialTheme.nuvio.colors.textMuted)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FallbackBody(stream: StreamItem, labels: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stream.streamLabel,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 20.sp,
                letterSpacing = 0.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
        )
        labels()
    }
    val subtitle = stream.streamSubtitle
    if (!subtitle.isNullOrBlank()) {
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 18.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val badges = stream.badges.filter { it.imageURL.isNotBlank() || it.isLabelBadge() }
    if (badges.isNotEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            badges.forEach { CardItemChip(CardItem.Badge(it)) }
        }
    }
}

@Composable
private fun StatsColumn(model: StreamCardModel) {
    if (model.sizeBadges.isEmpty() && model.stats.isEmpty()) return
    Column(
        modifier = Modifier.width(StatsWidth),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        model.sizeBadges.forEach { CardItemChip(it) }
        model.stats.forEach { StatText(it) }
    }
}

@Composable
private fun StatText(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = MaterialTheme.nuvio.colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun SourceColumn(stream: StreamItem, model: StreamCardModel, showAddonLogo: Boolean) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.width(SourceWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (showAddonLogo && !stream.addonLogo.isNullOrBlank()) {
            AsyncImage(
                model = stream.addonLogo,
                contentDescription = stream.addonName,
                modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)),
                contentScale = ContentScale.Fit,
            )
        }
        Text(
            text = stream.addonName,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = tokens.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        SourceItems(model)
    }
}

@Composable
private fun SourceItems(model: StreamCardModel) {
    model.innerAddon?.let { CardItemChip(it) }
    model.type?.let { CardItemChip(CardItem.Text(it)) }
    if (model.delivery.isNotEmpty()) {
        model.delivery.forEach { CardItemChip(it) }
    } else {
        model.readyPill?.let { ReadyPill(it) }
    }
    model.service?.let { service ->
        Text(text = service, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.nuvio.colors.textSecondary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NarrowStatsRow(stream: StreamItem, model: StreamCardModel, showAddonLogo: Boolean) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        model.sizeBadges.forEach { CardItemChip(it) }
        model.stats.forEach { StatText(it) }
        if (showAddonLogo && !stream.addonLogo.isNullOrBlank()) {
            AsyncImage(
                model = stream.addonLogo,
                contentDescription = stream.addonName,
                modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)),
                contentScale = ContentScale.Fit,
            )
        }
        StatText(stream.addonName)
        SourceItems(model)
    }
}

@Composable
private fun ReadyPill(ready: Boolean) {
    val tokens = MaterialTheme.nuvio
    val color = if (ready) tokens.colors.success else tokens.colors.danger
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.18f))
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = stringResource(if (ready) Res.string.stream_card_ready else Res.string.stream_card_not_ready),
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun CardItemChip(item: CardItem) {
    when (item) {
        is CardItem.Badge -> if (item.badge.isLabelBadge()) {
            StreamLabelBadge(badge = item.badge)
        } else {
            StreamBadgeImage(badge = item.badge)
        }
        is CardItem.Text -> StreamTextChip(text = usenetBadgeText(item.text))
    }
}

@Composable
internal fun StreamCardSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        SkeletonBlock(modifier = Modifier.fillMaxWidth(0.55f), height = 14.dp, cornerRadius = 4.dp)
        SkeletonBlock(modifier = Modifier.fillMaxWidth(0.85f), height = 10.dp, cornerRadius = 4.dp)
    }
}

@Composable
private fun CurrentStreamBadge(label: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
