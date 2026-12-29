package com.nuvio.app.features.rpdb

import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.features.home.HomeRepository
import com.nuvio.app.features.mdblist.MdbListSettingsRepository
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

object RpdbSettingsRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _uiState = MutableStateFlow(RpdbSettings())
    val uiState: StateFlow<RpdbSettings> = _uiState.asStateFlow()

    private val publishLock = SynchronizedObject()
    private var hasLoaded = false
    private var followsMdbList = false
    private var stored: PosterScoresChoice? = null
    private var rpdbSwitch: Boolean? = null
    private var apiKey = ""

    fun ensureLoaded() {
        if (!hasLoaded) loadFromDisk()
    }

    /** After the profile's MDBList settings and poster address are loaded, as they decide too. */
    fun onProfileChanged() {
        loadFromDisk()
    }

    /** Under the lock, as a [publish] that MDBList's settings caused would else show the old key again. */
    fun clearLocalState() = synchronized(publishLock) {
        hasLoaded = false
        stored = null
        rpdbSwitch = null
        apiKey = ""
        _uiState.value = RpdbSettings()
        CustomPosterUrlRepository.updateUsedPattern()
    }

    fun snapshot(): RpdbSettings {
        ensureLoaded()
        return _uiState.value
    }

    fun setChoice(value: PosterScoresChoice) {
        ensureLoaded()
        if (stored == value) return
        stored = value
        RpdbSettingsStorage.saveChoice(value)
        // An older app with the same account only knows the switch.
        val switch = when (value) {
            PosterScoresChoice.RATING_SERVICE -> true
            PosterScoresChoice.OFF -> false
            PosterScoresChoice.OWN_LABELS -> rpdbSwitch
        }
        if (switch != null && switch != rpdbSwitch) {
            rpdbSwitch = switch
            RpdbSettingsStorage.saveEnabled(switch)
        }
        publish()
        HomeRepository.applyCurrentSettings()
    }

    fun setApiKey(value: String) {
        ensureLoaded()
        val normalized = value.trim()
        if (apiKey == normalized) return
        apiKey = normalized
        publish()
        RpdbSettingsStorage.saveApiKey(normalized)
    }

    /** The user's own poster address or its screens changed. */
    internal fun onPosterAddressChanged() {
        if (hasLoaded) settle() else loadFromDisk()
    }

    /** The account's keys are here, so a missing key of MDBList is not on its way any more. */
    internal fun onKeysSynchronized() {
        if (hasLoaded) settle(areKeysHere = true)
    }

    private fun loadFromDisk() {
        hasLoaded = true
        stored = RpdbSettingsStorage.loadChoice()
        rpdbSwitch = RpdbSettingsStorage.loadEnabled()
        apiKey = RpdbSettingsStorage.loadApiKey().orEmpty().trim()
        settle()
        followMdbList()
    }

    /** Applies L3a and keeps its result, except where that still follows MDBList. */
    private fun settle(areKeysHere: Boolean = false) {
        val inputs = inputs()
        val decision = (if (areKeysHere) inputs.copy(mdbListAwaitsKey = false) else inputs).decide()
        if (stored == null && decision.isSettled) {
            stored = decision.choice
            RpdbSettingsStorage.saveChoice(decision.choice)
        }
        publish()
    }

    /**
     * MDBList connected later. This never stores anything: during a change of profile MDBList's settings are
     * newer than the ones here for a moment.
     */
    private fun followMdbList() {
        if (followsMdbList) return
        followsMdbList = true
        scope.launch {
            MdbListSettingsRepository.uiState.map { it.isActive }.distinctUntilChanged().collect { publish() }
        }
    }

    private fun inputs(): PosterScoresInputs {
        val mdbList = MdbListSettingsRepository.snapshot()
        return PosterScoresInputs(
            stored = stored,
            rpdbSwitch = rpdbSwitch,
            hasRatingAddress = CustomPosterUrlRepository.hasRatingAddress(),
            mdbListActive = mdbList.isActive,
            mdbListAwaitsKey = mdbList.enabled && !mdbList.isActive,
        )
    }

    private fun publish() = synchronized(publishLock) {
        val inputs = inputs()
        val choice = inputs.decide().choice
        _uiState.value = RpdbSettings(enabled = inputs.usesRpdb(choice), apiKey = apiKey, choice = choice)
        CustomPosterUrlRepository.updateUsedPattern()
    }
}
