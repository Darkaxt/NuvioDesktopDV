package com.nuvio.app.features.translation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Mozilla's Firefox Translations packs, one per direction, each file pinned by size and SHA-256. The list and the
 * way the program reads a pack are taken from MailCraft (https://github.com/Darkaxt/mailcraft, translate.rs).
 */
@Serializable
internal data class TranslationPack(val from: String, val to: String, val version: String, val files: List<File>) {
    @Serializable
    data class File(val kind: String, val name: String, val size: Long, val sha256: String, val location: String)

    val folder: String get() = "$from-$to-$version"

    private fun name(kind: String): String? = files.firstOrNull { it.kind == kind }?.name

    fun config(): String {
        val vocabulary = name("vocab").orEmpty()
        return """
            |relative-paths: true
            |models:
            |  - ${name("model")}
            |vocabs:
            |  - ${name("srcvocab") ?: vocabulary}
            |  - ${name("trgvocab") ?: vocabulary}
            |shortlist:
            |  - ${name("lex")}
            |  - false
            |beam-size: 1
            |normalize: 1.0
            |word-penalty: 0
            |max-length-break: 128
            |mini-batch-words: 1024
            |workspace: 128
            |max-length-factor: 2.0
            |skip-cost: true
            |cpu-threads: 0
            |quiet: true
            |quiet-translation: true
            |gemm-precision: int8shiftAlphaAll
            |alignment: soft
            |
        """.trimMargin()
    }

    fun modelInfo(): String = buildJsonObject {
        put("modelName", "$from to $to (Firefox Translations $version)")
        put("shortName", "$from-$to-nuvio")
        put("type", "tiny")
        put("src", from)
        put("trg", to)
        putJsonObject("srcTags") { put(from, from) }
        put("trgTag", to)
        put("repository", "NuvioDV")
        put("version", 1.0)
        put("API", 1.0)
    }.toString()

    companion object {
        const val CDN = "https://firefox-settings-attachments.cdn.mozilla.net/"

        val all: List<TranslationPack> by lazy {
            val text = requireNotNull(TranslationPack::class.java.getResourceAsStream("/translation/translation-packs.json")) {
                "Missing translation-packs.json"
            }.bufferedReader().use { it.readText() }
            Json.decodeFromString(text)
        }

        /** The packs that take [from] to [to]: straight, or through English. */
        fun chain(from: String, to: String, packs: List<TranslationPack> = all): List<TranslationPack>? {
            fun find(a: String, b: String) = packs.firstOrNull { it.from == a && it.to == b }
            if (from == to) return null
            find(from, to)?.let { return listOf(it) }
            if (from == ENGLISH || to == ENGLISH) return null
            return listOf(find(from, ENGLISH) ?: return null, find(ENGLISH, to) ?: return null)
        }

        const val ENGLISH = "en"
    }
}
