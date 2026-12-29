package com.nuvio.app.core.poster

import com.nuvio.app.features.rpdb.PosterScoresChoice
import com.nuvio.app.features.rpdb.RpdbSettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object CustomPosterUrlRepository {
    private val _pattern = MutableStateFlow("")
    /** As set by the user; posters use [usedPattern]. */
    val pattern: StateFlow<String> = _pattern.asStateFlow()

    private val _usedPattern = MutableStateFlow("")

    /** Blank for a rating service's address unless "Scores on posters" is set to "Rating service". */
    val usedPattern: StateFlow<String> = _usedPattern.asStateFlow()

    private val _enabledScreens = MutableStateFlow(CustomPosterScreen.ALL)
    val enabledScreens: StateFlow<Set<CustomPosterScreen>> = _enabledScreens.asStateFlow()

    private var hasLoaded = false

    fun ensureLoaded() {
        if (!hasLoaded) loadFromDisk()
        RpdbSettingsRepository.ensureLoaded()
    }

    fun onProfileChanged() {
        loadFromDisk()
    }

    fun clearLocalState() {
        hasLoaded = false
        _pattern.value = ""
        _enabledScreens.value = CustomPosterScreen.ALL
        updateUsedPattern()
    }

    fun setPattern(pattern: String) {
        ensureLoaded()
        val trimmed = pattern.trim()
        if (_pattern.value == trimmed) return
        _pattern.value = trimmed
        CustomPosterUrlStorage.savePattern(trimmed.ifBlank { null })
        RpdbSettingsRepository.onPosterAddressChanged()
        com.nuvio.app.features.home.HomeRepository.applyCurrentSettings()
    }

    fun clearPattern() {
        ensureLoaded()
        if (_pattern.value.isBlank()) return
        _pattern.value = ""
        CustomPosterUrlStorage.savePattern(null)
        RpdbSettingsRepository.onPosterAddressChanged()
        com.nuvio.app.features.home.HomeRepository.applyCurrentSettings()
    }

    fun patternForScreen(screen: CustomPosterScreen): String {
        ensureLoaded()
        return if (screen in _enabledScreens.value) _usedPattern.value else ""
    }

    fun setScreenEnabled(screen: CustomPosterScreen, enabled: Boolean) {
        ensureLoaded()
        val current = _enabledScreens.value
        val updated = if (enabled) current + screen else current - screen
        if (updated == current) return
        _enabledScreens.value = updated
        CustomPosterUrlStorage.saveEnabledScreens(CustomPosterScreen.toKeys(updated))
        RpdbSettingsRepository.onPosterAddressChanged()
        com.nuvio.app.features.home.HomeRepository.applyCurrentSettings()
    }

    fun isScreenEnabled(screen: CustomPosterScreen): Boolean {
        ensureLoaded()
        return screen in _enabledScreens.value
    }

    /** An address of a rating service is set and used on at least one screen. */
    internal fun hasRatingAddress(): Boolean {
        if (!hasLoaded) loadFromDisk()
        return _enabledScreens.value.isNotEmpty() && CustomPosterUrlResolver.isRatingPosterPattern(_pattern.value)
    }

    internal fun updateUsedPattern() {
        _usedPattern.value = usedPosterPattern(_pattern.value, RpdbSettingsRepository.uiState.value.choice)
    }

    private fun loadFromDisk() {
        hasLoaded = true
        _pattern.value = CustomPosterUrlStorage.loadPattern().orEmpty().trim()
        _enabledScreens.value = CustomPosterScreen.fromKeys(CustomPosterUrlStorage.loadEnabledScreens())
        updateUsedPattern()
    }
}

/** With our own labels or none, a rating service's address would show scores the user did not choose (L3, L4). */
internal fun usedPosterPattern(pattern: String, choice: PosterScoresChoice): String =
    if (choice != PosterScoresChoice.RATING_SERVICE && CustomPosterUrlResolver.isRatingPosterPattern(pattern)) "" else pattern
