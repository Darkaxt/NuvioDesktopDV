package com.nuvio.app.features.translation

/** Translates on this computer; nothing of the text leaves it (docs/COMMENT_TRANSLATION_SPEC.md). */
internal interface OnDeviceTranslator {
    /** Languages it can translate between, by their pack codes ("pt", "zh-Hans"). */
    val languages: List<String>

    fun languageName(code: String): String

    /** The language the app is shown in, as a language tag. */
    fun appLanguage(): String

    fun loadSetting(key: String): String?
    fun saveSetting(key: String, value: String)

    /** True when [prepare] would have nothing to download. */
    suspend fun isReady(from: String, to: String): Boolean

    /** Downloads and checks what [from] to [to] still needs. */
    suspend fun prepare(from: String, to: String)

    suspend fun translate(text: String, from: String, to: String): String
}

/** Null where the app has no translator (everything but Windows). */
internal expect fun onDeviceTranslator(): OnDeviceTranslator?
