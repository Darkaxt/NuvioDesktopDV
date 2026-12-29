package com.nuvio.app.features.mdblist

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The one [MdbListScoresStore] of the app, for the profile and account in use. */
internal object MdbListScoresRepository {
    /** The profile's scores server, for the settings too. */
    val server = MdbListServerSource(MdbListServerNetwork())

    private val disk = MdbListScoresDisk(PlatformMdbListScoresStorage)
    private val lazyStore = lazy {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        MdbListScoresStore(
            sources = listOf(
                server,
                MdbListDirectSource(MdbListTracker.ratings, MdbListTracker.quota, MdbListTracker.store::quotaAccounts),
            ),
            disk = disk,
            scope = scope,
            access = { MdbListSettingsRepository.snapshot().scoresAccess() },
            accountName = { it.accountName(MdbListTracker.store::quotaAccounts) },
        ).also { store ->
            scope.launch { MdbListSettingsRepository.uiState.collect { store.sync() } }
        }
    }
    private val store by lazyStore

    val state: StateFlow<MdbListScoresState>
        get() = store.state

    val scores: StateFlow<Map<MdbListTitleRef, MdbListTitleScores>>
        get() = store.scores

    suspend fun show(visible: List<MdbListTitleRef>, loadedAround: List<MdbListTitleRef>): Nothing =
        store.show(visible, loadedAround)

    suspend fun showFilterBar(bar: MdbListScoresStore.FilterBar): Nothing = store.showFilterBar(bar)

    fun request(titles: List<MdbListTitleRef>, bar: MdbListScoresStore.FilterBar) = store.request(titles, bar)

    fun retry(bar: MdbListScoresStore.FilterBar) = store.retry(bar)

    suspend fun answer(title: MdbListTitleRef, opened: Boolean): MdbListTitleScores? = store.answer(title, opened)

    fun clear() {
        if (!lazyStore.isInitialized()) return
        store.clear()
        store.sync()
    }

    /** Each owner clears its own part, so that nothing it still has to write comes back. */
    fun wipe() {
        disk.clear { if (lazyStore.isInitialized()) store.clear() }
        ServerTitleNumbers.app.wipe()
        MdbListTracker.quota.wipe()
    }
}
