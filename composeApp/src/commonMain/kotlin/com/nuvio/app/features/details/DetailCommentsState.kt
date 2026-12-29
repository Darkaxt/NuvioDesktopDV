package com.nuvio.app.features.details

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.nuvio.app.features.comments.KnownIds
import com.nuvio.app.features.trakt.TraktCommentReview

/** What the detail screen shows of a title's comments, and the one that is open. */
@Stable
internal class DetailCommentsState {
    val comments = mutableStateOf<List<TraktCommentReview>>(emptyList())
    val currentPage = mutableIntStateOf(0)
    val pageCount = mutableIntStateOf(0)
    val isLoading = mutableStateOf(false)
    val isLoadingMore = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    val selected = mutableStateOf<TraktCommentReview?>(null)

    /** The open comment, as long as the list still has it. */
    val open: TraktCommentReview?
        get() = selected.value?.takeIf { open -> comments.value.any { it.uniqueKey == open.uniqueKey } }

    fun clear() {
        comments.value = emptyList()
        currentPage.intValue = 0
        pageCount.intValue = 0
        isLoading.value = false
        isLoadingMore.value = false
        error.value = null
        selected.value = null
    }
}

/**
 * Another profile, a Trakt login that came or went, or other numbers of the title (a media server's page shows what it
 * kept until the server answers) start with an empty state. A request that is still under way then ends in the old one,
 * which nobody shows any more.
 */
@Composable
internal fun rememberDetailCommentsState(
    type: String,
    id: String,
    profileId: Int,
    traktConnected: Boolean,
    numbers: KnownIds?,
): DetailCommentsState = remember(type, id, profileId, traktConnected, numbers) { DetailCommentsState() }
