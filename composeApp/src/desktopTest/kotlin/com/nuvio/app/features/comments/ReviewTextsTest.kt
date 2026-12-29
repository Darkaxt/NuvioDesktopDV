package com.nuvio.app.features.comments

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every language that has these texts names all three sources, in whichever of its files the text is. */
class ReviewTextsTest {
    @Test
    fun reviewTextsNameAllSourcesInEveryLanguage() {
        val keys = listOf(
            "settings_trakt_comments_description",
            "settings_meta_comments_description",
            "meta_section_comments_description",
        )
        val files = File("src/commonMain/composeResources").walk()
            .filter { it.extension == "xml" && it.parentFile.name.startsWith("values") }
            .toList()
        val texts = files.flatMap { file ->
            val content = file.readText()
            keys.mapNotNull { key ->
                Regex("<string name=\"$key\">([^<]*)</string>").find(content)
                    ?.let { "${file.parentFile.name}/${file.name} $key" to it.groupValues[1] }
            }
        }
        assertTrue(texts.size > 90, "found only ${texts.size} texts")
        assertEquals(emptyList(), texts.filterNot { (_, text) -> "AniList" in text && "MyAnimeList" in text }.map { it.first })
        // The empty row may leave the sources out, but must not name Trakt alone.
        val traktOnly = files.filter { file ->
            val text = Regex("<string name=\"detail_comments_empty\">([^<]*)</string>").find(file.readText())?.groupValues?.get(1).orEmpty()
            "Trakt" in text && ("AniList" !in text || "MyAnimeList" !in text)
        }
        assertEquals(emptyList(), traktOnly.map { "${it.parentFile.name}/${it.name}" })
    }
}
