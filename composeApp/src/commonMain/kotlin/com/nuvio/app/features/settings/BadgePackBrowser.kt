package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.streams.BadgePack
import com.nuvio.app.features.streams.BadgePackCatalog
import com.nuvio.app.features.streams.BadgePackFilter
import com.nuvio.app.features.streams.BadgePackKind
import com.nuvio.app.features.streams.BadgePackScreen
import com.nuvio.app.features.streams.PlayerBadgeMode
import com.nuvio.app.features.streams.StreamBadge
import com.nuvio.app.features.streams.StreamBadgeChip
import com.nuvio.app.features.streams.StreamBadgeFilter
import com.nuvio.app.features.streams.StreamBadgeImport
import com.nuvio.app.features.streams.StreamBadgeSettingsRepository
import com.nuvio.app.features.streams.StreamBadgeSlots
import com.nuvio.app.features.streams.StreamLabelBadge
import com.nuvio.app.features.streams.rememberStreamBadgeChipSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.badge_browser_count
import nuvio.composeapp.generated.resources.badge_browser_empty
import nuvio.composeapp.generated.resources.badge_browser_failed
import nuvio.composeapp.generated.resources.badge_browser_filter_animated
import nuvio.composeapp.generated.resources.badge_browser_filter_dark
import nuvio.composeapp.generated.resources.badge_browser_filter_images
import nuvio.composeapp.generated.resources.badge_browser_filter_light
import nuvio.composeapp.generated.resources.badge_browser_filter_text
import nuvio.composeapp.generated.resources.badge_browser_in_use
import nuvio.composeapp.generated.resources.badge_browser_loading
import nuvio.composeapp.generated.resources.badge_browser_manual_hint
import nuvio.composeapp.generated.resources.badge_browser_manual_label
import nuvio.composeapp.generated.resources.badge_browser_pack_meta
import nuvio.composeapp.generated.resources.badge_browser_preview_all
import nuvio.composeapp.generated.resources.badge_browser_remove
import nuvio.composeapp.generated.resources.badge_browser_search
import nuvio.composeapp.generated.resources.badge_browser_title_list
import nuvio.composeapp.generated.resources.badge_browser_title_player
import nuvio.composeapp.generated.resources.badge_browser_use
import nuvio.composeapp.generated.resources.badge_preview_count
import nuvio.composeapp.generated.resources.badge_preview_disabled_note
import nuvio.composeapp.generated.resources.settings_fusion_badge_group_title
import nuvio.composeapp.generated.resources.settings_fusion_badge_other_group_title
import nuvio.composeapp.generated.resources.settings_fusion_badge_preview_empty
import nuvio.composeapp.generated.resources.settings_stream_player_badges_choose
import nuvio.composeapp.generated.resources.settings_stream_player_badges_choose_description
import nuvio.composeapp.generated.resources.settings_stream_badges_in_player_description
import nuvio.composeapp.generated.resources.settings_stream_player_badges_off
import nuvio.composeapp.generated.resources.settings_stream_player_badges_same
import nuvio.composeapp.generated.resources.settings_stream_player_badges_title
import org.jetbrains.compose.resources.stringResource

internal enum class BadgePackTarget { LIST, PLAYER }

private val BrowserMaxWidth = 880.dp
private const val CARD_PREVIEW_LIMIT = 14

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
@OptIn(ExperimentalLayoutApi::class)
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
    var kind by rememberSaveable { mutableStateOf(BadgePackKind.ANY) }
    var screen by rememberSaveable { mutableStateOf(BadgePackScreen.ANY) }
    var animatedOnly by rememberSaveable { mutableStateOf(false) }
    var manualUrl by rememberSaveable { mutableStateOf("") }
    var busyUrl by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<StreamBadgeImport?>(null) }
    val fetched = remember { mutableStateMapOf<String, StreamBadgeImport>() }
    val inUse = slots.urlInUse(target)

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
        scope.launch {
            busyUrl = key
            actionError = null
            try {
                val import = StreamBadgeSettingsRepository.fetchPack(key, name)
                fetched[key] = import
                then(import)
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
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(Res.string.badge_browser_search)) },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
        ) {
            ToggleChip(stringResource(Res.string.badge_browser_filter_images), kind == BadgePackKind.IMAGES) {
                kind = if (kind == BadgePackKind.IMAGES) BadgePackKind.ANY else BadgePackKind.IMAGES
            }
            ToggleChip(stringResource(Res.string.badge_browser_filter_text), kind == BadgePackKind.WITH_TEXT) {
                kind = if (kind == BadgePackKind.WITH_TEXT) BadgePackKind.ANY else BadgePackKind.WITH_TEXT
            }
            ToggleChip(stringResource(Res.string.badge_browser_filter_dark), screen == BadgePackScreen.DARK) {
                screen = if (screen == BadgePackScreen.DARK) BadgePackScreen.ANY else BadgePackScreen.DARK
            }
            ToggleChip(stringResource(Res.string.badge_browser_filter_light), screen == BadgePackScreen.LIGHT) {
                screen = if (screen == BadgePackScreen.LIGHT) BadgePackScreen.ANY else BadgePackScreen.LIGHT
            }
            ToggleChip(stringResource(Res.string.badge_browser_filter_animated), animatedOnly) {
                animatedOnly = !animatedOnly
            }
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
                val shown = BadgePackFilter(query, kind, screen, animatedOnly).apply(loaded)
                Text(
                    text = if (shown.isEmpty()) {
                        stringResource(Res.string.badge_browser_empty)
                    } else {
                        stringResource(Res.string.badge_browser_count, shown.size)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
                ) {
                    items(items = shown, key = { it.id }) { pack ->
                        BadgePackCard(
                            pack = pack,
                            inUse = pack.url.equals(inUse, ignoreCase = true),
                            busy = busyUrl == pack.url,
                            enabled = busyUrl == null,
                            onPreview = { withPack(pack.url, pack.name) { preview = it } },
                            onUse = { withPack(pack.url, pack.name, ::use) },
                        )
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
private fun ToggleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun BadgePackCard(
    pack: BadgePack,
    inUse: Boolean,
    busy: Boolean,
    enabled: Boolean,
    onPreview: () -> Unit,
    onUse: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val chipSize = rememberStreamBadgeChipSize()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = tokens.shapes.compactCard,
        color = if (inUse) tokens.colors.overlaySelected else tokens.colors.surfaceCard,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s10),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pack.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOf(
                            stringResource(Res.string.badge_browser_pack_meta, pack.creator, pack.badgeCount),
                            pack.note,
                        ).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DialogButton(
                    text = stringResource(Res.string.badge_browser_preview_all),
                    onClick = onPreview,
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
            if (pack.preview.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s5),
                    verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s5),
                ) {
                    pack.preview.take(CARD_PREVIEW_LIMIT).forEach { badge ->
                        StreamBadgeChip(
                            imageURL = badge.imageUrl,
                            name = badge.name,
                            tagColor = "",
                            tagStyle = "",
                            borderColor = "",
                            size = chipSize,
                        )
                    }
                }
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
    val chipSize = rememberStreamBadgeChipSize()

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
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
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
