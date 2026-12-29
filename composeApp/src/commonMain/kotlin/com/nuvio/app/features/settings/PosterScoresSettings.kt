package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.core.poster.CustomPosterUrlResolver
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioFocusBorder
import com.nuvio.app.features.mdblist.MdbListSettingsRepository
import com.nuvio.app.features.rpdb.PosterScoresChoice
import com.nuvio.app.features.rpdb.RpdbSettingsRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_settings_page_poster_customization
import nuvio.composeapp.generated.resources.settings_custom_poster_active
import nuvio.composeapp.generated.resources.settings_poster_scores_address_hint
import nuvio.composeapp.generated.resources.settings_poster_scores_address_set
import nuvio.composeapp.generated.resources.settings_poster_scores_address_unused
import nuvio.composeapp.generated.resources.settings_poster_scores_off
import nuvio.composeapp.generated.resources.settings_poster_scores_off_description
import nuvio.composeapp.generated.resources.settings_poster_scores_own
import nuvio.composeapp.generated.resources.settings_poster_scores_own_connect
import nuvio.composeapp.generated.resources.settings_poster_scores_own_description
import nuvio.composeapp.generated.resources.settings_poster_scores_service
import nuvio.composeapp.generated.resources.settings_poster_scores_service_description
import org.jetbrains.compose.resources.stringResource

/** "Scores on posters": our own labels, a rating service, or off. */
@Composable
internal fun PosterScoresChoiceRows(choice: PosterScoresChoice, isTablet: Boolean) {
    val mdbList by remember {
        MdbListSettingsRepository.ensureLoaded()
        MdbListSettingsRepository.uiState
    }.collectAsState()
    Column(Modifier.selectableGroup()) {
        PosterScoresChoice.entries.forEachIndexed { index, option ->
            if (index > 0) SettingsGroupDivider(isTablet = isTablet)
            ChoiceRow(
                title = option.title(),
                description = when {
                    option == PosterScoresChoice.OWN_LABELS && !mdbList.isActive ->
                        stringResource(Res.string.settings_poster_scores_own_connect)
                    option == PosterScoresChoice.OWN_LABELS ->
                        stringResource(Res.string.settings_poster_scores_own_description)
                    option == PosterScoresChoice.RATING_SERVICE ->
                        stringResource(Res.string.settings_poster_scores_service_description)
                    else -> stringResource(Res.string.settings_poster_scores_off_description)
                },
                selected = option == choice,
                isTablet = isTablet,
                onSelect = { RpdbSettingsRepository.setChoice(option) },
            )
        }
    }
}

@Composable
internal fun PosterScoresChoice.title(): String = stringResource(
    when (this) {
        PosterScoresChoice.OWN_LABELS -> Res.string.settings_poster_scores_own
        PosterScoresChoice.RATING_SERVICE -> Res.string.settings_poster_scores_service
        PosterScoresChoice.OFF -> Res.string.settings_poster_scores_off
    },
)

/** Names the service of the user's own address and where to change it, without the address, which can hold a key. */
@Composable
internal fun ratingAddressText(): String {
    val pattern by remember {
        CustomPosterUrlRepository.ensureLoaded()
        CustomPosterUrlRepository.pattern
    }.collectAsState()
    val page = stringResource(Res.string.compose_settings_page_poster_customization)
    return if (CustomPosterUrlResolver.isRatingPosterPattern(pattern)) {
        stringResource(Res.string.settings_poster_scores_address_set, pattern.host(), page)
    } else {
        stringResource(Res.string.settings_poster_scores_address_hint, page)
    }
}

/** Whether the own poster address set by the user is in use, or kept for another choice. */
@Composable
internal fun posterAddressStatus(): String {
    val used by CustomPosterUrlRepository.usedPattern.collectAsState()
    val settings by RpdbSettingsRepository.uiState.collectAsState()
    return if (used.isNotBlank()) {
        "✓ ${stringResource(Res.string.settings_custom_poster_active)}"
    } else {
        stringResource(Res.string.settings_poster_scores_address_unused, settings.choice.title())
    }
}

private fun String.host(): String =
    substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@')

@Composable
private fun ChoiceRow(
    title: String,
    description: String,
    selected: Boolean,
    isTablet: Boolean,
    onSelect: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .nuvioFocusBorder(RoundedCornerShape(NuvioTokens.Radius.card))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = if (isTablet) 20.dp else 16.dp, vertical = if (isTablet) 16.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
                .widthIn(max = if (isTablet) 560.dp else Dp.Unspecified),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            Text(text = description, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted)
        }
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = tokens.colors.accent,
                unselectedColor = tokens.colors.textMuted,
            ),
        )
    }
}
