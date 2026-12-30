package com.nuvio.app.features.comments

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The clean-up of AniList's Markdown and the words its language is told by. */
class AniListReviewCleanupTest {
    private fun clean(raw: String): String = AniListReviewsSource.cleanAniListReviewBody(raw).text

    private fun assertCleaned(vararg cases: Pair<String, String>) =
        cases.forEach { (raw, expected) -> assertEquals(expected, clean(raw), "of <$raw>") }

    /** The expected texts are the results of version 1.1.0.55. */
    @Test
    fun marksAreRemovedAsBefore() {
        assertCleaned(
            "*word* and _word_ stay plain" to
                "word and word stay plain",
            "***all*** ___all___ **b *i* b** __b _i_ b__" to
                "all all b i b b i b",
            "snake_case_name, 5 * 3 * 2, f****d, **** and ____" to
                "snake_case_name, 5 * 3 * 2, f****d, **** and ____",
            "*unclosed and _unclosed too" to
                "*unclosed and _unclosed too",
            "* not * _ not _ *a * _b _" to
                "* not * _ not _ *a * _b _",
            "(*in brackets*), \"_quoted_\"; *a*b _a_b a*b* a_b_" to
                "(in brackets), \"quoted\"; *a*b _a_b a*b* a_b_",
            "*one* *two*_three_*four* _five__six_" to
                "one two_three_four _five__six_",
            "*x* _y_ *1* ²*z* *z*² ½_q_" to
                "x y 1 ²*z* *z*² ½_q_",
            "*first line\nsecond line* and _first\n\nsecond_" to
                "first line\nsecond line and _first\n\nsecond_",
            "**bold**text and text**bold** __u__text" to
                "boldtext and textbold utext",
            "~~struck~~ ~~*struck italic*~~ ~~open" to
                "struck struck italic ~~open",
            "**bold *nested _deep_ nested* bold**" to
                "bold nested deep nested bold",
            "_a_ _b_ __c__ ___d_ (_e___)" to
                "a b c d (e)",
            "*a **b* c** _a __b_ c__" to
                "a b c a b c",
            "word:** next __next **next!__ end**" to
                "word: next next next! end",
            "  *lead* \t tabs\t\tand   spaces  " to
                "lead tabs and spaces",
            "****\n\n__\n\n*\n\n_" to
                "",
            "> *quoted* text\n>> nested _quote_\n> plain" to
                "quoted text\n> nested quote\nplain",
            "# Title\n  ## Sub title\n#Tight\n#1 anime #Tag\n###" to
                "Title\nSub title\nTight\n#1 anime #Tag\n###",
            "I am #TeamLevi\n>quote\n\n---\n\n***\nend" to
                "I am #TeamLevi\nquote\n\nend",
            "*a*\n*b*\n_c_\n_d_" to
                "a\nb\nc\nd",
            "text *a*, *b*. *c*! _d_? -_e_-" to
                "text a, b. c! d? -e-",
            "*******x******* _____y___" to
                "x y",
        )
    }

    @Test
    fun headingsInsideQuotesLoseTheirMarks() {
        assertCleaned(
            ">#####___Spoiler-free.___\n>#####*(A note)* here" to
                "Spoiler-free.\n(A note) here",
            "> # Title\n> text" to
                "Title\ntext",
            ">> ## Deep title\n>>text" to
                "> Deep title\n>text",
            "> > ### Spaced *title*" to
                "> Spaced title",
            "  >#Tight\n>#1 anime\n> #Tag" to
                "Tight\n#1 anime\nTag",
            "># \n>text" to
                "text",
            "> text # no heading" to
                "text # no heading",
            ">\n># After an empty quote" to
                "After an empty quote",
        )
    }

    @Test
    fun italicsEndAtTheirLongestLength() {
        val longest = "a".repeat(4002)
        assertEquals(longest, clean("*$longest*"))
        assertEquals("*a$longest*", clean("*a$longest*"))
    }

    @Test
    fun longTextWithUnclosedMarksKeepsEveryWord() {
        val words = "word ".repeat(6000).trim()
        assertEquals("*open $words", clean("*open $words"))
        assertEquals("_open $words", clean("_open $words"))
        assertEquals("*a ".repeat(6000).trim(), clean("*a ".repeat(6000)))
        assertEquals("> ".repeat(3000).trim(), clean("> " + "> ".repeat(3000)))
    }

    /** Characters outside the first plane count as letters or not, as for \p{L}. */
    @Test
    fun wordsOfAnyScriptAreTold() {
        assertEquals("en", guessReviewLanguage("The story, and\u00A0the characters: they\u2019re *very* good - with (some) flaws!"))
        assertEquals("en", guessReviewLanguage("\uD83D\uDE00the\uD83D\uDE00story\uD83D\uDE00and\uD83D\uDE00this\uD83D\uDE00is\uD83D\uDE00good"))
        assertNull(guessReviewLanguage("\uD835\uDCD0the \uD835\uDCD0story \uD835\uDCD0and \uD835\uDCD0this is good"))
        assertEquals("\uD83D\uDE00w", clean("\uD83D\uDE00*w*"))
    }
}
