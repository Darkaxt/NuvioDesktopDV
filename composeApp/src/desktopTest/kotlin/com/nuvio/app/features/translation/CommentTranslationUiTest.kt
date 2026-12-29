package com.nuvio.app.features.translation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertNull

class CommentTranslationUiTest {
    @get:Rule
    val compose = createComposeRule()

    private class FakeTranslator : OnDeviceTranslator {
        @Volatile var ready = false
        @Volatile var offline = true
        @Volatile var app = "en"
        override val languages = listOf("en", "pt", "de", "ru")
        override fun languageName(code: String) = code
        override fun appLanguage() = app
        override fun loadSetting(key: String): String? = null
        override fun saveSetting(key: String, value: String) = Unit
        override suspend fun isReady(from: String, to: String) = ready
        override suspend fun prepare(from: String, to: String) {
            if (offline) error("offline")
            ready = true
        }
        override suspend fun translate(text: String, from: String, to: String) = "$from>$to:$text"
    }

    private val translator = FakeTranslator()
    private val translations = CommentTranslations(translator)
    private val comment = TraktCommentReview(id = 1, authorDisplayName = "Ana", comment = "Que filme bom", language = "pt")
    private var appLanguage by mutableStateOf("en")
    private var card: TranslatedComment? = null
    private var sheet: TranslatedComment? = null

    private fun show() = compose.setContent {
        card = rememberTranslatedComment(comment, readable = true, translations = translations, appLanguage = appLanguage)
        sheet = rememberTranslatedComment(comment, readable = true, translations = translations, appLanguage = appLanguage)
    }

    @Test
    fun anotherTryInTheSheetAlsoReachesTheCard() {
        show()
        compose.waitUntil(5_000) { card?.onAction != null && sheet?.onAction != null }
        translator.offline = false
        compose.runOnIdle { sheet!!.onAction!!() }
        compose.waitUntil(5_000) { sheet?.text == "pt>en:Que filme bom" && card?.text == "pt>en:Que filme bom" }
        compose.runOnIdle { card!!.onAction!!() }
        compose.waitUntil(5_000) { sheet?.text == comment.comment && card?.text == comment.comment }
    }

    @Test
    fun onlyTraktCommentsWithoutALanguageAreGuessedFromTheirLetters() {
        translator.ready = true
        val ukrainian = TraktCommentReview(
            id = 2, authorDisplayName = "Ana", comment = "\u0426\u0435 \u0434\u0443\u0436\u0435 \u0446\u0456\u043a\u0430\u0432\u0430 \u0456\u0441\u0442\u043e\u0440\u0456\u044f",
        )
        var shown by mutableStateOf(ukrainian.copy(source = CommentSource.ANILIST))
        compose.setContent {
            card = rememberTranslatedComment(shown, readable = true, translations = translations, appLanguage = "en")
        }
        compose.runOnIdle { assertNull(card) }
        compose.runOnIdle { shown = ukrainian.copy(source = CommentSource.MYANIMELIST) }
        compose.runOnIdle { assertNull(card) }
        compose.runOnIdle { shown = ukrainian }
        compose.waitUntil(5_000) { card?.text?.startsWith("ru>en:") == true }
        compose.runOnIdle { shown = ukrainian.copy(source = CommentSource.ANILIST, language = "ru") }
        compose.waitUntil(5_000) { card?.text?.startsWith("ru>en:") == true }
    }

    @Test
    fun anotherAppLanguageTranslatesAnOpenCommentAnew() {
        translator.ready = true
        show()
        compose.waitUntil(5_000) { card?.text == "pt>en:Que filme bom" }
        compose.runOnIdle {
            translator.app = "de"
            appLanguage = "de"
        }
        compose.waitUntil(5_000) { card?.text == "pt>de:Que filme bom" && sheet?.text == "pt>de:Que filme bom" }
    }
}
