package com.nuvio.app.features.details

import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ByparrCommentsStateTest {
    private val meta = MetaDetails(id = "anilist:10", type = "anime", name = "Title")
    private fun card(id: Long, source: CommentSource) = TraktCommentReview(id, "Author", comment = "Review", source = source)
    private val trakt = card(1, CommentSource.TRAKT)
    private val ani = card(1, CommentSource.ANILIST)
    private val mal = card(1, CommentSource.MYANIMELIST)

    @Test
    fun keepsReadyCardsVisibleAndCommitsPageOnlyAfterRelayFinishes() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val state = DetailCommentsState(activeProfile = { 1 }, fetchPage = { _, page, _, _, partial ->
            if (page == 1) {
                partial(listOf(trakt, ani))
                entered.complete(Unit)
                release.await()
                TraktCommentsPage(listOf(trakt, ani, mal), 1, 2, 3)
            } else {
                partial(listOf(mal, ani))
                TraktCommentsPage(listOf(mal, ani, card(2, CommentSource.ANILIST)), 2, 2, 3)
            }
        })
        val job = async { state.loadPage(meta, 1, 1) }
        entered.await()
        assertTrue(state.isLoading.value)
        assertEquals(0, state.currentPage.intValue)
        assertEquals(listOf(trakt, ani), state.comments.value)
        release.complete(Unit)
        job.await()
        assertFalse(state.isLoading.value)
        assertEquals(1, state.currentPage.intValue)
        assertEquals(listOf(trakt, ani, mal), state.comments.value)
        state.loadPage(meta, 2, 1)
        assertEquals(listOf(trakt, ani, mal, card(2, CommentSource.ANILIST)), state.comments.value)
        assertEquals(2, state.currentPage.intValue)
    }

    @Test
    fun stalePartialAndFinalCardsAreIgnoredAfterClearOrProfileChange() = runTest {
        for (clear in listOf(true, false)) {
            var profile = 1
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val state = DetailCommentsState(activeProfile = { profile }, fetchPage = { _, _, _, _, partial ->
                entered.complete(Unit)
                release.await()
                partial(listOf(trakt))
                TraktCommentsPage(listOf(trakt, mal), 1, 1, 2)
            })
            val job = async { state.loadPage(meta, 1, 1) }
            entered.await()
            if (clear) state.clear() else profile = 2
            release.complete(Unit)
            job.await()
            assertTrue(state.comments.value.isEmpty())
            assertEquals(0, state.currentPage.intValue)
            assertFalse(state.isLoading.value)
        }
    }
}
