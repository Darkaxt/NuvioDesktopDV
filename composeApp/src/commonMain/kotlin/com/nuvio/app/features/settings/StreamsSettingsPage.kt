package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.streams.PlayerBadgeMode
import com.nuvio.app.features.streams.StreamBadgeSlots
import com.nuvio.app.features.streams.StreamCardFormatterKind
import com.nuvio.app.features.streams.StreamBadgeSize
import nuvio.composeapp.generated.resources.settings_stream_badge_size_title
import nuvio.composeapp.generated.resources.settings_stream_badge_size_dialog_description
import nuvio.composeapp.generated.resources.settings_stream_badge_size_small
import nuvio.composeapp.generated.resources.settings_stream_badge_size_website
import nuvio.composeapp.generated.resources.settings_stream_badge_size_large
import nuvio.composeapp.generated.resources.settings_stream_badge_size_medium
import com.nuvio.app.features.streams.StreamBadgeSettingsRepository
import com.nuvio.app.features.streams.StreamBackgroundMode
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.settings_stream_list_badges_none
import nuvio.composeapp.generated.resources.settings_stream_list_badges_title
import nuvio.composeapp.generated.resources.settings_stream_player_badges_off
import nuvio.composeapp.generated.resources.settings_stream_badges_section
import nuvio.composeapp.generated.resources.settings_stream_card_formatter_dialog_description
import nuvio.composeapp.generated.resources.settings_stream_card_formatter_none
import nuvio.composeapp.generated.resources.settings_stream_card_formatter_nuviodv
import nuvio.composeapp.generated.resources.settings_stream_card_formatter_title
import nuvio.composeapp.generated.resources.settings_stream_player_badges_same
import nuvio.composeapp.generated.resources.settings_stream_player_badges_title
import nuvio.composeapp.generated.resources.settings_stream_addon_logo_title
import nuvio.composeapp.generated.resources.settings_stream_addon_logo_description
import nuvio.composeapp.generated.resources.settings_stream_display_section
import nuvio.composeapp.generated.resources.settings_stream_background_title
import nuvio.composeapp.generated.resources.settings_stream_background_description
import nuvio.composeapp.generated.resources.settings_meta_background_mode_cinematic
import nuvio.composeapp.generated.resources.settings_meta_background_mode_normal
import org.jetbrains.compose.resources.stringResource

internal fun LazyListScope.streamsSettingsContent(isTablet: Boolean) {
    item {
        val currentSettings by remember {
            StreamBadgeSettingsRepository.ensureLoaded()
            StreamBadgeSettingsRepository.uiState
        }.collectAsStateWithLifecycle()
        val currentRules = currentSettings.rules
        val slots = StreamBadgeSlots(currentRules, currentSettings.playerBadgeSource, currentSettings.showInPlayer)
        var browserTarget by rememberSaveable { mutableStateOf<BadgePackTarget?>(null) }
        var showCardFormatterDialog by rememberSaveable { mutableStateOf(false) }
        var showBadgeSizeDialog by rememberSaveable { mutableStateOf(false) }
        var showPlayerBadgesDialog by rememberSaveable { mutableStateOf(false) }
        var showBackgroundDialog by rememberSaveable { mutableStateOf(false) }

        SettingsSection(
            title = stringResource(Res.string.settings_stream_badges_section),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_stream_badge_size_title),
                    description = streamBadgeSizeLabel(currentSettings.badgeSize),
                    isTablet = isTablet,
                    onClick = { showBadgeSizeDialog = true },
                )
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_stream_list_badges_title),
                    description = slots.listImport?.label ?: stringResource(Res.string.settings_stream_list_badges_none),
                    isTablet = isTablet,
                    onClick = { browserTarget = BadgePackTarget.LIST },
                )
                if (slots.listImport != null) {
                    SettingsNavigationRow(
                        title = stringResource(Res.string.settings_stream_player_badges_title),
                        description = when (slots.playerMode) {
                            PlayerBadgeMode.OFF -> stringResource(Res.string.settings_stream_player_badges_off)
                            PlayerBadgeMode.SAME_AS_LIST -> stringResource(Res.string.settings_stream_player_badges_same)
                            PlayerBadgeMode.OWN_PACK -> slots.playerOwnImport?.label.orEmpty()
                        },
                        isTablet = isTablet,
                        onClick = { showPlayerBadgesDialog = true },
                    )
                }
            }
        }

        Spacer(
            modifier = Modifier.height(
                if (isTablet) NuvioTokens.Space.s18 else MaterialTheme.nuvio.spacing.listGap,
            ),
        )

        SettingsSection(
            title = stringResource(Res.string.settings_stream_display_section),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                if (!isTablet) {
                    SettingsNavigationRow(
                        title = stringResource(Res.string.settings_stream_background_title),
                        description = streamBackgroundModeLabel(currentSettings.backgroundMode),
                        isTablet = false,
                        onClick = { showBackgroundDialog = true },
                    )
                }
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_stream_card_formatter_title),
                    description = streamCardFormatterLabel(currentSettings.cardFormatter),
                    isTablet = isTablet,
                    onClick = { showCardFormatterDialog = true },
                )
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_stream_addon_logo_title),
                    description = stringResource(Res.string.settings_stream_addon_logo_description),
                    checked = currentSettings.showAddonLogo,
                    isTablet = isTablet,
                    onCheckedChange = StreamBadgeSettingsRepository::setShowAddonLogo,
                )
            }
        }

        browserTarget?.let { target ->
            BadgePackBrowserDialog(
                target = target,
                slots = slots,
                onDismiss = { browserTarget = null },
            )
        }

        if (showPlayerBadgesDialog) {
            PlayerBadgesDialog(
                slots = slots,
                onChoosePack = {
                    showPlayerBadgesDialog = false
                    browserTarget = BadgePackTarget.PLAYER
                },
                onDismiss = { showPlayerBadgesDialog = false },
            )
        }

        if (showBackgroundDialog && !isTablet) {
            StreamBackgroundModeDialog(
                selectedMode = currentSettings.backgroundMode,
                onModeSelected = { mode ->
                    StreamBadgeSettingsRepository.setBackgroundMode(mode)
                    showBackgroundDialog = false
                },
                onDismiss = { showBackgroundDialog = false },
            )
        }

        if (showBadgeSizeDialog) {
            StreamBadgeSizeDialog(
                selectedSize = currentSettings.badgeSize,
                onSizeSelected = { size ->
                    StreamBadgeSettingsRepository.setBadgeSize(size)
                    showBadgeSizeDialog = false
                },
                onDismiss = { showBadgeSizeDialog = false },
            )
        }

        if (showCardFormatterDialog) {
            StreamCardFormatterDialog(
                selectedFormatter = currentSettings.cardFormatter,
                onFormatterSelected = { formatter ->
                    StreamBadgeSettingsRepository.setCardFormatter(formatter)
                    showCardFormatterDialog = false
                },
                onDismiss = { showCardFormatterDialog = false },
            )
        }
    }
}

@Composable
private fun streamBadgeSizeLabel(size: StreamBadgeSize): String =
    when (size) {
        StreamBadgeSize.SMALL -> stringResource(Res.string.settings_stream_badge_size_small)
        StreamBadgeSize.WEBSITE -> stringResource(Res.string.settings_stream_badge_size_website)
        StreamBadgeSize.MEDIUM -> stringResource(Res.string.settings_stream_badge_size_medium)
        StreamBadgeSize.LARGE -> stringResource(Res.string.settings_stream_badge_size_large)
    }

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun StreamBadgeSizeDialog(
    selectedSize: StreamBadgeSize,
    onSizeSelected: (StreamBadgeSize) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    DialogSurface(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.settings_stream_badge_size_title),
    ) {
        Text(
            text = stringResource(Res.string.settings_stream_badge_size_dialog_description),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textSecondary,
        )
        StreamBadgeSize.entries.forEach { size ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
            ) {
                RadioButton(
                    selected = size == selectedSize,
                    onClick = { onSizeSelected(size) },
                )
                Text(
                    text = streamBadgeSizeLabel(size),
                    style = MaterialTheme.typography.bodyLarge,
                    color = tokens.colors.textPrimary,
                )
            }
        }
        DialogButtons {
            DialogButton(
                text = stringResource(Res.string.action_cancel),
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun streamCardFormatterLabel(formatter: StreamCardFormatterKind): String = stringResource(
    when (formatter) {
        StreamCardFormatterKind.NUVIODV_STANDARD -> Res.string.settings_stream_card_formatter_nuviodv
        StreamCardFormatterKind.NONE -> Res.string.settings_stream_card_formatter_none
    },
)

@Composable
private fun streamBackgroundModeLabel(mode: StreamBackgroundMode): String = stringResource(
    when (mode) {
        StreamBackgroundMode.Cinematic -> Res.string.settings_meta_background_mode_cinematic
        StreamBackgroundMode.Normal -> Res.string.settings_meta_background_mode_normal
    },
)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun StreamBackgroundModeDialog(
    selectedMode: StreamBackgroundMode,
    onModeSelected: (StreamBackgroundMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    DialogSurface(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.settings_stream_background_title),
    ) {
        Text(
            text = stringResource(Res.string.settings_stream_background_description),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textSecondary,
        )
        StreamBackgroundMode.entries.forEach { mode ->
            Row(
                modifier = Modifier.fillMaxWidth().selectable(
                    selected = mode == selectedMode,
                    role = Role.RadioButton,
                    onClick = { onModeSelected(mode) },
                ).padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
            ) {
                RadioButton(selected = mode == selectedMode, onClick = null)
                Text(
                    text = streamBackgroundModeLabel(mode),
                    style = MaterialTheme.typography.bodyLarge,
                    color = tokens.colors.textPrimary,
                )
            }
        }
        DialogButtons {
            DialogButton(
                text = stringResource(Res.string.action_cancel),
                onClick = onDismiss,
            )
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun StreamCardFormatterDialog(
    selectedFormatter: StreamCardFormatterKind,
    onFormatterSelected: (StreamCardFormatterKind) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    DialogSurface(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.settings_stream_card_formatter_title),
    ) {
        Text(
            text = stringResource(Res.string.settings_stream_card_formatter_dialog_description),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textSecondary,
        )
        StreamCardFormatterKind.entries.forEach { formatter ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
            ) {
                RadioButton(
                    selected = formatter == selectedFormatter,
                    onClick = { onFormatterSelected(formatter) },
                )
                Text(
                    text = streamCardFormatterLabel(formatter),
                    style = MaterialTheme.typography.bodyLarge,
                    color = tokens.colors.textPrimary,
                )
            }
        }
        DialogButtons {
            DialogButton(
                text = stringResource(Res.string.action_cancel),
                onClick = onDismiss,
            )
        }
    }
}
