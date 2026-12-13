package com.nuvio.app.features.playback

import com.nuvio.app.features.playback.animejanai.AnimeJaNaiSession
import com.nuvio.app.features.playback.svp.SvpSession
import com.nuvio.app.features.player.AnimeJaNaiMode
import com.nuvio.app.features.player.PlayerSettingsUiState
import com.nuvio.app.features.player.SvpMode
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse

/** AnimeJaNai and SVP take priority over RTX VSR/HDR; the player turns RTX off for their streams. */
class RtxHdrEnhancementTest {
    private val rtxOn = PlayerSettingsUiState(nvidiaRtxHdrEnabled = true, nvidiaRtxSuperResolutionEnabled = true)

    @Test
    fun rtxDoesNotSkipAnimeJaNai() = runBlocking {
        val session = AnimeJaNaiSession()
        session.planStart(rtxOn.copy(animeJaNaiMode = AnimeJaNaiMode.Automatic))
        assertFalse(session.status.value.reason.orEmpty().contains("RTX"), session.status.value.reason)
    }

    @Test
    fun rtxDoesNotSkipSvp() = runBlocking {
        val session = SvpSession()
        session.planStart(rtxOn.copy(svpMode = SvpMode.Automatic))
        assertFalse(session.status.value.reason.orEmpty().contains("RTX"), session.status.value.reason)
    }
}
