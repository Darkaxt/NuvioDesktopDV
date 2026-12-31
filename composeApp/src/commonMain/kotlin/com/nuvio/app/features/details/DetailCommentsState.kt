package com.nuvio.app.features.details

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.nuvio.app.features.comments.CommentsRepository
import com.nuvio.app.features.comments.KnownIds
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.details_comments_load_failed
import org.jetbrains.compose.resources.getString

/** What the detail screen shows of a title's comments, and the one that is open. */
@Stable
internal class DetailCommentsState(
    private val activeProfile: () -> Int = { ProfileRepository.activeProfileId },
    private val fetchPage: suspend (MetaDetails, Int, Boolean, Int, (List<TraktCommentReview>) -> Unit) -> TraktCommentsPage =
        { meta, page, force, profile, partial -> CommentsRepository.getCommentsPage(meta, page, force, profile, partial) },
) {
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

    private var requestGeneration = 0L

    /** Publish ready cards without committing the page cursor until all sources finish. */
    suspend fun loadPage(meta: MetaDetails, page: Int, profileId: Int, forceRefresh: Boolean = false, replacePending: Boolean = false) {
        val more = page > 1
        if (!replacePending && (isLoading.value || isLoadingMore.value)) return
        val generation = ++requestGeneration
        fun isCurrent() = generation == requestGeneration && activeProfile() == profileId
        if (!isCurrent()) return
        isLoading.value = !more
        isLoadingMore.value = more
        error.value = null
        if (!more) {
            currentPage.intValue = 0
            pageCount.intValue = 0
        }
        val previous = if (more) comments.value else emptyList()
        fun publish(items: List<TraktCommentReview>) {
            if (isCurrent()) comments.value = (previous + items).distinctBy { it.uniqueKey }
        }
        try {
            val result = fetchPage(meta, page, forceRefresh, profileId, ::publish)
            currentCoroutineContext().ensureActive()
            if (isCurrent()) {
                publish(result.items)
                currentPage.intValue = result.currentPage
                pageCount.intValue = result.pageCount
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isCurrent()) {
                if (more) pageCount.intValue = currentPage.intValue
                else error.value = e.message ?: getString(Res.string.details_comments_load_failed)
            }
        } finally {
            if (generation == requestGeneration) {
                isLoading.value = false
                isLoadingMore.value = false
            }
        }
    }

    fun clear() {
        requestGeneration++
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
