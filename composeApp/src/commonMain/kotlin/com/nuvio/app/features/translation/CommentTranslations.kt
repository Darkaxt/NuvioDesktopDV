package com.nuvio.app.features.translation

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

internal data class CommentTranslationSettings(
    val enabled: Boolean = true,
    /** A pack code; null follows the app's language. */
    val target: String? = null,
    /** Languages the user reads: left as they are. */
    val untranslated: Set<String> = emptySet(),
)

/** What a comment is translated from and to; null in [CommentTranslations.pairFor] when it stays as it is. */
internal data class LanguagePair(val from: String, val to: String)

/** What a translation belongs to: the exact text and languages. */
internal data class TranslationKey(val text: String, val pair: LanguagePair)

/** The translated comments of this run. Used from the main thread; the translator does its work elsewhere. */
internal class CommentTranslations(
    val translator: OnDeviceTranslator,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<CommentTranslationSettings> = _settings.asStateFlow()

    /** Comments the user wants to read in the original, in the list and in the sheet alike. */
    private val _originals = MutableStateFlow<Set<String>>(emptySet())
    val originals: StateFlow<Set<String>> = _originals.asStateFlow()

    /** The latest translations, oldest first; the list and the sheet both follow them. */
    private val _results = MutableStateFlow<Map<TranslationKey, String>>(emptyMap())
    val results: StateFlow<Map<TranslationKey, String>> = _results.asStateFlow()

    private val refused = mutableMapOf<LanguagePair, kotlin.time.TimeMark>()
    private val preparing = Mutex()
    private val translating = Mutex()

    fun target(settings: CommentTranslationSettings = _settings.value): String? =
        (settings.target ?: CommentLanguage.packCode(translator.appLanguage()))?.takeIf { it in translator.languages }

    fun pairFor(languageTag: String?, text: String, settings: CommentTranslationSettings = _settings.value): LanguagePair? {
        if (!settings.enabled) return null
        val to = target(settings) ?: return null
        val from = CommentLanguage.of(languageTag, text)?.takeIf { it in translator.languages } ?: return null
        if (CommentLanguage.same(from, to) || settings.untranslated.any { CommentLanguage.same(it, from) }) return null
        return LanguagePair(from, to)
    }

    fun known(text: String, pair: LanguagePair): String? = _results.value[TranslationKey(text, pair)]

    suspend fun isReady(pair: LanguagePair): Boolean = translator.isReady(pair.from, pair.to)

    /**
     * Waiting requests end with their caller, so a list scrolled past costs nothing; what has started is finished
     * and kept. Throws when the packs cannot be had or the translator fails.
     */
    suspend fun translate(text: String, pair: LanguagePair): String {
        known(text, pair)?.let { return it }
        if (!isReady(pair)) {
            preparing.withLock {
                currentCoroutineContext().ensureActive()
                refused[pair]?.let { if (it.elapsedNow() < RETRY_AFTER) error("The language pack is not available") }
                withContext(NonCancellable) {
                    try {
                        translator.prepare(pair.from, pair.to)
                        refused -= pair
                    } catch (failure: Exception) {
                        refused[pair] = clock.markNow()
                        throw failure
                    }
                }
            }
        }
        return translating.withLock {
            // Neither the end of a download nor a free lock notices that the reader has moved on.
            currentCoroutineContext().ensureActive()
            known(text, pair) ?: withContext(NonCancellable) {
                val translated = translator.translate(text, pair.from, pair.to)
                check(translated.isNotBlank()) { "The translation is empty" }
                _results.update { known ->
                    (known + (TranslationKey(text, pair) to translated)).let { if (it.size > KEPT) it - it.keys.first() else it }
                }
                translated
            }
        }
    }

    /** The user asked for another try. */
    fun retry(pair: LanguagePair) {
        refused -= pair
    }

    fun toggleOriginal(commentKey: String) = _originals.update { if (commentKey in it) it - commentKey else it + commentKey }

    fun change(next: CommentTranslationSettings) {
        translator.saveSetting(ENABLED, next.enabled.toString())
        translator.saveSetting(TARGET, next.target.orEmpty())
        translator.saveSetting(UNTRANSLATED, next.untranslated.sorted().joinToString(","))
        _settings.value = next
    }

    private fun loadSettings() = CommentTranslationSettings(
        enabled = translator.loadSetting(ENABLED) != "false",
        target = translator.loadSetting(TARGET)?.takeIf { it in translator.languages },
        untranslated = translator.loadSetting(UNTRANSLATED).orEmpty().split(',').filter { it in translator.languages }.toSet(),
    )

    companion object {
        private const val ENABLED = "enabled"
        private const val TARGET = "target"
        private const val UNTRANSLATED = "untranslated"
        private const val KEPT = 500
        private val RETRY_AFTER = 60.seconds

        /** Null where the app has no translator. */
        val shared: CommentTranslations? by lazy { onDeviceTranslator()?.let(::CommentTranslations) }
    }
}
