package com.nuvio.app.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.nuvio.app.features.playback.enhancements.EnhancementChoice
import com.nuvio.app.features.playback.enhancements.EnhancementChoices
import com.nuvio.app.features.playback.enhancements.EnhancementFeature
import com.nuvio.app.features.playback.enhancements.platformEnhancementChoices
import com.nuvio.app.features.player.label
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.enhancement_settings_desc
import nuvio.composeapp.generated.resources.enhancement_target_rate
import nuvio.composeapp.generated.resources.enhancement_target_rate_divided
import nuvio.composeapp.generated.resources.player_enhancements_title
import org.jetbrains.compose.resources.stringResource

/** The player's Enhancements menu choices, one row per feature; a press goes to the next choice. */
@Composable
internal fun EnhancementChoiceSection(isTablet: Boolean) {
    val store = remember { platformEnhancementChoices() } ?: return
    val choices by store.choices.collectAsState()
    SettingsSection(title = stringResource(Res.string.player_enhancements_title), isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            SettingsNavigationRow(
                title = stringResource(Res.string.player_enhancements_title),
                description = stringResource(Res.string.enhancement_settings_desc),
                enabled = false,
                isTablet = isTablet,
                onClick = {},
            )
            EnhancementFeature.entries.forEach { feature ->
                val choice = choices[feature]
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = feature.label,
                    description = choice.label(),
                    isTablet = isTablet,
                    onClick = {
                        val all = EnhancementChoice.entries
                        store.choose(feature, all[(choice.ordinal + 1) % all.size])
                    },
                )
            }
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.enhancement_target_rate),
                description = if (choices.targetDivisor == 0) {
                    EnhancementChoice.Auto.label()
                } else {
                    stringResource(Res.string.enhancement_target_rate_divided, choices.targetDivisor)
                },
                isTablet = isTablet,
                onClick = { store.chooseTargetRate((choices.targetDivisor + 1) % (EnhancementChoices.MAX_TARGET_DIVISOR + 1)) },
            )
        }
    }
}
