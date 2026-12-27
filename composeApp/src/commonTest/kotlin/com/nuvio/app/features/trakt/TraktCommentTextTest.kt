package com.nuvio.app.features.trakt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TraktCommentTextTest {
    @Test
    fun paragraphsSurviveWithoutTheSpoilerTags() {
        val review = toReviewModel(
            TraktCommentDto(
                id = 1,
                comment = "  First  line \r\nsecond\tline\n\n\n\n[spoiler]He dies.[/spoiler]  Really.\n",
                user = TraktCommentUserDto(username = "ana"),
            ),
        )
        assertEquals("First line\nsecond line\n\nHe dies. Really.", review.comment)
        assertTrue(review.hasSpoilerContent)
    }
}
