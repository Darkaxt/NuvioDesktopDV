package com.nuvio.app.features.trakt

import com.nuvio.app.features.library.LibraryItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class MembershipChange(val item: LibraryItem, val desired: Map<String, Boolean>)

/**
 * What Trakt has confirmed of the user's lists, and the changes still on their way.
 * [TraktLibraryRepository] calls it under its lock.
 */
internal class TraktLibraryLedger {
    var confirmed = TraktLibraryUiState()
        private set

    /** Goes up with every change of [confirmed], so an older state never replaces a newer one on disk. */
    var revision = 0L
        private set

    /** Goes up with every change the user makes: an answer requested before it may not have it. */
    var changeVersion = 0L
        private set

    /** The lists Trakt has really sent. Any other one is unknown, not empty. */
    private var knownLists = emptySet<String>()
    private val pending = mutableListOf<MembershipChange>()
    private val _pendingCount = MutableStateFlow(0)
    val pendingCount: StateFlow<Int> = _pendingCount.asStateFlow()

    val isComplete: Boolean
        get() = confirmed.listTabs.isNotEmpty() && confirmed.listTabs.all { it.key in knownLists }

    fun reset() {
        pending.clear()
        _pendingCount.value = 0
        knownLists = emptySet()
        replace(TraktLibraryUiState())
    }

    fun setTabs(tabs: List<TraktListTab>) = replace(confirmed.copy(listTabs = tabs))

    fun setLists(state: TraktLibraryUiState, fetchedLists: Set<String>) {
        knownLists = knownLists + fetchedLists
        replace(state)
    }

    fun setAllLists(state: TraktLibraryUiState) = setLists(state, state.listTabs.mapTo(mutableSetOf()) { it.key })

    fun begin(change: MembershipChange) {
        pending += change
        changeVersion += 1L
        _pendingCount.value = pending.size
    }

    /** A change that failed is just gone from the pending ones, so nothing has to be undone. */
    fun settle(change: MembershipChange) {
        pending -= change
        _pendingCount.value = pending.size
    }

    fun isConfirmed(item: LibraryItem, listKey: String, isMember: Boolean): Boolean =
        listKey in knownLists &&
            (listKey in confirmed.membershipByContent[traktLibraryContentKey(item.id, item.type)].orEmpty()) == isMember

    fun confirm(item: LibraryItem, listKey: String, isMember: Boolean) =
        replace(confirmed.withMembership(item, mapOf(listKey to isMember)))

    /** The confirmed lists with the pending changes on top. */
    fun shown(): TraktLibraryUiState = pending.fold(confirmed) { state, change -> state.withMembership(change.item, change.desired) }

    fun isUnchangedSince(version: Long): Boolean = version == changeVersion && pending.isEmpty()

    private fun replace(state: TraktLibraryUiState) {
        confirmed = state
        revision += 1L
    }
}

private fun TraktLibraryUiState.withMembership(item: LibraryItem, desiredMembership: Map<String, Boolean>): TraktLibraryUiState {
    if (listTabs.isEmpty()) return this

    val contentKey = traktLibraryContentKey(item.id, item.type)
    val currentMembership = membershipByContent[contentKey].orEmpty()
    val updatedEntriesByList = entriesByList.toMutableMap()
    desiredMembership.forEach { (listKey, after) ->
        if ((listKey in currentMembership) == after) return@forEach
        val others = updatedEntriesByList[listKey].orEmpty().filterNot { contentKey in traktLibraryContentKeys(it) }
        updatedEntriesByList[listKey] = if (after) listOf(savedItem(item, contentKey)) + others else others
    }
    return traktLibraryUiState(listTabs, updatedEntriesByList)
}

private fun TraktLibraryUiState.savedItem(item: LibraryItem, contentKey: String): LibraryItem {
    val base = allItems.firstOrNull { contentKey in traktLibraryContentKeys(it) } ?: item
    val savedAt = base.savedAtEpochMs.takeIf { it > 0L }
        ?: item.savedAtEpochMs.takeIf { it > 0L }
        ?: TraktPlatformClock.nowEpochMs()
    return base.copy(savedAtEpochMs = savedAt)
}

internal fun traktLibraryUiState(
    listTabs: List<TraktListTab>,
    entriesByList: Map<String, List<LibraryItem>>,
): TraktLibraryUiState {
    val normalizedEntriesByList = linkedMapOf<String, List<LibraryItem>>()
    listTabs.forEach { tab ->
        normalizedEntriesByList[tab.key] = entriesByList[tab.key].orEmpty()
    }

    val membershipByContent = mutableMapOf<String, MutableSet<String>>()
    normalizedEntriesByList.forEach { (listKey, entries) ->
        entries.forEach { entry ->
            traktLibraryContentKeys(entry).forEach { key ->
                membershipByContent
                    .getOrPut(key) { mutableSetOf() }
                    .add(listKey)
            }
        }
    }

    val entriesWithMembership = normalizedEntriesByList.mapValues { (_, entries) ->
        entries.map { entry ->
            entry.copy(listKeys = membershipByContent[traktLibraryContentKey(entry.id, entry.type)].orEmpty())
        }
    }

    val allItemsByContent = linkedMapOf<String, LibraryItem>()
    entriesWithMembership.values
        .flatten()
        .sortedByDescending { it.savedAtEpochMs }
        .forEach { entry ->
            val key = traktLibraryContentKey(entry.id, entry.type)
            allItemsByContent[key] = entry.copy(listKeys = membershipByContent[key].orEmpty())
        }

    return TraktLibraryUiState(
        listTabs = listTabs,
        entriesByList = entriesWithMembership,
        allItems = allItemsByContent.values.toList().sortedByDescending { it.savedAtEpochMs },
        membershipByContent = membershipByContent.mapValues { it.value.toSet() },
        isLoading = false,
        hasLoaded = true,
        errorMessage = null,
    )
}

internal fun traktLibraryContentKey(itemId: String, itemType: String): String {
    val parsed = parseTraktContentIds(itemId)
    val normalizedId = normalizeTraktContentId(parsed, fallback = itemId.trim())
    val stableId = normalizedId.ifBlank { itemId.trim() }
    return "${normalizeTraktLibraryType(itemType)}:$stableId"
}

internal fun traktLibraryContentKeys(entry: LibraryItem): Set<String> {
    val type = normalizeTraktLibraryType(entry.type)
    val keys = mutableSetOf(traktLibraryContentKey(entry.id, entry.type))
    entry.imdbId?.takeIf { it.isNotBlank() }?.let { keys.add("$type:$it") }
    entry.tmdbId?.let { keys.add("$type:tmdb:$it") }
    entry.traktId?.let { keys.add("$type:trakt:$it") }
    return keys
}

internal fun normalizeTraktLibraryType(type: String): String {
    val normalized = type.trim().lowercase()
    return when (normalized) {
        "movie", "film" -> "movie"
        "tv", "show", "series", "tvshow" -> "series"
        else -> normalized
    }
}
