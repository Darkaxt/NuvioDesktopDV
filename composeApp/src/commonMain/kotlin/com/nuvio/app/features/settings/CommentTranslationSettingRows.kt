package com.nuvio.app.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.nuvio.app.features.translation.CommentLanguage
import com.nuvio.app.features.translation.CommentTranslations
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.settings_comment_translation
import nuvio.composeapp.generated.resources.settings_comment_translation_app_language
import nuvio.composeapp.generated.resources.settings_comment_translation_description
import nuvio.composeapp.generated.resources.settings_comment_translation_keep
import nuvio.composeapp.generated.resources.settings_comment_translation_keep_none
import nuvio.composeapp.generated.resources.settings_comment_translation_target
import org.jetbrains.compose.resources.stringResource

/** Below the switch that shows Trakt's comments; nothing where the app has no translator. */
@Composable
internal fun CommentTranslationSettingRows(isTablet: Boolean, commentsShown: Boolean) {
    val translations = CommentTranslations.shared ?: return
    val settings by translations.settings.collectAsState()
    var choosingTarget by rememberSaveable { mutableStateOf(false) }
    var choosingKept by rememberSaveable { mutableStateOf(false) }
    val name = translations.translator::languageName
    val languages = translations.translator.languages.sortedBy(name)
    val appLanguage = stringResource(
        Res.string.settings_comment_translation_app_language,
        name(CommentLanguage.packCode(translations.translator.appLanguage()) ?: "en"),
    )
    val enabled = commentsShown && settings.enabled

    SettingsGroupDivider(isTablet = isTablet)
    SettingsSwitchRow(
        title = stringResource(Res.string.settings_comment_translation),
        description = stringResource(Res.string.settings_comment_translation_description),
        checked = settings.enabled,
        enabled = commentsShown,
        isTablet = isTablet,
        onCheckedChange = { translations.change(settings.copy(enabled = it)) },
    )
    SettingsGroupDivider(isTablet = isTablet)
    SettingsNavigationRow(
        title = stringResource(Res.string.settings_comment_translation_target),
        description = settings.target?.let(name) ?: appLanguage,
        enabled = enabled,
        isTablet = isTablet,
        onClick = { choosingTarget = true },
    )
    SettingsGroupDivider(isTablet = isTablet)
    SettingsNavigationRow(
        title = stringResource(Res.string.settings_comment_translation_keep),
        description = settings.untranslated.map(name).sorted().joinToString()
            .ifEmpty { stringResource(Res.string.settings_comment_translation_keep_none) },
        enabled = enabled,
        isTablet = isTablet,
        onClick = { choosingKept = true },
    )

    if (choosingTarget) {
        SettingsChoiceDialog(
            title = stringResource(Res.string.settings_comment_translation_target),
            options = listOf<String?>(null) + languages,
            selected = settings.target,
            label = { code -> code?.let(name) ?: appLanguage },
            onSelect = {
                translations.change(settings.copy(target = it))
                choosingTarget = false
            },
            onDismiss = { choosingTarget = false },
        )
    }
    if (choosingKept) {
        val codes = languages.associateBy(name)
        StreamAutoPlayProviderSelectionDialog(
            title = stringResource(Res.string.settings_comment_translation_keep),
            allLabel = stringResource(Res.string.settings_comment_translation_keep_none),
            items = codes.keys.toList(),
            selectedItems = settings.untranslated.map(name).toSet(),
            onSelectionSaved = { names -> translations.change(settings.copy(untranslated = names.mapNotNull(codes::get).toSet())) },
            onDismiss = { choosingKept = false },
        )
    }
}
