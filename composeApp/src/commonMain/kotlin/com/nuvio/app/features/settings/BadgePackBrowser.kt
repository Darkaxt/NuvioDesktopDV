package com.nuvio.app.features.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.core.sync.AccountWrites
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioDropdownChip
import com.nuvio.app.core.ui.NuvioDropdownOption
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.streams.BadgePack
import com.nuvio.app.features.streams.BadgePackCatalog
import com.nuvio.app.features.streams.BadgePackFilter
import com.nuvio.app.features.streams.BadgePackSort
import com.nuvio.app.features.streams.BadgePackType
import com.nuvio.app.features.streams.PlayerBadgeMode
import com.nuvio.app.features.streams.StreamBadge
import com.nuvio.app.features.streams.StreamBadgeChip
import com.nuvio.app.features.streams.StreamBadgeChipSize
import com.nuvio.app.features.streams.StreamBadgeFilter
import com.nuvio.app.features.streams.StreamBadgeImport
import com.nuvio.app.features.streams.StreamBadgeSettingsRepository
import com.nuvio.app.features.streams.StreamBadgeSize
import com.nuvio.app.features.streams.StreamBadgeSlots
import com.nuvio.app.features.streams.StreamLabelBadge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.badge_browser_by
import nuvio.composeapp.generated.resources.badge_browser_category_all
import nuvio.composeapp.generated.resources.badge_browser_category_title
import nuvio.composeapp.generated.resources.badge_browser_count
import nuvio.composeapp.generated.resources.badge_browser_coverage
import nuvio.composeapp.generated.resources.badge_browser_empty
import nuvio.composeapp.generated.resources.badge_browser_failed
import nuvio.composeapp.generated.resources.badge_browser_filter_animated
import nuvio.composeapp.generated.resources.badge_browser_filter_images
import nuvio.composeapp.generated.resources.badge_browser_filter_light
import nuvio.composeapp.generated.resources.badge_browser_filter_text
import nuvio.composeapp.generated.resources.badge_browser_in_use
import nuvio.composeapp.generated.resources.badge_browser_loading
import nuvio.composeapp.generated.resources.badge_browser_manual_hint
import nuvio.composeapp.generated.resources.badge_browser_manual_label
import nuvio.composeapp.generated.resources.badge_browser_preview_all
import nuvio.composeapp.generated.resources.badge_browser_remove
import nuvio.composeapp.generated.resources.badge_browser_search
import nuvio.composeapp.generated.resources.badge_browser_sort_az
import nuvio.composeapp.generated.resources.badge_browser_sort_fewest
import nuvio.composeapp.generated.resources.badge_browser_sort_most
import nuvio.composeapp.generated.resources.badge_browser_sort_popular
import nuvio.composeapp.generated.resources.badge_browser_sort_title
import nuvio.composeapp.generated.resources.badge_browser_title_list
import nuvio.composeapp.generated.resources.badge_browser_title_player
import nuvio.composeapp.generated.resources.badge_browser_type_all
import nuvio.composeapp.generated.resources.badge_browser_type_title
import nuvio.composeapp.generated.resources.badge_browser_use
import nuvio.composeapp.generated.resources.badge_preview_count
import nuvio.composeapp.generated.resources.badge_preview_disabled_note
import nuvio.composeapp.generated.resources.settings_fusion_badge_group_title
import nuvio.composeapp.generated.resources.settings_fusion_badge_other_group_title
import nuvio.composeapp.generated.resources.settings_fusion_badge_preview_empty
import nuvio.composeapp.generated.resources.settings_stream_badges_in_player_description
import nuvio.composeapp.generated.resources.settings_stream_player_badges_choose
import nuvio.composeapp.generated.resources.settings_stream_player_badges_choose_description
import nuvio.composeapp.generated.resources.settings_stream_player_badges_off
import nuvio.composeapp.generated.resources.settings_stream_player_badges_same
import nuvio.composeapp.generated.resources.settings_stream_player_badges_title
import org.jetbrains.compose.resources.stringResource

internal enum class BadgePackTarget { LIST, PLAYER }

private val BrowserMaxWidth = 1400.dp
private val PackCardMinWidth = 400.dp
private val BrowserChromeHeight = 300.dp
private val BrowserMinGridHeight = 240.dp
private val BrowserMaxGridHeight = 900.dp
private val PreviewChromeHeight = 220.dp
private const val CARD_PREVIEW_LIMIT = 10

// Badges in the browser are drawn large and the same size whatever the stream list uses, so packs compare fairly.
private val BrowserChipSize = StreamBadgeChipSize.stream(StreamBadgeSize.LARGE)

/** The URL of the pack [target] shows now, which the browser marks as in use. */
private fun StreamBadgeSlots.urlInUse(target: BadgePackTarget): String? = when (target) {
    BadgePackTarget.LIST -> listImport?.sourceUrl
    BadgePackTarget.PLAYER -> when (playerMode) {
        PlayerBadgeMode.OWN_PACK -> playerOwnImport?.sourceUrl
        PlayerBadgeMode.SAME_AS_LIST -> listImport?.sourceUrl
        PlayerBadgeMode.OFF -> null
    }
}

private fun apply(target: BadgePackTarget, import: StreamBadgeImport) = when (target) {
    BadgePackTarget.LIST -> StreamBadgeSettingsRepository.useListPack(import)
    BadgePackTarget.PLAYER -> StreamBadgeSettingsRepository.usePlayerPack(import)
}

@Composable
internal fun PlayerBadgesDialog(
    slots: StreamBadgeSlots,
    onChoosePack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val mode = slots.playerMode
    DialogSurface(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.settings_stream_player_badges_title),
        message = stringResource(Res.string.settings_stream_badges_in_player_description),
    ) {
        DialogOption(
            text = stringResource(Res.string.settings_stream_player_badges_off),
            selected = mode == PlayerBadgeMode.OFF,
            onClick = {
                StreamBadgeSettingsRepository.setPlayerOff()
                onDismiss()
            },
        )
        DialogOption(
            text = stringResource(Res.string.settings_stream_player_badges_same),
            selected = mode == PlayerBadgeMode.SAME_AS_LIST,
            onClick = {
                StreamBadgeSettingsRepository.setPlayerSameAsList()
                onDismiss()
            },
        )
        slots.playerOwnImport?.let { own ->
            DialogOption(text = own.label, selected = true, onClick = onDismiss)
        }
        DialogOption(
            text = stringResource(Res.string.settings_stream_player_badges_choose),
            description = stringResource(Res.string.settings_stream_player_badges_choose_description),
            selected = false,
            onClick = onChoosePack,
        )
        DialogButtons {
            DialogButton(text = stringResource(Res.string.action_close), onClick = onDismiss)
        }
    }
}

@Composable
internal fun BadgePackBrowserDialog(
    target: BadgePackTarget,
    slots: StreamBadgeSlots,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val scope = rememberCoroutineScope()
    var packs by remember { mutableStateOf<List<BadgePack>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(BadgePackSort.MOST_BADGES) }
    var type by rememberSaveable { mutableStateOf(BadgePackType.ALL) }
    var category by rememberSaveable { mutableStateOf("") }
    var manualUrl by rememberSaveable { mutableStateOf("") }
    var busyUrl by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<StreamBadgeImport?>(null) }
    val fetched = remember { mutableStateMapOf<String, StreamBadgeImport>() }
    val inUse = slots.urlInUse(target)
    val gridState = rememberLazyGridState()
    val inUseFocus = remember { FocusRequester() }
    var revealedInUse by remember { mutableStateOf(false) }

    LaunchedEffect(loadAttempt) {
        loadError = null
        try {
            packs = BadgePackCatalog.load()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            loadError = error.message ?: error::class.simpleName.orEmpty()
        }
    }

    // Fetches the pack once, then hands it to [then]: use it, or preview all of its badges.
    fun withPack(url: String, name: String, then: (StreamBadgeImport) -> Unit) {
        val key = url.trim()
        fetched[key]?.let { return then(it) }
        val account = AccountWrites.ticket()
        scope.launch {
            busyUrl = key
            actionError = null
            try {
                val import = StreamBadgeSettingsRepository.fetchPack(key, name)
                fetched[key] = import
                AccountWrites.write(account) { then(import) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                actionError = error.message ?: error::class.simpleName.orEmpty()
            } finally {
                busyUrl = null
            }
        }
    }

    fun use(import: StreamBadgeImport) {
        apply(target, import)
        onDismiss()
    }

    DialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.padding(NuvioTokens.Space.s24),
        title = stringResource(
            if (target == BadgePackTarget.LIST) Res.string.badge_browser_title_list else Res.string.badge_browser_title_player,
        ),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        maxWidth = BrowserMaxWidth,
    ) {
        val sortLabels = mapOf(
            BadgePackSort.MOST_BADGES to stringResource(Res.string.badge_browser_sort_most),
            BadgePackSort.POPULAR to stringResource(Res.string.badge_browser_sort_popular),
            BadgePackSort.FEWEST to stringResource(Res.string.badge_browser_sort_fewest),
            BadgePackSort.AZ to stringResource(Res.string.badge_browser_sort_az),
        )
        val typeLabels = mapOf(
            BadgePackType.ALL to stringResource(Res.string.badge_browser_type_all),
            BadgePackType.IMAGES to stringResource(Res.string.badge_browser_filter_images),
            BadgePackType.TEXT to stringResource(Res.string.badge_browser_filter_text),
            BadgePackType.ANIMATED to stringResource(Res.string.badge_browser_filter_animated),
            BadgePackType.LIGHT to stringResource(Res.string.badge_browser_filter_light),
        )
        val allCategories = stringResource(Res.string.badge_browser_category_all)
        val categories = remember(packs) { packs?.let(BadgePackCatalog::categories).orEmpty() }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text(stringResource(Res.string.badge_browser_search)) },
            )
            NuvioDropdownChip(
                title = stringResource(Res.string.badge_browser_sort_title),
                label = sortLabels.getValue(sort),
                selectedKey = sort.name,
                options = sortLabels.map { (key, label) -> NuvioDropdownOption(key.name, label) },
                onSelected = { option -> sort = BadgePackSort.valueOf(option.key) },
                focusId = "badge_browser_sort",
            )
            NuvioDropdownChip(
                title = stringResource(Res.string.badge_browser_type_title),
                label = typeLabels.getValue(type),
                selectedKey = type.name,
                options = typeLabels.map { (key, label) -> NuvioDropdownOption(key.name, label) },
                onSelected = { option -> type = BadgePackType.valueOf(option.key) },
                focusId = "badge_browser_type",
            )
            NuvioDropdownChip(
                title = stringResource(Res.string.badge_browser_category_title),
                label = category.ifBlank { allCategories },
                selectedKey = category,
                options = listOf(NuvioDropdownOption("", allCategories)) + categories.map { NuvioDropdownOption(it, it) },
                onSelected = { option -> category = option.key },
                enabled = categories.isNotEmpty(),
                focusId = "badge_browser_category",
            )
        }

        val loaded = packs
        val error = loadError
        when {
            error != null -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
            ) {
                Text(
                    text = stringResource(Res.string.badge_browser_failed, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.danger,
                    modifier = Modifier.weight(1f),
                )
                DialogButton(text = stringResource(Res.string.action_retry), onClick = { loadAttempt++ })
            }
            loaded == null -> Text(
                text = stringResource(Res.string.badge_browser_loading),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
            else -> {
                val shown = remember(loaded, query, type, category, sort) {
                    BadgePackFilter(query = query, type = type, category = category, sort = sort).apply(loaded)
                }
                // The browser opens on the pack in use: scrolled to, outlined and focused.
                LaunchedEffect(shown) {
                    if (revealedInUse) return@LaunchedEffect
                    revealedInUse = true
                    val index = shown.indexOfFirst { it.url.equals(inUse, ignoreCase = true) }
                    if (index < 0) return@LaunchedEffect
                    gridState.scrollToItem(index)
                    withFrameNanos { }
                    runCatching { inUseFocus.requestFocus() }
                }
                Text(
                    text = if (shown.isEmpty()) {
                        stringResource(Res.string.badge_browser_empty)
                    } else {
                        stringResource(Res.string.badge_browser_count, shown.size)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                )
                // The grid takes the room the window leaves after the toolbar, the URL row and the buttons.
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val gridHeight = (maxHeight - BrowserChromeHeight).coerceIn(BrowserMinGridHeight, BrowserMaxGridHeight)
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = PackCardMinWidth),
                        state = gridState,
                        modifier = Modifier.fillMaxWidth().heightIn(max = gridHeight),
                        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.listGap),
                        verticalArrangement = Arrangement.spacedBy(tokens.spacing.listGap),
                    ) {
                        gridItems(items = shown, key = { it.id }) { pack ->
                            val packInUse = pack.url.equals(inUse, ignoreCase = true)
                            BadgePackCard(
                                pack = pack,
                                inUse = packInUse,
                                focusRequester = inUseFocus.takeIf { packInUse },
                                busy = busyUrl == pack.url,
                                enabled = busyUrl == null,
                                onPreview = { withPack(pack.url, pack.name) { preview = it } },
                                onUse = { withPack(pack.url, pack.name, ::use) },
                            )
                        }
                    }
                }
            }
        }

        Text(
            text = stringResource(Res.string.badge_browser_manual_hint),
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textSecondary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
        ) {
            OutlinedTextField(
                value = manualUrl,
                onValueChange = {
                    manualUrl = it
                    actionError = null
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(Res.string.badge_browser_manual_label)) },
                enabled = busyUrl == null,
            )
            DialogButton(
                text = stringResource(Res.string.badge_browser_preview_all),
                onClick = { withPack(manualUrl, "") { preview = it } },
                enabled = manualUrl.isNotBlank() && busyUrl == null,
            )
            DialogButton(
                text = stringResource(Res.string.badge_browser_use),
                onClick = { withPack(manualUrl, "", ::use) },
                enabled = manualUrl.isNotBlank() && busyUrl == null,
                loading = busyUrl != null && busyUrl == manualUrl.trim(),
                style = DialogButtonStyle.Primary,
            )
        }
        actionError?.let { message ->
            Text(text = message, style = MaterialTheme.typography.bodySmall, color = tokens.colors.danger)
        }
        DialogButtons {
            if (target == BadgePackTarget.LIST && slots.listImport != null) {
                DialogButton(
                    text = stringResource(Res.string.badge_browser_remove),
                    onClick = {
                        StreamBadgeSettingsRepository.removeListPack()
                        onDismiss()
                    },
                    style = DialogButtonStyle.Destructive,
                )
            }
            DialogButton(text = stringResource(Res.string.action_close), onClick = onDismiss)
        }
    }

    preview?.let { import ->
        BadgePackPreviewDialog(
            import = import,
            inUse = import.sourceUrl.equals(inUse, ignoreCase = true),
            onUse = {
                preview = null
                use(import)
            },
            onDismiss = { preview = null },
        )
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun BadgePackCard(
    pack: BadgePack,
    inUse: Boolean,
    focusRequester: FocusRequester?,
    busy: Boolean,
    enabled: Boolean,
    onPreview: () -> Unit,
    onUse: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val demo = pack.demo?.takeIf { it.badges.isNotEmpty() }
    val sample = demo?.badges ?: pack.preview
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = tokens.shapes.compactCard,
        color = if (inUse) tokens.colors.overlaySelected else tokens.colors.surfaceCard,
        border = if (inUse) BorderStroke(2.dp, tokens.colors.accent) else null,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(NuvioTokens.Space.s14),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            Text(
                text = pack.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = tokens.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOf(stringResource(Res.string.badge_browser_by, pack.creator), pack.note)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(Res.string.badge_browser_coverage, pack.badgeCount, pack.groupCount),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = tokens.colors.textSecondary,
            )
            if (pack.groupNames.isNotEmpty()) {
                Text(
                    text = pack.groupNames.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            demo?.let {
                Text(
                    text = it.release,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = tokens.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (sample.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
                    verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
                ) {
                    sample.take(CARD_PREVIEW_LIMIT).forEach { badge ->
                        StreamBadgeChip(
                            imageURL = badge.imageUrl,
                            name = badge.name,
                            tagColor = "",
                            tagStyle = "",
                            borderColor = "",
                            size = BrowserChipSize,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap, Alignment.End),
            ) {
                DialogButton(
                    text = stringResource(Res.string.badge_browser_preview_all),
                    onClick = onPreview,
                    modifier = focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier,
                    enabled = enabled,
                )
                DialogButton(
                    text = stringResource(if (inUse) Res.string.badge_browser_in_use else Res.string.badge_browser_use),
                    onClick = onUse,
                    enabled = enabled && !inUse,
                    loading = busy,
                    style = DialogButtonStyle.Primary,
                )
            }
        }
    }
}

/** Every badge in the pack, image and text, grouped as the pack groups them. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun BadgePackPreviewDialog(
    import: StreamBadgeImport,
    inUse: Boolean,
    onUse: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val sections = badgePreviewSections(import)
    val chipSize = BrowserChipSize

    DialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.padding(NuvioTokens.Space.s24),
        title = import.label,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        maxWidth = BrowserMaxWidth,
    ) {
        Text(
            text = import.sourceUrl,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(Res.string.badge_preview_count, import.filters.size, sections.size),
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textSecondary,
        )
        if (import.filters.any { !it.isEnabled }) {
            Text(
                text = stringResource(Res.string.badge_preview_disabled_note),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
        }
        if (sections.isEmpty()) {
            Text(
                text = stringResource(Res.string.settings_fusion_badge_preview_empty),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val listHeight = (maxHeight - PreviewChromeHeight).coerceIn(BrowserMinGridHeight, BrowserMaxGridHeight)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = listHeight),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.railGap),
            ) {
                items(items = sections, key = { it.id }) { section ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
                    ) {
                        Text(
                            text = "${section.title} (${section.filters.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s5),
                            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s5),
                        ) {
                            section.filters.forEach { filter ->
                                val fade = Modifier.alpha(if (filter.isEnabled) 1f else 0.4f)
                                Row(modifier = fade) {
                                    if (filter.imageURL.isNotBlank()) {
                                        StreamBadgeChip(
                                            imageURL = filter.imageURL,
                                            name = filter.name,
                                            tagColor = filter.tagColor,
                                            tagStyle = filter.tagStyle,
                                            borderColor = filter.borderColor,
                                            size = chipSize,
                                        )
                                    } else {
                                        StreamLabelBadge(filter.toLabelBadge(), chipSize)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
        DialogButtons {
            if (onUse != null) {
                DialogButton(
                    text = stringResource(if (inUse) Res.string.badge_browser_in_use else Res.string.badge_browser_use),
                    onClick = onUse,
                    enabled = !inUse,
                    style = DialogButtonStyle.Primary,
                )
            }
            DialogButton(text = stringResource(Res.string.action_close), onClick = onDismiss)
        }
    }
}

private fun StreamBadgeFilter.toLabelBadge() = StreamBadge(
    name = name,
    imageURL = "",
    tagColor = tagColor,
    tagStyle = tagStyle,
    textColor = textColor,
    borderColor = borderColor,
)

private data class BadgePreviewSection(
    val id: String,
    val title: String,
    val filters: List<StreamBadgeFilter>,
)

@Composable
private fun badgePreviewSections(import: StreamBadgeImport): List<BadgePreviewSection> {
    val filters = import.filters
    if (filters.isEmpty()) return emptyList()

    val filtersByGroupId = filters.groupBy { it.groupId }
    val usedGroupIds = mutableSetOf<String>()
    val sections = mutableListOf<BadgePreviewSection>()
    import.groups.forEachIndexed { index, group ->
        val groupFilters = filtersByGroupId[group.id].orEmpty()
        if (groupFilters.isNotEmpty() && usedGroupIds.add(group.id)) {
            val fallbackTitle = stringResource(Res.string.settings_fusion_badge_group_title, index + 1)
            sections += BadgePreviewSection(
                id = group.id.ifBlank { "group-$index" },
                title = group.name.ifBlank { fallbackTitle },
                filters = groupFilters,
            )
        }
    }

    val ungroupedFilters = filters.filter { it.groupId !in usedGroupIds }
    if (ungroupedFilters.isNotEmpty()) {
        sections += BadgePreviewSection(
            id = "other",
            title = stringResource(Res.string.settings_fusion_badge_other_group_title),
            filters = ungroupedFilters,
        )
    }
    return sections
}
