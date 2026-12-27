package com.nuvio.app.features.playback.enhancements

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.AnimeJaNaiMode
import com.nuvio.app.features.player.InterpolationBackend
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.player.SvpMode
import com.nuvio.app.features.player.desktop.DesktopHostOs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal actual fun platformEnhancementChoices(): EnhancementChoiceStore? =
    if (DesktopHostOs.current == DesktopHostOs.WINDOWS) DesktopEnhancementChoices.shared else null

internal class DesktopEnhancementChoices(
    private val storage: DesktopStorage.Store,
    earlier: () -> EnhancementChoices,
) : EnhancementChoiceStore {
    private val _choices = MutableStateFlow(
        storage.getString(KEY)?.let(EnhancementChoices::decode)
            // Taken over once: from here on the earlier switches are not read again.
            ?: earlier().also { storage.putString(KEY, it.encode()) },
    )
    override val choices: StateFlow<EnhancementChoices> = _choices.asStateFlow()

    @Synchronized
    override fun choose(feature: EnhancementFeature, choice: EnhancementChoice) = keep(_choices.value.choose(feature, choice))

    @Synchronized
    override fun chooseTargetRate(divisor: Int) = keep(_choices.value.chooseTarget(divisor))

    private fun keep(next: EnhancementChoices) {
        storage.putString(KEY, next.encode())
        _choices.value = next
    }

    companion object {
        private const val KEY = "choices"

        val shared by lazy {
            DesktopEnhancementChoices(DesktopStorage.store("player_enhancements")) {
                EnhancementChoices.fromEarlierSwitches(
                    svpAutomatic = SvpMode.fromStorage(PlayerSettingsStorage.loadSvpMode()) == SvpMode.Automatic,
                    opticalFlow = InterpolationBackend.fromStorage(PlayerSettingsStorage.loadInterpolationBackend()) ==
                        InterpolationBackend.FrucVulkan,
                    animeJaNaiAutomatic = AnimeJaNaiMode.fromStorage(PlayerSettingsStorage.loadAnimeJaNaiMode()) ==
                        AnimeJaNaiMode.Automatic,
                    rtxVsr = PlayerSettingsStorage.loadNvidiaRtxSuperResolutionEnabled() == true,
                    rtxHdr = PlayerSettingsStorage.loadNvidiaRtxHdrEnabled() == true,
                )
            }
        }
    }
}
