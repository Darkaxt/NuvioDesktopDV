package com.nuvio.app.features.catalog

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.mdblist.MdbListScoresState
import com.nuvio.app.features.mdblist.MdbListTitleRef
import com.nuvio.app.features.mdblist.mdbListRef
import com.nuvio.app.features.usenet.LruMap
import kotlin.random.Random

/**
 * What a list was filtered and sorted with. It stays the same until the list is opened or filtered anew, so
 * a newer answer, for example of a title page, does not move titles in a list on the screen.
 */
internal class CatalogSortedFacts {
    private var session: Int? = null
    private val used = mutableMapOf<MdbListTitleRef, CatalogTitleFacts>()

    /** The facts of [items] by their stable key; without those that are still to be asked, unless that has [failed]. */
    fun of(
        items: List<MetaPreview>,
        state: MdbListScoresState,
        nowEpochMs: Long,
        failed: Set<MdbListTitleRef> = emptySet(),
    ): Map<String, CatalogTitleFacts> {
        if (session != state.session) used.clear()
        session = state.session
        val facts = mutableMapOf<String, CatalogTitleFacts>()
        for (item in items) {
            val ref = item.mdbListRef() ?: continue
            val known = used[ref] ?: state.scores[ref]
                // Old answers have to do when there are no new ones.
                ?.takeIf { ref in failed || it.isFresh(nowEpochMs) }
                ?.let { CatalogTitleFacts(it.scores, it.ageRating) }
                ?.also { used[ref] = it }
            if (known != null) facts[item.stableKey()] = known
        }
        return facts
    }

    companion object {
        private val lists = LruMap<Long, CatalogSortedFacts>(8)

        fun newList(): Long = Random.nextLong()

        /** From the interface thread only. */
        fun ofList(list: Long): CatalogSortedFacts = lists[list] ?: CatalogSortedFacts().also { lists[list] = it }
    }
}
