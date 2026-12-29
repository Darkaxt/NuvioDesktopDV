package com.nuvio.app.features.details

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.features.comments.KnownIds
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An open comment never outlives the list it came from. */
class DetailCommentsTvAuditTest {
    @get:Rule
    val compose = createComposeRule()

    private fun comment(id: Long) =
        TraktCommentReview(id = id, authorDisplayName = "U$id", comment = "text $id", source = CommentSource.TRAKT)

    @Test
    fun lostTraktLoginClosesTheCommentAndIgnoresTheLateAnswer() {
        var connected by mutableStateOf(true)
        lateinit var shown: DetailCommentsState
        compose.setContent { shown = rememberDetailCommentsState("series", "tt0388629", 1, connected, null) }
        compose.runOnIdle {
            shown.comments.value = listOf(comment(1))
            shown.selected.value = comment(1)
            assertEquals(1L, shown.open?.id)
        }
        val before = shown
        compose.runOnIdle { connected = false }
        compose.runOnIdle {
            assertNull(shown.open)
            assertTrue(shown.comments.value.isEmpty())
            // The page that was still loading with the lost login.
            before.comments.value += comment(2)
            assertTrue(shown.comments.value.isEmpty())
        }
    }

    @Test
    fun otherNumbersOfTheTitleStartAgain() {
        var numbers by mutableStateOf(KnownIds(tmdb = 1))
        lateinit var shown: DetailCommentsState
        compose.setContent { shown = rememberDetailCommentsState("series", "srv1:home:9f3c", 1, false, numbers) }
        compose.runOnIdle { shown.comments.value = listOf(comment(1)) }
        val before = shown
        compose.runOnIdle { numbers = KnownIds(tmdb = 1) }
        compose.runOnIdle { assertEquals(before, shown) }
        compose.runOnIdle { numbers = KnownIds(tmdb = 1, anilist = 5) }
        compose.runOnIdle { assertTrue(shown.comments.value.isEmpty()) }
    }

    @Test
    fun commentsTurnedOffCloseTheOpenOne() {
        val state = DetailCommentsState()
        state.comments.value = listOf(comment(1))
        state.selected.value = comment(1)
        state.isLoading.value = true
        state.clear()
        state.comments.value = listOf(comment(1))
        assertNull(state.open)
        assertEquals(false, state.isLoading.value)
    }

    @Test
    fun commentThatLeftTheListIsNotShown() {
        val state = DetailCommentsState()
        state.comments.value = listOf(comment(1))
        state.selected.value = comment(1)
        state.comments.value = listOf(comment(2))
        assertNull(state.open)
    }
}
