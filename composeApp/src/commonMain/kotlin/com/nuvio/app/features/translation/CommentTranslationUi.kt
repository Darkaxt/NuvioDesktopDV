package com.nuvio.app.features.translation

import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import kotlinx.coroutines.CancellationException
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.comment_translation_downloading
import nuvio.composeapp.generated.resources.comment_translation_failed
import nuvio.composeapp.generated.resources.comment_translation_from
import nuvio.composeapp.generated.resources.comment_translation_show
import nuvio.composeapp.generated.resources.comment_translation_show_original
import nuvio.composeapp.generated.resources.comment_translation_working
import org.jetbrains.compose.resources.stringResource

/** The text to show for a comment and what to say below it. */
internal class TranslatedComment(val text: String, val note: String, val action: String?, val onAction: (() -> Unit)?)

private sealed interface Progress {
    data object Translating : Progress
    data object Downloading : Progress
    data class Done(val text: String) : Progress
    data object Failed : Progress
}

/**
 * The translation of [comment], or null when it is shown as it is. [readable] is false while a spoiler is hidden:
 * then nothing of it is translated either. [appLanguage] changes when the user chooses another one.
 */
@Composable
internal fun rememberTranslatedComment(
    comment: TraktCommentReview,
    readable: Boolean,
    translations: CommentTranslations? = CommentTranslations.shared,
    appLanguage: Any = ThemeSettingsRepository.selectedAppLanguage.collectAsState().value,
): TranslatedComment? {
    if (translations == null || !readable) return null
    val settings by translations.settings.collectAsState()
    val target = remember(settings, appLanguage) { translations.target(settings) }
    val pair = remember(comment.comment, comment.language, comment.source, settings, target) {
        // Trakt names the language; for the others it was read from the words, and letters alone would only guess it.
        if (comment.source != CommentSource.TRAKT && comment.language == null) return@remember null
        translations.pairFor(comment.language, comment.comment, settings)
    } ?: return null
    var attempt by remember(comment.uniqueKey) { mutableStateOf(0) }
    // Remembered per text and languages, so another comment never shows the previous one's result.
    var progress by remember(comment.comment, pair) {
        mutableStateOf<Progress>(Progress.Translating)
    }
    // A result reaches every place that shows the comment, also one whose own try failed.
    val results by translations.results.collectAsState()
    val known = results[TranslationKey(comment.comment, pair)]
    LaunchedEffect(comment.comment, pair, attempt, known == null) {
        if (known != null || progress is Progress.Done) return@LaunchedEffect
        progress = try {
            progress = if (translations.isReady(pair)) Progress.Translating else Progress.Downloading
            Progress.Done(translations.translate(comment.comment, pair))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Progress.Failed
        }
    }
    val originals by translations.originals.collectAsState()
    val language = remember(pair.from, appLanguage) { translations.translator.languageName(pair.from) }
    return when (val state = known?.let { Progress.Done(it) } ?: progress) {
        is Progress.Done -> {
            val original = comment.uniqueKey in originals
            TranslatedComment(
                text = if (original) comment.comment else state.text,
                note = stringResource(Res.string.comment_translation_from, language),
                action = stringResource(if (original) Res.string.comment_translation_show else Res.string.comment_translation_show_original),
                onAction = { translations.toggleOriginal(comment.uniqueKey) },
            )
        }
        Progress.Translating -> TranslatedComment(comment.comment, stringResource(Res.string.comment_translation_working, language), null, null)
        Progress.Downloading -> TranslatedComment(comment.comment, stringResource(Res.string.comment_translation_downloading, language), null, null)
        Progress.Failed -> TranslatedComment(
            text = comment.comment,
            note = "",
            action = stringResource(Res.string.comment_translation_failed, language),
            onAction = {
                translations.retry(pair)
                attempt++
            },
        )
    }
}

/** [compact] leaves out what the comment was translated from while there is something to press. */
@Composable
internal fun CommentTranslationNote(translated: TranslatedComment, compact: Boolean, modifier: Modifier = Modifier) {
    val parts = if (compact && translated.action != null) listOf(translated.action) else listOf(translated.note, translated.action.orEmpty())
    Text(
        text = parts.filter { it.isNotEmpty() }.joinToString(" · "),
        style = MaterialTheme.typography.labelMedium,
        color = if (translated.onAction != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = translated.onAction?.let { modifier.clickable(onClick = it) } ?: modifier,
    )
}
