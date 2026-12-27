package com.nuvio.app.features.translation

import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommentTranslationsTest {
    private class FakeTranslator(
        override val languages: List<String> = listOf("en", "ml", "pt", "de", "zh-Hans", "zh-Hant"),
    ) : OnDeviceTranslator {
        val saved = mutableMapOf<String, String>()
        val translated = mutableListOf<String>()
        var prepared = 0
        var ready = true
        var offline = false
        var gate: CompletableDeferred<Unit>? = null
        var packs: CompletableDeferred<Unit>? = null
        override fun languageName(code: String) = code
        override fun appLanguage() = "en-GB"
        override fun loadSetting(key: String) = saved[key]
        override fun saveSetting(key: String, value: String) { saved[key] = value }
        override suspend fun isReady(from: String, to: String) = ready
        override suspend fun prepare(from: String, to: String) {
            prepared++
            packs?.await()
            if (offline) error("offline")
            ready = true
        }
        override suspend fun translate(text: String, from: String, to: String): String {
            gate?.await()
            translated += text
            return "$from>$to:$text"
        }
    }

    @Test
    fun theLettersOverruleAWrongTag() {
        assertEquals("ml", CommentLanguage.of("en", "നല്ല സിനിമ, really"))
        assertEquals("pt", CommentLanguage.of("pt", "Que filme bom"))
        assertEquals("zh-Hant", CommentLanguage.of("zh-TW", "很好看的電影"))
        assertEquals("ja", CommentLanguage.of(null, "素晴らしい映画"))
        assertEquals("uk", CommentLanguage.of("uk", "Чудовий фільм"))
        assertNull(CommentLanguage.of("ml", "nalla cinema aanu"), "a transcription is not Malayalam to a translator")
        assertNull(CommentLanguage.of(null, "Que filme bom"))
        assertNull(CommentLanguage.of("en", "10/10 😍 https://example.com/പടം"))
    }

    @Test
    fun onlyForeignCommentsAreTranslated() {
        val translations = CommentTranslations(FakeTranslator())
        assertEquals(LanguagePair("pt", "en"), translations.pairFor("pt", "Que filme bom"))
        assertNull(translations.pairFor("en", "What a film"))
        assertNull(translations.pairFor("xx", "Unknown language"))
        translations.change(CommentTranslationSettings(target = "de", untranslated = setOf("pt")))
        assertNull(translations.pairFor("pt-BR", "Que filme bom"))
        assertEquals(LanguagePair("en", "de"), translations.pairFor("en", "What a film"))
        translations.change(CommentTranslationSettings(target = "zh-Hant"))
        assertNull(translations.pairFor("zh", "很好看的电影"), "both scripts are one language to its reader")
        translations.change(CommentTranslationSettings(enabled = false))
        assertNull(translations.pairFor("pt", "Que filme bom"))
    }

    @Test
    fun theSettingsAreKept() {
        val translator = FakeTranslator()
        val settings = CommentTranslationSettings(enabled = false, target = "de", untranslated = setOf("pt", "ml"))
        CommentTranslations(translator).change(settings)
        assertEquals(settings, CommentTranslations(translator).settings.value)
    }

    @Test
    fun aTextIsTranslatedOncePerTextAndLanguages() = runTest {
        val translator = FakeTranslator()
        val translations = CommentTranslations(translator)
        val pair = LanguagePair("pt", "en")
        assertEquals("pt>en:bom", translations.translate("bom", pair))
        assertEquals("pt>en:bom", translations.translate("bom", pair))
        translations.translate("bom, editado", pair)
        translations.translate("bom", LanguagePair("pt", "de"))
        assertEquals(listOf("bom", "bom, editado", "bom"), translator.translated)
        assertNull(translations.known("bom", LanguagePair("de", "en")))
    }

    @Test
    fun aCommentScrolledPastIsNotTranslated() = runTest {
        val translator = FakeTranslator().apply { gate = CompletableDeferred() }
        val translations = CommentTranslations(translator)
        val pair = LanguagePair("pt", "en")
        val first = async { translations.translate("um", pair) }
        val passed = async { translations.translate("dois", pair) }
        val last = async { translations.translate("tres", pair) }
        testScheduler.runCurrent()
        passed.cancel()
        translator.gate!!.complete(Unit)
        first.await()
        last.await()
        assertEquals(listOf("um", "tres"), translator.translated)
    }

    @Test
    fun aMissingPackIsTriedAgainOnlyWhenAsked() = runTest {
        val translator = FakeTranslator().apply { ready = false; offline = true }
        val translations = CommentTranslations(translator)
        val pair = LanguagePair("ml", "en")
        assertFailsWith<IllegalStateException> { translations.translate("a", pair) }
        assertFailsWith<IllegalStateException> { translations.translate("b", pair) }
        assertEquals(1, translator.prepared)
        translator.offline = false
        translations.retry(pair)
        assertEquals("ml>en:a", translations.translate("a", pair))
    }

    @Test
    fun linesAndEmojiStayWhereTheyAre() {
        val text = "Que filme! 😍😍\n\n\"The Dark Knight\" ❤️ é melhor. 10/10\n@ana"
        val pieces = translationPieces(text, "pt")
        assertEquals(text, pieces.joinToString("") { it.text })
        assertEquals(listOf("Que filme!", "\"The Dark Knight\"", "é melhor. 10/10"), pieces.filter { it.translate }.map { it.text })
        assertTrue(translationPieces("10/10… 👍", "pt").none { it.translate })
        assertTrue(translationPieces("", "pt").isEmpty())
    }

    @Test
    fun inAMixedCommentOnlyTheForeignPartIsTranslated() {
        val text = "An exceptionally good movie! 🎬 നല്ല സിനിമ (#Oppenheimer, @ana.b).\n\"The Dark Knight\" കണ്ടു. Oscar കിട്ടും"
        assertEquals("ml", CommentLanguage.of("ml", text))
        assertEquals("ml", CommentLanguage.of("ml", "An exceptionally good movie! 🎬 നല്ല സിനിമ"))
        val pieces = translationPieces(text, "ml")
        assertEquals(text, pieces.joinToString("") { it.text })
        val translated = pieces.filter { it.translate }.map { it.text }
        assertEquals(listOf("നല്ല സിനിമ (", "കണ്ടു. Oscar കിട്ടും"), translated)
        assertEquals(listOf("Vejam", "agora"), translationPieces("Vejam https://example.com/a agora", "pt").filter { it.translate }.map { it.text })
    }

    @Test
    fun textRightAfterAReferenceIsTranslated() {
        fun translated(tag: String, text: String): List<String> {
            val from = assertNotNull(CommentLanguage.of(tag, text), text)
            val pieces = translationPieces(text, from)
            assertEquals(text, pieces.joinToString("") { it.text })
            return pieces.filter { it.translate }.map { it.text }
        }
        assertEquals(listOf("，真的很好看！"), translated("zh", "#Dune，真的很好看！"))
        assertEquals(listOf("真的很好看"), translated("zh", "#Dune真的很好看"))
        assertEquals(listOf("真的很好看"), translated("zh", "@ana.b真的很好看"))
        assertEquals(listOf("，真的很好看"), translated("zh", "https://example.com/a，真的很好看"))
        assertEquals(listOf("ഗംഭീരം!"), translated("ml", "#Film🎬ഗംഭീരം!"))
        assertEquals(listOf("അവന്\u200D വന്നു"), translated("ml", "അവന്\u200D വന്നു 👨\u200D👩\u200D👧"))
        listOf("zh" to "#沙丘", "ml" to "#ഗംഭീരം 🎬 @ana", "zh" to "https://example.com/沙丘").forEach { (tag, text) ->
            assertNull(CommentLanguage.of(tag, text), text)
        }
    }

    @Test
    fun numbersAndUnsupportedLanguagesCauseNoWork() {
        assertNull(CommentLanguage.of("ar", "١٢٣ 😍"))
        assertNull(CommentLanguage.of("pt", "#filme @ana"))
        val translations = CommentTranslations(FakeTranslator(listOf("en", "ru", "hi", "pt")))
        assertNull(translations.pairFor("mk", "Одличен филм"), "Macedonian is not Russian")
        assertNull(translations.pairFor("ne", "राम्रो चलचित्र"), "Nepali is not Hindi")
        assertEquals("ru", translations.pairFor("en", "Отличный фильм")?.from)
    }

    @Test
    fun aReaderWhoLeftDuringTheDownloadCausesNoTranslation() = runTest {
        val translator = FakeTranslator().apply { ready = false; packs = CompletableDeferred() }
        val translations = CommentTranslations(translator)
        val reader = async { translations.translate("a", LanguagePair("ml", "en")) }
        testScheduler.runCurrent()
        assertEquals(1, translator.prepared)
        reader.cancel()
        translator.packs!!.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertTrue(translator.ready, "what was started is finished")
        assertTrue(translator.translated.isEmpty())
    }
}
