package com.nuvio.app.features.mdblist

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The one [MdbListScoresStore] of the app, for the profile and account in use. */
internal object MdbListScoresRepository {
    private val lazyStore = lazy {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        MdbListScoresStore(
            sources = listOf(
                MdbListDirectSource(MdbListTracker.ratings, MdbListTracker.quota, MdbListTracker.store::quotaAccounts),
            ),
            disk = MdbListScoresDisk(PlatformMdbListScoresStorage),
            scope = scope,
            credential = { MdbListSettingsRepository.snapshot().takeIf { it.isActive }?.credential },
            accountName = { MdbListTracker.store.quotaAccounts(it).firstOrNull() },
        ).also { store ->
            scope.launch { MdbListSettingsRepository.uiState.collect { store.sync() } }
        }
    }
    private val store by lazyStore

    val state: StateFlow<MdbListScoresState>
        get() = store.state

    val scores: StateFlow<Map<MdbListTitleRef, MdbListTitleScores>>
        get() = store.scores

    fun want(visible: List<MdbListTitleRef>, loadedAround: List<MdbListTitleRef>) = store.want(visible, loadedAround)

    fun request(titles: List<MdbListTitleRef>) = store.request(titles)

    fun retry() = store.retry()

    fun accept(
        credential: MdbListRatingsCredential,
        asked: List<MdbListTitleRef>,
        answers: List<MdbListTitleAnswer>,
        askedAtEpochMs: Long,
    ) = store.accept(credential, asked, answers, askedAtEpochMs)

    fun clear() {
        if (!lazyStore.isInitialized()) return
        store.clear()
        store.sync()
    }

    fun wipe() {
        if (lazyStore.isInitialized()) store.wipe()
        PlatformMdbListScoresStorage.clear()
        MdbListTracker.quota.forget()
    }
}
