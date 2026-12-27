package com.nuvio.app.features.translation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.features.trakt.TraktCommentReview
import org.junit.Rule
import kotlin.test.Test

class CommentTranslationUiTest {
    @get:Rule
    val compose = createComposeRule()

    private class FakeTranslator : OnDeviceTranslator {
        @Volatile var ready = false
        @Volatile var offline = true
        @Volatile var app = "en"
        override val languages = listOf("en", "pt", "de")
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
